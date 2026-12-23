import { Hono, type Context } from "hono";
import type { Env } from "../env";
import { isPromoCurrentlyValid, type PromoRow } from "./cart";
import { busyBoostMinutes as busyBoostFor, effectiveEtaMinutes, isBusy as isBusyRow } from "../lib/busy";
import { requireUser } from "../lib/auth";

/**
 * ONE homepage discovery endpoint for every merchandising section:
 *   GET /v1/discovery/home
 *
 * Returns only eligible sections with slim card data (never full menus),
 * in display order. Sections: popular_restaurants (pinned placements
 * first, rating/review-count auto-fill), promotional_collections
 * (currently-valid promos), featured_products (admin placements of
 * existing menu items), try_something_new (deterministic low-review-count
 * discovery, de-duplicated against popular), fast_delivery (only
 * restaurants with a real eta_minutes estimate), late_night (only during
 * BD late-night hours, only restaurants actually open then).
 * Empty/ineligible sections are omitted. Availability is time-sensitive,
 * so the response is cached for at most 60s.
 */

type Ctx = Context<{ Bindings: Env }>;

const app = new Hono<{ Bindings: Env }>();

export const RESTAURANT_SELECT =
  "id, name, slug, description, image_url, logo_image_id, cover_image_id, address_text, delivery_mode, rating_avg, rating_count, min_order_poisha, eta_minutes, busy_until, busy_boost_minutes, lat, lng, business_type";

export interface DiscoveryRestaurantRow {
  id: string;
  name: string;
  slug: string;
  description: string | null;
  image_url: string | null;
  logo_image_id: string | null;
  cover_image_id: string | null;
  delivery_mode: string;
  rating_avg: number;
  rating_count: number;
  min_order_poisha: number;
  eta_minutes: number | null;
  lat: number | null;
  lng: number | null;
  opens_at: string | null;
  closes_at: string | null;
  busy_until?: number | null;
  busy_boost_minutes?: number | null;
  business_type?: string | null;
}

function imageUrl(origin: string, id: string | null | undefined): string | null {
  return id ? `${origin}/v1/partner/images/${id}` : null;
}

/**
 * Cache TTL for a discovery payload: at most 60s, but never beyond the
 * nearest still-active busy window so a cached response cannot keep
 * advertising a busy boost / ETA after busy_until has elapsed (AI1 L1).
 */
export function discoveryCacheMaxAgeSeconds(rows: DiscoveryRestaurantRow[], now: number, defaultSeconds = 60): number {
  let maxAge = Math.max(0, Math.trunc(defaultSeconds));
  for (const r of rows) {
    if (typeof r.busy_until === "number" && r.busy_until > now) {
      maxAge = Math.min(maxAge, Math.floor((r.busy_until - now) / 1000));
    }
  }
  return Math.max(0, maxAge);
}

/** Valid offers per restaurant, one batched query (window valid in SQL, usage in JS). */
export async function offersByRestaurant(
  db: D1Database,
  restaurantIds: string[],
  now: number,
  userId: string | null = null,
): Promise<Map<string, Record<string, unknown>>> {
  const out = new Map<string, Record<string, unknown>>();
  if (restaurantIds.length === 0) return out;
  const placeholders = restaurantIds.map(() => "?").join(", ");
  const rows = await db
    .prepare(
      `SELECT id, code, type, value, max_discount_poisha, min_order_poisha, description, campaign_name,
              starts_at, ends_at, usage_limit, used_count, is_active, restaurant_id
       FROM promos
       WHERE restaurant_id IN (${placeholders}) AND is_active = 1
         AND (starts_at IS NULL OR starts_at <= ?) AND (ends_at IS NULL OR ends_at > ?)
         AND (? IS NULL OR max_per_customer IS NULL OR max_per_customer >
           (SELECT COUNT(*) FROM promo_redemptions r WHERE r.promo_id = promos.id AND r.user_id = ?))
       ORDER BY ends_at IS NULL, ends_at ASC`,
    )
    .bind(...restaurantIds, now, now, userId, userId)
    .all<PromoRow & { description: string | null; campaign_name: string | null }>();
  for (const r of rows.results ?? []) {
    if (!r.restaurant_id || out.has(r.restaurant_id)) continue;
    if (!isPromoCurrentlyValid(r, now)) continue;
    out.set(r.restaurant_id, serializeOffer(r));
  }
  return out;
}

