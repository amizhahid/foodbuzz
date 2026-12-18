import { describe, expect, it } from "vitest";
import { getAdminSettlements } from "../src/lib/settlement";
import { signAccessToken } from "../src/lib/jwt";
import adminApp from "../src/routes/admin";

const SECRET = "settlement-test-secret";
const DAY = 86_400_000;
// Fixture clock: module load time, so HTTP tests (which use Date.now() in the
// route) and direct calls (explicit `now`) share the same window.
const NOW = Date.now();

type Row = Record<string, unknown>;

interface Fixture {
  users: Row[];
  riders: Row[]; // joined shape: { rider_id, rider_name, phone }
  orders: Row[];
  parentOrders: Row[];
  claims: Row[]; // payment_claims rows: { order_id?, parent_order_id?, amount_poisha, status, created_at }
  refunds: Row[]; // completed refund rows anchored to a single or parent sub-order
  walletLedger: Row[]; // wallet debit/reversal rows linked to a delivery
}

function user(over: Row): Row {
  return {
    email: "user@example.com",
    display_name: "User",
    phone: null,
    role: "customer",
    is_active: 1,
    created_at: NOW,
    updated_at: NOW,
    ...over,
  };
}

function legacyOrder(over: Row): Row {
  return {
    delivery_type: "platform",
    status: "placed",
    payment_method: "cod",
    tender_type: "cod",
    payment_status: "cod_due",
    total_poisha: 0,
    delivery_fee_poisha: 0,
    rider_id: null,
    parent_order_id: null,
    placed_at: NOW - DAY,
    ...over,
  };
}

function parentOrder(over: Row): Row {
  return {
    status: "placed",
    payment_method: "cod",
    tender_type: "cod",
    payment_status: "cod_due",
    total_poisha: 0,
    delivery_fee_poisha: 0,
    rider_id: null,
    placed_at: NOW - DAY,
    ...over,
  };
}

