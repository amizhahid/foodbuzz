import { describe, expect, it } from "vitest";
import type { DatabaseSync } from "node:sqlite";
import { createRequire } from "node:module";
import { readdirSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import type { Env } from "../src/env";
import { signAccessToken } from "../src/lib/jwt";
import loyaltyApp from "../src/routes/loyalty";
import ordersApp from "../src/routes/orders";
import adminApp from "../src/routes/admin";
import {
  computeMembershipApplication,
  planRowToMembershipPlan,
  type MembershipPlanRow,
} from "../src/lib/membership";

/**
 * Test 25 membership engine coverage on real SQLite (full migration chain):
 * pure benefit math (caps, stacking, limits), subscribe voucher grants,
 * /me membership state, birthday claim idempotency, admin plan controls,
 * and quote/order integration proving discounts are server-computed and
 * usage-limited. In-memory disposable DBs only.
 */
const { DatabaseSync: NodeSqliteDatabaseSync } = createRequire(import.meta.url)("node:sqlite") as {
  DatabaseSync: new (path: string) => DatabaseSync;
};
const MIGRATIONS_DIR = join(dirname(fileURLToPath(import.meta.url)), "..", "migrations");
const SECRET = "membership-test-secret";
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
        try { raw.exec("ROLLBACK"); } catch { /* preserve original */ }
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

function seedUser(raw: DatabaseSync, id = "cust-1", role = "customer"): void {
  raw.prepare(
    "INSERT INTO users (id, email, display_name, role, is_active, created_at, updated_at) VALUES (?, ?, ?, ?, 1, ?, ?)",
  ).run(id, `${id}@example.test`, id, role, NOW, NOW);
}

function seedWalletCredit(raw: DatabaseSync, userId: string, amountPoisha: number): void {
  raw.prepare(
    "INSERT INTO wallet_ledger (id, user_id, kind, amount_poisha, source_key, created_at) VALUES (?, ?, 'manual_adjustment', ?, ?, ?)",
  ).run(`seed-${userId}`, userId, amountPoisha, `seed-${userId}`, NOW - DAY);
}

function count(raw: DatabaseSync, table: string, where = "1 = 1"): number {
  const row = raw.prepare(`SELECT COUNT(*) AS n FROM ${table} WHERE ${where}`).get() as { n: number };
  return Number(row.n);
}

function planFixture(overrides: Partial<MembershipPlanRow> = {}): MembershipPlanRow {
  return {
    id: "plan-plus", name: "FoodBuzz Plus", pricePoisha: 19900, durationDays: 30,
    earnMultiplierX100: 150, freeDeliveryWaived: false,
    restaurantDiscountPct: 5, restaurantDiscountCapPoisha: 5000, restaurantMinOrderPoisha: 0,
    groceryDiscountPct: 3, groceryDiscountCapPoisha: 3000,
    deliveryDiscountCount: 3, deliveryDiscountCapPoisha: 6000,
    monthlyVoucherCount: 2, voucherValuePoisha: 5000, voucherMinOrderPoisha: 30000,
    birthdayRewardPoints: 100, prioritySupport: false, memberDealsEnabled: true, earlyAccessEnabled: true,
    ...overrides,
  };
}

const biz = (restaurantId: string, subtotalPoisha: number, businessType = "restaurant", memberDiscountEnabled = true) => ({
  restaurantId, businessType, subtotalPoisha, memberDiscountEnabled,
});

describe("membership pure engine", () => {
  it("applies restaurant % with cap and participation gating", () => {
    const plan = planFixture();
    const applied = computeMembershipApplication({
      plan, businesses: [biz("r1", 200_000)], deliveryFeePoisha: 6000, feeWaivedPoisha: 0,
      hasPromo: false, deliveryUsedCount: 0, voucher: null,
    });
    expect(applied.ok).toBe(true);
    if (applied.ok) {
      // 5% of ৳2000 = ৳100 raw, capped at ৳50.
      expect(applied.application.restaurantDiscountPoisha).toBe(5000);
      expect(applied.application.deliveryDiscountPoisha).toBe(6000);
      expect(applied.application.deliverySlot).toBe(1);
    }
    const notParticipating = computeMembershipApplication({
      plan, businesses: [biz("r1", 200_000, "restaurant", false)], deliveryFeePoisha: 6000,
      feeWaivedPoisha: 0, hasPromo: false, deliveryUsedCount: 0, voucher: null,
    });
    expect(notParticipating.ok && notParticipating.application.restaurantDiscountPoisha).toBe(0);
  });

  it("enforces restaurant minimum order and grocery tier separately", () => {
    const plan = planFixture({ restaurantMinOrderPoisha: 50000 });
    const belowMin = computeMembershipApplication({
      plan, businesses: [biz("r1", 40_000)], deliveryFeePoisha: 0, feeWaivedPoisha: 0,
      hasPromo: false, deliveryUsedCount: 0, voucher: null,
    });
    expect(belowMin.ok && belowMin.application.restaurantDiscountPoisha).toBe(0);
    const grocery = computeMembershipApplication({
      plan: planFixture(), businesses: [biz("g1", 100_000, "grocery")], deliveryFeePoisha: 0,
      feeWaivedPoisha: 0, hasPromo: false, deliveryUsedCount: 0, voucher: null,
    });
    expect(grocery.ok && grocery.application.groceryDiscountPoisha).toBe(3000); // 3% of ৳1000 = ৳30 = cap
  });

  it("promo suppresses item tier; voucher+promo conflicts; voucher tiers are exclusive", () => {
    const plan = planFixture();
    const withPromo = computeMembershipApplication({
      plan, businesses: [biz("r1", 100_000)], deliveryFeePoisha: 6000, feeWaivedPoisha: 0,
      hasPromo: true, deliveryUsedCount: 0, voucher: null,
    });
    expect(withPromo.ok && withPromo.application.itemDiscountTotalPoisha).toBe(0);
    // Delivery tier still applies alongside an item promo.
    expect(withPromo.ok && withPromo.application.deliveryDiscountPoisha).toBe(6000);

    const voucherClash = computeMembershipApplication({
      plan, businesses: [biz("r1", 100_000)], deliveryFeePoisha: 0, feeWaivedPoisha: 0,
      hasPromo: true, deliveryUsedCount: 0, voucher: { id: "v1", valuePoisha: 5000, minOrderPoisha: 0 },
    });
    expect(voucherClash.ok).toBe(false);
    if (!voucherClash.ok) expect(voucherClash.error).toBe("voucher_promo_conflict");

    const voucherOnly = computeMembershipApplication({
      plan, businesses: [biz("r1", 100_000)], deliveryFeePoisha: 0, feeWaivedPoisha: 0,
      hasPromo: false, deliveryUsedCount: 0, voucher: { id: "v1", valuePoisha: 5000, minOrderPoisha: 30000 },
    });
    expect(voucherOnly.ok && voucherOnly.application.voucherDiscountPoisha).toBe(5000);
    expect(voucherOnly.ok && voucherOnly.application.restaurantDiscountPoisha).toBe(0);
  });

  it("delivery allowance exhausts at the period limit and respects waived fees", () => {
    const plan = planFixture();
    const exhausted = computeMembershipApplication({
      plan, businesses: [biz("r1", 100_000)], deliveryFeePoisha: 6000, feeWaivedPoisha: 0,
      hasPromo: false, deliveryUsedCount: 3, voucher: null,
    });
    expect(exhausted.ok && exhausted.application.deliveryDiscountPoisha).toBe(0);
    expect(exhausted.ok && exhausted.application.deliverySlot).toBeNull();
    const waived = computeMembershipApplication({
      plan, businesses: [biz("r1", 100_000)], deliveryFeePoisha: 6000, feeWaivedPoisha: 6000,
      hasPromo: true, deliveryUsedCount: 0, voucher: null,
    });
    expect(waived.ok && waived.application.deliveryDiscountPoisha).toBe(0);
    const partialFee = computeMembershipApplication({
      plan, businesses: [biz("r1", 100_000)], deliveryFeePoisha: 9000, feeWaivedPoisha: 0,
      hasPromo: false, deliveryUsedCount: 2, voucher: null,
    });
    expect(partialFee.ok && partialFee.application.deliveryDiscountPoisha).toBe(6000); // cap
    expect(partialFee.ok && partialFee.application.deliverySlot).toBe(3);
    expect(partialFee.ok && partialFee.application.deliveryUsesRemaining).toBe(0);
  });

  it("seeded plans carry the launched entitlements (migration 0033)", () => {
    const { raw } = openSqlite();
    const plus = planRowToMembershipPlan(
      raw.prepare("SELECT * FROM subscription_plans WHERE id = 'plan-plus'").get() as never,
    );
    expect(plus.pricePoisha).toBe(19900);
    expect(plus.restaurantDiscountPct).toBe(5);
    expect(plus.deliveryDiscountCount).toBe(3);
    expect(plus.monthlyVoucherCount).toBe(2);
    expect(plus.birthdayRewardPoints).toBe(100);
    const pro = planRowToMembershipPlan(
      raw.prepare("SELECT * FROM subscription_plans WHERE id = 'plan-pro'").get() as never,
    );
    expect(pro.pricePoisha).toBe(49900);
    expect(pro.restaurantDiscountPct).toBe(10);
    expect(pro.deliveryDiscountCount).toBe(10);
    expect(pro.monthlyVoucherCount).toBe(4);
    expect(pro.prioritySupport).toBe(true);
    expect(pro.birthdayRewardPoints).toBe(250);
  });
});

describe("membership routes (real SQLite)", () => {
  it("subscribe grants vouchers atomically; /me exposes membership; birthday claims once", async () => {
    const { raw, db } = openSqlite();
    seedUser(raw);
    seedWalletCredit(raw, "cust-1", 200_000);
    const headers = await authHeaders();
    const sub = await loyaltyApp.request("/subscribe", {
      method: "POST", headers,
      body: JSON.stringify({ planId: "plan-pro", idempotencyKey: "membership-sub-0001" }),
    }, envFor(db));
    expect(sub.status).toBe(201);
    expect(count(raw, "membership_vouchers", "user_id = 'cust-1'")).toBe(4);
    expect(count(raw, "membership_vouchers", "status = 'available' AND value_poisha = 7500")).toBe(4);

    const meRes = await loyaltyApp.request("/me", { headers }, envFor(db));
    expect(meRes.status).toBe(200);
    const me = (await meRes.json()) as {
      membership: {
        planName: string; deliveryDiscountsTotal: number; deliveryDiscountsUsed: number;
        birthdayClaimedThisYear: boolean; vouchers: { code: string; status: string }[];
      };
      plans: { id: string; benefits: { restaurantDiscountPct: number } }[];
    };
    expect(me.membership.planName).toBe("FoodBuzz Pro");
    expect(me.membership.deliveryDiscountsTotal).toBe(10);
    expect(me.membership.deliveryDiscountsUsed).toBe(0);
    expect(me.membership.birthdayClaimedThisYear).toBe(false);
    expect(me.membership.vouchers).toHaveLength(4);
    expect(me.membership.vouchers[0].code).toMatch(/^FBPRO-/);
    expect(me.plans.find((p) => p.id === "plan-plus")?.benefits.restaurantDiscountPct).toBe(5);

    const claim = await loyaltyApp.request("/birthday/claim", {
      method: "POST", headers,
      body: JSON.stringify({ idempotencyKey: "birthday-claim-0001" }),
    }, envFor(db));
    expect(claim.status).toBe(201);
    expect(await claim.json()).toMatchObject({ claimed: true, pointsAwarded: 250 });

    // Second claim (new key) replays the same award without crediting again.
    const again = await loyaltyApp.request("/birthday/claim", {
      method: "POST", headers,
      body: JSON.stringify({ idempotencyKey: "birthday-claim-0002" }),
    }, envFor(db));
    expect(again.status).toBe(200);
    expect(await again.json()).toMatchObject({ alreadyClaimed: true, pointsAwarded: 250 });
    const earned = raw.prepare(
      "SELECT COALESCE(SUM(points),0) AS s FROM loyalty_ledger WHERE user_id='cust-1' AND kind='earn'",
    ).get() as { s: number };
    expect(Number(earned.s)).toBe(250);

    // No active membership -> cannot claim.
    seedUser(raw, "cust-2");
    const noSub = await loyaltyApp.request("/birthday/claim", {
      method: "POST",
      headers: await authHeaders("cust-2"),
      body: JSON.stringify({ idempotencyKey: "birthday-claim-0003" }),
    }, envFor(db));
    expect(noSub.status).toBe(409);
    expect(await noSub.json()).toEqual({ error: "no_active_membership" });
  });

  it("admin can update plan benefits with range validation; non-admin cannot", async () => {
    const { raw, db } = openSqlite();
    seedUser(raw, "admin-1", "admin");
    seedUser(raw);
    const adminHeaders = await authHeaders("admin-1", "admin");
    const ok = await adminApp.request("/subscription-plans/plan-plus", {
      method: "PATCH", headers: adminHeaders,
      body: JSON.stringify({ restaurantDiscountPct: 7, deliveryDiscountCapPoisha: 7000, prioritySupport: true }),
    }, envFor(db));
    expect(ok.status).toBe(200);
    const row = raw.prepare(
      "SELECT restaurant_discount_pct AS pct, delivery_discount_cap_poisha AS cap, priority_support AS ps FROM subscription_plans WHERE id='plan-plus'",
    ).get() as { pct: number; cap: number; ps: number };
    expect(row).toEqual({ pct: 7, cap: 7000, ps: 1 });

    const bad = await adminApp.request("/subscription-plans/plan-plus", {
      method: "PATCH", headers: adminHeaders,
      body: JSON.stringify({ restaurantDiscountPct: 99 }),
    }, envFor(db));
    expect(bad.status).toBe(400);

    const forbidden = await adminApp.request("/subscription-plans/plan-plus", {
      method: "PATCH", headers: await authHeaders("cust-1"),
      body: JSON.stringify({ restaurantDiscountPct: 7 }),
    }, envFor(db));
    expect(forbidden.status).toBe(403);

    seedUser(raw, "owner-1", "restaurant");
    raw.prepare(
      "INSERT INTO restaurants (id, owner_user_id, name, slug, created_at, updated_at) VALUES ('r9', 'owner-1', 'K9', 'k9', ?, ?)",
    ).run(NOW, NOW);
    const toggle = await adminApp.request("/restaurants/r9/member-discount", {
      method: "PATCH", headers: adminHeaders,
      body: JSON.stringify({ enabled: true }),
    }, envFor(db));
    expect(toggle.status).toBe(200);
    const flag = raw.prepare("SELECT member_discount_enabled AS f FROM restaurants WHERE id='r9'").get() as { f: number };
    expect(Number(flag.f)).toBe(1);
  });
});

// ── Quote + order integration ───────────────────────────────────────────────

function seedCheckoutScene(raw: DatabaseSync): void {
  seedUser(raw);
  // Wallet reservation + debit backing the seeded subscription (0030 trigger
  // requires an active subscription to have a matching wallet debit).
  seedWalletCredit(raw, "cust-1", 100_000);
  raw.prepare(
    "INSERT INTO wallet_ledger (id, user_id, kind, amount_poisha, source_key, created_at) VALUES ('seed-res', 'cust-1', 'reservation', 19900, 'wallet-reservation:subscription:seed-sub-key', ?)",
  ).run(NOW - DAY);
  raw.prepare(
    "INSERT INTO wallet_ledger (id, user_id, kind, amount_poisha, source_key, reservation_id, created_at) VALUES ('seed-deb', 'cust-1', 'debit', 19900, 'debit:seed-res', 'seed-res', ?)",
  ).run(NOW - DAY);
  raw.prepare(
    "INSERT INTO user_subscriptions (id, user_id, plan_id, status, starts_at, ends_at, purchase_key, created_at, updated_at) VALUES ('sub-1', 'cust-1', 'plan-plus', 'active', ?, ?, 'seed-sub-key', ?, ?)",
  ).run(NOW - DAY, NOW + 29 * DAY, NOW - DAY, NOW - DAY);
  raw.prepare(
    "INSERT INTO delivery_zones (id, name, polygon_json, fee_base_poisha, fee_per_km_poisha, is_active, created_at) VALUES ('z1', 'City', '[]', 6000, 0, 1, ?)",
  ).run(NOW);
  raw.prepare(
    "INSERT INTO restaurants (id, owner_user_id, name, slug, lat, lng, member_discount_enabled, created_at, updated_at) VALUES ('r1', NULL, 'City Kitchen', 'city-kitchen', 23.81, 90.41, 1, ?, ?)",
  ).run(NOW, NOW);
  raw.prepare(
    "INSERT INTO menu_items (id, restaurant_id, name, price_poisha, created_at, updated_at) VALUES ('mi1', 'r1', 'Kacchi', 100000, ?, ?)",
  ).run(NOW, NOW);
  raw.prepare(
    "INSERT INTO addresses (id, user_id, address_text, lat, lng, created_at) VALUES ('addr-1', 'cust-1', 'House 1, Dhaka', 23.82, 90.42, ?)",
  ).run(NOW);
}

function seedCart(raw: DatabaseSync, cartId = "cart-1"): void {
  raw.prepare("DELETE FROM cart_items WHERE cart_id = ?").run(cartId);
  raw.prepare("INSERT OR IGNORE INTO carts (id, user_id, restaurant_id, created_at, updated_at) VALUES (?, 'cust-1', 'r1', ?, ?)")
    .run(cartId, NOW, NOW);
  raw.prepare("UPDATE carts SET restaurant_id = 'r1', promo_id = NULL WHERE id = ?").run(cartId);
  raw.prepare(
    "INSERT INTO cart_items (id, cart_id, menu_item_id, qty, modifiers_json, unit_price_poisha, created_at) VALUES ('ci1', ?, 'mi1', 1, '[]', 100000, ?)",
  ).run(cartId, NOW);
}

describe("membership quote + order integration (real SQLite)", () => {
  it("guest delivery preview uses public pricing without saved addresses or membership", async () => {
    const { raw, db } = openSqlite();
    seedCheckoutScene(raw);
    const preview = (body: object) => ordersApp.request("/guest-fee", {
      method: "POST", body: JSON.stringify(body),
    }, envFor(db));
    expect((await preview({ ids:["r1"], addressId:"addr-1" })).status).toBe(400);
    const result = await preview({ids:["r1"],lat:23.82,lng:90.42,deliveryFeePoisha:0});
    expect(await result.json()).toEqual({deliveryFeePoisha:6000});
    expect(count(raw, "carts", "1=1")).toBe(0);
  });
  it("quote previews membership discounts; order consumes delivery allowance and voucher exactly once", async () => {
    const { raw, db } = openSqlite();
    seedCheckoutScene(raw);
    seedCart(raw);
    const headers = await authHeaders();

    // Lazy voucher grant via /me (sub was seeded directly, pre-grant era).
    const meRes = await loyaltyApp.request("/me", { headers }, envFor(db));
    expect(meRes.status).toBe(200);
    expect(count(raw, "membership_vouchers", "user_id = 'cust-1'")).toBe(2);
    const voucher = raw.prepare(
      "SELECT code FROM membership_vouchers WHERE user_id='cust-1' ORDER BY grant_index LIMIT 1",
    ).get() as { code: string };

    const quoteRes = await ordersApp.request("/quote", {
      method: "POST", headers,
      body: JSON.stringify({ addressId: "addr-1" }),
    }, envFor(db));
    expect(quoteRes.status).toBe(200);
    const quote = (await quoteRes.json()) as {
      discountPoisha: number; totalPoisha: number;
      membershipPreview: { restaurantDiscountPoisha: number; deliveryDiscountPoisha: number; planName: string } | null;
    };
    expect(quote.membershipPreview?.planName).toBe("FoodBuzz Plus");
    expect(quote.membershipPreview?.restaurantDiscountPoisha).toBe(5000); // 5% of ৳1000
    expect(quote.membershipPreview?.deliveryDiscountPoisha).toBe(6000); // fee ৳60 within cap
    expect(quote.discountPoisha).toBe(11000);
    expect(quote.totalPoisha).toBe(100000 - 5000 + 6000 - 6000);

    // Tamper-resistance: client-sent totals are ignored by order creation.
    const orderRes = await ordersApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({
        paymentMethod: "cod", customerPhone: "01812345678", addressId: "addr-1",
        totalPoisha: 1, discountPoisha: 99999999, membershipVoucherCode: voucher.code,
      }),
    }, envFor(db));
    expect(orderRes.status).toBe(201);
    // Legacy single-vendor path persists one orders row (no parent).
    const parent = raw.prepare(
      "SELECT discount_poisha, total_poisha FROM orders WHERE user_id='cust-1'",
    ).get() as { discount_poisha: number; total_poisha: number };
    // Voucher tier (৳50) replaces membership %; delivery discount still applies.
    expect(Number(parent.discount_poisha)).toBe(5000 + 6000);
    expect(Number(parent.total_poisha)).toBe(100000 - 5000 + 6000 - 6000);
    expect(count(raw, "membership_benefit_usage", "kind = 'voucher_use'")).toBe(1);
    expect(count(raw, "membership_benefit_usage", "kind = 'delivery_discount' AND slot = 1")).toBe(1);
    const voucherStatus = raw.prepare(
      "SELECT status FROM membership_vouchers WHERE code = ?",
    ).get(voucher.code) as { status: string };
    expect(voucherStatus.status).toBe("used");

    // Reusing the consumed voucher is rejected before any new order batch.
    seedCart(raw);
    const reuse = await ordersApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({
        paymentMethod: "cod", customerPhone: "01812345678", addressId: "addr-1",
        membershipVoucherCode: voucher.code,
      }),
    }, envFor(db));
    expect(reuse.status).toBe(409);
    expect(await reuse.json()).toEqual({ error: "voucher_already_used" });
    expect(count(raw, "orders", "user_id = 'cust-1'")).toBe(1);
  });

  it("multi-vendor quote discounts only participating businesses", async () => {
    const { raw, db } = openSqlite();
    seedCheckoutScene(raw);
    // Second, NON-participating restaurant in the same cart.
    raw.prepare(
      "INSERT INTO restaurants (id, owner_user_id, name, slug, lat, lng, member_discount_enabled, created_at, updated_at) VALUES ('r2', NULL, 'City Burger', 'city-burger', 23.83, 90.43, 0, ?, ?)",
    ).run(NOW, NOW);
    raw.prepare(
      "INSERT INTO menu_items (id, restaurant_id, name, price_poisha, created_at, updated_at) VALUES ('mi2', 'r2', 'Burger', 50000, ?, ?)",
    ).run(NOW, NOW);
    seedCart(raw);
    raw.prepare(
      "INSERT INTO cart_items (id, cart_id, menu_item_id, qty, modifiers_json, unit_price_poisha, created_at) VALUES ('ci2', 'cart-1', 'mi2', 1, '[]', 50000, ?)",
    ).run(NOW);
    const headers = await authHeaders();
    const quoteRes = await ordersApp.request("/quote", {
      method: "POST", headers,
      body: JSON.stringify({ addressId: "addr-1" }),
    }, envFor(db));
    expect(quoteRes.status).toBe(200);
    const quote = (await quoteRes.json()) as {
      subtotalPoisha: number; discountPoisha: number; deliveryFeePoisha: number; totalPoisha: number;
      membershipPreview: { restaurantDiscountPoisha: number; deliveryDiscountPoisha: number } | null;
    };
    expect(quote.subtotalPoisha).toBe(150000);
    // 5% only on the participating restaurant's ৳1000 (cap ৳50); the
    // non-participating ৳500 earns no membership discount.
    expect(quote.membershipPreview?.restaurantDiscountPoisha).toBe(5000);
    const expectedDeliveryDiscount = Math.min(quote.deliveryFeePoisha, 6000);
    expect(quote.membershipPreview?.deliveryDiscountPoisha).toBe(expectedDeliveryDiscount);
    expect(quote.discountPoisha).toBe(5000 + expectedDeliveryDiscount);
    expect(quote.totalPoisha).toBe(150000 - 5000 + quote.deliveryFeePoisha - expectedDeliveryDiscount);
  });

  it("delivery allowance exhausts after the period limit across orders", async () => {
    const { raw, db } = openSqlite();
    seedCheckoutScene(raw);
    const headers = await authHeaders();
    for (let i = 0; i < 3; i++) {
      seedCart(raw);
      const res = await ordersApp.request("/", {
        method: "POST", headers,
        body: JSON.stringify({ paymentMethod: "cod", customerPhone: "01812345678", addressId: "addr-1" }),
      }, envFor(db));
      expect(res.status).toBe(201);
    }
    expect(count(raw, "membership_benefit_usage", "kind = 'delivery_discount'")).toBe(3);

    seedCart(raw);
    const quoteRes = await ordersApp.request("/quote", {
      method: "POST", headers,
      body: JSON.stringify({ addressId: "addr-1" }),
    }, envFor(db));
    const quote = (await quoteRes.json()) as { membershipPreview: { deliveryDiscountPoisha: number } | null };
    expect(quote.membershipPreview?.deliveryDiscountPoisha).toBe(0);

    const fourth = await ordersApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ paymentMethod: "cod", customerPhone: "01812345678", addressId: "addr-1" }),
    }, envFor(db));
    expect(fourth.status).toBe(201);
    expect(count(raw, "membership_benefit_usage", "kind = 'delivery_discount'")).toBe(3);
  });
});
