import { describe, expect, it } from "vitest";
import type { DatabaseSync } from "node:sqlite";
import { createRequire } from "node:module";
import { readdirSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import type { Env } from "../src/env";
import { signAccessToken } from "../src/lib/jwt";
import { backfillLoyaltyEarnings } from "../src/lib/loyalty";
import { getAdminSettlements } from "../src/lib/settlement";
import loyaltyApp from "../src/routes/loyalty";

// Vite 5 does not recognize the node:sqlite builtin yet; load it through
// Node's native require so the test still runs on the real SQLite engine.
const { DatabaseSync: NodeSqliteDatabaseSync } = createRequire(import.meta.url)("node:sqlite") as {
  DatabaseSync: new (path: string) => DatabaseSync;
};

/**
 * Real-SQLite regression coverage for the financial remediation (AI1 P2-P4).
 *
 * The other route suites use hand-written D1 fakes. These tests execute the
 * actual migration chain (including triggers and partial unique indexes) and
 * the production SQL statements through a small node:sqlite -> D1 adapter, so
 * trigger/batch/cursor/settlement behavior is not validated only against a
 * fake's interpretation of the SQL. Everything here is an in-memory
 * disposable database; nothing touches staging or production D1.
 */

const MIGRATIONS_DIR = join(dirname(fileURLToPath(import.meta.url)), "..", "migrations");
const SECRET = "sqlite-financial-test-secret";
const NOW = Date.now();
const DAY = 86_400_000;

function normalizeBind(value: unknown): unknown {
  if (value === undefined) return null;
  if (typeof value === "boolean") return value ? 1 : 0;
  return value;
}

class SqliteStatement {
  constructor(
    private readonly db: DatabaseSync,
    private readonly sql: string,
    private readonly binds: unknown[] = [],
  ) {}

  bind(...binds: unknown[]): SqliteStatement {
    return new SqliteStatement(this.db, this.sql, binds);
  }

  private params(): unknown[] {
    return this.binds.map(normalizeBind);
  }

  /** Synchronous execution used by batch() so the batch is one transaction. */
  runSync(): { success: true; meta: { changes: number; last_row_id: number } } {
    const res = this.db.prepare(this.sql).run(...this.params());
    return {
      success: true,
      meta: {
        changes: Number(res.changes ?? 0),
        last_row_id: Number(res.lastInsertRowid ?? 0),
      },
    };
  }

  async first<T = Record<string, unknown>>(columnName?: string): Promise<T | null> {
    const row = this.db.prepare(this.sql).get(...this.params()) as Record<string, unknown> | undefined;
    if (!row) return null;
    if (columnName) return (row[columnName] ?? null) as T | null;
    return row as unknown as T;
  }

  async all<T = Record<string, unknown>>(): Promise<{ results: T[]; success: true; meta: { changes: number } }> {
    const rows = this.db.prepare(this.sql).all(...this.params()) as T[];
    return { results: rows, success: true, meta: { changes: 0 } };
  }

  async run(): Promise<{ success: true; meta: { changes: number; last_row_id: number } }> {
    return this.runSync();
  }
}

function openSqlite(): { raw: DatabaseSync; db: D1Database } {
  const raw = new NodeSqliteDatabaseSync(":memory:");
  raw.exec("PRAGMA foreign_keys = ON");
  for (const file of readdirSync(MIGRATIONS_DIR).filter((name) => name.endsWith(".sql")).sort()) {
    raw.exec(readFileSync(join(MIGRATIONS_DIR, file), "utf8"));
  }
  const db = {
    prepare(sql: string) {
      return new SqliteStatement(raw, sql);
    },
    async batch(statements: SqliteStatement[]) {
      raw.exec("BEGIN IMMEDIATE");
      try {
        const results = statements.map((statement) => statement.runSync());
        raw.exec("COMMIT");
        return results;
      } catch (error) {
        try {
          raw.exec("ROLLBACK");
        } catch {
          // Preserve the original statement failure.
        }
        throw error;
      }
    },
  } as unknown as D1Database;
  return { raw, db };
}

function seedUser(raw: DatabaseSync, id = "cust-1", role = "customer"): void {
  raw.prepare(
    "INSERT INTO users (id, email, display_name, role, is_active, created_at, updated_at) VALUES (?, ?, ?, ?, 1, ?, ?)",
  ).run(id, `${id}@example.test`, id, role, NOW, NOW);
}

function seedRestaurant(raw: DatabaseSync, id = "r1"): void {
  raw.prepare(
    "INSERT INTO restaurants (id, owner_user_id, name, slug, created_at, updated_at) VALUES (?, NULL, ?, ?, ?, ?)",
  ).run(id, `Kitchen ${id}`, `kitchen-${id}`, NOW, NOW);
}

function seedWalletCredit(raw: DatabaseSync, userId: string, amountPoisha: number): void {
  raw.prepare(
    "INSERT INTO wallet_ledger (id, user_id, kind, amount_poisha, source_key, created_at) VALUES (?, ?, 'manual_adjustment', ?, ?, ?)",
  ).run("seed-credit", userId, amountPoisha, "seed-credit-key", NOW - DAY);
}

function walletSnapshot(raw: DatabaseSync, userId: string): { available: number; reserved: number } {
  const row = raw.prepare(
    `SELECT
       COALESCE(SUM(CASE
         WHEN kind IN ('refund_credit', 'reversal', 'release') THEN amount_poisha
         WHEN kind = 'manual_adjustment' THEN amount_poisha
         WHEN kind = 'reservation' THEN -amount_poisha
         ELSE 0 END), 0) AS available,
       COALESCE(SUM(CASE
         WHEN kind = 'reservation' THEN amount_poisha
         WHEN kind IN ('debit', 'release') THEN -amount_poisha
         ELSE 0 END), 0) AS reserved
     FROM wallet_ledger WHERE user_id = ?`,
  ).get(userId) as { available: number; reserved: number };
  return { available: Number(row.available), reserved: Number(row.reserved) };
}

function count(raw: DatabaseSync, table: string, where = "1 = 1"): number {
  const row = raw.prepare(`SELECT COUNT(*) AS n FROM ${table} WHERE ${where}`).get() as { n: number };
  return Number(row.n);
}

async function authHeaders(userId = "cust-1"): Promise<Record<string, string>> {
  const token = await signAccessToken(SECRET, {
    sub: userId,
    email: `${userId}@example.test`,
    role: "customer",
  });
  return { Authorization: `Bearer ${token}`, "Content-Type": "application/json" };
}

function envFor(db: D1Database): Env {
  return { DB: db, JWT_SECRET: SECRET } as unknown as Env;
}

describe("real SQLite: P2 subscription reservation guards", () => {
  it("rejects replaying a released reservation at the route level, then allows a fresh key", async () => {
    const { raw, db } = openSqlite();
    seedUser(raw);
    seedWalletCredit(raw, "cust-1", 100_000);
    const price = Number((raw.prepare("SELECT price_poisha FROM subscription_plans WHERE id = 'plan-plus'").get() as { price_poisha: number }).price_poisha);
    raw.prepare(
      "INSERT INTO wallet_ledger (id, user_id, kind, amount_poisha, source_key, created_at) VALUES ('res-old', 'cust-1', 'reservation', ?, ?, ?)",
    ).run(price, "wallet-reservation:subscription:released-key-0001", NOW - DAY);
    raw.prepare(
      "INSERT INTO wallet_ledger (id, user_id, kind, amount_poisha, source_key, reservation_id, reason, created_at) VALUES ('rel-old', 'cust-1', 'release', ?, 'release:res-old', 'res-old', 'expired', ?)",
    ).run(price, NOW - DAY);

    const headers = await authHeaders();
    const replay = await loyaltyApp.request(
      "/subscribe",
      {
        method: "POST",
        headers,
        body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "released-key-0001" }),
      },
      envFor(db),
    );
    expect(replay.status).toBe(409);
    expect(await replay.json()).toEqual({ error: "wallet_reservation_expired" });
    expect(count(raw, "user_subscriptions", "user_id = 'cust-1'")).toBe(0);
    expect(count(raw, "wallet_ledger", "reservation_id = 'res-old' AND kind = 'debit'")).toBe(0);
    expect(walletSnapshot(raw, "cust-1")).toEqual({ available: 100_000, reserved: 0 });

    const fresh = await loyaltyApp.request(
      "/subscribe",
      {
        method: "POST",
        headers,
        body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "fresh-key-0001" }),
      },
      envFor(db),
    );
    expect(fresh.status).toBe(201);
    expect(count(raw, "user_subscriptions", "user_id = 'cust-1' AND status = 'active'")).toBe(1);
    expect(walletSnapshot(raw, "cust-1")).toEqual({ available: 100_000 - price, reserved: 0 });

    // Same-key replay of the successful purchase is idempotent (no second debit).
    const idempotent = await loyaltyApp.request(
      "/subscribe",
      {
        method: "POST",
        headers,
        body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "fresh-key-0001" }),
      },
      envFor(db),
    );
    expect(idempotent.status).toBe(200);
    expect((await idempotent.json()) as { replayed: boolean }).toMatchObject({ replayed: true });
    expect(count(raw, "wallet_ledger", "kind = 'debit'")).toBe(1);
    expect(walletSnapshot(raw, "cust-1")).toEqual({ available: 100_000 - price, reserved: 0 });
  });

  it("serializes concurrent same-key subscription requests to one charge/subscription", async () => {
    const { raw, db } = openSqlite();
    seedUser(raw);
    seedWalletCredit(raw, "cust-1", 100_000);
    const headers = await authHeaders();
    const init = {
      method: "POST",
      headers,
      body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "race-same-key-0001" }),
    };
    const [a, b] = await Promise.all([
      loyaltyApp.request("/subscribe", init, envFor(db)),
      loyaltyApp.request("/subscribe", init, envFor(db)),
    ]);
    expect([a.status, b.status].sort()).toEqual([200, 201]);
    const bodies = (await Promise.all([a.json(), b.json()])) as Array<Record<string, unknown>>;
    expect(bodies.filter((body) => body.replayed === true)).toHaveLength(1);
    expect(bodies.filter((body) => body.replayed === false)).toHaveLength(1);
    expect(count(raw, "user_subscriptions", "user_id = 'cust-1'")).toBe(1);
    expect(count(raw, "wallet_ledger", "kind = 'debit'")).toBe(1);
    expect(walletSnapshot(raw, "cust-1")).toEqual({ available: 100_000 - 19_900, reserved: 0 });
  });

  it("allows only one active plan under concurrent different-key purchases and releases the loser hold", async () => {
    const { raw, db } = openSqlite();
    seedUser(raw);
    seedWalletCredit(raw, "cust-1", 100_000);
    const headers = await authHeaders();
    const [a, b] = await Promise.all([
      loyaltyApp.request(
        "/subscribe",
        { method: "POST", headers, body: JSON.stringify({ planId: "plan-plus", idempotencyKey: "race-diff-key-0001" }) },
        envFor(db),
      ),
      loyaltyApp.request(
        "/subscribe",
        { method: "POST", headers, body: JSON.stringify({ planId: "plan-pro", idempotencyKey: "race-diff-key-0002" }) },
        envFor(db),
      ),
    ]);
    expect([a.status, b.status].sort()).toEqual([201, 409]);
    const [aBody, bBody] = (await Promise.all([a.json(), b.json()])) as Array<Record<string, unknown>>;
    const loserBody = a.status === 409 ? aBody : bBody;
    expect(loserBody).toMatchObject({ error: "active_subscription_exists" });
    expect(count(raw, "user_subscriptions", "user_id = 'cust-1' AND status = 'active'")).toBe(1);
    expect(count(raw, "wallet_ledger", "kind = 'debit'")).toBe(1);
    const winner = raw.prepare(
      "SELECT plan_id FROM user_subscriptions WHERE user_id = 'cust-1' AND status = 'active'",
    ).get() as { plan_id: string };
    const winnerPrice = Number((raw.prepare("SELECT price_poisha FROM subscription_plans WHERE id = ?").get(winner.plan_id) as { price_poisha: number }).price_poisha);
    expect(walletSnapshot(raw, "cust-1")).toEqual({ available: 100_000 - winnerPrice, reserved: 0 });
    // A raced loser reservation must have been released; no orphan hold remains.
    const openReservations = count(
      raw,
      "wallet_ledger r",
      "r.kind = 'reservation' AND NOT EXISTS (SELECT 1 FROM wallet_ledger s WHERE s.reservation_id = r.id AND s.kind IN ('debit', 'release'))",
    );
    expect(openReservations).toBe(0);
  });
});

