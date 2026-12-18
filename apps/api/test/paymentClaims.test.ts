import { describe, expect, it } from "vitest";
import { claimAgeMinutes, isClaimSlaOverdue, isUniqueConstraintError, normalizeTrxId, CLAIM_SLA_MINUTES } from "../src/lib/paymentClaims";
import { signAccessToken } from "../src/lib/jwt";
import ordersApp from "../src/routes/orders";
import adminApp from "../src/routes/admin";

const SECRET = "claims-test-secret";
const NOW = Date.now();
const MIN = 60_000;

type Row = Record<string, unknown>;

describe("paymentClaims helpers", () => {
  it("recognises unique-constraint errors across drivers, nothing else", () => {
    expect(isUniqueConstraintError(new Error("D1_ERROR: UNIQUE constraint failed: payment_claims.method, payment_claims.trx_id"))).toBe(true);
    expect(isUniqueConstraintError(new Error("unique constraint failed"))).toBe(true);
    expect(isUniqueConstraintError("UNIQUE constraint failed: index 'idx'")).toBe(true);
    expect(isUniqueConstraintError(new Error("FOREIGN KEY constraint failed"))).toBe(false);
    expect(isUniqueConstraintError(new Error("network_error"))).toBe(false);
    expect(isUniqueConstraintError(null)).toBe(false);
    expect(isUniqueConstraintError(undefined)).toBe(false);
  });

  it("computes claim age and SLA overdue (pending only, > SLA minutes)", () => {
    expect(CLAIM_SLA_MINUTES).toBe(30);
    expect(claimAgeMinutes(NOW - 5 * MIN, NOW)).toBe(5);
    expect(claimAgeMinutes(NOW + MIN, NOW)).toBe(0);
    expect(claimAgeMinutes(null, NOW)).toBe(0);
    expect(claimAgeMinutes("junk", NOW)).toBe(0);
    expect(isClaimSlaOverdue("pending", NOW - 29 * MIN, NOW)).toBe(false);
    expect(isClaimSlaOverdue("pending", NOW - 31 * MIN, NOW)).toBe(true);
    expect(isClaimSlaOverdue("verified", NOW - 300 * MIN, NOW)).toBe(false);
    expect(isClaimSlaOverdue("rejected", NOW - 300 * MIN, NOW)).toBe(false);
  });

  it("normalizes TrxIDs (trim + uppercase, non-strings empty)", () => {
    expect(normalizeTrxId("  abc123xy ")).toBe("ABC123XY");
    expect(normalizeTrxId(123)).toBe("");
    expect(normalizeTrxId(null)).toBe("");
  });
});

// --- Fake D1 -------------------------------------------------------------
// Models the payment_claims UNIQUE(method, trx_id) constraint faithfully:
// a duplicate insert throws a D1-shaped UNIQUE error, like the real DB.
interface FixtureData {
  users: Row[];
  orders: Row[];
  parentOrders: Row[];
  claims: Row[];
  restaurants: Row[];
  joinedClaims: Row[]; // admin queue join rows
  auditLogs: Row[];
  events: Row[];
}

function baseFixture(): FixtureData {
  return {
    users: [
      { id: "cust-1", email: "c1@example.com", display_name: "C1", phone: null, role: "customer", is_active: 1, created_at: NOW, updated_at: NOW },
      { id: "cust-2", email: "c2@example.com", display_name: "C2", phone: null, role: "customer", is_active: 1, created_at: NOW, updated_at: NOW },
      { id: "admin-1", email: "a@example.com", display_name: "Admin", phone: null, role: "admin", is_active: 1, created_at: NOW, updated_at: NOW },
    ],
    orders: [
      { id: "oA", user_id: "cust-1", restaurant_id: "r1", payment_method: "bkash", payment_status: "unpaid", status: "placed", total_poisha: 10_000, parent_order_id: null, pickup_sequence: null },
      { id: "oB", user_id: "cust-2", restaurant_id: "r1", payment_method: "bkash", payment_status: "unpaid", status: "placed", total_poisha: 20_000, parent_order_id: null, pickup_sequence: null },
      { id: "subP1", user_id: "cust-1", restaurant_id: "r1", payment_method: "bkash", payment_status: "unpaid", status: "placed", total_poisha: 15_000, parent_order_id: "p1", pickup_sequence: 0 },
    ],
    parentOrders: [
      { id: "p1", user_id: "cust-1", payment_method: "bkash", payment_status: "unpaid", status: "placed", total_poisha: 15_000 },
      { id: "p0", user_id: "cust-2", payment_method: "bkash", payment_status: "unpaid", status: "placed", total_poisha: 25_000 },
    ],
    claims: [],
    restaurants: [{ id: "r1", owner_user_id: null }],
    joinedClaims: [],
    auditLogs: [],
    events: [],
  };
}