function serializeOffer(r: PromoRow & { description?: string | null; campaign_name?: string | null }) {
  return {
    id: r.id,
    code: r.code,
    type: r.type,
    value: r.value,
    maxDiscountPoisha: r.max_discount_poisha,
    minOrderPoisha: r.min_order_poisha,
    description: r.description ?? null,
    campaignName: r.campaign_name ?? null,
    endsAt: r.ends_at,
  };
}

/** First cuisine (category) per restaurant, one batched query. */
export interface CuisineRef { id: string; name: string }

/** First global category (by global display order) among a restaurant's items. */
export async function cuisinesByRestaurant(db: D1Database, restaurantIds: string[]): Promise<Map<string, CuisineRef>> {
  const out = new Map<string, CuisineRef>();
  if (restaurantIds.length === 0) return out;
  const placeholders = restaurantIds.map(() => "?").join(", ");
  const rows = await db
    .prepare(
      `SELECT mi.restaurant_id AS restaurant_id, gc.id AS id, gc.name AS name
       FROM menu_items mi JOIN global_categories gc ON gc.id = mi.global_category_id
       WHERE mi.restaurant_id IN (${placeholders}) AND IFNULL(mi.is_hidden, 0) = 0
       ORDER BY gc.sort_order, gc.name`,
    )
    .bind(...restaurantIds)
    .all<{ restaurant_id: string; id: string; name: string }>();
  for (const r of rows.results ?? []) {
    if (!out.has(r.restaurant_id)) out.set(r.restaurant_id, { id: r.id, name: r.name });
  }
  return out;
}

export function absolutizeImageUrl(origin: string, url: string | null | undefined): string | null {
  if (!url) return null;
  return url.startsWith("/") ? `${origin}${url}` : url;
}

export function haversineKm(lat1: number, lng1: number, lat2: number, lng2: number): number {
  const toRad = (d: number) => (d * Math.PI) / 180;
  const dLat = toRad(lat2 - lat1);
  const dLng = toRad(lng2 - lng1);
  const a =
    Math.sin(dLat / 2) * Math.sin(dLat / 2) +
    Math.cos(toRad(lat1)) * Math.cos(toRad(lat2)) * Math.sin(dLng / 2) * Math.sin(dLng / 2);
  return 6371 * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
}

export function slimRestaurant(
  origin: string,
  r: DiscoveryRestaurantRow,
  offer: Record<string, unknown> | null,
  cuisine: CuisineRef | null,
  distanceKm: number | null = null,
  now: number = Date.now(),
) {
  return {
    id: r.id,
    name: r.name,
    imageUrl: absolutizeImageUrl(origin, r.image_url),
    distanceKm,
    logoUrl: imageUrl(origin, r.logo_image_id),
    coverUrl: imageUrl(origin, r.cover_image_id),
    ratingAvg: r.rating_avg,
    ratingCount: r.rating_count,
    minOrderPoisha: r.min_order_poisha,
    deliveryMode: r.delivery_mode,
    // Busy mode: etaMinutes includes the rush boost while busy_until is in
    // the future (installed apps show the longer ETA with no APK change);
    // isBusy lets newer clients badge the restaurant explicitly.
    etaMinutes: effectiveEtaMinutes(r, now),
    isBusy: isBusyRow(r, now),
    busyBoostMinutes: busyBoostFor(r, now),
    cuisine: cuisine?.name ?? null,
    cuisineId: cuisine?.id ?? null,
    businessType: r.business_type === "grocery" ? "grocery" : "restaurant",
    offer,
  };
}

export async function slimRestaurants(
  db: D1Database,
  origin: string,
  rows: DiscoveryRestaurantRow[],
  now: number,
  distances?: Map<string, number>,
  options?: { includeGrocery?: boolean; userId?: string | null },
): Promise<Array<ReturnType<typeof slimRestaurant>>> {
  // Food discovery is restaurant-only; grocery surfaces opt in explicitly.
  const foodRows = options?.includeGrocery ? rows : rows.filter((r) => (r.business_type ?? "restaurant") !== "grocery");
  const ids = foodRows.map((r) => r.id);
  const [offers, cuisines] = await Promise.all([
    offersByRestaurant(db, ids, now, options?.userId ?? null),
    cuisinesByRestaurant(db, ids),
  ]);
  return foodRows.map((r) =>
    slimRestaurant(origin, r, offers.get(r.id) ?? null, cuisines.get(r.id) ?? null, distances?.get(r.id) ?? null, now),
  );
}

