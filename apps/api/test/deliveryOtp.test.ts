import { createRequire } from "node:module";
import { describe, expect, it } from "vitest";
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