class FakeStmt {
  constructor(private readonly fx: FixtureData, private readonly sql: string, private readonly binds: unknown[] = []) {}
  bind(...binds: unknown[]): FakeStmt { return new FakeStmt(this.fx, this.sql, binds); }

  async first<T>(): Promise<T | null> {
    const sql = this.sql;
    const b = this.binds;
    if (sql.includes("FROM users WHERE id")) return (this.fx.users.find((u) => u.id === b[0]) ?? null) as T | null;
    if (sql.includes("FROM parent_orders WHERE id")) return (this.fx.parentOrders.find((p) => p.id === b[0]) ?? null) as T | null;
    if (sql.includes("FROM orders WHERE parent_order_id")) {
      const subs = this.fx.orders.filter((o) => o.parent_order_id === b[0]).sort((x, y) => Number(x.pickup_sequence ?? 0) - Number(y.pickup_sequence ?? 0));
      return (subs[0] ?? null) as T | null;
    }
    if (sql.includes("FROM orders WHERE id = ? AND user_id = ?")) {
      return (this.fx.orders.find((o) => o.id === b[0] && o.user_id === b[1]) ?? null) as T | null;
    }
    if (sql.includes("FROM payment_claims WHERE id = ? AND parent_order_id = ?")) {
      return (this.fx.claims.find((c) => c.id === b[0] && c.parent_order_id === b[1]) ?? null) as T | null;
    }
    if (sql.includes("FROM payment_claims WHERE method = ? AND trx_id = ? AND order_id = ?")) {
      return (this.fx.claims.find((c) => c.method === b[0] && c.trx_id === b[1] && c.order_id === b[2]) ?? null) as T | null;
    }
    if (sql.includes("FROM payment_claims WHERE method = ? AND trx_id = ?")) {
      return (this.fx.claims.find((c) => c.method === b[0] && c.trx_id === b[1]) ?? null) as T | null;
    }
    if (sql.includes("FROM restaurants WHERE id")) return (this.fx.restaurants.find((r) => r.id === b[0]) ?? null) as T | null;
    return null;
  }

  async all<T>(): Promise<{ results: T[] }> {
    if (this.sql.includes("FROM payment_claims pc")) {
      return { results: this.fx.joinedClaims.filter((r) => r.status === this.binds[0]) as T[] };
    }
    return { results: [] };
  }

  private apply(): void {
    const sql = this.sql;
    const b = this.binds;
    if (sql.includes("INSERT INTO payment_claims")) {
      const isParent = sql.includes("parent_order_id");
      const method = isParent ? b[3] : b[2];
      const trx = isParent ? b[4] : b[3];
      if (this.fx.claims.some((c) => c.method === method && c.trx_id === trx)) {
        throw new Error("D1_ERROR: UNIQUE constraint failed: payment_claims.method, payment_claims.trx_id");
      }
      this.fx.claims.push({
        id: b[0], order_id: b[1], parent_order_id: isParent ? b[2] : null,
        method, trx_id: trx, sender_number: isParent ? b[5] : b[4],
        amount_poisha: isParent ? b[6] : b[5], status: "pending",
        created_at: isParent ? b[7] : b[6],
      });
      return;
    }
    if (sql.includes("UPDATE payment_claims SET status = 'pending'")) {
      const claim = this.fx.claims.find((c) => c.id === b[3]);
      if (claim) {
        claim.status = "pending"; claim.sender_number = b[0]; claim.amount_poisha = b[1]; claim.created_at = b[2];
      }
      return;
    }
    if (sql.includes("UPDATE parent_orders SET payment_status")) {
      const p = this.fx.parentOrders.find((x) => x.id === b[1]);
      if (p && sql.includes("pending_verification")) p.payment_status = "pending_verification";
      return;
    }
    if (sql.includes("UPDATE orders SET payment_status")) {
      if (sql.includes("WHERE parent_order_id")) {
        for (const o of this.fx.orders.filter((x) => x.parent_order_id === b[1])) o.payment_status = "pending_verification";
      } else {
        const o = this.fx.orders.find((x) => x.id === b[1]);
        if (o) o.payment_status = "pending_verification";
      }
      return;
    }
    if (sql.includes("INSERT INTO order_events")) {
      this.fx.events.push({ id: b[0], order_id: b[1], note: b[2] });
      return;
    }
    if (sql.includes("INSERT INTO audit_logs")) {
      this.fx.auditLogs.push({
        id: b[0], actor_type: b[1], actor_id: b[2], action: b[3],
        entity_type: b[4], entity_id: b[5], metadata_json: b[6], created_at: b[7],
      });
    }
  }