interface PlacementRow {
  id: string;
  section_key: string;
  restaurant_id: string | null;
  menu_item_id: string | null;
  collection_id: string | null;
  sort_order: number;
}

async function activePlacements(db: D1Database, now: number): Promise<PlacementRow[]> {
  const rows = await db
    .prepare(
      `SELECT id, section_key, restaurant_id, menu_item_id, collection_id, sort_order FROM home_placements
       WHERE is_active = 1 AND (starts_at IS NULL OR starts_at <= ?) AND (ends_at IS NULL OR ends_at > ?)
       ORDER BY section_key, sort_order, created_at`,
    )
    .bind(now, now)
    .all<PlacementRow>();
  return rows.results ?? [];
}

/** Bangladesh local hour (UTC+6, no DST) for the late-night window. */
function dhakaHour(now: number): number {
  return Math.floor(now / 3600000 + 6) % 24;
}

function parseHm(value: string | null | undefined): number | null {
  if (!value) return null;
  const m = /^(\d{2}):(\d{2})$/.exec(value);
  if (!m) return null;
  return Number(m[1]) * 60 + Number(m[2]);
}

/** Open-now check from HH:MM hours; overnight windows (closes <= opens) wrap midnight. */
export function isOpenAt(opensAt: string | null, closesAt: string | null, minutesOfDay: number): boolean {
  const open = parseHm(opensAt);
  const close = parseHm(closesAt);
  if (open == null || close == null) return true; // no hours recorded: is_open flag is the availability signal
  if (close > open) return minutesOfDay >= open && minutesOfDay < close;
  return minutesOfDay >= open || minutesOfDay < close;
}


/** Builds featured-style product payloads for pinned menu items (eligibility enforced). */
async function buildPinnedProducts(db: D1Database, itemIds: string[]): Promise<Array<Record<string, unknown>>> {
  if (itemIds.length === 0) return [];
  const placeholders = itemIds.map(() => "?").join(", ");
  const rows = await db
    .prepare(
      `SELECT mi.id, mi.name, mi.image_url, mi.price_poisha, mi.compare_at_poisha, mi.is_veg,
              mi.is_available, mi.stock_status, mi.prep_time_min, mi.restaurant_id, r.name AS restaurant_name
       FROM menu_items mi JOIN restaurants r ON r.id = mi.restaurant_id
       WHERE mi.id IN (${placeholders}) AND IFNULL(mi.is_hidden, 0) = 0 AND r.is_active = 1 AND r.is_open = 1 AND IFNULL(r.business_type, 'restaurant') = 'restaurant'`,
    )
    .bind(...itemIds)
    .all<Record<string, unknown>>();
  const byId = new Map((rows.results ?? []).map((r) => [String(r.id), r]));
  const ordered = itemIds
    .map((id) => byId.get(id))
    .filter((v): v is Record<string, unknown> => !!v);
  if (ordered.length === 0) return [];

  const ids2 = ordered.map((r) => String(r.id));
  const ph2 = ids2.map(() => "?").join(", ");
  const modRows = await db
    .prepare(
      `SELECT g.id AS group_id, g.menu_item_id, g.name AS group_name, g.min_select, g.max_select,
              o.id AS option_id, o.name AS option_name, o.price_delta_poisha
       FROM modifier_groups g
       LEFT JOIN modifier_options o ON o.group_id = g.id AND o.is_available = 1
       WHERE g.menu_item_id IN (${ph2})
       ORDER BY g.sort_order, o.id`,
    )
    .bind(...ids2)
    .all<Record<string, unknown>>();
  const groups = new Map<string, Map<string, Record<string, unknown>>>();
  for (const row of modRows.results ?? []) {
    const itemId = String(row.menu_item_id);
    if (!groups.has(itemId)) groups.set(itemId, new Map());
    const byGroup = groups.get(itemId)!;
    const gid = String(row.group_id);
    if (!byGroup.has(gid)) {
      byGroup.set(gid, {
        id: gid, name: row.group_name, minSelect: row.min_select,
        maxSelect: row.max_select, options: [] as Array<Record<string, unknown>>,
      });
    }
    if (row.option_id) {
      (byGroup.get(gid)!.options as Array<Record<string, unknown>>).push({
        id: row.option_id, name: row.option_name ?? "", priceDeltaPoisha: row.price_delta_poisha ?? 0,
      });
    }
  }
  const modByItem = new Map<string, Array<Record<string, unknown>>>();
  for (const [itemId, byGroup] of groups) modByItem.set(itemId, [...byGroup.values()]);

  return ordered.map((r) => ({
    id: r.id,
    name: r.name,
    imageUrl: r.image_url,
    pricePoisha: r.price_poisha,
    compareAtPoisha: r.compare_at_poisha ?? null,
    isVeg: r.is_veg === 1,
    isAvailable: r.is_available === 1,
    stockStatus: r.stock_status ?? "in_stock",
    prepTimeMin: r.prep_time_min ?? null,
    modifiers: modByItem.get(String(r.id)) ?? [],
    restaurantId: r.restaurant_id,
    restaurantName: r.restaurant_name,
  }));
}

