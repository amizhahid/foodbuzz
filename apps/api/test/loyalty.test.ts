import { describe, expect, it } from "vitest";
import {
  activeSubscriptionMultiplierX100,
  earnPointsFor,
  earnSourceKeyForOrder,
  isValidIdempotencyKey,
  loyaltyEarnStatementForDelivery,
  redeemValuePoisha,
  redeemablePoints,
} from "../src/lib/loyalty";
import { signAccessToken } from "../src/lib/jwt";
import loyaltyApp from "../src/routes/loyalty";

const SECRET = "loyalty-test-secret";
const NOW = Date.now();
const DAY = 86_400_000;

type Row = Record<string, unknown>;

describe("loyalty pure helpers", () => {
  it("earns 1 point per taka, scaled by multiplier (x100)", () => {
    expect(earnPointsFor(10_000, 100)).toBe(100); // ৳100 -> 100 pts
    expect(earnPointsFor(9_999, 100)).toBe(99);
    expect(earnPointsFor(10_000, 150)).toBe(150);
    expect(earnPointsFor(10_000, 200)).toBe(200);
    expect(earnPointsFor(0, 100)).toBe(0);
    expect(earnPointsFor(10_000, 50)).toBe(100); // invalid multiplier falls back to 1x
    expect(earnPointsFor(10_000, 9999)).toBe(100);
  });

  it("redeems 100 points = ৳1, floored, minimum 100 points", () => {
    expect(redeemValuePoisha(100)).toBe(100);
    expect(redeemValuePoisha(250)).toBe(200);
    expect(redeemValuePoisha(99)).toBe(0);
    expect(redeemablePoints(250)).toBe(200);
    expect(redeemablePoints(50)).toBe(0);
  });

  it("validates idempotency keys (8..128 chars)", () => {
    expect(isValidIdempotencyKey("12345678")).toBe(true);
    expect(isValidIdempotencyKey("short")).toBe(false);
    expect(isValidIdempotencyKey("")).toBe(false);
    expect(isValidIdempotencyKey(12345678)).toBe(false);
    expect(isValidIdempotencyKey("x".repeat(129))).toBe(false);
  });
});

// --- Fake D1 -------------------------------------------------------------
// Models wallet_ledger + loyalty_ledger semantics the routes rely on:
// derived balances, the conditional reservation/redeem guards, and the
// (user, kind, source_key) unique indexes.
interface FixtureData {
  users: Row[];
  walletEntries: Row[];
  loyaltyEntries: Row[];
  plans: Row[];
  subscriptions: Row[];
}

function walletAvailable(fx: FixtureData, userId: string): number {
  let available = 0;
  for (const e of fx.walletEntries.filter((x) => x.user_id === userId)) {
    if (e.kind === "manual_adjustment" || e.kind === "refund_credit" || e.kind === "reversal" || e.kind === "release") available += Number(e.amount_poisha);
    else if (e.kind === "reservation") available -= Number(e.amount_poisha);
  }
  return available;
}

function pointsBalance(fx: FixtureData, userId: string): number {
  return fx.loyaltyEntries.filter((e) => e.user_id === userId).reduce((s, e) => s + Number(e.points), 0);
}

function joinedSub(fx: FixtureData, sub: Row): Row {
  const plan = fx.plans.find((p) => p.id === sub.plan_id) as Row;
  return {
    id: sub.id, plan_id: sub.plan_id, plan_name: plan?.name ?? "",
    starts_at: sub.starts_at, ends_at: sub.ends_at,
    earn_multiplier_x100: plan?.earn_multiplier_x100 ?? 100,
    free_delivery_waived: plan?.free_delivery_waived ?? 0,
  };
}

function activeSub(fx: FixtureData, userId: string, now: number): Row | null {
  const found = fx.subscriptions.find(
    (s) => s.user_id === userId && s.status === "active" && Number(s.starts_at) <= now && Number(s.ends_at) > now,
  );
  return found ? joinedSub(fx, found) : null;
}

function baseFixture(): FixtureData {
  return {
    users: [
      { id: "cust-1", email: "c1@example.com", display_name: "C1", phone: null, role: "customer", is_active: 1, created_at: NOW, updated_at: NOW },
    ],
    walletEntries: [
      { id: "w-seed", user_id: "cust-1", kind: "manual_adjustment", amount_poisha: 100_000, source_key: "seed", created_at: NOW - DAY },
    ],
    loyaltyEntries: [],
    plans: [
      { id: "plan-plus", name: "FoodBuzz Plus", price_poisha: 19_900, duration_days: 30, earn_multiplier_x100: 150, free_delivery_waived: 0 },
      { id: "plan-pro", name: "FoodBuzz Pro", price_poisha: 49_900, duration_days: 30, earn_multiplier_x100: 200, free_delivery_waived: 0 },
    ],
    subscriptions: [],
  };
}

