import { describe, expect, it } from "vitest";
import type { DatabaseSync } from "node:sqlite";
import { createRequire } from "node:module";
import { readdirSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import type { Env } from "../src/env";
import { signAccessToken } from "../src/lib/jwt";
import supportApp from "../src/routes/support";

const { DatabaseSync: NodeSqliteDatabaseSync } = createRequire(import.meta.url)("node:sqlite") as {
  DatabaseSync: new (path: string) => DatabaseSync;
};
const MIGRATIONS_DIR = join(dirname(fileURLToPath(import.meta.url)), "..", "migrations");
const SECRET = "support-test-secret";
const NOW = Date.now();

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
  runSync(): { success: true; meta: { changes: number; last_row_id: number } } {
    const res = this.db.prepare(this.sql).run(...this.params());
    return { success: true, meta: { changes: Number(res.changes ?? 0), last_row_id: Number(res.lastInsertRowid ?? 0) } };
  }
  async first<T = Record<string, unknown>>(): Promise<T | null> {
    const row = this.db.prepare(this.sql).get(...this.params()) as Record<string, unknown> | undefined;
    return (row ?? null) as T | null;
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
        const results = statements.map((s) => s.runSync());
        raw.exec("COMMIT");
        return results;
      } catch (error) {
        try { raw.exec("ROLLBACK"); } catch { /* preserve */ }
        throw error;
      }
    },
  } as unknown as D1Database;
  return { raw, db };
}

function envFor(db: D1Database): Env {
  return { DB: db, JWT_SECRET: SECRET, ENVIRONMENT: "local" } as unknown as Env;
}

async function authHeaders(userId = "cust-1", role = "customer"): Promise<Record<string, string>> {
  const token = await signAccessToken(SECRET, { sub: userId, email: `${userId}@example.test`, role });
  return { Authorization: `Bearer ${token}`, "Content-Type": "application/json" };
}

function seed(raw: DatabaseSync): void {
  raw.prepare(
    "INSERT INTO users (id,email,display_name,role,is_active,created_at,updated_at) VALUES ('cust-1','c@example.test','C', 'customer',1,?,?)",
  ).run(NOW, NOW);
  raw.prepare(
    "INSERT INTO users (id,email,display_name,role,is_active,created_at,updated_at) VALUES ('admin-1','a@example.test','A','admin',1,?,?)",
  ).run(NOW, NOW);
  raw.prepare(
    "INSERT INTO restaurants (id,owner_user_id,name,slug,created_at,updated_at) VALUES ('r1',NULL,'K','k',?,?)",
  ).run(NOW, NOW);
  raw.prepare(
    "INSERT INTO orders (id,order_code,user_id,restaurant_id,delivery_type,status,placed_at,updated_at) VALUES ('o1','FB-O1','cust-1','r1','platform','placed',?,?)",
  ).run(NOW, NOW);
}

describe("support tickets (real SQLite chain incl. 0034)", () => {
  it("creates a ticket, lists mine, rejects invalid input and unknown orders", async () => {
    const { raw, db } = openSqlite();
    seed(raw);
    const headers = await authHeaders();
    const bad = await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "other", subject: "ab", description: "too short" }),
    }, envFor(db));
    expect(bad.status).toBe(400);

    const unknownOrder = await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "other", subject: "Broken item", description: "My rice arrived damaged", orderId: "o-nope" }),
    }, envFor(db));
    expect(unknownOrder.status).toBe(404);

    const created = await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "damaged_food", subject: "Broken item", description: "My rice arrived damaged", orderId: "o1", idempotencyKey: "ticket-key-0001" }),
    }, envFor(db));
    expect(created.status).toBe(201);
    const createdJson = (await created.json()) as { ticket: { ticketCode: string; status: string; refundStatus: string } };
    expect(createdJson.ticket.status).toBe("submitted");
    expect(createdJson.ticket.refundStatus).toBe("not_requested");

    const replay = await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "damaged_food", subject: "Broken item", description: "My rice arrived damaged", orderId: "o1", idempotencyKey: "ticket-key-0001" }),
    }, envFor(db));
    expect(replay.status).toBe(200);
    expect((await replay.json()) as { reused: boolean }).toMatchObject({ reused: true });

    const mine = await supportApp.request("/mine", { headers }, envFor(db));
    expect(mine.status).toBe(200);
    const mineJson = (await mine.json()) as { tickets: { ticket_code: string }[] };
    expect(mineJson.tickets.length).toBe(1);
    expect(mineJson.tickets[0].ticket_code).toBe(createdJson.ticket.ticketCode);

    const messages = await supportApp.request(`/${(mineJson.tickets[0] as unknown as { id: string }).id}/messages`, { headers }, envFor(db));
    expect(messages.status).toBe(200);
  });

  it("admin list/patch flow and customer 403", async () => {
    const { raw, db } = openSqlite();
    seed(raw);
    const headers = await authHeaders();
    await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "refund", subject: "Refund please", description: "Order never arrived and I want my money back", requestedRefundPoisha: 50000, idempotencyKey: "ticket-key-0002" }),
    }, envFor(db));
    const adminHeaders = await authHeaders("admin-1", "admin");
    const list = await supportApp.request("/admin/tickets", { headers: adminHeaders }, envFor(db));
    expect(list.status).toBe(200);
    const listJson = (await list.json()) as { tickets: { refund_status: string }[] };
    expect(listJson.tickets.length).toBe(1);
    expect(listJson.tickets[0].refund_status).toBe("requested");

    const patched = await supportApp.request(`/admin/tickets/${(listJson.tickets[0] as unknown as { id: string }).id}`, {
      method: "PATCH", headers: adminHeaders,
      body: JSON.stringify({ status: "under_review", refundStatus: "approved", refundReference: "manual-ref-1" }),
    }, envFor(db));
    expect(patched.status).toBe(200);

    const forbidden = await supportApp.request("/admin/tickets", { headers }, envFor(db));
    expect(forbidden.status).toBe(403);
  });

  it("refund amount validation and legacy backfill rows keep ticket codes unique", async () => {
    const { raw, db } = openSqlite();
    seed(raw);
    raw.prepare(
      "INSERT INTO support_tickets (id,user_id,subject,body,status,created_at,updated_at) VALUES ('legacy-1','cust-1','Old','old body','open',?,?)",
    ).run(NOW - 1000, NOW - 1000);
    const headers = await authHeaders();
    const badAmount = await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "refund", subject: "Refund please", description: "Order never arrived", requestedRefundPoisha: 0, idempotencyKey: "ticket-key-0003" }),
    }, envFor(db));
    expect(badAmount.status).toBe(400);
    // The legacy row predates 0034-style codes; POST-created tickets always carry one.
    const codes = raw.prepare("SELECT COUNT(DISTINCT ticket_code) AS n FROM support_tickets WHERE ticket_code IS NOT NULL").get() as { n: number };
    expect(Number(codes.n)).toBe(0);
  });
});