// ── Time-based collections (Asia/Dhaka schedules) ────────────────────────────

export interface CollectionRow {
  id: string;
  slug: string;
  title: string;
  description: string | null;
  banner_image_id: string | null;
  start_time: string;
  end_time: string;
  days_of_week: string | null;
  campaign_starts_at: number | null;
  campaign_ends_at: number | null;
  cuisine_ids: string | null;
  display_order: number;
  is_active: number;
  updated_at: number;
}

export function parseCuisineIds(raw: unknown): string[] {
  if (typeof raw !== "string" || !raw.trim()) return [];
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [];
    return parsed.filter((v): v is string => typeof v === "string");
  } catch {
    return [];
  }
}

/** Current Bangladesh (UTC+6, no DST) minutes-of-day and JS weekday (0=Sun). */
export function bdParts(now: number): { minutes: number; day: number } {
  const shifted = new Date(now + 6 * 3600000);
  return {
    minutes: shifted.getUTCHours() * 60 + shifted.getUTCMinutes(),
    day: shifted.getUTCDay(),
  };
}

export function parseDays(raw: unknown): number[] | null {
  if (typeof raw !== "string" || !raw.trim()) return null;
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return null;
    const days = parsed.filter((v): v is number => Number.isInteger(v) && (v as number) >= 0 && (v as number) <= 6);
    return days.length > 0 ? days : null;
  } catch {
    return null;
  }
}

/**
 * Collection active-window check in Asia/Dhaka time:
 * campaign window + is_active gate first; same-day windows match today's
 * weekday; overnight windows (end <= start) attribute the after-midnight
 * leg to the previous weekday. Empty days_of_week = every day.
 */
export function isCollectionActive(c: CollectionRow, now: number): boolean {
  if (c.is_active !== 1) return false;
  if (c.campaign_starts_at != null && now < c.campaign_starts_at) return false;
  if (c.campaign_ends_at != null && now > c.campaign_ends_at) return false;
  const start = parseHm(c.start_time);
  const end = parseHm(c.end_time);
  if (start == null || end == null) return false;
  const { minutes, day } = bdParts(now);
  const days = parseDays(c.days_of_week);
  const dayMatches = (d: number) => days == null || days.includes(d);
  if (end > start) {
    return minutes >= start && minutes < end && dayMatches(day);
  }
  // Overnight window crossing midnight.
  if (minutes >= start) return dayMatches(day);
  if (minutes < end) return dayMatches((day + 6) % 7);
  return false;
}

async function loadActiveCollections(db: D1Database, now: number): Promise<CollectionRow[]> {
  const rows = await db
    .prepare("SELECT * FROM discovery_collections WHERE is_active = 1 ORDER BY display_order, created_at")
    .all<CollectionRow>();
  return (rows.results ?? []).filter((c) => isCollectionActive(c, now));
}

export async function recordBrowse(db:D1Database, customer:string, now:number) {
  await db.prepare("INSERT OR IGNORE INTO browse_days(day,customer,viewed) VALUES(?,?,?)")
    .bind(Math.floor((now+21600000)/86400000),customer,now).run()
    .catch(() => console.warn("browse_record_failed"));
}