class FakeStmt {
  constructor(private readonly fx: FixtureData, private readonly sql: string, private readonly binds: unknown[] = []) {}
  bind(...binds: unknown[]): FakeStmt { return new FakeStmt(this.fx, this.sql, binds); }

  async first<T>(): Promise<T | null> {
    const sql = this.sql;
    const b = this.binds;
    if (sql.includes("FROM users WHERE id")) return (this.fx.users.find((u) => u.id === b[0]) ?? null) as T | null;
    if (sql.includes("kind = 'reservation' AND source_key")) {
      return (this.fx.walletEntries.find((e) => e.user_id === b[0] && e.kind === "reservation" && e.source_key === b[1]) ?? null) as T | null;
    }
    if (sql.includes("SUM(points)")) return { balance: pointsBalance(this.fx, String(b[0])) } as T;
    if (sql.includes("AS available")) {
      return { available: walletAvailable(this.fx, String(b[0])), reserved: 0 } as T;
    }
    if (sql.includes("FROM user_subscriptions") && sql.includes("purchase_key")) {
      const sub = this.fx.subscriptions.find((s) => s.purchase_key === b[0]);
      return (sub ? joinedSub(this.fx, sub) : null) as T | null;
    }
    if (sql.includes("AS mult")) {
      const sub = activeSub(this.fx, String(b[0]), Number(b[1]));
      return (sub ? { mult: sub.earn_multiplier_x100 } : null) as T | null;
    }
    if (sql.includes("FROM user_subscriptions")) return activeSub(this.fx, String(b[0]), Number(b[1])) as T | null;
    if (sql.includes("FROM subscription_plans WHERE id")) {
      return (this.fx.plans.find((p) => p.id === b[0]) ?? null) as T | null;
    }
    if (sql.includes("kind = 'redeem' AND source_key")) {
      return (this.fx.loyaltyEntries.find((e) => e.user_id === b[0] && e.kind === "redeem" && e.source_key === b[1]) ?? null) as T | null;
    }
    return null;
  }

  async all<T>(): Promise<{ results: T[] }> {
    const sql = this.sql;
    if (sql.includes("FROM subscription_plans")) return { results: this.fx.plans as T[] };
    if (sql.includes("FROM loyalty_ledger")) {
      const rows = this.fx.loyaltyEntries
        .filter((e) => e.user_id === this.binds[0])
        .sort((x, y) => Number(y.created_at) - Number(x.created_at))
        .slice(0, 20);
      return { results: rows as T[] };
    }
    return { results: [] }; // stale-reservation scan etc.
  }

  /** Returns meta.changes like D1; also used by db.batch. */
  applyRun(): { meta: { changes: number } } {
    const sql = this.sql;
    const b = this.binds;
    const fx = this.fx;
    if (sql.includes("INSERT OR IGNORE INTO wallet_accounts")) return { meta: { changes: 0 } };
    if (sql.includes("INSERT INTO wallet_ledger") && sql.includes("SELECT") && sql.includes("'reservation'")) {
      const [id, userId, amount, sourceKey, , , idemKey, created, balUser, needed] = b as [string, string, number, string, unknown, unknown, string, number, string, number];
      if (walletAvailable(fx, balUser) < needed) return { meta: { changes: 0 } };
      fx.walletEntries.push({ id, user_id: userId, kind: "reservation", amount_poisha: amount, source_key: sourceKey, idempotency_key: idemKey, created_at: created });
      return { meta: { changes: 1 } };
    }
    if (sql.includes("INSERT OR IGNORE INTO wallet_ledger")) {
      if (sql.includes("'debit'")) {
        const [id, userId, amount, sourceKey, , , reservationId, created] = b as [string, string, number, string, unknown, unknown, string, number];
        if (fx.walletEntries.some((e) => e.user_id === userId && e.kind === "debit" && e.source_key === sourceKey)) return { meta: { changes: 0 } };
        fx.walletEntries.push({ id, user_id: userId, kind: "debit", amount_poisha: amount, source_key: sourceKey, reservation_id: reservationId, created_at: created });
        return { meta: { changes: 1 } };
      }
      const [id, userId, kind, amount, sourceKey] = b as [string, string, string, number, string];
      if (fx.walletEntries.some((e) => e.user_id === userId && e.kind === kind && e.source_key === sourceKey)) return { meta: { changes: 0 } };
      fx.walletEntries.push({ id, user_id: userId, kind, amount_poisha: amount, source_key: sourceKey });
      return { meta: { changes: 1 } };
    }
    if (sql.includes("INSERT INTO loyalty_ledger") && sql.includes("SELECT")) {
      const [id, userId, negPoints, sourceKey, created, balUser, needed] = b as [string, string, number, string, number, string, number];
      if (fx.loyaltyEntries.some((e) => e.user_id === userId && e.kind === "redeem" && e.source_key === sourceKey)) {
        throw new Error("D1_ERROR: UNIQUE constraint failed: loyalty_ledger.user_id, loyalty_ledger.kind, loyalty_ledger.source_key");
      }
      if (pointsBalance(fx, balUser) < needed) return { meta: { changes: 0 } };
      fx.loyaltyEntries.push({ id, user_id: userId, kind: "redeem", points: negPoints, source_key: sourceKey, reason: "Loyalty points redeemed", created_at: created });
      return { meta: { changes: 1 } };
    }
    if (sql.includes("INSERT OR IGNORE INTO loyalty_ledger")) {
      const [id, userId, points, sourceKey, orderId, parentOrderId, created] = b as [string, string, number, string, string | null, string | null, number];
      if (fx.loyaltyEntries.some((e) => e.user_id === userId && e.kind === "earn" && e.source_key === sourceKey)) return { meta: { changes: 0 } };
      fx.loyaltyEntries.push({ id, user_id: userId, kind: "earn", points, source_key: sourceKey, order_id: orderId, parent_order_id: parentOrderId, created_at: created });
      return { meta: { changes: 1 } };
    }
    if (sql.includes("INSERT INTO user_subscriptions")) {
      const [id, userId, planId, starts, ends, purchaseKey, created, updated] = b as [string, string, string, number, number, string, number, number];
      fx.subscriptions.push({ id, user_id: userId, plan_id: planId, status: "active", starts_at: starts, ends_at: ends, purchase_key: purchaseKey, created_at: created, updated_at: updated });
      return { meta: { changes: 1 } };
    }
    return { meta: { changes: 0 } };
  }

