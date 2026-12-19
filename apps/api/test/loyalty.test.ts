import { describe, expect, it } from "vitest";
import {
  activeSubscriptionMultiplierX100,
  backfillLoyaltyEarnings,
  earnPointsFor,
  earnSourceKeyForOrder,
  earnSourceKeyForParent,
  isValidIdempotencyKey,
  loyaltyEarnStatement,
  loyaltyEarnStatementForDelivery,
  loyaltyPointsForDelivery,
  redeemValuePoisha,
  redeemablePoints,
  repairDeliveredSideEffects,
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
  orders: Row[];
  parentOrders: Row[];
  events: Row[];
  backfillCursors: Record<string, { cursor_delivered_at: number | null; cursor_id: string | null; generation: number; updated_at: number }>;
  /** One-shot delivery repair failure ids (advance cursor and retry next wrap). */
  failRepairIds: Set<string>;
  /** Failure-injection switch: wallet conditional credit throws when true. */
  failWalletCredit?: boolean;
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
    orders: [],
    parentOrders: [],
    events: [],
    backfillCursors: {
      order: { cursor_delivered_at: null, cursor_id: null, generation: 0, updated_at: NOW },
      parent: { cursor_delivered_at: null, cursor_id: null, generation: 0, updated_at: NOW },
    },
    failRepairIds: new Set(),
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
      // Scoped per user (AI1 M1): binds are [userId, purchaseKey].
      const sub = this.fx.subscriptions.find((s) => s.user_id === b[0] && s.purchase_key === b[1]);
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
    if (sql.includes("kind = 'earn' AND source_key")) {
      return (this.fx.loyaltyEntries.find((e) => e.kind === "earn" && e.source_key === b[0]) ?? null) as T | null;
    }
    if (sql.includes("FROM loyalty_backfill_cursors")) {
      const kind = String(b[0]);
      const cursor = this.fx.backfillCursors[kind];
      return (cursor ? { kind, ...cursor } : null) as T | null;
    }
    if (sql.includes("FROM orders WHERE parent_order_id")) {
      const anchor = this.fx.orders
        .filter((o) => o.parent_order_id === b[0])
        .sort((a, c) => Number(a.pickup_sequence ?? 0) - Number(c.pickup_sequence ?? 0))[0];
      return (anchor ? { id: anchor.id } : null) as T | null;
    }
    return null;
  }

  async all<T>(): Promise<{ results: T[] }> {
    const sql = this.sql;
    if (sql.includes("FROM loyalty_backfill_cursors")) {
      return { results: [this.fx.backfillCursors[String(this.binds[0])]].filter(Boolean) as T[] };
    }
    if (sql.includes("FROM parent_orders t") && sql.includes("loyalty_points_earned")) {
      const hasCursor = sql.includes("t.delivered_at > ?");
      const limit = Number(this.binds[this.binds.length - 1] ?? 200);
      const cursorAt = hasCursor ? Number(this.binds[0]) : null;
      const cursorId = hasCursor ? String(this.binds[2]) : null;
      const rows = this.fx.parentOrders.filter((p) => {
        if (p.status !== "delivered" || p.delivered_at == null || p.loyalty_points_earned == null) return false;
        const source = earnSourceKeyForParent(String(p.id));
        const missingEarn = Number(p.loyalty_points_earned) > 0 && !this.fx.loyaltyEntries.some((e) => e.user_id === p.user_id && e.kind === "earn" && e.source_key === source);
        const isCod = String(p.tender_type ?? p.payment_method).toLowerCase() === "cod";
        const codDue = isCod && (p.payment_status === "cod_due" || this.fx.orders.some((s) => s.parent_order_id === p.id && s.payment_status === "cod_due"));
        const eventMissing = this.fx.orders.some((s) => s.parent_order_id === p.id) && !this.fx.events.some((e) => e.id === `delivery-event:parent:${p.id}`);
        const childActive = this.fx.orders.some((s) => s.parent_order_id === p.id && ["picked_up", "on_the_way", "ready", "preparing", "accepted"].includes(String(s.status)));
        const after = !hasCursor || Number(p.delivered_at) > (cursorAt as number) || (Number(p.delivered_at) === cursorAt && String(p.id) > (cursorId as string));
        return after && (missingEarn || codDue || eventMissing || childActive);
      }).sort((x, y) => Number(x.delivered_at) - Number(y.delivered_at) || String(x.id).localeCompare(String(y.id))).slice(0, limit);
      return { results: rows as T[] };
    }
    if (sql.includes("FROM orders t") && sql.includes("loyalty_points_earned")) {
      const hasCursor = sql.includes("t.delivered_at > ?");
      const limit = Number(this.binds[this.binds.length - 1] ?? 200);
      const cursorAt = hasCursor ? Number(this.binds[0]) : null;
      const cursorId = hasCursor ? String(this.binds[2]) : null;
      const rows = this.fx.orders.filter((o) => {
        if (o.status !== "delivered" || o.parent_order_id != null || o.delivered_at == null || o.loyalty_points_earned == null) return false;
        const source = earnSourceKeyForOrder(String(o.id));
        const missingEarn = Number(o.loyalty_points_earned) > 0 && !this.fx.loyaltyEntries.some((e) => e.user_id === o.user_id && e.kind === "earn" && e.source_key === source);
        const codDue = String(o.tender_type ?? o.payment_method).toLowerCase() === "cod" && o.payment_status === "cod_due";
        const eventMissing = !this.fx.events.some((e) => e.id === `delivery-event:order:${o.id}`);
        const after = !hasCursor || Number(o.delivered_at) > (cursorAt as number) || (Number(o.delivered_at) === cursorAt && String(o.id) > (cursorId as string));
        return after && (missingEarn || codDue || eventMissing);
      }).sort((x, y) => Number(x.delivered_at) - Number(y.delivered_at) || String(x.id).localeCompare(String(y.id))).slice(0, limit);
      return { results: rows as T[] };
    }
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
    if (sql.includes("UPDATE loyalty_backfill_cursors")) {
      const [cursorAt, cursorId, updatedAt, kind, expectedGeneration] = b as [number | null, string | null, number, string, number];
      const cursor = fx.backfillCursors[kind];
      if (!cursor || cursor.generation !== expectedGeneration) return { meta: { changes: 0 } };
      cursor.cursor_delivered_at = cursorAt;
      cursor.cursor_id = cursorId;
      cursor.generation++;
      cursor.updated_at = updatedAt;
      return { meta: { changes: 1 } };
    }
    if (sql.includes("INSERT OR IGNORE INTO loyalty_backfill_cursors")) {
      const [kind, updatedAt] = b as [string, number];
      fx.backfillCursors[kind] ??= { cursor_delivered_at: null, cursor_id: null, generation: 0, updated_at: updatedAt };
      return { meta: { changes: 1 } };
    }
    if (sql.includes("UPDATE orders SET status = 'delivered'")) {
      const [updatedAt, parentId] = b as [number, string];
      let changes = 0;
      for (const o of fx.orders.filter((row) => row.parent_order_id === parentId && ["picked_up", "on_the_way", "ready", "preparing", "accepted"].includes(String(row.status)))) {
        o.status = "delivered";
        o.updated_at = updatedAt;
        changes++;
      }
      return { meta: { changes } };
    }
    if (sql.includes("INSERT OR IGNORE INTO order_events")) {
      const [id, orderId, status, note, actorType, actorId, createdAt] = b as [string, string, string, string, string, string | null, number];
      if (fx.events.some((event) => event.id === id)) return { meta: { changes: 0 } };
      fx.events.push({ id, order_id: orderId, status, note, actor_type: actorType, actor_id: actorId, created_at: createdAt });
      return { meta: { changes: 1 } };
    }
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
    if (sql.includes("INSERT INTO wallet_ledger") && sql.includes("EXISTS (SELECT 1 FROM loyalty_ledger")) {
      // Atomic redeem wallet leg: only lands when this redeem row exists.
      if (fx.failWalletCredit) throw new Error("injected wallet credit failure");
      const [id, userId, amount, walletSource, , created, , redeemSource] = b as [string, string, number, string, string, number, string, string];
      const redeemExists = fx.loyaltyEntries.some((e) => e.user_id === userId && e.kind === "redeem" && e.source_key === redeemSource);
      const walletExists = fx.walletEntries.some((e) => e.user_id === userId && e.kind === "manual_adjustment" && e.source_key === walletSource);
      if (!redeemExists || walletExists) return { meta: { changes: 0 } };
      fx.walletEntries.push({ id, user_id: userId, kind: "manual_adjustment", amount_poisha: amount, source_key: walletSource, created_at: created });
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
      const failId = [...fx.failRepairIds].find((candidate) => sourceKey === earnSourceKeyForOrder(candidate) || sourceKey === earnSourceKeyForParent(candidate));
      if (failId) {
        fx.failRepairIds.delete(failId);
        throw new Error(`injected recovery failure: ${failId}`);
      }
      if (fx.loyaltyEntries.some((e) => e.user_id === userId && e.kind === "earn" && e.source_key === sourceKey)) return { meta: { changes: 0 } };
      fx.loyaltyEntries.push({ id, user_id: userId, kind: "earn", points, source_key: sourceKey, order_id: orderId, parent_order_id: parentOrderId, created_at: created });
      return { meta: { changes: 1 } };
    }
    if (sql.includes("UPDATE orders SET payment_status = 'paid'")) {
      let changes = 0;
      if (sql.includes("WHERE parent_order_id")) {
        for (const o of fx.orders.filter((x) => x.parent_order_id === b[1] && x.payment_status === "cod_due")) {
          o.payment_status = "paid";
          changes++;
        }
      } else {
        const o = fx.orders.find((x) => x.id === b[1]);
        if (o && o.status === "delivered" && o.payment_status === "cod_due") {
          o.payment_status = "paid";
          changes++;
        }
      }
      return { meta: { changes } };
    }
    if (sql.includes("UPDATE parent_orders SET payment_status = 'paid'")) {
      const p = fx.parentOrders.find((x) => x.id === b[1]);
      if (p && p.status === "delivered" && p.payment_status === "cod_due") {
        p.payment_status = "paid";
        return { meta: { changes: 1 } };
      }
      return { meta: { changes: 0 } };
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
      // D1 batch atomicity: snapshot all mutable tables, restore on any throw.
      const snapshot = {
        walletEntries: [...fx.walletEntries],
        loyaltyEntries: [...fx.loyaltyEntries],
        subscriptions: [...fx.subscriptions],
        orders: fx.orders.map((row) => ({ ...row })),
        parentOrders: fx.parentOrders.map((row) => ({ ...row })),
        events: [...fx.events],
        backfillCursors: Object.fromEntries(Object.entries(fx.backfillCursors).map(([k, v]) => [k, { ...v }])),
      };
      try {
        const results = stmts.map((s) => s.applyRun());
        return results;
      } catch (e) {
        fx.walletEntries = snapshot.walletEntries;
        fx.loyaltyEntries = snapshot.loyaltyEntries;
        fx.subscriptions = snapshot.subscriptions;
        fx.orders = snapshot.orders;
        fx.parentOrders = snapshot.parentOrders;
        fx.events = snapshot.events;
        fx.backfillCursors = snapshot.backfillCursors;
        throw e;
      }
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

  it("M1: purchase keys are scoped per user — another user with the same key gets their OWN subscription", async () => {
    const fx = baseFixture();
    fx.users.push({ id: "cust-2", email: "c2@example.com", display_name: "C2", phone: null, role: "customer", is_active: 1, created_at: NOW, updated_at: NOW });
    fx.walletEntries.push({ id: "w-seed-2", user_id: "cust-2", kind: "manual_adjustment", amount_poisha: 100_000, source_key: "seed-2", created_at: NOW - DAY });
    const headersA = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const tokenB = await signAccessToken(SECRET, { sub: "cust-2", email: "c2@example.com", role: "customer" });
    const headersB = { Authorization: `Bearer ${tokenB}`, "Content-Type": "application/json" };
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };

    const a = await loyaltyApp.request("/subscribe", { method: "POST", headers: headersA, body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "known-key-123" }) }, env);
    expect(a.status).toBe(201);
    const b = await loyaltyApp.request("/subscribe", { method: "POST", headers: headersB, body: JSON.stringify({ planId: "plan-pro", idempotencyKey: "known-key-123" }) }, env);
    expect(b.status).toBe(201);
    const bBody = (await b.json()) as { subscription: Row; replayed: boolean };
    expect(bBody.replayed).toBe(false);
    expect(bBody.subscription.planId).toBe("plan-pro");
    expect(fx.subscriptions).toHaveLength(2);
    expect(new Set(fx.subscriptions.map((s) => s.user_id))).toEqual(new Set(["cust-1", "cust-2"]));
    expect(walletAvailable(fx, "cust-1")).toBe(100_000 - 19_900);
    expect(walletAvailable(fx, "cust-2")).toBe(100_000 - 49_900);
  });

  it("rejects a second active plan purchase instead of charging overlapping subscriptions", async () => {
    const fx = baseFixture();
    const headers = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    const first = await loyaltyApp.request("/subscribe", { method: "POST", headers, body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "active-plan-0001" }) }, env);
    expect(first.status).toBe(201);
    const second = await loyaltyApp.request("/subscribe", { method: "POST", headers, body: JSON.stringify({ planId: "plan-pro", idempotencyKey: "active-plan-0002" }) }, env);
    expect(second.status).toBe(409);
    expect(await second.json()).toMatchObject({ error: "active_subscription_exists" });
    expect(fx.subscriptions).toHaveLength(1);
    expect(walletAvailable(fx, "cust-1")).toBe(100_000 - 19_900);
  });

  it("same user + same key + different plan is a 409 purchase_key_conflict (no second charge)", async () => {
    const fx = baseFixture();
    const headers = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    const first = await loyaltyApp.request("/subscribe", { method: "POST", headers, body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "conflict-key-01" }) }, env);
    expect(first.status).toBe(201);
    const conflict = await loyaltyApp.request("/subscribe", { method: "POST", headers, body: JSON.stringify({ planId: "plan-pro", idempotencyKey: "conflict-key-01" }) }, env);
    expect(conflict.status).toBe(409);
    expect(await conflict.json()).toEqual({ error: "purchase_key_conflict" });
    expect(fx.subscriptions).toHaveLength(1);
    expect(walletAvailable(fx, "cust-1")).toBe(100_000 - 19_900);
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

  it("P2 failure injection: wallet-credit failure rolls back the points debit; same-key retry then succeeds exactly once", async () => {
    const fx = baseFixture();
    fx.loyaltyEntries.push({ id: "l1", user_id: "cust-1", kind: "earn", points: 250, source_key: "earn:order:o1", order_id: "o1", created_at: NOW - DAY });
    const headers = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    const body = JSON.stringify({ points: 200, idempotencyKey: "fail-key-0001" });

    fx.failWalletCredit = true;
    const failed = await loyaltyApp.request("/redeem", { method: "POST", headers, body }, env);
    expect(failed.status).toBe(500);
    // Atomic batch: NO points debited, NO wallet credit — retry is safe.
    expect(pointsBalance(fx, "cust-1")).toBe(250);
    expect(walletAvailable(fx, "cust-1")).toBe(100_000);
    expect(fx.loyaltyEntries.filter((e) => e.kind === "redeem")).toHaveLength(0);

    fx.failWalletCredit = false;
    const retry = await loyaltyApp.request("/redeem", { method: "POST", headers, body }, env);
    expect(retry.status).toBe(201);
    expect(pointsBalance(fx, "cust-1")).toBe(50);
    expect(walletAvailable(fx, "cust-1")).toBe(100_200);
  });

  it("P2 concurrency: simultaneous same-key redeems credit exactly once (201 + replayed 200)", async () => {
    const fx = baseFixture();
    fx.loyaltyEntries.push({ id: "l1", user_id: "cust-1", kind: "earn", points: 250, source_key: "earn:order:o1", order_id: "o1", created_at: NOW - DAY });
    const headers = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    const body = JSON.stringify({ points: 200, idempotencyKey: "conc-key-0001" });

    const [r1, r2] = await Promise.all([
      loyaltyApp.request("/redeem", { method: "POST", headers, body }, env),
      loyaltyApp.request("/redeem", { method: "POST", headers, body }, env),
    ]);
    expect([r1.status, r2.status].sort()).toEqual([200, 201]);
    expect(fx.loyaltyEntries.filter((e) => e.kind === "redeem")).toHaveLength(1);
    expect(pointsBalance(fx, "cust-1")).toBe(50);
    expect(walletAvailable(fx, "cust-1")).toBe(100_200);
  });

  it("P2 concurrency: simultaneous different-key redeems cannot overspend points (one 201, one 409)", async () => {
    const fx = baseFixture();
    fx.loyaltyEntries.push({ id: "l1", user_id: "cust-1", kind: "earn", points: 250, source_key: "earn:order:o1", order_id: "o1", created_at: NOW - DAY });
    const headers = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };

    const [r1, r2] = await Promise.all([
      loyaltyApp.request("/redeem", { method: "POST", headers, body: JSON.stringify({ points: 200, idempotencyKey: "conc-key-0002" }) }, env),
      loyaltyApp.request("/redeem", { method: "POST", headers, body: JSON.stringify({ points: 200, idempotencyKey: "conc-key-0003" }) }, env),
    ]);
    expect([r1.status, r2.status].sort()).toEqual([201, 409]);
    expect(pointsBalance(fx, "cust-1")).toBe(50);
    expect(walletAvailable(fx, "cust-1")).toBe(100_200);
    expect(fx.loyaltyEntries.filter((e) => e.kind === "redeem")).toHaveLength(1);
  });

  it("same key with different points is a 409 idempotency_conflict", async () => {
    const fx = baseFixture();
    fx.loyaltyEntries.push({ id: "l1", user_id: "cust-1", kind: "earn", points: 500, source_key: "earn:order:o1", order_id: "o1", created_at: NOW - DAY });
    const headers = { Authorization: `Bearer ${await custToken()}`, "Content-Type": "application/json" };
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    const first = await loyaltyApp.request("/redeem", { method: "POST", headers, body: JSON.stringify({ points: 200, idempotencyKey: "conflict-r-01" }) }, env);
    expect(first.status).toBe(201);
    const conflict = await loyaltyApp.request("/redeem", { method: "POST", headers, body: JSON.stringify({ points: 100, idempotencyKey: "conflict-r-01" }) }, env);
    expect(conflict.status).toBe(409);
    expect(await conflict.json()).toEqual({ error: "idempotency_conflict" });
    expect(pointsBalance(fx, "cust-1")).toBe(300);
    expect(walletAvailable(fx, "cust-1")).toBe(100_200);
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

describe("P3 backfill sweep + repair (crash recovery)", () => {
  function crashFixture(): FixtureData {
    const fx = baseFixture();
    // Simulated crash: delivery claim committed, side-effects batch never ran.
    fx.orders.push(
      { id: "o-crash", user_id: "cust-1", total_poisha: 10_000, status: "delivered", payment_method: "cod", tender_type: "cod", payment_status: "cod_due", parent_order_id: null, placed_at: NOW - DAY, delivered_at: NOW - DAY, loyalty_points_earned: 100, delivered_actor_type: "rider", delivered_actor_id: "rider-user" },
      { id: "sub-x", user_id: "cust-1", total_poisha: 50_000, status: "delivered", payment_method: "cod", tender_type: "cod", payment_status: "cod_due", parent_order_id: "p1", placed_at: NOW - DAY },

    );
    fx.parentOrders.push(
      { id: "p1", user_id: "cust-1", total_poisha: 20_000, status: "delivered", payment_method: "cod", tender_type: "cod", payment_status: "cod_due", placed_at: NOW - DAY, delivered_at: NOW - DAY, loyalty_points_earned: 200, delivered_actor_type: "rider", delivered_actor_id: "rider-user" },

    );
    return fx;
  }

  it("credits missing earns exactly once, repairs COD due, and never earns for sub-orders", async () => {
    const fx = crashFixture();
    const db = makeDb(fx);

    const first = await backfillLoyaltyEarnings(db, { now: NOW });
    expect(first).toMatchObject({ singlesScanned: 1, parentsScanned: 1, credited: 2, codRepaired: 2, eventsRepaired: 2, errors: 0 });
    const earnSources = fx.loyaltyEntries.filter((e) => e.kind === "earn").map((e) => e.source_key).sort();
    expect(earnSources).toEqual([earnSourceKeyForOrder("o-crash"), earnSourceKeyForParent("p1")].sort());
    expect(fx.orders.find((o) => o.id === "o-crash")?.payment_status).toBe("paid");
    expect(pointsBalance(fx, "cust-1")).toBe(300); // 100 (single) + 200 (parent)

    const second = await backfillLoyaltyEarnings(db, { now: NOW });
    expect(second.credited).toBe(0);
    expect(second.alreadyCredited).toBe(0);
    expect(second.codRepaired).toBe(0);
    expect(second.eventsRepaired).toBe(0);
    expect(fx.loyaltyEntries.filter((e) => e.kind === "earn")).toHaveLength(2);
    expect(pointsBalance(fx, "cust-1")).toBe(300);
  });

  it("P3 cutoff: legacy delivered rows without delivery markers never accrue retroactively", async () => {
    const fx = baseFixture();
    fx.orders.push({
      id: "o-legacy", user_id: "cust-1", total_poisha: 10_000, status: "delivered",
      payment_method: "bkash", tender_type: "bkash", payment_status: "paid",
      parent_order_id: null, placed_at: NOW - 100 * DAY,
      delivered_at: null, loyalty_points_earned: null,
    });
    const db = makeDb(fx);
    const res = await backfillLoyaltyEarnings(db, { now: NOW });
    expect(res).toMatchObject({ singlesScanned: 0, parentsScanned: 0, credited: 0, errors: 0 });
    expect(fx.loyaltyEntries).toHaveLength(0);
  });

  it("P3 snapshot: delivery-time multiplier points survive expiry and repair never recalculates", async () => {
    const fx = baseFixture();
    fx.subscriptions.push(
      { id: "sub-expired", user_id: "cust-1", plan_id: "plan-plus", status: "active", starts_at: NOW - 31 * DAY, ends_at: NOW - 1_000, purchase_key: "expired-plan-key", created_at: NOW - 31 * DAY, updated_at: NOW - 31 * DAY },
      { id: "sub-current", user_id: "cust-1", plan_id: "plan-pro", status: "active", starts_at: NOW - DAY, ends_at: NOW + 29 * DAY, purchase_key: "current-plan-key", created_at: NOW - DAY, updated_at: NOW - DAY },
    );
    const db = makeDb(fx);
    // 1.5x was active at delivery; 2x is active at repair time.
    expect(await loyaltyPointsForDelivery(db, { userId: "cust-1", totalPoisha: 10_000, now: NOW - 2_000 })).toBe(150);
    expect(await loyaltyPointsForDelivery(db, { userId: "cust-1", totalPoisha: 10_000, now: NOW })).toBe(200);
    fx.orders.push({
      id: "o-snap", user_id: "cust-1", total_poisha: 10_000, status: "delivered",
      payment_method: "bkash", tender_type: "bkash", payment_status: "paid",
      parent_order_id: null, placed_at: NOW - 2_000, delivered_at: NOW - 2_000,
      loyalty_points_earned: 150, delivered_actor_type: "rider", delivered_actor_id: "rider-user",
    });
    const repaired = await backfillLoyaltyEarnings(db, { now: NOW });
    expect(repaired).toMatchObject({ singlesScanned: 1, credited: 1, errors: 0 });
    expect(pointsBalance(fx, "cust-1")).toBe(150);
    const direct = loyaltyEarnStatement(db, { userId: "cust-1", points: 150, sourceKey: earnSourceKeyForOrder("o-direct") });
    await (direct as unknown as FakeStmt).run();
    expect(pointsBalance(fx, "cust-1")).toBe(300);
  });

  it("concurrent sweeps still credit each delivery exactly once", async () => {
    const fx = crashFixture();
    const db = makeDb(fx);
    await Promise.all([
      backfillLoyaltyEarnings(db, { now: NOW }),
      backfillLoyaltyEarnings(db, { now: NOW }),
    ]);
    const earnsForCrash = fx.loyaltyEntries.filter((e) => e.source_key === earnSourceKeyForOrder("o-crash"));
    expect(earnsForCrash).toHaveLength(1);
    expect(fx.loyaltyEntries.filter((e) => e.kind === "earn")).toHaveLength(2);
  });

  it("repairDeliveredSideEffects earns + repairs COD/event once, and is a no-op on replay", async () => {
    const fx = crashFixture();
    const db = makeDb(fx);
    const row = fx.orders.find((o) => o.id === "o-crash")!;
    const first = await repairDeliveredSideEffects(db, "order", row as never, NOW);
    expect(first).toMatchObject({ earned: true, codRepaired: true, eventRepaired: true });
    const second = await repairDeliveredSideEffects(db, "order", { ...row, payment_status: "paid" } as never, NOW);
    expect(second).toMatchObject({ earned: false, codRepaired: false, eventRepaired: false });
    expect(fx.loyaltyEntries.filter((e) => e.kind === "earn")).toHaveLength(1);
    expect(fx.events.filter((e) => e.id === "delivery-event:order:o-crash")).toHaveLength(1);
  });

  it("keyset sweep processes 501 delivered rows, retries a failed first row after wrap, and never duplicates", async () => {
    const fx = baseFixture();
    for (let i = 0; i < 501; i++) {
      const id = `bulk-${String(i).padStart(3, "0")}`;
      fx.orders.push({
        id, user_id: "cust-1", total_poisha: 10_000, status: "delivered",
        payment_method: "bkash", tender_type: "bkash", payment_status: "paid",
        parent_order_id: null, placed_at: NOW - DAY + i, delivered_at: NOW + i,
        loyalty_points_earned: 100, delivered_actor_type: "restaurant", delivered_actor_id: "partner-1",
      });
    }
    fx.failRepairIds.add("bulk-000");
    const db = makeDb(fx);
    const first = await backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 });
    expect(first).toMatchObject({ singlesScanned: 200, credited: 199, errors: 1 });
    const second = await backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 });
    expect(second).toMatchObject({ singlesScanned: 200, credited: 200, errors: 0 });
    const third = await backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 });
    expect(third).toMatchObject({ singlesScanned: 101, credited: 101, errors: 0 });
    // End-of-range wraps the keyset and retries only the failed source row.
    const retry = await backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 });
    expect(retry).toMatchObject({ singlesScanned: 1, credited: 1, errors: 0 });
    const settled = await backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 });
    expect(settled.singlesScanned).toBe(0);
    expect(fx.loyaltyEntries.filter((e) => e.kind === "earn")).toHaveLength(501);
    expect(new Set(fx.loyaltyEntries.filter((e) => e.kind === "earn").map((e) => e.source_key)).size).toBe(501);
  });

  it("concurrent cursors may overlap but unique earn/event keys keep one side effect per delivery", async () => {
    const fx = baseFixture();
    for (let i = 0; i < 250; i++) {
      const id = `parallel-${String(i).padStart(3, "0")}`;
      fx.orders.push({
        id, user_id: "cust-1", total_poisha: 10_000, status: "delivered",
        payment_method: "nagad", tender_type: "nagad", payment_status: "paid",
        parent_order_id: null, placed_at: NOW - DAY + i, delivered_at: NOW + i,
        loyalty_points_earned: 100, delivered_actor_type: "restaurant", delivered_actor_id: "partner-1",
      });
    }
    const db = makeDb(fx);
    await Promise.all([
      backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 }),
      backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 }),
    ]);
    while (fx.loyaltyEntries.filter((e) => e.kind === "earn").length < 250) {
      await backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 });
    }
    const earns = fx.loyaltyEntries.filter((e) => e.kind === "earn");
    expect(earns).toHaveLength(250);
    expect(new Set(earns.map((e) => e.source_key)).size).toBe(250);
    expect(new Set(fx.events.map((e) => e.id)).size).toBe(fx.events.length);
  });
});
