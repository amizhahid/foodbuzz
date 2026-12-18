import { describe, expect, it } from "vitest";
import {
  DEFAULT_STUCK_THRESHOLDS_MS,
  expireAllStaleOffers,
  listStuckOrders,
  runMaintenanceCron,
} from "../src/lib/cron";
import { signAccessToken } from "../src/lib/jwt";
import worker from "../src/index";

/**
 * Minimal in-memory D1 fake for the cron queries. It implements the SQL
 * semantics cron.ts relies on (status IN (...), parent_order_id IS NULL,
 * and the rider-offer expiry UPDATE) instead of returning canned answers,
 * so a behaviour change in cron.ts shows up here.
 */
interface OfferRow {
  id: string;
  status: string;
  expires_at: number;
  responded_at: number | null;
  updated_at: number;
}

interface OrderRow {
  id: string;
  status: string;
  delivery_type: string;
  placed_at: number;
  updated_at: number | null;
  parent_order_id: string | null;
}

interface ParentRow {
  id: string;
  status: string;
  placed_at: number;
  updated_at: number | null;
}

function statusesIn(sql: string): string[] | null {
  const match = sql.match(/status\s+IN\s*\(([^)]*)\)/i);
  if (!match) return null;
  return [...match[1].matchAll(/'([^']*)'/g)].map((m) => m[1]);
}

class FakeStatement {
  private binds: unknown[] = [];

  constructor(
    private db: FakeDb,
    private sql: string,
  ) {}

  bind(...values: unknown[]): this {
    this.binds = values;
    return this;
  }

  async run(): Promise<{ meta: { changes: number } }> {
    if (/UPDATE\s+rider_assignment_offers/i.test(this.sql)) {
      const [respondedAt, updatedAt, cutoff] = this.binds as number[];
      let changes = 0;
      for (const offer of this.db.offers) {
        if (offer.status === "offered" && offer.expires_at <= cutoff) {
          offer.status = "expired";
          offer.responded_at = respondedAt;
          offer.updated_at = updatedAt;
          changes++;
        }
      }
      return { meta: { changes } };
    }
    throw new Error(`FakeDb: unsupported run() SQL: ${this.sql}`);
  }

  async all<T = unknown>(): Promise<{ results: T[]; success: boolean; meta: Record<string, unknown> }> {
    const sql = this.sql;
    const statuses = statusesIn(sql);
    let rows: Array<Record<string, unknown>>;
    if (/FROM\s+parent_orders\b/i.test(sql)) {
      rows = this.db.parents
        .filter((p) => !statuses || statuses.includes(p.status))
        .map((p) => ({ id: p.id, status: p.status, placed_at: p.placed_at, updated_at: p.updated_at }));
    } else if (/FROM\s+orders\b/i.test(sql)) {
      const singlesOnly = /parent_order_id\s+IS\s+NULL/i.test(sql);
      rows = this.db.orders
        .filter((o) => (!singlesOnly || o.parent_order_id === null) && (!statuses || statuses.includes(o.status)))
        .map((o) => ({
          id: o.id,
          status: o.status,
          delivery_type: o.delivery_type,
          placed_at: o.placed_at,
          updated_at: o.updated_at,
        }));
    } else {
      throw new Error(`FakeDb: unsupported all() SQL: ${sql}`);
    }
    return { results: rows as T[], success: true, meta: {} };
  }

  async first<T = unknown>(): Promise<T | null> {
    const { results } = await this.all<T>();
    return results[0] ?? null;
  }
}

class FakeDb {
  offers: OfferRow[] = [];
  orders: OrderRow[] = [];
  parents: ParentRow[] = [];

  prepare(sql: string): FakeStatement {
    return new FakeStatement(this, sql);
  }

  asD1(): D1Database {
    return this as unknown as D1Database;
  }
}

const MIN = 60_000;
const NOW = 1_700_000_000_000;

describe("DEFAULT_STUCK_THRESHOLDS_MS", () => {
  it("matches the agreed per-status thresholds", () => {
    expect(DEFAULT_STUCK_THRESHOLDS_MS).toEqual({
      placed: 10 * 60_000,
      accepted: 35 * 60_000,
      preparing: 35 * 60_000,
      ready: 15 * 60_000,
    });
  });
});