  async run(): Promise<{ success: true; meta: { changes: number } }> {
    return { success: true, ...this.applyRun() };
  }
}

function makeDb(fx: FixtureData) {
  return {
    prepare: (sql: string) => new FakeStmt(fx, sql),
    batch: async (stmts: FakeStmt[]) => {
      for (const s of stmts) s.applyRun();
      return [];
    },
  } as unknown as D1Database;
}

async function custToken(): Promise<string> {
  return signAccessToken(SECRET, { sub: "cust-1", email: "c1@example.com", role: "customer" });
}

describe("GET /v1/loyalty/me + /plans", () => {
  it("401 unauthenticated; returns derived balance, redeemable value, plans, history", async () => {
    const fx = baseFixture();
    fx.loyaltyEntries.push(
      { id: "l1", user_id: "cust-1", kind: "earn", points: 150, source_key: "earn:order:o1", order_id: "o1", parent_order_id: null, created_at: NOW - DAY },
    );
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    expect((await loyaltyApp.request("/me", {}, env)).status).toBe(401);

    const res = await loyaltyApp.request("/me", { headers: { Authorization: `Bearer ${await custToken()}` } }, env);
    expect(res.status).toBe(200);
    const body = (await res.json()) as Row;
    expect(body.pointsBalance).toBe(150);
    expect(body.redeemablePoints).toBe(100);
    expect(body.redeemValuePoisha).toBe(100);
    expect(body.subscription).toBeNull();
    expect((body.plans as Row[]).map((p) => p.id)).toEqual(["plan-plus", "plan-pro"]);
    expect((body.history as Row[])[0]).toMatchObject({ kind: "earn", points: 150 });
  });
});