function makeFixture(): Fixture {
  const orders: Row[] = [
    // 1: platform delivered, prepaid bkash paid
    legacyOrder({ id: "o1", status: "delivered", payment_method: "bkash", tender_type: "bkash", payment_status: "paid", total_poisha: 100_000, delivery_fee_poisha: 6_000, placed_at: NOW - DAY }),
    // 2: platform delivered COD collected by rider-1
    legacyOrder({ id: "o2", status: "delivered", total_poisha: 50_000, delivery_fee_poisha: 5_000, payment_status: "paid", rider_id: "rider-1", placed_at: NOW - DAY }),
    // 3: platform on-the-way COD still due with rider-1
    legacyOrder({ id: "o3", status: "on_the_way", total_poisha: 40_000, delivery_fee_poisha: 5_000, rider_id: "rider-1", placed_at: NOW - DAY }),
    // 4: platform placed COD still due with rider-2
    legacyOrder({ id: "o4", status: "placed", total_poisha: 30_000, delivery_fee_poisha: 4_000, rider_id: "rider-2", placed_at: NOW - DAY }),
    // 5: restaurant delivered COD collected
    legacyOrder({ id: "o5", delivery_type: "restaurant", status: "delivered", total_poisha: 70_000, delivery_fee_poisha: 0, payment_status: "paid", placed_at: NOW - DAY }),
    // 6: restaurant delivered prepaid nagad paid
    legacyOrder({ id: "o6", delivery_type: "restaurant", status: "delivered", payment_method: "nagad", tender_type: "nagad", payment_status: "paid", total_poisha: 80_000, delivery_fee_poisha: 2_000, placed_at: NOW - DAY }),
    // 7: restaurant on-the-way COD due (restaurant rider, no platform rider)
    legacyOrder({ id: "o7", delivery_type: "restaurant", status: "on_the_way", total_poisha: 20_000, delivery_fee_poisha: 0, placed_at: NOW - DAY }),
    // 8: cancelled platform COD — must be excluded everywhere
    legacyOrder({ id: "o8", status: "cancelled", total_poisha: 99_900, delivery_fee_poisha: 9_000, rider_id: "rider-1", placed_at: NOW - DAY }),
    // 9: old platform delivered COD collected by rider-2 (outside 30d, inside all)
    legacyOrder({ id: "o9", status: "delivered", total_poisha: 11_000, delivery_fee_poisha: 1_000, payment_status: "paid", rider_id: "rider-2", placed_at: NOW - 100 * DAY }),
    // 10: wallet order — legacy payment_method='cod', tender_type='wallet' => prepaid, never COD
    legacyOrder({ id: "o10", status: "delivered", payment_method: "cod", tender_type: "wallet", payment_status: "paid", total_poisha: 60_000, delivery_fee_poisha: 3_000, rider_id: "rider-1", placed_at: NOW - DAY }),
    // 11: platform delivered COD collected by rider-2, 10 days ago (inside 30d, outside 7d)
    legacyOrder({ id: "o11", status: "delivered", total_poisha: 25_000, delivery_fee_poisha: 2_500, payment_status: "paid", rider_id: "rider-2", placed_at: NOW - 10 * DAY }),
    // Sub-order of parent p1 — never counted (parent carries the totals once)
    legacyOrder({ id: "sub1", parent_order_id: "p1", status: "delivered", total_poisha: 45_000, delivery_fee_poisha: 0, payment_status: "paid", placed_at: NOW - 2 * DAY }),
  ];
  const parentOrders: Row[] = [
    // p1: platform (always) delivered COD collected by rider-1
    parentOrder({ id: "p1", status: "delivered", total_poisha: 120_000, delivery_fee_poisha: 8_000, payment_status: "paid", rider_id: "rider-1", placed_at: NOW - 2 * DAY }),
    // p2: platform on-the-way prepaid bkash paid, rider-2
    parentOrder({ id: "p2", status: "on_the_way", payment_method: "bkash", tender_type: "bkash", payment_status: "paid", total_poisha: 90_000, delivery_fee_poisha: 7_000, rider_id: "rider-2", placed_at: NOW - DAY }),
    // p3: cancelled parent COD due — excluded
    parentOrder({ id: "p3", status: "cancelled", total_poisha: 55_500, delivery_fee_poisha: 5_000, rider_id: "rider-1", placed_at: NOW - DAY }),
    // p4: old platform parent delivered prepaid paid (outside 30d, inside all)
    parentOrder({ id: "p4", status: "delivered", payment_method: "nagad", tender_type: "nagad", payment_status: "paid", total_poisha: 33_300, delivery_fee_poisha: 2_000, placed_at: NOW - 100 * DAY }),
    // p5 (P4 regression): refund_due parent — verified claim 100,000, adjusted total 70,000.
    // Gross prepaid received must count 100,000; refund liability is the 30,000 delta.
    parentOrder({ id: "p5", status: "delivered", payment_method: "bkash", tender_type: "bkash", payment_status: "refund_due", total_poisha: 70_000, delivery_fee_poisha: 6_000, rider_id: "rider-2", placed_at: NOW - DAY }),
  ];
  const claims: Row[] = [
    { parent_order_id: "p5", amount_poisha: 100_000, status: "verified", created_at: NOW - 2 * DAY },
    // Verified claim for a normally-paid parent: must NOT be grossed up (only refund_due uses claims).
    { parent_order_id: "p2", amount_poisha: 90_000, status: "verified", created_at: NOW - 2 * DAY },
  ];
  return {
    users: [
      user({ id: "admin-1", email: "admin@example.com", display_name: "Admin", role: "admin" }),
      user({ id: "cust-1", email: "cust@example.com", display_name: "Customer", role: "customer" }),
    ],
    riders: [
      { rider_id: "rider-1", rider_name: "Rahim Rider", phone: "01711111111" },
      { rider_id: "rider-2", rider_name: "Karim Rider", phone: "01722222222" },
    ],
    orders,
    parentOrders,
    claims,
    refunds: [],
    walletLedger: [
      { order_id: "o10", parent_order_id: null, kind: "debit", amount_poisha: 60_000 },
    ],
  };
}

// Minimal D1 fake: understands only the SELECT shapes settlement.ts and
// requireUser issue. Faithfully applies the parent_order_id IS NULL and
// placed_at >= ? filters stated in the SQL, like a real D1 would.
class FakeStatement {
  constructor(
    private readonly fx: Fixture,
    private readonly sql: string,
    private readonly binds: unknown[] = [],
  ) {}