describe("expireAllStaleOffers", () => {
  it("expires only offered rows with expires_at <= now", async () => {
    const db = new FakeDb();
    db.offers = [
      { id: "o-past", status: "offered", expires_at: NOW - 1, responded_at: null, updated_at: 0 },
      { id: "o-at-now", status: "offered", expires_at: NOW, responded_at: null, updated_at: 0 },
      { id: "o-future", status: "offered", expires_at: NOW + MIN, responded_at: null, updated_at: 0 },
      { id: "o-accepted", status: "accepted", expires_at: NOW - MIN, responded_at: NOW - MIN, updated_at: NOW - MIN },
      { id: "o-declined", status: "declined", expires_at: NOW - MIN, responded_at: NOW - MIN, updated_at: NOW - MIN },
    ];

    expect(await expireAllStaleOffers(db.asD1(), NOW)).toBe(2);

    const byId = new Map(db.offers.map((o) => [o.id, o]));
    expect(byId.get("o-past")).toMatchObject({ status: "expired", responded_at: NOW, updated_at: NOW });
    expect(byId.get("o-at-now")).toMatchObject({ status: "expired", responded_at: NOW, updated_at: NOW });
    expect(byId.get("o-future")).toMatchObject({ status: "offered", responded_at: null, updated_at: 0 });
    expect(byId.get("o-accepted")?.status).toBe("accepted");
    expect(byId.get("o-declined")?.status).toBe("declined");

    // Idempotent: a second pass expires nothing more.
    expect(await expireAllStaleOffers(db.asD1(), NOW)).toBe(0);
  });
});

function seedStuckDb(): FakeDb {
  const db = new FakeDb();
  db.orders = [
    // Stuck singles.
    { id: "s-placed", status: "placed", delivery_type: "platform", placed_at: NOW - 30 * MIN, updated_at: NOW - 12 * MIN, parent_order_id: null },
    { id: "s-preparing", status: "preparing", delivery_type: "restaurant", placed_at: NOW - 90 * MIN, updated_at: NOW - 40 * MIN, parent_order_id: null },
    { id: "s-ready", status: "ready", delivery_type: "platform", placed_at: NOW - 60 * MIN, updated_at: NOW - 20 * MIN, parent_order_id: null },
    // NULL updated_at falls back to placed_at (COALESCE): preparing for 50m.
    { id: "s-null-updated", status: "preparing", delivery_type: "restaurant", placed_at: NOW - 50 * MIN, updated_at: null, parent_order_id: null },
    // Fresh: inside their thresholds.
    { id: "s-accepted-fresh", status: "accepted", delivery_type: "platform", placed_at: NOW - 20 * MIN, updated_at: NOW - 10 * MIN, parent_order_id: null },
    { id: "s-placed-fresh", status: "placed", delivery_type: "restaurant", placed_at: NOW - 5 * MIN, updated_at: NOW - 5 * MIN, parent_order_id: null },
    // Terminal / sub-order: never listed.
    { id: "s-delivered", status: "delivered", delivery_type: "platform", placed_at: NOW - 3 * 24 * 60 * MIN, updated_at: NOW - 3 * 24 * 60 * MIN, parent_order_id: null },
    { id: "s-sub", status: "placed", delivery_type: "platform", placed_at: NOW - 3 * 24 * 60 * MIN, updated_at: NOW - 3 * 24 * 60 * MIN, parent_order_id: "p-placed" },
  ];
  db.parents = [
    { id: "p-placed", status: "placed", placed_at: NOW - 40 * MIN, updated_at: NOW - 11 * MIN },
    { id: "p-ready-fresh", status: "ready", placed_at: NOW - 6 * MIN, updated_at: NOW - 5 * MIN },
    { id: "p-cancelled", status: "cancelled", placed_at: NOW - 3 * 24 * 60 * MIN, updated_at: NOW - 3 * 24 * 60 * MIN },
  ];
  return db;
}