describe("real SQLite: P3 loyalty recovery sweep", () => {
  it("advances past the first 200 delivered rows and credits all 501 exactly once", async () => {
    const { raw, db } = openSqlite();
    seedUser(raw);
    seedRestaurant(raw);
    const insert = raw.prepare(
      `INSERT INTO orders
         (id, order_code, user_id, restaurant_id, delivery_type, status, payment_method, tender_type,
          payment_status, total_poisha, placed_at, updated_at, delivered_at, loyalty_points_earned,
          delivered_actor_type, delivered_actor_id)
       VALUES (?, ?, 'cust-1', 'r1', 'platform', 'delivered', 'cod', 'cod', 'paid', 10000, ?, ?, ?, 100, 'rider', 'rider-1')`,
    );
    raw.exec("BEGIN IMMEDIATE");
    for (let i = 0; i < 501; i++) {
      const deliveredAt = NOW - 10_000_000 + i * 1_000;
      insert.run(`bulk-${String(i).padStart(3, "0")}`, `FB-BULK-${i}`, deliveredAt, deliveredAt, deliveredAt);
    }
    raw.exec("COMMIT");

    const first = await backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 });
    expect(first).toMatchObject({ singlesScanned: 200, credited: 200, errors: 0, cursorConflicts: 0 });
    expect(count(raw, "loyalty_ledger", "kind = 'earn'")).toBe(200);

    const second = await backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 });
    expect(second).toMatchObject({ singlesScanned: 200, credited: 200, errors: 0 });
    expect(count(raw, "loyalty_ledger", "kind = 'earn'")).toBe(400);

    const third = await backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 });
    expect(third).toMatchObject({ singlesScanned: 101, credited: 101, errors: 0 });
    expect(count(raw, "loyalty_ledger", "kind = 'earn'")).toBe(501);
    expect(count(raw, "order_events", "id LIKE 'delivery-event:order:%'")).toBe(501);

    const fourth = await backfillLoyaltyEarnings(db, { now: NOW, limitPerKind: 200 });
    expect(fourth).toMatchObject({ singlesScanned: 0, credited: 0, alreadyCredited: 0, errors: 0 });
    expect(count(raw, "loyalty_ledger", "kind = 'earn'")).toBe(501);
    const balance = raw.prepare("SELECT SUM(points) AS points FROM loyalty_ledger WHERE user_id = 'cust-1'").get() as { points: number };
    expect(Number(balance.points)).toBe(50_100);
  });

  it("does not retroactively accrue pre-0031 delivered rows with NULL delivery markers", async () => {
    const { raw, db } = openSqlite();
    seedUser(raw);
    seedRestaurant(raw);
    raw.prepare(
      `INSERT INTO orders
         (id, order_code, user_id, restaurant_id, delivery_type, status, payment_method, tender_type,
          payment_status, total_poisha, placed_at, updated_at)
       VALUES ('legacy-1', 'FB-LEGACY-1', 'cust-1', 'r1', 'platform', 'delivered', 'bkash', 'bkash', 'paid', 100000, ?, ?)`,
    ).run(NOW - 100 * DAY, NOW - 100 * DAY);
    const result = await backfillLoyaltyEarnings(db, { now: NOW });
    expect(result).toMatchObject({ singlesScanned: 0, parentsScanned: 0, credited: 0, errors: 0 });
    expect(count(raw, "loyalty_ledger", "kind = 'earn'")).toBe(0);
  });
});