  bind(...binds: unknown[]): FakeStatement {
    return new FakeStatement(this.fx, this.sql, binds);
  }

  private inWindow(rows: Row[]): Row[] {
    if (!this.sql.includes("placed_at >=")) return rows;
    const since = Number(this.binds[0] ?? 0);
    return rows.filter((r) => Number(r.placed_at ?? 0) >= since);
  }

  async all<T extends Record<string, unknown>>(): Promise<{ results: T[] }> {
    const sql = this.sql;
    if (sql.includes("FROM payment_claims")) {
      const half = Math.floor(this.binds.length / 2);
      const parentIds = new Set(this.binds.slice(0, half).map(String));
      const orderIds = new Set(this.binds.slice(half).map(String));
      const rows = this.fx.claims
        .filter((cl) => cl.status === "verified" && (cl.parent_order_id ? parentIds.has(String(cl.parent_order_id)) : orderIds.has(String(cl.order_id))))
        .sort((a, b) => Number(b.created_at ?? 0) - Number(a.created_at ?? 0));
      return { results: rows as T[] };
    }
    if (sql.includes("FROM refunds rf JOIN orders o")) {
      const half = Math.floor(this.binds.length / 2);
      const parentIds = new Set(this.binds.slice(0, half).map(String));
      const orderIds = new Set(this.binds.slice(half).map(String));
      const rows = this.fx.refunds
        .filter((rf) => {
          if (rf.status !== "completed") return false;
          const order = this.fx.orders.find((o) => o.id === rf.order_id);
          if (!order) return false;
          return order.parent_order_id ? parentIds.has(String(order.parent_order_id)) : orderIds.has(String(order.id));
        })
        .map((rf) => ({
          order_id: rf.order_id,
          parent_order_id: this.fx.orders.find((o) => o.id === rf.order_id)?.parent_order_id ?? null,
          amount_poisha: rf.amount_poisha,
        }));
      return { results: rows as unknown as T[] };
    }
    if (sql.includes("FROM wallet_ledger")) {
      const half = Math.floor(this.binds.length / 2);
      const parentIds = new Set(this.binds.slice(0, half).map(String));
      const orderIds = new Set(this.binds.slice(half).map(String));
      return { results: this.fx.walletLedger.filter((entry) =>
        ["debit", "reversal"].includes(String(entry.kind)) &&
        (entry.parent_order_id ? parentIds.has(String(entry.parent_order_id)) : orderIds.has(String(entry.order_id))),
      ) as T[] };
    }
    if (sql.includes("FROM parent_orders")) {
      return { results: this.inWindow(this.fx.parentOrders) as T[] };
    }
    if (sql.includes("FROM riders") && sql.includes("JOIN users")) {
      return { results: this.fx.riders as T[] };
    }
    if (/(^|\s)FROM orders(\s|$)/.test(sql) || sql.includes("FROM orders WHERE")) {
      const legacy = this.fx.orders.filter((o) => o.parent_order_id == null);
      return { results: this.inWindow(legacy) as T[] };
    }
    return { results: [] };
  }

  async first<T extends Record<string, unknown>>(): Promise<T | null> {
    if (this.sql.includes("FROM users WHERE id")) {
      const found = this.fx.users.find((u) => u.id === this.binds[0]);
      return (found ?? null) as T | null;
    }
    return null;
  }

  async run(): Promise<{ success: true; meta: { changes: number } }> {
    return { success: true, meta: { changes: 0 } };
  }
}

class FakeDB {
  constructor(readonly fx: Fixture) {}
  prepare(sql: string): FakeStatement {
    return new FakeStatement(this.fx, sql);
  }
  async batch(): Promise<unknown[]> {
    return [];
  }
}

function fakeDb(fx: Fixture = makeFixture()): D1Database {
  return new FakeDB(fx) as unknown as D1Database;
}

async function tokenFor(userId: string, email: string, role: string): Promise<string> {
  return signAccessToken(SECRET, { sub: userId, email, role });
}

function envFor(db: D1Database): Record<string, unknown> {
  return { DB: db, JWT_SECRET: SECRET };
}