describe("listStuckOrders", () => {
  it("detects stuck placed/preparing/ready across orders and parent_orders, oldest first", async () => {
    const items = await listStuckOrders(seedStuckDb().asD1(), NOW);

    expect(items.map((i) => i.id)).toEqual(["s-null-updated", "s-preparing", "s-ready", "s-placed", "p-placed"]);
    expect(items.map((i) => [i.kind, i.status, i.deliveryType, i.stuckMinutes])).toEqual([
      ["single", "preparing", "restaurant", 50],
      ["single", "preparing", "restaurant", 40],
      ["single", "ready", "platform", 20],
      ["single", "placed", "platform", 12],
      ["parent", "placed", "platform", 11],
    ]);
    const ready = items.find((i) => i.id === "s-ready");
    expect(ready).toMatchObject({ placedAt: NOW - 60 * MIN, updatedAt: NOW - 20 * MIN });
  });

  it("ignores fresh, terminal and sub-orders", async () => {
    const ids = (await listStuckOrders(seedStuckDb().asD1(), NOW)).map((i) => i.id);
    for (const excluded of ["s-accepted-fresh", "s-placed-fresh", "s-delivered", "s-sub", "p-ready-fresh", "p-cancelled"]) {
      expect(ids).not.toContain(excluded);
    }
  });
});

describe("runMaintenanceCron", () => {
  it("returns accurate summary counts and expires stale offers", async () => {
    const db = seedStuckDb();
    db.offers = [
      { id: "o-stale", status: "offered", expires_at: NOW - MIN, responded_at: null, updated_at: 0 },
      { id: "o-live", status: "offered", expires_at: NOW + MIN, responded_at: null, updated_at: 0 },
    ];

    const result = await runMaintenanceCron(db.asD1(), NOW);

    expect(result).toEqual({
      expiredOffersCount: 1,
      stuckOrdersCount: 5,
      platformStuckCount: 3,
      restaurantStuckCount: 2,
      checkedAt: NOW,
    });
    expect(db.offers.find((o) => o.id === "o-stale")?.status).toBe("expired");
    expect(db.offers.find((o) => o.id === "o-live")?.status).toBe("offered");
  });
});

/** Counting stub DB for worker-level wiring tests (scheduled handler, admin route). */
function stubWorkerDb(seedStuckSingle = false) {
  const prepared: string[] = [];
  let allCount = 0;
  const users = new Map<string, Record<string, unknown>>([
    ["admin-1", { id: "admin-1", email: "admin@example.com", display_name: "Admin", phone: null, role: "admin", is_active: 1, created_at: NOW }],
    ["cust-1", { id: "cust-1", email: "cust@example.com", display_name: "Customer", phone: null, role: "customer", is_active: 1, created_at: NOW }],
  ]);
  const stmt = {
    boundId: "",
    bind(id: string) {
      stmt.boundId = id;
      return stmt;
    },
    async run() {
      return { meta: { changes: 0 } };
    },
    async all() {
      allCount++;
      const sql = prepared[prepared.length - 1] ?? "";
      if (seedStuckSingle && /FROM\s+orders\b/i.test(sql) && !/FROM\s+parent_orders\b/i.test(sql)) {
        const now = Date.now();
        return {
          results: [
            { id: "route-stuck", status: "placed", delivery_type: "platform", placed_at: now - 60 * MIN, updated_at: now - 30 * MIN },
          ],
          success: true,
          meta: {},
        };
      }
      return { results: [], success: true, meta: {} };
    },
    async first() {
      return users.get(stmt.boundId) ?? null;
    },
  };
  const db = {
    prepare(sql: string) {
      prepared.push(sql);
      return stmt;
    },
  };
  return { db, prepared, allCount: () => allCount };
}

const workerCtx = () =>
  ({
    waitUntil() {},
    passThroughOnException() {},
  }) as unknown as ExecutionContext;

describe("scheduled handler wiring", () => {
  it("default export exposes fetch + scheduled, and scheduled runs the maintenance cron via waitUntil", async () => {
    expect(typeof worker.fetch).toBe("function");
    expect(typeof worker.scheduled).toBe("function");

    const { db, prepared } = stubWorkerDb();
    const waits: Array<Promise<unknown>> = [];
    const ctx = {
      waitUntil(p: Promise<unknown>) {
        waits.push(p);
      },
      passThroughOnException() {},
    } as unknown as ExecutionContext;
    worker.scheduled({} as ScheduledEvent, { DB: db } as unknown as Parameters<typeof worker.scheduled>[1], ctx);

    expect(waits).toHaveLength(1);
    await waits[0];
    expect(prepared.some((s) => s.includes("UPDATE rider_assignment_offers"))).toBe(true);
    expect(prepared.filter((s) => s.includes("FROM orders"))).toHaveLength(1);
    expect(prepared.filter((s) => s.includes("FROM parent_orders"))).toHaveLength(1);
  });
});

