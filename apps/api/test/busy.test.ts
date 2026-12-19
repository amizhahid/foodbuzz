import { describe, expect, it } from "vitest";
import {
  busyBoostMinutes,
  busyRemainingMinutes,
  effectiveEtaMinutes,
  isBusy,
  parseBusyModeBody,
  prepTimeWithBusyBoost,
} from "../src/lib/busy";
import { discoveryCacheMaxAgeSeconds, slimRestaurant } from "../src/routes/discovery";
import { signAccessToken } from "../src/lib/jwt";
import partnerApp from "../src/routes/partner";

const SECRET = "busy-test-secret";
const NOW = Date.now();
const MIN = 60_000;

type Row = Record<string, unknown>;

describe("busy helpers", () => {
  const busy = { eta_minutes: 35, busy_until: NOW + 60 * MIN, busy_boost_minutes: 15 };

  it("is busy only while busy_until is in the future (automatic resume)", () => {
    expect(isBusy(busy, NOW)).toBe(true);
    expect(isBusy({ ...busy, busy_until: NOW - 1 }, NOW)).toBe(false);
    expect(isBusy({ ...busy, busy_until: NOW }, NOW)).toBe(false);
    expect(isBusy({ eta_minutes: 35, busy_until: null }, NOW)).toBe(false);
    expect(isBusy(null, NOW)).toBe(false);
    expect(isBusy(undefined, NOW)).toBe(false);
  });

  it("boosts ETA and prep time only while busy", () => {
    expect(busyBoostMinutes(busy, NOW)).toBe(15);
    expect(effectiveEtaMinutes(busy, NOW)).toBe(50);
    expect(prepTimeWithBusyBoost(25, busy, NOW)).toBe(40);
    const expired = { ...busy, busy_until: NOW - MIN };
    expect(busyBoostMinutes(expired, NOW)).toBe(0);
    expect(effectiveEtaMinutes(expired, NOW)).toBe(35);
    expect(prepTimeWithBusyBoost(25, expired, NOW)).toBe(25);
  });

  it("falls back to +15 for invalid stored boost and keeps null ETA null", () => {
    expect(busyBoostMinutes({ busy_until: NOW + MIN, busy_boost_minutes: 999 }, NOW)).toBe(15);
    expect(busyBoostMinutes({ busy_until: NOW + MIN, busy_boost_minutes: null }, NOW)).toBe(15);
    expect(busyBoostMinutes({ busy_until: NOW + MIN, busy_boost_minutes: 30 }, NOW)).toBe(30);
    expect(effectiveEtaMinutes({ eta_minutes: null, busy_until: NOW + MIN }, NOW)).toBeNull();
  });

  it("reports remaining minutes and 0 after expiry", () => {
    expect(busyRemainingMinutes(busy, NOW)).toBe(60);
    expect(busyRemainingMinutes({ busy_until: NOW - MIN }, NOW)).toBe(0);
  });

  it("validates busy-mode request bodies with sane defaults", () => {
    expect(parseBusyModeBody({})).toEqual({ durationMinutes: 60, boostMinutes: 15 });
    expect(parseBusyModeBody({ durationMinutes: 30 })).toEqual({ durationMinutes: 30, boostMinutes: 15 });
    expect(parseBusyModeBody({ enabled: false })).toEqual({ clear: true });
    expect(parseBusyModeBody({ durationMinutes: 0 })).toEqual({ error: "valid_busy_duration_required" });
    expect(parseBusyModeBody({ durationMinutes: 999 })).toEqual({ error: "valid_busy_duration_required" });
    expect(parseBusyModeBody({ boostMinutes: 0 })).toEqual({ error: "valid_busy_boost_required" });
    expect(parseBusyModeBody({ durationMinutes: "60" })).toEqual({ error: "valid_busy_duration_required" });
  });

  it("slimRestaurant exposes the boosted ETA and isBusy while busy, plain ETA after expiry", () => {
    const row = {
      id: "r1", name: "Busy Kitchen", slug: "busy-kitchen", description: null, image_url: null,
      logo_image_id: null, cover_image_id: null, address_text: null, delivery_mode: "platform",
      rating_avg: 4.5, rating_count: 10, min_order_poisha: 0, eta_minutes: 35,
      busy_until: NOW + 30 * MIN, busy_boost_minutes: 15, lat: null, lng: null,
      opens_at: null, closes_at: null, business_type: "restaurant",
    };
    const during = slimRestaurant("https://api.example.com", row, null, null, null, NOW);
    expect(during.etaMinutes).toBe(50);
    expect(during.isBusy).toBe(true);
    expect(during.busyBoostMinutes).toBe(15);
    const after = slimRestaurant("https://api.example.com", { ...row, busy_until: NOW - MIN }, null, null, null, NOW);
    expect(after.etaMinutes).toBe(35);
    expect(after.isBusy).toBe(false);
    expect(after.busyBoostMinutes).toBe(0);
  });

  it("L1: discovery cache TTL is bounded by the nearest active busy window (or 60s)", () => {
    const base = {
      id: "r1", name: "Busy Kitchen", slug: "busy-kitchen", description: null, image_url: null,
      logo_image_id: null, cover_image_id: null, address_text: null, delivery_mode: "platform",
      rating_avg: 4.5, rating_count: 10, min_order_poisha: 0, eta_minutes: 35,
      busy_until: null as number | null, busy_boost_minutes: 15, lat: null, lng: null,
      opens_at: null, closes_at: null, business_type: "restaurant",
    };
    expect(discoveryCacheMaxAgeSeconds([base], NOW)).toBe(60);
    // Already-expired busy window must not shorten or corrupt the TTL.
    expect(discoveryCacheMaxAgeSeconds([{ ...base, busy_until: NOW - MIN }], NOW)).toBe(60);
    // Remaining busy duration caps the cache below 60s ...
    expect(discoveryCacheMaxAgeSeconds([
      { ...base, id: "r2", busy_until: NOW + 45 * 1000 },
      { ...base, id: "r3", busy_until: NOW + 12 * 1000 },
    ], NOW)).toBe(12);
    // ... and sub-second remaining windows never cache past busy_until.
    expect(discoveryCacheMaxAgeSeconds([{ ...base, busy_until: NOW + 400 }], NOW)).toBe(0);
    // A route with a tighter base TTL (public restaurant list = 20s) keeps it.
    expect(discoveryCacheMaxAgeSeconds([base], NOW, 20)).toBe(20);
    expect(discoveryCacheMaxAgeSeconds([{ ...base, busy_until: NOW + 45 * 1000 }], NOW, 20)).toBe(20);
    expect(discoveryCacheMaxAgeSeconds([{ ...base, busy_until: NOW + 4 * 1000 }], NOW, 20)).toBe(4);
  });
});