describe("POST /v1/loyalty/subscribe", () => {
  it("rejects bad keys and unknown plans; 409 on insufficient wallet balance", async () => {
    const headers = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const fx = baseFixture();
    fx.walletEntries = [{ id: "w1", user_id: "cust-1", kind: "manual_adjustment", amount_poisha: 10_000, source_key: "seed", created_at: NOW }];
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };

    const badKey = await loyaltyApp.request("/subscribe", { method: "POST", headers, body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "short" }) }, env);
    expect(badKey.status).toBe(400);

    const noPlan = await loyaltyApp.request("/subscribe", { method: "POST", headers, body: JSON.stringify({ planId: "nope", idempotencyKey: "sub-key-0001" }) }, env);
    expect(noPlan.status).toBe(404);

    const poor = await loyaltyApp.request("/subscribe", { method: "POST", headers, body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "sub-key-0002" }) }, env);
    expect(poor.status).toBe(409);
    expect(await poor.json()).toEqual({ error: "insufficient_wallet_balance" });
    expect(fx.subscriptions).toHaveLength(0);
  });

  it("pays from wallet via reservation+debit, activates the plan, and replays idempotently", async () => {
    const fx = baseFixture();
    const headers = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };

    const res = await loyaltyApp.request("/subscribe", { method: "POST", headers, body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "sub-key-1001" }) }, env);
    expect(res.status).toBe(201);
    const body = (await res.json()) as { subscription: Row; replayed: boolean };
    expect(body.subscription).toMatchObject({ planId: "plan-plus", planName: "FoodBuzz Plus", earnMultiplierX100: 150 });
    expect(Number(body.subscription.endsAt) - Number(body.subscription.startsAt)).toBe(30 * DAY);
    expect(walletAvailable(fx, "cust-1")).toBe(100_000 - 19_900);
    expect(activeSubscriptionMultiplierX100).toBeTypeOf("function");

    const replay = await loyaltyApp.request("/subscribe", { method: "POST", headers, body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "sub-key-1001" }) }, env);
    expect(replay.status).toBe(200);
    const replayBody = (await replay.json()) as { subscription: Row; replayed: boolean };
    expect(replayBody.replayed).toBe(true);
    expect(replayBody.subscription.id).toBe(body.subscription.id);
    expect(fx.subscriptions).toHaveLength(1);
    expect(walletAvailable(fx, "cust-1")).toBe(100_000 - 19_900); // not charged twice
  });
});

describe("POST /v1/loyalty/redeem", () => {
  it("converts points to wallet credit exactly once per idempotency key", async () => {
    const fx = baseFixture();
    fx.loyaltyEntries.push({ id: "l1", user_id: "cust-1", kind: "earn", points: 250, source_key: "earn:order:o1", order_id: "o1", parent_order_id: null, created_at: NOW - DAY });
    const headers = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };

    const res = await loyaltyApp.request("/redeem", { method: "POST", headers, body: JSON.stringify({ points: 200, idempotencyKey: "redeem-key-01" }) }, env);
    expect(res.status).toBe(201);
    expect(await res.json()).toEqual({ redeemedPoints: 200, creditedPoisha: 200, pointsBalance: 50, replayed: false });
    expect(walletAvailable(fx, "cust-1")).toBe(100_200);

    const replay = await loyaltyApp.request("/redeem", { method: "POST", headers, body: JSON.stringify({ points: 200, idempotencyKey: "redeem-key-01" }) }, env);
    expect(replay.status).toBe(200);
    expect(((await replay.json()) as Row).replayed).toBe(true);
    expect(pointsBalance(fx, "cust-1")).toBe(50);
    expect(walletAvailable(fx, "cust-1")).toBe(100_200);
  });

  it("rejects sub-minimum / non-multiple points and insufficient balances", async () => {
    const fx = baseFixture();
    fx.loyaltyEntries.push({ id: "l1", user_id: "cust-1", kind: "earn", points: 50, source_key: "earn:order:o1", order_id: "o1", created_at: NOW - DAY });
    const headers = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };

    expect((await loyaltyApp.request("/redeem", { method: "POST", headers, body: JSON.stringify({ points: 50, idempotencyKey: "redeem-key-02" }) }, env)).status).toBe(400);
    expect((await loyaltyApp.request("/redeem", { method: "POST", headers, body: JSON.stringify({ points: 150, idempotencyKey: "redeem-key-03" }) }, env)).status).toBe(400);
    const poor = await loyaltyApp.request("/redeem", { method: "POST", headers, body: JSON.stringify({ points: 100, idempotencyKey: "redeem-key-04" }) }, env);
    expect(poor.status).toBe(409);
    expect(await poor.json()).toEqual({ error: "insufficient_points" });
  });
});

describe("loyalty earn on delivery (lib)", () => {
  it("credits exactly once per order, with the subscription multiplier applied", async () => {
    const fx = baseFixture();
    fx.subscriptions.push({
      id: "sub-1", user_id: "cust-1", plan_id: "plan-plus", status: "active",
      starts_at: NOW - DAY, ends_at: NOW + 29 * DAY, purchase_key: "sub-key-1001", created_at: NOW - DAY, updated_at: NOW - DAY,
    });
    const db = makeDb(fx);
    expect(await activeSubscriptionMultiplierX100(db, "cust-1", NOW)).toBe(150);

    const stmt = await loyaltyEarnStatementForDelivery(db, {
      userId: "cust-1", totalPoisha: 10_000, sourceKey: earnSourceKeyForOrder("o1"), orderId: "o1", now: NOW,
    });
    expect(stmt).not.toBeNull();
    await (stmt as unknown as FakeStmt).run();
    await (stmt as unknown as FakeStmt).run(); // replay: INSERT OR IGNORE dedupes
    expect(pointsBalance(fx, "cust-1")).toBe(150); // ৳100 x 1.5
    expect(fx.loyaltyEntries).toHaveLength(1);
  });
});