describe("GET /v1/admin/stuck-orders", () => {
  const SECRET = "cron-test-secret-at-least-32-characters";
  const envFor = (db: unknown) => ({ DB: db, JWT_SECRET: SECRET }) as unknown as Parameters<typeof worker.fetch>[1];

  it("rejects unauthenticated (401) and non-admin (403) callers", async () => {
    const { db } = stubWorkerDb();
    const anon = await worker.fetch(new Request("http://localhost/v1/admin/stuck-orders"), envFor(db), workerCtx());
    expect(anon.status).toBe(401);

    const custToken = await signAccessToken(SECRET, { sub: "cust-1", email: "cust@example.com", role: "customer" });
    const cust = await worker.fetch(
      new Request("http://localhost/v1/admin/stuck-orders", { headers: { Authorization: `Bearer ${custToken}` } }),
      envFor(db),
      workerCtx(),
    );
    expect(cust.status).toBe(403);
  });

  it("returns stuck items with count and checkedAt for an admin", async () => {
    const { db } = stubWorkerDb(true);
    const adminToken = await signAccessToken(SECRET, { sub: "admin-1", email: "admin@example.com", role: "admin" });
    const res = await worker.fetch(
      new Request("http://localhost/v1/admin/stuck-orders", { headers: { Authorization: `Bearer ${adminToken}` } }),
      envFor(db),
      workerCtx(),
    );
    expect(res.status).toBe(200);
    const body = (await res.json()) as { items: Array<Record<string, unknown>>; count: number; checkedAt: number };
    expect(body.count).toBe(1);
    expect(body.items[0]).toMatchObject({ kind: "single", id: "route-stuck", status: "placed", deliveryType: "platform" });
    expect(typeof body.checkedAt).toBe("number");
  });
});

// Item 5 hardening: threshold boundaries and statuses the original seed
// did not exercise (accepted-stuck, exact-threshold, in-transit, skew).
describe("listStuckOrders edge cases (Item 5)", () => {
  it("flags an accepted order stuck past 35m and one exactly at its threshold", async () => {
    const db = new FakeDb();
    db.orders = [
      { id: "acc-stuck", status: "accepted", delivery_type: "platform", placed_at: NOW - 90 * MIN, updated_at: NOW - 36 * MIN, parent_order_id: null },
      // Exactly at the placed threshold (10m): age == threshold counts as stuck.
      { id: "placed-edge", status: "placed", delivery_type: "restaurant", placed_at: NOW - 20 * MIN, updated_at: NOW - 10 * MIN, parent_order_id: null },
      // One minute under the accepted threshold: not stuck.
      { id: "acc-fresh", status: "accepted", delivery_type: "restaurant", placed_at: NOW - 50 * MIN, updated_at: NOW - 34 * MIN, parent_order_id: null },
    ];
    const items = await listStuckOrders(db.asD1(), NOW);
    expect(items.map((i) => i.id)).toEqual(["acc-stuck", "placed-edge"]);
    expect(items.map((i) => i.stuckMinutes)).toEqual([36, 10]);
  });

  it("never flags picked_up/on_the_way (in transit) or future timestamps (clock skew)", async () => {
    const db = new FakeDb();
    db.orders = [
      { id: "picked", status: "picked_up", delivery_type: "platform", placed_at: NOW - 5 * 60 * MIN, updated_at: NOW - 5 * 60 * MIN, parent_order_id: null },
      { id: "otw", status: "on_the_way", delivery_type: "platform", placed_at: NOW - 5 * 60 * MIN, updated_at: NOW - 5 * 60 * MIN, parent_order_id: null },
      { id: "future", status: "placed", delivery_type: "platform", placed_at: NOW - 60 * MIN, updated_at: NOW + 30 * MIN, parent_order_id: null },
    ];
    db.parents = [
      { id: "p-otw", status: "on_the_way", placed_at: NOW - 5 * 60 * MIN, updated_at: NOW - 5 * 60 * MIN },
    ];
    expect(await listStuckOrders(db.asD1(), NOW)).toEqual([]);
  });

  it("runMaintenanceCron on an empty DB reports all zeros", async () => {
    const result = await runMaintenanceCron(new FakeDb().asD1(), NOW);
    expect(result).toEqual({
      expiredOffersCount: 0,
      stuckOrdersCount: 0,
      platformStuckCount: 0,
      restaurantStuckCount: 0,
      checkedAt: NOW,
    });
  });
});