app.get("/home", async (c) => {
  const db = c.env.DB;
  // Personalized promo filtering: an authenticated customer no longer sees
  // coupons whose per-customer limit they have exhausted. Anonymous callers
  // keep the public feed (they cannot redeem without signing in).
  const caller = await requireUser(c);
  const userId = caller && caller.role === "customer" ? caller.id : null;
  if (userId) await recordBrowse(db,userId,Date.now());
  const origin = new URL(c.req.url).origin;
  const now = Date.now();

  type Section = {
    key: string; title: string; type: string; order: number; items?: unknown[];
    restaurants?: unknown[]; products?: unknown[]; description?: string | null; bannerImageUrl?: string | null;
    startTime?: string | null; endTime?: string | null;
  };
  const sections: Section[] = [];

  // ── Phase 1: parallel prefetches (independent queries only). Selection
  // and cross-section restaurant de-dup below stay in the original
  // sequential order over these rows, so output is unchanged; only wall
  // time drops (previously ~25-35 sequential D1 round trips).
  const latRaw = Number(c.req.query("lat") ?? "");
  const lngRaw = Number(c.req.query("lng") ?? "");
  const area = (c.req.query("area") ?? "").trim();
  const hasCoords =
    Number.isFinite(latRaw) && Number.isFinite(lngRaw) &&
    latRaw >= 20.5 && latRaw <= 26.8 && lngRaw >= 88.0 && lngRaw <= 92.7;

  const nearbyP = (async (): Promise<{ rows: DiscoveryRestaurantRow[]; distances: Map<string, number> }> => {
    const distances = new Map<string, number>();
    let rows: DiscoveryRestaurantRow[] = [];
    if (hasCoords) {
      const res = await db
        .prepare(
          `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
           WHERE is_active = 1 AND is_open = 1 AND lat IS NOT NULL AND lng IS NOT NULL AND IFNULL(business_type, 'restaurant') = 'restaurant'
           ORDER BY rating_avg DESC, rating_count DESC LIMIT 200`,
        )
        .all<DiscoveryRestaurantRow & { lat: number | null; lng: number | null }>();
      const withDist = (res.results ?? [])
        .map((r) => ({ r, d: haversineKm(latRaw, lngRaw, r.lat as number, r.lng as number) }))
        .filter(({ r }) => (r.business_type ?? "restaurant") !== "grocery")
        .sort((a, b) => a.d - b.d)
        .slice(0, 10);
      rows = withDist.map((x) => x.r);
      for (const x of withDist) distances.set(x.r.id, Math.round(x.d * 10) / 10);
    } else if (area) {
      const res = await db
        .prepare(
          `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
           WHERE is_active = 1 AND is_open = 1 AND address_text LIKE ? AND IFNULL(business_type, 'restaurant') = 'restaurant'
           ORDER BY rating_avg DESC, rating_count DESC LIMIT 10`,
        )
        .bind(`%${area}%`)
        .all<DiscoveryRestaurantRow>();
      rows = res.results ?? [];
    }
    return { rows, distances };
  })();

  const promosP = db
    .prepare(
      `SELECT p.*, r.name AS restaurant_name, r.image_url AS restaurant_image_url
       FROM promos p LEFT JOIN restaurants r ON r.id = p.restaurant_id
       WHERE p.is_active = 1 AND (p.starts_at IS NULL OR p.starts_at <= ?) AND (p.ends_at IS NULL OR p.ends_at > ?)
         AND (p.restaurant_id IS NULL OR (r.is_active = 1 AND r.is_open = 1 AND IFNULL(r.business_type, 'restaurant') = 'restaurant'))
       AND (? IS NULL OR p.max_per_customer IS NULL OR p.max_per_customer >
         (SELECT COUNT(*) FROM promo_redemptions r2 WHERE r2.promo_id = p.id AND r2.user_id = ?))
       ORDER BY p.ends_at IS NULL, p.ends_at ASC LIMIT 24`,
    )
    .bind(now, now, userId, userId)
    .all<PromoRow & { description: string | null; campaign_name: string | null; restaurant_name: string | null; restaurant_image_url: string | null }>();

  const placementsP = activePlacements(db, now);
  const collectionsP = loadActiveCollections(db, now);
  const tryNewP = db
    .prepare(
      `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
       WHERE is_active = 1 AND is_open = 1 AND IFNULL(business_type, 'restaurant') = 'restaurant' ORDER BY rating_count ASC, rating_avg DESC LIMIT 24`,
    )
    .all<DiscoveryRestaurantRow>();
  // AI1 L1: rank by effective customer-facing ETA (stored ETA + active
  // busy boost), matching what slimRestaurant returns/display. The boost
  // CASE mirrors lib/busy.ts (invalid stored boost falls back to +15).
  const fastP = db
    .prepare(
      `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
       WHERE is_active = 1 AND is_open = 1 AND eta_minutes IS NOT NULL AND IFNULL(business_type, 'restaurant') = 'restaurant'
       ORDER BY (eta_minutes + CASE
         WHEN busy_until IS NOT NULL AND busy_until > ?
           THEN CASE WHEN busy_boost_minutes BETWEEN 1 AND 60 THEN busy_boost_minutes ELSE 15 END
         ELSE 0
       END) ASC, eta_minutes ASC, id ASC LIMIT 24`,
    )
    .bind(now)
    .all<DiscoveryRestaurantRow>();
  const featuredAutoP = db
    .prepare(
      `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
       WHERE is_active = 1 AND is_open = 1 AND IFNULL(business_type, 'restaurant') = 'restaurant' ORDER BY rating_avg DESC, rating_count DESC LIMIT 16`,
    )
    .all<DiscoveryRestaurantRow>();

  const placements = await placementsP;
  const bySection = (key: string) => placements.filter((pl) => pl.section_key === key);
  const usedRestaurantIds = new Set<string>();

  const featuredProductsP = buildPinnedProducts(
    db,
    bySection("featured_products").filter((pl) => pl.menu_item_id).map((pl) => pl.menu_item_id as string),
  );
  const featuredPinsP = (async (): Promise<DiscoveryRestaurantRow[]> => {
    const pinnedIds = bySection("popular_restaurants")
      .map((pl) => pl.restaurant_id)
      .filter((v): v is string => !!v);
    if (pinnedIds.length === 0) return [];
    const placeholders = pinnedIds.map(() => "?").join(", ");
    const pinned = await db
      .prepare(`SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants WHERE id IN (${placeholders}) AND is_active = 1 AND is_open = 1 AND IFNULL(business_type, 'restaurant') = 'restaurant'`)
      .bind(...pinnedIds)
      .all<DiscoveryRestaurantRow>();
    return pinned.results ?? [];
  })();
  const collectionsDataP = collectionsP.then(async (collections) =>
    Promise.all(
      collections.map(async (coll) => {
        const pins = placements.filter((pl) => pl.collection_id === coll.id);
        const productPins = pins.filter((pl) => pl.menu_item_id).map((pl) => pl.menu_item_id as string);
        const restaurantPinIds = pins
          .filter((pl) => !pl.menu_item_id)
          .map((pl) => pl.restaurant_id)
          .filter((v): v is string => !!v);
        const cuisineIds = parseCuisineIds(coll.cuisine_ids);
        const cuisinePlaceholders = cuisineIds.map(() => "?").join(", ");
        const cuisineFilter = cuisineIds.length > 0
          ? ` AND EXISTS (SELECT 1 FROM menu_items cmi WHERE cmi.restaurant_id = restaurants.id AND cmi.global_category_id IN (${cuisinePlaceholders}) AND IFNULL(cmi.is_hidden, 0) = 0)`
          : "";
        const [products, pinRows, auto] = await Promise.all([
          buildPinnedProducts(db, productPins),
          restaurantPinIds.length > 0
            ? db
                .prepare(
                  `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
                   WHERE id IN (${restaurantPinIds.map(() => "?").join(", ")}) AND is_active = 1 AND is_open = 1 AND IFNULL(business_type, 'restaurant') = 'restaurant'`,
                )
                .bind(...restaurantPinIds)
                .all<DiscoveryRestaurantRow>()
            : Promise.resolve({ results: [] as DiscoveryRestaurantRow[] }),
          db
            .prepare(
              `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
               WHERE is_active = 1 AND is_open = 1 AND IFNULL(business_type, 'restaurant') = 'restaurant' ${cuisineFilter} ORDER BY rating_avg DESC, rating_count DESC LIMIT 32`,
            )
            .bind(...cuisineIds)
            .all<DiscoveryRestaurantRow>(),
        ]);
        return { coll, products, pinIds: restaurantPinIds, pinRows: pinRows.results ?? [], autoRows: auto.results ?? [] };
      }),
    ),
  );

  const [nearby, promosRes, collectionsData, featuredProducts, featuredPins, featuredAuto, tryNewRes, fastRes] =
    await Promise.all([nearbyP, promosP, collectionsDataP, featuredProductsP, featuredPinsP, featuredAutoP, tryNewP, fastP]);

  // ── Phase 2: sequential selection (unchanged logic/dedup order) ──
  let nearbyPicked: DiscoveryRestaurantRow[] = [];
  if (nearby.rows.length > 0) {
    nearby.rows.forEach((r) => usedRestaurantIds.add(r.id));
    nearbyPicked = nearby.rows;
  }

  // ── Promotional collections: currently-valid promos (shared validity) ──
  {
    const rows = promosRes.results ?? [];
    const valid = rows.filter((r) => isPromoCurrentlyValid(r, now)).slice(0, 8);
    if (valid.length > 0) {
      sections.push({
        key: "promotional_collections",
        title: "Promotions For You",
        type: "promo_carousel",
        order: 20,
        items: valid.map((r) => ({
          ...serializeOffer(r),
          restaurantId: r.restaurant_id,
          restaurantName: r.restaurant_name ?? null,
          restaurantImageUrl: r.restaurant_image_url ?? null,
        })),
      });
    }
  }

  // ── Platform-wide featured products (admin placements only) ─────────────
  if (featuredProducts.length > 0) {
    sections.push({
      key: "featured_products",
      title: "Featured Products",
      type: "product_carousel",
      order: 45,
      items: featuredProducts,
    });
  }

  // ── Time-based collections (selection over prefetched rows) ────────────
  const { minutes: bdMinutes } = bdParts(now);
  const collectionsPicked: Array<{ coll: Awaited<ReturnType<typeof loadActiveCollections>>[number]; picked: DiscoveryRestaurantRow[]; products: Awaited<ReturnType<typeof buildPinnedProducts>> }> = [];
  for (const { coll, products, pinIds: restaurantPinIds, pinRows, autoRows } of collectionsData) {
    const picked: DiscoveryRestaurantRow[] = [];
    const seen = new Set<string>();
    const byId = new Map(pinRows.map((r) => [r.id, r]));
    for (const id of restaurantPinIds) {
      const r = byId.get(id);
      if (r && !seen.has(r.id) && isOpenAt(r.opens_at, r.closes_at, bdMinutes)) {
        seen.add(r.id);
        picked.push(r);
      }
    }
    if (picked.length < 8) {
      const eligible = autoRows.filter((r) => isOpenAt(r.opens_at, r.closes_at, bdMinutes));
      for (const r of eligible) {
        if (picked.length >= 8) break;
        if (!seen.has(r.id) && !usedRestaurantIds.has(r.id)) {
          seen.add(r.id);
          picked.push(r);
        }
      }
      if (picked.length === 0 && eligible.length > 0) {
        for (const r of eligible) {
          if (picked.length >= 8) break;
          if (!seen.has(r.id)) { seen.add(r.id); picked.push(r); }
        }
      }
    }
    if (picked.length === 0 && products.length === 0) continue;
    picked.forEach((r) => usedRestaurantIds.add(r.id));
    collectionsPicked.push({ coll, picked, products });
  }

  // ── Featured Restaurants: admin pins + rating auto-fill ──
  let featuredPicked: DiscoveryRestaurantRow[] | null = null;
  {
    const rows: DiscoveryRestaurantRow[] = [];
    const seen = new Set<string>();
    const pinnedIds = bySection("popular_restaurants")
      .map((pl) => pl.restaurant_id)
      .filter((v): v is string => !!v);
    const byId = new Map(featuredPins.map((r) => [r.id, r]));
    for (const id of pinnedIds) {
      const r = byId.get(id);
      if (r && !seen.has(r.id)) { seen.add(r.id); rows.push(r); }
    }
    if (rows.length < 10) {
      const pool = featuredAuto.results ?? [];
      for (const r of pool) {
        if (rows.length >= 10) break;
        if (!seen.has(r.id) && !usedRestaurantIds.has(r.id)) { seen.add(r.id); rows.push(r); }
      }
      if (rows.length === 0) {
        for (const r of pool) {
          if (rows.length >= 10) break;
          if (!seen.has(r.id)) { seen.add(r.id); rows.push(r); }
        }
      }
    }
    if (rows.length > 0) {
      rows.forEach((r) => usedRestaurantIds.add(r.id));
      featuredPicked = rows;
    }
  }

  // ── Try Something New: deterministic low-exposure discovery ─────────────
  let tryPicked: DiscoveryRestaurantRow[] | null = null;
  {
    const rows = tryNewRes.results ?? [];
    const fresh = rows.filter((r) => !usedRestaurantIds.has(r.id)).slice(0, 8);
    const picked = fresh.length > 0 ? fresh : rows.slice(0, 8);
    if (picked.length > 0) {
      picked.forEach((r) => usedRestaurantIds.add(r.id));
      tryPicked = picked;
    }
  }

  // ── Fast Delivery: only restaurants with a real ETA estimate ────────────
  let fastPicked: DiscoveryRestaurantRow[] | null = null;
  {
    const all = fastRes.results ?? [];
    const fresh = all.filter((r) => !usedRestaurantIds.has(r.id)).slice(0, 8);
    const picked = fresh.length > 0 ? fresh : all.slice(0, 8);
    if (picked.length > 0) {
      fastPicked = picked;
    }
  }

  // ── Phase 3: slim decoration for all picked sections in parallel ──
  const [nearbyItems, collectionItems, featuredItems, tryItems, fastItems] = await Promise.all([
    nearbyPicked.length > 0
      ? slimRestaurants(db, origin, nearbyPicked, now, nearby.distances, { userId })
      : Promise.resolve(null),
    Promise.all(collectionsPicked.map(({ picked }) => slimRestaurants(db, origin, picked, now))),
    featuredPicked ? slimRestaurants(db, origin, featuredPicked, now, undefined, { userId }) : Promise.resolve(null),
    tryPicked ? slimRestaurants(db, origin, tryPicked, now, undefined, { userId }) : Promise.resolve(null),
    fastPicked ? slimRestaurants(db, origin, fastPicked, now, undefined, { userId }) : Promise.resolve(null),
  ]);

  if (nearbyPicked.length > 0 && nearbyItems) {
    sections.push({
      key: "restaurants_nearby",
      title: "Restaurants Nearby",
      type: "restaurant_carousel",
      order: 10,
      items: nearbyItems,
    });
  }
  collectionsPicked.forEach(({ coll, products }, i) => {
    sections.push({
      key: `collection:${coll.slug}`,
      title: coll.title,
      description: coll.description,
      bannerImageUrl: coll.banner_image_id
        ? `${imageUrl(origin, coll.banner_image_id)}?v=${coll.updated_at}`
        : null,
      startTime: coll.start_time,
      endTime: coll.end_time,
      type: "collection",
      order: 34 + coll.display_order,
      restaurants: collectionItems[i],
      products,
    });
  });
  if (featuredPicked && featuredItems) {
    sections.push({
      key: "featured_restaurants",
      title: "Featured Restaurants",
      type: "restaurant_carousel",
      order: 38,
      items: featuredItems,
    });
  }
  if (tryPicked && tryItems) {
    sections.push({
      key: "try_something_new",
      title: "Try Something New",
      type: "restaurant_carousel",
      order: 40,
      items: tryItems,
    });
  }
  if (fastPicked && fastItems) {
    sections.push({
      key: "fast_delivery",
      title: "Fast Delivery",
      type: "restaurant_carousel",
      order: 50,
      items: fastItems,
    });
  }

  sections.sort((a, b) => a.order - b.order);
  const ttlRows: DiscoveryRestaurantRow[] = [
    ...nearbyPicked,
    ...(featuredPicked ?? []),
    ...(tryPicked ?? []),
    ...(fastPicked ?? []),
    ...collectionsPicked.flatMap(({ picked }) => picked),
  ];
  const cacheMaxAge = discoveryCacheMaxAgeSeconds(ttlRows, now);
  return c.json(
    { sections, generatedAt: now },
    200,
    // Personalized promo filtering must never land in a shared cache.
    { "Cache-Control": userId ? "private, no-store" : `public, max-age=${cacheMaxAge}`, Vary:"Authorization" },
  );
});

export default app;