describe("getAdminSettlements", () => {
  it("splits platform vs restaurant and counts parents once (subs excluded), 30d", async () => {
    const out = await getAdminSettlements(fakeDb(), 30, NOW);
    expect(out.days).toBe(30);
    expect(out.generatedAt).toBe(NOW);
    expect(out.byDeliveryModel.platform).toEqual({
      orderCount: 9,
      deliveredCount: 6,
      gmvPoisha: 425_000,
      deliveryFeePoisha: 30_500,
      prepaidPaidPoisha: 290_000,
      prepaidRefundedPoisha: 0,
      refundDuePoisha: 30_000,
      prepaidNetRetainedPoisha: 260_000,
      walletPaidPoisha: 60_000,
      walletReversedPoisha: 0,
      walletNetRetainedPoisha: 60_000,
      codCollectedPoisha: 195_000,
      codDuePoisha: 70_000,
    });
    expect(out.byDeliveryModel.restaurant).toEqual({
      orderCount: 3,
      deliveredCount: 2,
      gmvPoisha: 150_000,
      deliveryFeePoisha: 2_000,
      prepaidPaidPoisha: 80_000,
      prepaidRefundedPoisha: 0,
      refundDuePoisha: 0,
      prepaidNetRetainedPoisha: 80_000,
      walletPaidPoisha: 0,
      walletReversedPoisha: 0,
      walletNetRetainedPoisha: 0,
      codCollectedPoisha: 70_000,
      codDuePoisha: 20_000,
    });
  });

  it("aggregates rider COD (legacy + parents) sorted by collected+due, 30d", async () => {
    const out = await getAdminSettlements(fakeDb(), 30, NOW);
    expect(out.riderCod).toEqual([
      {
        riderId: "rider-1",
        riderName: "Rahim Rider",
        phone: "01711111111",
        deliveredCodOrders: 2,
        codCollectedPoisha: 170_000,
        activeCodOrders: 1,
        codDuePoisha: 40_000,
      },
      {
        riderId: "rider-2",
        riderName: "Karim Rider",
        phone: "01722222222",
        deliveredCodOrders: 1,
        codCollectedPoisha: 25_000,
        activeCodOrders: 1,
        codDuePoisha: 30_000,
      },
    ]);
  });

  it("days=all (null) includes the 100-day-old legacy and parent rows", async () => {
    const out = await getAdminSettlements(fakeDb(), null, NOW);
    expect(out.days).toBeNull();
    expect(out.byDeliveryModel.platform).toEqual({
      orderCount: 11,
      deliveredCount: 8,
      gmvPoisha: 469_300,
      deliveryFeePoisha: 33_500,
      prepaidPaidPoisha: 323_300,
      prepaidRefundedPoisha: 0,
      refundDuePoisha: 30_000,
      prepaidNetRetainedPoisha: 293_300,
      walletPaidPoisha: 60_000,
      walletReversedPoisha: 0,
      walletNetRetainedPoisha: 60_000,
      codCollectedPoisha: 206_000,
      codDuePoisha: 70_000,
    });
    expect(out.byDeliveryModel.restaurant.orderCount).toBe(3);
    const rider2 = out.riderCod.find((r) => r.riderId === "rider-2");
    expect(rider2).toMatchObject({
      deliveredCodOrders: 2,
      codCollectedPoisha: 36_000,
      activeCodOrders: 1,
      codDuePoisha: 30_000,
    });
  });

  it("7d window excludes the 10-day-old COD delivery", async () => {
    const out = await getAdminSettlements(fakeDb(), 7, NOW);
    expect(out.byDeliveryModel.platform.codCollectedPoisha).toBe(170_000);
    expect(out.byDeliveryModel.platform.orderCount).toBe(8);
    const rider1 = out.riderCod[0];
    expect(rider1.riderId).toBe("rider-1");
    const rider2 = out.riderCod.find((r) => r.riderId === "rider-2");
    expect(rider2).toMatchObject({ deliveredCodOrders: 0, codCollectedPoisha: 0, activeCodOrders: 1, codDuePoisha: 30_000 });
  });

  it("P4 regression: refund_due gross-up, no-claim fallback, cancelled excluded, refunded legacy contributes 0 prepaid", async () => {
    const fx = makeFixture();
    // p6: CANCELLED refund_due parent with a verified claim — excluded everywhere.
    fx.parentOrders.push(
      parentOrder({ id: "p6", status: "cancelled", payment_method: "bkash", tender_type: "bkash", payment_status: "refund_due", total_poisha: 50_000, delivery_fee_poisha: 5_000, placed_at: NOW - DAY }),
    );
    fx.claims.push({ parent_order_id: "p6", amount_poisha: 80_000, status: "verified", created_at: NOW - DAY });
    // p7: refund_due parent with NO verified claim row — gross falls back to its total, liability 0.
    fx.parentOrders.push(
      parentOrder({ id: "p7", status: "delivered", payment_method: "bkash", tender_type: "bkash", payment_status: "refund_due", total_poisha: 40_000, delivery_fee_poisha: 1_000, rider_id: "rider-2", placed_at: NOW - DAY }),
    );
    // Legacy delivered-but-refunded prepaid order: keep gross receipt and report its completed Wallet credit.
    fx.orders.push(
      legacyOrder({ id: "o-refunded", status: "delivered", payment_method: "bkash", tender_type: "bkash", payment_status: "refunded", total_poisha: 60_000, delivery_fee_poisha: 3_000, placed_at: NOW - DAY }),
    );
    fx.claims.push({ order_id: "o-refunded", parent_order_id: null, amount_poisha: 60_000, status: "verified", created_at: NOW - DAY });
    fx.refunds.push({ order_id: "o-refunded", amount_poisha: 60_000, status: "completed", method: "wallet" });
    const out = await getAdminSettlements(fakeDb(fx), 30, NOW);
    // p6 is terminal but its gross receipt and liability remain visible; p7 has no claim and falls back to total.
    expect(out.byDeliveryModel.platform).toEqual({
      orderCount: 11,
      deliveredCount: 8,
      gmvPoisha: 525_000,
      deliveryFeePoisha: 34_500,
      prepaidPaidPoisha: 470_000,
      prepaidRefundedPoisha: 60_000,
      refundDuePoisha: 110_000,
      prepaidNetRetainedPoisha: 300_000,
      walletPaidPoisha: 60_000,
      walletReversedPoisha: 0,
      walletNetRetainedPoisha: 60_000,
      codCollectedPoisha: 195_000,
      codDuePoisha: 70_000,
    });
    // External gross - completed Wallet credits - outstanding due = retained.
    const p = out.byDeliveryModel.platform;
    expect(p.prepaidPaidPoisha - p.prepaidRefundedPoisha - p.refundDuePoisha).toBe(p.prepaidNetRetainedPoisha);
  });

  it("P4 regression: post-refund-complete parent reports gross, completed refund credit and zero due", async () => {
    const fx = makeFixture();
    // Paid 100,000, adjusted to 70,000 after vendor rejection, then
    // refund-complete credited the 30,000 delta to Wallet and set paid.
    fx.parentOrders.push(
      parentOrder({ id: "p8", status: "delivered", payment_method: "bkash", tender_type: "bkash", payment_status: "paid", total_poisha: 70_000, delivery_fee_poisha: 5_000, rider_id: "rider-2", placed_at: NOW - DAY }),
    );
    fx.orders.push(
      legacyOrder({ id: "sub-p8", parent_order_id: "p8", status: "delivered", total_poisha: 70_000, delivery_fee_poisha: 0, payment_status: "paid", placed_at: NOW - DAY }),
    );
    fx.claims.push({ parent_order_id: "p8", amount_poisha: 100_000, status: "verified", created_at: NOW - 2 * DAY });
    fx.refunds.push({ order_id: "sub-p8", amount_poisha: 30_000, status: "completed", method: "wallet" });
    const out = await getAdminSettlements(fakeDb(fx), 30, NOW);
    expect(out.byDeliveryModel.platform).toEqual({
      orderCount: 10,
      deliveredCount: 7,
      gmvPoisha: 495_000,
      deliveryFeePoisha: 35_500,
      prepaidPaidPoisha: 390_000,
      prepaidRefundedPoisha: 30_000,
      refundDuePoisha: 30_000,
      prepaidNetRetainedPoisha: 330_000,
      walletPaidPoisha: 60_000,
      walletReversedPoisha: 0,
      walletNetRetainedPoisha: 60_000,
      codCollectedPoisha: 195_000,
      codDuePoisha: 70_000,
    });
  });

  it("P4 regression: Wallet tender and reversals stay separate from external prepaid cash", async () => {
    const fx = makeFixture();
    fx.walletLedger.push({ order_id: "o10", parent_order_id: null, kind: "reversal", amount_poisha: 20_000 });
    const out = await getAdminSettlements(fakeDb(fx), 30, NOW);
    expect(out.byDeliveryModel.platform).toMatchObject({
      prepaidPaidPoisha: 290_000,
      prepaidRefundedPoisha: 0,
      refundDuePoisha: 30_000,
      walletPaidPoisha: 60_000,
      walletReversedPoisha: 20_000,
      walletNetRetainedPoisha: 40_000,
    });
  });

  it("P4 regression: claim/refund lookup errors fail the report instead of reporting zero liability", async () => {
    for (const match of ["FROM payment_claims", "FROM refunds rf"]) {
      const base = new FakeDB(makeFixture());
      const failingDb = {
        prepare(sql: string) {
          if (sql.includes(match)) {
            return {
              bind() { return this; },
              async all() { throw new Error("injected_financial_query_failure"); },
            };
          }
          return base.prepare(sql);
        },
        async batch() { return []; },
      } as unknown as D1Database;
      await expect(getAdminSettlements(failingDb, 30, NOW)).rejects.toThrow("injected_financial_query_failure");
    }
  });
});