// Minimal fake D1 for the partner busy endpoints: users + owned restaurant,
// with the busy UPDATE applied to the mutable restaurant row.
function makeDb() {
  const restaurant: Row = {
    id: "rest-1", owner_user_id: "partner-1", name: "Busy Kitchen", slug: "busy-kitchen",
    description: null, image_url: null, address_text: null, delivery_mode: "platform",
    business_type: "restaurant", commission_percent: 15, is_open: 1, is_active: 1,
    rating_avg: 4.5, rating_count: 10, min_order_poisha: 0,
    eta_minutes: 35, busy_until: null, busy_boost_minutes: 15,
    opens_at: null, closes_at: null, logo_image_id: null, cover_image_id: null,
    gallery_image_ids: null, created_at: NOW, updated_at: NOW,
  };
  const users: Row[] = [
    { id: "partner-1", email: "partner@example.com", display_name: "Partner", phone: null, role: "restaurant", is_active: 1, created_at: NOW, updated_at: NOW },
    { id: "cust-1", email: "cust@example.com", display_name: "Customer", phone: null, role: "customer", is_active: 1, created_at: NOW, updated_at: NOW },
  ];
  class Stmt {
    constructor(private readonly sql: string, private readonly binds: unknown[] = []) {}
    bind(...binds: unknown[]): Stmt { return new Stmt(this.sql, binds); }
    async first<T>(): Promise<T | null> {
      if (this.sql.includes("FROM users WHERE id")) return (users.find((u) => u.id === this.binds[0]) ?? null) as T | null;
      if (this.sql.includes("FROM restaurants WHERE owner_user_id")) return (restaurant.owner_user_id === this.binds[0] ? restaurant : null) as T | null;
      if (this.sql.includes("FROM restaurants WHERE id")) return (restaurant.id === this.binds[0] ? restaurant : null) as T | null;
      return null;
    }
    async all(): Promise<{ results: Row[] }> { return { results: [] }; }
    async run(): Promise<{ success: true; meta: { changes: number } }> {
      if (this.sql.includes("UPDATE restaurants SET busy_until = NULL")) {
        restaurant.busy_until = null;
      } else if (this.sql.includes("UPDATE restaurants SET busy_until = ?")) {
        restaurant.busy_until = this.binds[0] as number;
        restaurant.busy_boost_minutes = this.binds[1] as number;
      }
      return { success: true, meta: { changes: 1 } };
    }
  }
  const db = {
    prepare: (sql: string) => new Stmt(sql),
    batch: async () => [],
  };
  return { db: db as unknown as D1Database, restaurant };
}