  async run(): Promise<{ success: true; meta: { changes: number } }> {
    this.apply();
    return { success: true, meta: { changes: 1 } };
  }

  applyForBatch = (): void => this.apply();
}

function makeDb(fx: FixtureData) {
  const db = {
    prepare: (sql: string) => new FakeStmt(fx, sql),
    batch: async (stmts: FakeStmt[]) => {
      for (const s of stmts) s.applyForBatch();
      return [];
    },
  };
  return db as unknown as D1Database;
}

async function token(sub: string, email: string, role: string): Promise<string> {
  return signAccessToken(SECRET, { sub, email, role });
}

function claimBody(trxId: string, senderNumber = "01712345678") {
  return { method: "bkash", trxId, senderNumber };
}

describe("POST /:id/payment/claim duplicate TrxID handling", () => {
  it("blocks a TrxID already used on ANOTHER order with 409 and audits cross_order (no leak of the other order)", async () => {
    const fx = baseFixture();
    fx.claims.push({ id: "cl-A", order_id: "oA", parent_order_id: null, method: "bkash", trx_id: "TRX999AA", sender_number: "01712345678", amount_poisha: 10_000, status: "pending", created_at: NOW - MIN });
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    const tok = await token("cust-2", "c2@example.com", "customer");
    const res = await ordersApp.request(
      "/oB/payment/claim",
      { method: "POST", headers: { Authorization: `Bearer ${tok}`, "Content-Type": "application/json" }, body: JSON.stringify(claimBody(" trx999aa ")) },
      env,
    );
    expect(res.status).toBe(409);
    expect(await res.json()).toEqual({ error: "trx_already_used" });
    expect(fx.claims).toHaveLength(1); // no new claim created
    expect(fx.auditLogs).toHaveLength(1);
    expect(fx.auditLogs[0].action).toBe("payment_trx_duplicate_blocked");
    expect(fx.auditLogs[0].entity_id).toBe("oB");
    const meta = JSON.parse(String(fx.auditLogs[0].metadata_json));
    expect(meta.duplicateKind).toBe("cross_order");
    expect(meta.existingClaimStatus).toBe("pending");
    expect(JSON.stringify(meta)).not.toContain("oA");
  });

  it("resubmitting a REJECTED TrxID on the SAME order resurrects the claim (201 pending)", async () => {
    const fx = baseFixture();
    fx.claims.push({ id: "cl-A", order_id: "oA", parent_order_id: null, method: "bkash", trx_id: "TRX777BB", sender_number: "01700000000", amount_poisha: 10_000, status: "rejected", created_at: NOW - 60 * MIN });
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    const tok = await token("cust-1", "c1@example.com", "customer");
    const res = await ordersApp.request(
      "/oA/payment/claim",
      { method: "POST", headers: { Authorization: `Bearer ${tok}`, "Content-Type": "application/json" }, body: JSON.stringify(claimBody("TRX777BB")) },
      env,
    );
    expect(res.status).toBe(201);
    const body = (await res.json()) as { claim: { id: string; status: string }; paymentStatus: string };
    expect(body.claim.id).toBe("cl-A");
    expect(body.claim.status).toBe("pending");
    expect(fx.claims).toHaveLength(1);
    expect(fx.claims[0].status).toBe("pending");
    expect(fx.claims[0].sender_number).toBe("01712345678");
    expect(fx.auditLogs).toHaveLength(0); // legitimate resubmit is not audited as blocked
  });

  it("a fresh TrxID on a single order still succeeds (201)", async () => {
    const fx = baseFixture();
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    const tok = await token("cust-2", "c2@example.com", "customer");
    const res = await ordersApp.request(
      "/oB/payment/claim",
      { method: "POST", headers: { Authorization: `Bearer ${tok}`, "Content-Type": "application/json" }, body: JSON.stringify(claimBody("FRESH123")) },
      env,
    );
    expect(res.status).toBe(201);
    expect(fx.claims[0]).toMatchObject({ order_id: "oB", trx_id: "FRESH123", status: "pending" });
  });

  it("the same TrxID string under the OTHER method is a different namespace (allowed)", async () => {
    const fx = baseFixture();
    fx.orders.push({ id: "oC", user_id: "cust-2", restaurant_id: "r1", payment_method: "nagad", payment_status: "unpaid", status: "placed", total_poisha: 30_000, parent_order_id: null, pickup_sequence: null });
    fx.claims.push({ id: "cl-A", order_id: "oA", parent_order_id: null, method: "bkash", trx_id: "SHARED01", sender_number: "01712345678", amount_poisha: 10_000, status: "pending", created_at: NOW - MIN });
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    const tok = await token("cust-2", "c2@example.com", "customer");
    const res = await ordersApp.request(
      "/oC/payment/claim",
      { method: "POST", headers: { Authorization: `Bearer ${tok}`, "Content-Type": "application/json" }, body: JSON.stringify({ method: "nagad", trxId: "SHARED01", senderNumber: "01712345678" }) },
      env,
    );
    expect(res.status).toBe(201);
    expect(fx.claims).toHaveLength(2);
    expect(fx.claims[1]).toMatchObject({ order_id: "oC", method: "nagad", trx_id: "SHARED01" });
    expect(fx.auditLogs).toHaveLength(0);
  });

  it("parent claim: a TrxID rejected on ANOTHER parent is blocked cross_order with audit", async () => {
    const fx = baseFixture();
    fx.claims.push({ id: "cl-P0", order_id: "subP0", parent_order_id: "p0", method: "bkash", trx_id: "TRXP0001", sender_number: "01799999999", amount_poisha: 25_000, status: "rejected", created_at: NOW - 60 * MIN });
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };
    const tok = await token("cust-1", "c1@example.com", "customer");
    const res = await ordersApp.request(
      "/p1/payment/claim",
      { method: "POST", headers: { Authorization: `Bearer ${tok}`, "Content-Type": "application/json" }, body: JSON.stringify(claimBody("TRXP0001")) },
      env,
    );
    expect(res.status).toBe(409);
    expect(await res.json()).toEqual({ error: "trx_already_used" });
    expect(fx.claims).toHaveLength(1);
    expect(fx.auditLogs).toHaveLength(1);
    expect(fx.auditLogs[0].entity_id).toBe("p1");
    const meta = JSON.parse(String(fx.auditLogs[0].metadata_json));
    expect(meta.duplicateKind).toBe("cross_order");
  });
});