describe("GET /v1/admin/settlements (via admin router)", () => {
  it("returns 401 without a token", async () => {
    const res = await adminApp.request("/settlements?days=30", {}, envFor(fakeDb()));
    expect(res.status).toBe(401);
    expect(await res.json()).toEqual({ error: "unauthorized" });
  });

  it("returns 403 for a non-admin token", async () => {
    const token = await tokenFor("cust-1", "cust@example.com", "customer");
    const res = await adminApp.request(
      "/settlements?days=30",
      { headers: { Authorization: `Bearer ${token}` } },
      envFor(fakeDb()),
    );
    expect(res.status).toBe(403);
    expect(await res.json()).toEqual({ error: "admin_only" });
  });

  it("returns 200 with settlement payload for an admin (default, 7d, all)", async () => {
    const db = fakeDb();
    const token = await tokenFor("admin-1", "admin@example.com", "admin");
    const headers = { Authorization: `Bearer ${token}` };

    const def = await adminApp.request("/settlements", { headers }, envFor(db));
    expect(def.status).toBe(200);
    const defBody = (await def.json()) as {
      days: number | null;
      byDeliveryModel: { platform: { codCollectedPoisha: number } };
      riderCod: Array<{ riderId: string }>;
    };
    expect(defBody.days).toBe(30);
    expect(defBody.byDeliveryModel.platform.codCollectedPoisha).toBe(195_000);
    expect(defBody.riderCod[0].riderId).toBe("rider-1");

    const week = await adminApp.request("/settlements?days=7", { headers }, envFor(db));
    expect(week.status).toBe(200);
    const weekBody = (await week.json()) as { days: number | null; byDeliveryModel: { platform: { codCollectedPoisha: number } } };
    expect(weekBody.days).toBe(7);
    expect(weekBody.byDeliveryModel.platform.codCollectedPoisha).toBe(170_000);

    const all = await adminApp.request("/settlements?days=all", { headers }, envFor(db));
    expect(all.status).toBe(200);
    const allBody = (await all.json()) as { days: number | null; byDeliveryModel: { platform: { orderCount: number } } };
    expect(allBody.days).toBeNull();
    expect(allBody.byDeliveryModel.platform.orderCount).toBe(11);
  });

  it("rejects invalid days values with 400", async () => {
    const token = await tokenFor("admin-1", "admin@example.com", "admin");
    const headers = { Authorization: `Bearer ${token}` };
    for (const bad of ["0", "999", "abc", "30.5"]) {
      const res = await adminApp.request(`/settlements?days=${bad}`, { headers }, envFor(fakeDb()));
      expect(res.status, `days=${bad}`).toBe(400);
    }
  });
});