async function token(sub: string, email: string, role: string): Promise<string> {
  return signAccessToken(SECRET, { sub, email, role });
}

describe("POST/DELETE /v1/partner/busy (via partner router)", () => {
  it("401 without token, 404 for a user with no restaurant", async () => {
    const { db } = makeDb();
    const env = { DB: db, JWT_SECRET: SECRET };
    const unauth = await partnerApp.request("/busy", { method: "POST", body: JSON.stringify({}) }, env);
    expect(unauth.status).toBe(401);

    const custToken = await token("cust-1", "cust@example.com", "customer");
    const notPartner = await partnerApp.request(
      "/busy",
      { method: "POST", headers: { Authorization: `Bearer ${custToken}`, "Content-Type": "application/json" }, body: JSON.stringify({}) },
      env,
    );
    expect(notPartner.status).toBe(404);
  });

  it("sets busy with the +15 boost for the requested duration, then clears it", async () => {
    const { db, restaurant } = makeDb();
    const env = { DB: db, JWT_SECRET: SECRET };
    const partnerToken = await token("partner-1", "partner@example.com", "restaurant");
    const headers = { Authorization: `Bearer ${partnerToken}`, "Content-Type": "application/json" };

    const before = Date.now();
    const res = await partnerApp.request("/busy", { method: "POST", headers, body: JSON.stringify({ durationMinutes: 30 }) }, env);
    expect(res.status).toBe(200);
    const body = (await res.json()) as { restaurant: Row; busy: { isBusy: boolean; until: number | null; boostMinutes: number } };
    expect(body.busy.isBusy).toBe(true);
    expect(body.busy.boostMinutes).toBe(15);
    expect(body.restaurant.isBusy).toBe(true);
    expect(body.restaurant.etaMinutes).toBe(50); // 35 + 15 boost
    expect(body.restaurant.baseEtaMinutes).toBe(35);
    const until = body.busy.until as number;
    expect(until).toBeGreaterThanOrEqual(before + 30 * 60_000 - 1000);
    expect(until).toBeLessThanOrEqual(Date.now() + 30 * 60_000 + 1000);
    expect(restaurant.busy_until).toBe(until);

    const clear = await partnerApp.request("/busy", { method: "DELETE", headers }, env);
    expect(clear.status).toBe(200);
    const cleared = (await clear.json()) as { restaurant: Row; busy: { isBusy: boolean } };
    expect(cleared.busy.isBusy).toBe(false);
    expect(cleared.restaurant.etaMinutes).toBe(35);
    expect(restaurant.busy_until).toBeNull();
  });

  it("rejects invalid durations with 422", async () => {
    const { db } = makeDb();
    const partnerToken = await token("partner-1", "partner@example.com", "restaurant");
    const res = await partnerApp.request(
      "/busy",
      { method: "POST", headers: { Authorization: `Bearer ${partnerToken}`, "Content-Type": "application/json" }, body: JSON.stringify({ durationMinutes: 9999 }) },
      { DB: db, JWT_SECRET: SECRET },
    );
    expect(res.status).toBe(422);
    expect(await res.json()).toEqual({ error: "valid_busy_duration_required" });
  });
});