describe("GET /v1/admin/payment-claims SLA + duplicate surfacing", () => {
  it("adds ageMinutes, slaOverdue and duplicateTrx to queue items (admin only)", async () => {
    const fx = baseFixture();
    const joined = (over: Row): Row => ({
      id: "cl-1", order_id: "oA", parent_order_id: null, method: "bkash", trx_id: "TRXA0001",
      sender_number: "01712345678", amount_poisha: 10_000, status: "pending", created_at: NOW - 45 * MIN,
      order_code: "FB-A", total_poisha: 10_000, order_status: "placed", payment_status: "pending_verification",
      parent_total_poisha: null, parent_payment_status: null, restaurant_name: "Kitchen", customer_email: "c1@example.com",
      duplicate_trx: 1,
      ...over,
    });
    fx.joinedClaims = [
      joined({ id: "cl-old" }),
      joined({ id: "cl-fresh", trx_id: "TRXB0002", created_at: NOW - 5 * MIN, duplicate_trx: 0 }),
    ];
    const env = { DB: makeDb(fx), JWT_SECRET: SECRET };

    const unauth = await adminApp.request("/payment-claims?status=pending", {}, env);
    expect(unauth.status).toBe(401);

    const tok = await token("admin-1", "a@example.com", "admin");
    const res = await adminApp.request(
      "/payment-claims?status=pending",
      { headers: { Authorization: `Bearer ${tok}` } },
      env,
    );
    expect(res.status).toBe(200);
    const body = (await res.json()) as { slaMinutes: number; items: Array<Row> };
    expect(body.slaMinutes).toBe(30);
    const old = body.items.find((i) => i.id === "cl-old")!;
    expect(old.ageMinutes).toBeGreaterThanOrEqual(44);
    expect(old.slaOverdue).toBe(true);
    expect(old.duplicateTrx).toBe(true);
    const fresh = body.items.find((i) => i.id === "cl-fresh")!;
    expect(fresh.slaOverdue).toBe(false);
    expect(fresh.duplicateTrx).toBe(false);
  });
});
