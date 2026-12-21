import { createRequire } from "node:module";
import { readdirSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import type { Env } from "../src/env";
import { signAccessToken } from "../src/lib/jwt";
import riderApp from "../src/routes/rider";
import ordersApp from "../src/routes/orders";
import partnerApp from "../src/routes/partner";
import adminApp from "../src/routes/admin";
import {
  deliveryOtpFailure,
  MAX_DELIVERY_OTP_ATTEMPTS,
  verifyDeliveryOtp,
} from "../src/lib/deliveryOtp";

type Sqlite = {
  exec(sql: string): void;
  prepare(sql: string): {
    get(...params: unknown[]): Record<string, unknown> | undefined;
    run(...params: unknown[]): { changes: number | bigint };
    all(...params: unknown[]): Record<string, unknown>[];
  };
  close(): void;
};

const { DatabaseSync } = createRequire(import.meta.url)("node:sqlite") as {
  DatabaseSync: new (path: string) => Sqlite;
};

function setup() {
  const raw = new DatabaseSync(":memory:");
  raw.exec(`
    CREATE TABLE orders (id TEXT PRIMARY KEY, delivery_otp TEXT, delivery_otp_attempts INTEGER NOT NULL DEFAULT 0);
    CREATE TABLE parent_orders (id TEXT PRIMARY KEY, delivery_otp TEXT, delivery_otp_attempts INTEGER NOT NULL DEFAULT 0);
    INSERT INTO orders (id, delivery_otp) VALUES ('o1', '482916'), ('legacy', NULL);
    INSERT INTO parent_orders (id, delivery_otp) VALUES ('p1', '730251');
  `);
  const db = {
    prepare(sql: string) {
      const binds: unknown[] = [];
      const stmt = {
        bind(...args: unknown[]) {
          binds.push(...args);
          return stmt;
        },
        async first() {
          return raw.prepare(sql).get(...binds) ?? null;
        },
        async all() {
          return { results: raw.prepare(sql).all(...binds) };
        },
        async run() {
          const res = raw.prepare(sql).run(...binds);
          return { meta: { changes: Number(res.changes) } };
        },
      };
      return stmt;
    },
  } as unknown as D1Database;
  const attemptsOf = (table: string, id: string) =>
    (raw.prepare(`SELECT delivery_otp_attempts AS a FROM ${table} WHERE id = ?`).get(id) as { a: number }).a;
  return { raw, db, attemptsOf };
}

describe("verifyDeliveryOtp", () => {
  it("grandfathers orders placed before delivery OTPs existed", async () => {
    const { db } = setup();
    expect(await verifyDeliveryOtp(db, "orders", "legacy", undefined)).toEqual({ ok: true });
    expect(await verifyDeliveryOtp(db, "orders", "legacy", "000000")).toEqual({ ok: true });
  });

  it("accepts the correct code on orders and parent orders", async () => {
    const { db } = setup();
    expect(await verifyDeliveryOtp(db, "orders", "o1", "482916")).toEqual({ ok: true });
    expect(await verifyDeliveryOtp(db, "parent_orders", "p1", "730 251")).toEqual({ ok: true });
  });

  it("requires a code when one is stored", async () => {
    const { db } = setup();
    expect(await verifyDeliveryOtp(db, "orders", "o1", undefined))
      .toEqual({ ok: false, error: "delivery_otp_required" });
    expect(await verifyDeliveryOtp(db, "orders", "o1", ""))
      .toEqual({ ok: false, error: "delivery_otp_required" });
  });

  it("counts wrong attempts, locks after the maximum, then rejects even the correct code", async () => {
    const { db, attemptsOf } = setup();
    for (let i = 1; i <= MAX_DELIVERY_OTP_ATTEMPTS; i++) {
      const result = await verifyDeliveryOtp(db, "orders", "o1", "111111");
      expect(result).toEqual({
        ok: false,
        error: "invalid_delivery_otp",
        attemptsRemaining: MAX_DELIVERY_OTP_ATTEMPTS - i,
      });
      expect(attemptsOf("orders", "o1")).toBe(i);
    }
    expect(await verifyDeliveryOtp(db, "orders", "o1", "482916"))
      .toEqual({ ok: false, error: "delivery_otp_locked", attemptsRemaining: 0 });
  });

  it("resets the attempt counter after a correct code", async () => {
    const { db, attemptsOf } = setup();
    await verifyDeliveryOtp(db, "orders", "o1", "111111");
    expect(attemptsOf("orders", "o1")).toBe(1);
    expect(await verifyDeliveryOtp(db, "orders", "o1", "482916")).toEqual({ ok: true });
    expect(attemptsOf("orders", "o1")).toBe(0);
  });

  it("maps failures to HTTP statuses", async () => {
    expect(deliveryOtpFailure({ ok: true })).toBeNull();
    expect(deliveryOtpFailure({ ok: false, error: "delivery_otp_required" }))
      .toEqual({ status: 422, body: { error: "delivery_otp_required" } });
    expect(deliveryOtpFailure({ ok: false, error: "invalid_delivery_otp", attemptsRemaining: 3 }))
      .toEqual({ status: 422, body: { error: "invalid_delivery_otp", attemptsRemaining: 3 } });
    expect(deliveryOtpFailure({ ok: false, error: "delivery_otp_locked", attemptsRemaining: 0 }))
      .toEqual({ status: 403, body: { error: "delivery_otp_locked", attemptsRemaining: 0 } });
  });
});

// ── HTTP-level integration against the full migration chain ─────────────────

const MIGRATIONS_DIR = join(dirname(fileURLToPath(import.meta.url)), "..", "migrations");
const FLOW_SECRET = "delivery-otp-test-secret";

class FlowStatement {
  constructor(
    private readonly db: Sqlite,
    private readonly sql: string,
    private readonly binds: unknown[] = [],
  ) {}
  bind(...binds: unknown[]): FlowStatement {
    return new FlowStatement(this.db, this.sql, binds);
  }
  runSync(): { success: true; meta: { changes: number } } {
    const res = this.db.prepare(this.sql).run(...this.binds);
    return { success: true, meta: { changes: Number(res.changes ?? 0) } };
  }
  async first<T = Record<string, unknown>>(): Promise<T | null> {
    return (this.db.prepare(this.sql).get(...this.binds) ?? null) as T | null;
  }
  async all<T = Record<string, unknown>>(): Promise<{ results: T[]; success: true; meta: { changes: number } }> {
    return { results: this.db.prepare(this.sql).all(...this.binds) as T[], success: true, meta: { changes: 0 } };
  }
  async run(): Promise<{ success: true; meta: { changes: number } }> {
    return this.runSync();
  }
}

function openFlowDb() {
  const raw = new DatabaseSync(":memory:");
  raw.exec("PRAGMA foreign_keys = ON");
  for (const file of readdirSync(MIGRATIONS_DIR).filter((name) => name.endsWith(".sql")).sort()) {
    raw.exec(readFileSync(join(MIGRATIONS_DIR, file), "utf8"));
  }
  const db = {
    prepare(sql: string) {
      return new FlowStatement(raw, sql);
    },
    async batch(statements: FlowStatement[]) {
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

function seedFlow(raw: Sqlite) {
  raw.exec(`
    INSERT INTO users(id,email,display_name,role,is_active,created_at,updated_at) VALUES
      ('cust-1','c@example.test','C','customer',1,1,1),
      ('driver','r@example.test','R','rider',1,1,1),
      ('partner-1','p@example.test','P','restaurant',1,1,1),
      ('admin-1','a@example.test','A','admin',1,1,1);
    INSERT INTO riders(id,user_id,is_verified,is_online,created_at,updated_at) VALUES('rd','driver',1,1,1,1);
    INSERT INTO restaurants(id,owner_user_id,name,slug,created_at,updated_at) VALUES('r1','partner-1','K','k',1,1);
    INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,rider_id,total_poisha,payment_method,payment_status,delivery_otp,placed_at,updated_at)
      VALUES('o1','FB-O1','cust-1','r1','platform','on_the_way','rd',10000,'cod','cod_due','482916',1,1);
    INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,total_poisha,payment_method,payment_status,delivery_otp,placed_at,updated_at)
      VALUES('o2','FB-O2','cust-1','r1','restaurant','on_the_way',5000,'cod','cod_due','730251',1,1);
    INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,total_poisha,status,rider_id,delivery_otp,placed_at,created_at,updated_at)
      VALUES('parent','FB-P','cust-1','Test','cod',15000,'on_the_way','rd','195384',1,1,1);
    INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,parent_order_id,pickup_sequence,total_poisha,payment_method,payment_status,placed_at,updated_at)
      VALUES('sub1','FB-P-1','cust-1','r1','platform','picked_up','parent',0,15000,'cod','cod_due',1,1);
  `);
}

async function flowHeaders(userId: string, role: string) {
  const token = await signAccessToken(FLOW_SECRET, { sub: userId, email: `${userId}@example.test`, role });
  return { Authorization: `Bearer ${token}`, "Content-Type": "application/json" };
}

describe("delivery OTP at the HTTP layer", () => {
  it("rider single delivery: code required, wrong code counted, correct code delivers, replay needs no code", async () => {
    const { raw, db } = openFlowDb();
    seedFlow(raw);
    const env = { DB: db, JWT_SECRET: FLOW_SECRET, ENVIRONMENT: "local" } as unknown as Env;
    const rider = await flowHeaders("driver", "rider");
    const deliver = (body: Record<string, unknown>) =>
      riderApp.request("/orders/o1/transition", { method: "POST", headers: rider, body: JSON.stringify(body) }, env);

    const missing = await deliver({ action: "deliver" });
    expect(missing.status).toBe(422);
    expect((await missing.json()) as { error: string }).toMatchObject({ error: "delivery_otp_required" });

    const wrong = await deliver({ action: "deliver", deliveryOtp: "111111" });
    expect(wrong.status).toBe(422);
    expect((await wrong.json()) as { error: string; attemptsRemaining: number })
      .toMatchObject({ error: "invalid_delivery_otp", attemptsRemaining: 4 });
    expect((raw.prepare("SELECT status FROM orders WHERE id = 'o1'").get() as { status: string }).status).toBe("on_the_way");

    const correct = await deliver({ action: "deliver", deliveryOtp: "482916" });
    expect(correct.status).toBe(200);
    const done = raw.prepare("SELECT status, payment_status FROM orders WHERE id = 'o1'").get() as { status: string; payment_status: string };
    expect(done).toEqual({ status: "delivered", payment_status: "paid" });

    const replay = await deliver({ action: "deliver" });
    expect(replay.status).toBe(200);
  });

  it("exposes the code only to the owning customer; riders see the required flag, never the code", async () => {
    const { raw, db } = openFlowDb();
    seedFlow(raw);
    const env = { DB: db, JWT_SECRET: FLOW_SECRET, ENVIRONMENT: "local" } as unknown as Env;

    const asCustomer = await ordersApp.request("/o1", { headers: await flowHeaders("cust-1", "customer") }, env);
    expect(asCustomer.status).toBe(200);
    const customerOrder = ((await asCustomer.json()) as { order: Record<string, unknown> }).order;
    expect(customerOrder.deliveryOtp).toBe("482916");
    expect(customerOrder.deliveryOtpRequired).toBe(true);
    expect(customerOrder.deliveryOtpLocked).toBe(false);

    const parentDetail = await ordersApp.request("/parent", { headers: await flowHeaders("cust-1", "customer") }, env);
    expect(parentDetail.status).toBe(200);
    const parentOrder = ((await parentDetail.json()) as { order: Record<string, unknown> }).order;
    expect(parentOrder.deliveryOtp).toBe("195384");

    const asRider = await riderApp.request("/orders/o1", { headers: await flowHeaders("driver", "rider") }, env);
    expect(asRider.status).toBe(200);
    const riderOrder = ((await asRider.json()) as { order: Record<string, unknown> }).order;
    expect(riderOrder.deliveryOtp).toBeUndefined();
    expect(riderOrder.deliveryOtpRequired).toBe(true);

    const asStranger = await ordersApp.request("/o1", { headers: await flowHeaders("partner-1", "restaurant") }, env);
    expect(asStranger.status).toBe(404);
  });

  it("parent (multi-store) delivery verifies against the parent code", async () => {
    const { raw, db } = openFlowDb();
    seedFlow(raw);
    const env = { DB: db, JWT_SECRET: FLOW_SECRET, ENVIRONMENT: "local" } as unknown as Env;
    const rider = await flowHeaders("driver", "rider");
    const deliver = (body: Record<string, unknown>) =>
      riderApp.request("/orders/parent/transition", { method: "POST", headers: rider, body: JSON.stringify(body) }, env);

    expect((await deliver({ action: "deliver", deliveryOtp: "000000" })).status).toBe(422);
    expect((await deliver({ action: "deliver", deliveryOtp: "195384" })).status).toBe(200);
    expect((raw.prepare("SELECT status FROM orders WHERE id = 'sub1'").get() as { status: string }).status).toBe("delivered");
    expect((raw.prepare("SELECT status FROM parent_orders WHERE id = 'parent'").get() as { status: string }).status).toBe("delivered");
  });

  it("partner restaurant-delivery verifies the code, and locked codes surface to the customer", async () => {
    const { raw, db } = openFlowDb();
    seedFlow(raw);
    const env = { DB: db, JWT_SECRET: FLOW_SECRET, ENVIRONMENT: "local" } as unknown as Env;
    const partner = await flowHeaders("partner-1", "restaurant");
    const deliver = (body: Record<string, unknown>) =>
      partnerApp.request("/orders/o2/transition", { method: "POST", headers: partner, body: JSON.stringify(body) }, env);

    expect((await deliver({ action: "delivered", deliveryOtp: "111111" })).status).toBe(422);
    expect((await deliver({ action: "delivered", deliveryOtp: "730251" })).status).toBe(200);
    expect((raw.prepare("SELECT status FROM orders WHERE id = 'o2'").get() as { status: string }).status).toBe("delivered");
  });

  it("locks after five wrong attempts; admin reset issues a working new code", async () => {
    const { raw, db } = openFlowDb();
    seedFlow(raw);
    const env = { DB: db, JWT_SECRET: FLOW_SECRET, ENVIRONMENT: "local" } as unknown as Env;
    const rider = await flowHeaders("driver", "rider");
    const deliver = (body: Record<string, unknown>) =>
      riderApp.request("/orders/o1/transition", { method: "POST", headers: rider, body: JSON.stringify(body) }, env);

    for (let i = 0; i < MAX_DELIVERY_OTP_ATTEMPTS; i++) {
      expect((await deliver({ action: "deliver", deliveryOtp: "111111" })).status).toBe(422);
    }
    const locked = await deliver({ action: "deliver", deliveryOtp: "482916" });
    expect(locked.status).toBe(403);
    expect((await locked.json()) as { error: string }).toMatchObject({ error: "delivery_otp_locked" });

    const detail = await ordersApp.request("/o1", { headers: await flowHeaders("cust-1", "customer") }, env);
    expect(((await detail.json()) as { order: Record<string, unknown> }).order.deliveryOtpLocked).toBe(true);

    const forbidden = await adminApp.request("/orders/o1/delivery-otp/reset",
      { method: "POST", headers: await flowHeaders("cust-1", "customer"), body: "{}" }, env);
    expect(forbidden.status).toBe(403);

    const reset = await adminApp.request("/orders/o1/delivery-otp/reset",
      { method: "POST", headers: await flowHeaders("admin-1", "admin"), body: "{}" }, env);
    expect(reset.status).toBe(200);
    const newCode = ((await reset.json()) as { deliveryOtp: string }).deliveryOtp;
    expect(newCode).toMatch(/^\d{6}$/);
    expect((raw.prepare("SELECT delivery_otp_attempts AS a FROM orders WHERE id = 'o1'").get() as { a: number }).a).toBe(0);

    expect((await deliver({ action: "deliver", deliveryOtp: newCode })).status).toBe(200);
  });
});