describe("real SQLite: P4 settlement financial flows", () => {
  it("separates gross external receipts, completed refunds, due liability, and Wallet tender", async () => {
    const { raw, db } = openSqlite();
    seedUser(raw);
    seedRestaurant(raw);
    const insertOrder = raw.prepare(
      `INSERT INTO orders
         (id, order_code, user_id, restaurant_id, delivery_type, status, payment_method, tender_type,
          payment_status, total_poisha, delivery_fee_poisha, parent_order_id, placed_at, updated_at)
       VALUES (?, ?, 'cust-1', 'r1', 'platform', ?, ?, ?, ?, ?, 0, ?, ?, ?)`,
    );
    insertOrder.run("o1", "FB-O1", "delivered", "bkash", "bkash", "paid", 100_000, null, NOW - DAY, NOW - DAY);
    insertOrder.run("o2", "FB-O2", "delivered", "cod", "wallet", "paid", 60_000, null, NOW - DAY, NOW - DAY);
    // Valid reservation+debit pair for the wallet tender (the 0030 trigger
    // rejects debits without an active reservation).
    raw.prepare(
      "INSERT INTO wallet_ledger (id, user_id, kind, amount_poisha, source_key, created_at) VALUES ('res-p4', 'cust-1', 'reservation', 60000, 'wallet-reservation:p4', ?)",
    ).run(NOW - DAY);
    raw.prepare(
      "INSERT INTO wallet_ledger (id, user_id, kind, amount_poisha, source_key, order_id, reservation_id, created_at) VALUES ('deb-p4', 'cust-1', 'debit', 60000, 'debit:res-p4', 'o2', 'res-p4', ?)",
    ).run(NOW - DAY);

    const insertParent = raw.prepare(
      `INSERT INTO parent_orders
         (id, order_code, user_id, address_text, payment_method, tender_type, payment_status, status,
          total_poisha, delivery_fee_poisha, placed_at, updated_at, created_at)
       VALUES (?, ?, 'cust-1', 'Dhaka', 'bkash', 'bkash', ?, ?, ?, 0, ?, ?, ?)`,
    );
    insertParent.run("p-paid", "FB-P1", "paid", "delivered", 70_000, NOW - DAY, NOW - DAY, NOW - DAY);
    insertParent.run("p-due", "FB-P2", "refund_due", "delivered", 70_000, NOW - DAY, NOW - DAY, NOW - DAY);
    insertParent.run("p-cancel", "FB-P3", "paid", "cancelled", 40_000, NOW - DAY, NOW - DAY, NOW - DAY);
    raw.prepare(
      `INSERT INTO orders
         (id, order_code, user_id, restaurant_id, delivery_type, status, payment_method, tender_type,
          payment_status, total_poisha, parent_order_id, pickup_sequence, placed_at, updated_at)
       VALUES (?, ?, 'cust-1', 'r1', 'platform', ?, 'bkash', 'bkash', ?, ?, ?, 1, ?, ?)`,
    ).run("s-paid", "FB-S1", "delivered", "paid", 70_000, "p-paid", NOW - DAY, NOW - DAY);
    raw.prepare(
      `INSERT INTO orders
         (id, order_code, user_id, restaurant_id, delivery_type, status, payment_method, tender_type,
          payment_status, total_poisha, parent_order_id, pickup_sequence, placed_at, updated_at)
       VALUES (?, ?, 'cust-1', 'r1', 'platform', ?, 'bkash', 'bkash', ?, ?, ?, 1, ?, ?)`,
    ).run("s-cancel", "FB-S2", "cancelled", "paid", 40_000, "p-cancel", NOW - DAY, NOW - DAY);

    // Sub-order rows referenced by the parent claims/refunds.
    raw.prepare(
      `INSERT INTO orders
         (id, order_code, user_id, restaurant_id, delivery_type, status, payment_method, tender_type,
          payment_status, total_poisha, parent_order_id, pickup_sequence, placed_at, updated_at)
       VALUES ('s-due-placeholder', 'FB-S3', 'cust-1', 'r1', 'platform', 'delivered', 'bkash', 'bkash', 'paid', 70_000, 'p-due', 1, ?, ?)`,
    ).run(NOW - DAY, NOW - DAY);

    const insertClaim = raw.prepare(
      `INSERT INTO payment_claims
         (id, order_id, parent_order_id, method, trx_id, amount_poisha, status, created_at)
       VALUES (?, ?, ?, 'bkash', ?, ?, 'verified', ?)`,
    );
    insertClaim.run("cl-paid", "s-paid", "p-paid", "TRX-P1", 100_000, NOW - 2 * DAY);
    insertClaim.run("cl-due", "s-due-placeholder", "p-due", "TRX-P2", 100_000, NOW - 2 * DAY);
    insertClaim.run("cl-cancel", "s-cancel", "p-cancel", "TRX-P3", 50_000, NOW - 2 * DAY);

    const insertRefund = raw.prepare(
      "INSERT INTO refunds (id, order_id, payment_claim_id, method, amount_poisha, status, created_at) VALUES (?, ?, ?, 'wallet', ?, 'completed', ?)",
    );
    insertRefund.run("rf-paid", "s-paid", "cl-paid", 30_000, NOW - DAY);
    insertRefund.run("rf-cancel", "s-cancel", "cl-cancel", 10_000, NOW - DAY);

    const out = await getAdminSettlements(db, 30, NOW);
    expect(out.byDeliveryModel.platform).toMatchObject({
      orderCount: 4,
      deliveredCount: 4,
      gmvPoisha: 300_000,
      prepaidPaidPoisha: 350_000,
      prepaidRefundedPoisha: 40_000,
      refundDuePoisha: 70_000,
      prepaidNetRetainedPoisha: 240_000,
      walletPaidPoisha: 60_000,
      walletReversedPoisha: 0,
      walletNetRetainedPoisha: 60_000,
    });

    // Claim lookup failure must fail the report, not silently understate due.
    raw.exec("ALTER TABLE payment_claims RENAME TO payment_claims_unavailable");
    await expect(getAdminSettlements(db, 30, NOW)).rejects.toThrow(/payment_claims/);
  });
});
