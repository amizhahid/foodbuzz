import { Hono, type Context } from "hono";
import type { Env } from "../env";
import { isPromoCurrentlyValid, type PromoRow } from "./cart";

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

const RESTAURANT_SELECT =
  "id, name, slug, description, image_url, logo_image_id, cover_image_id, address_text, delivery_mode, rating_avg, rating_count, min_order_poisha, eta_minutes";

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
  opens_at: string | null;
  closes_at: string | null;
}

function imageUrl(origin: string, id: string | null | undefined): string | null {
  return id ? `${origin}/v1/partner/images/${id}` : null;
}

/** Valid offers per restaurant, one batched query (window valid in SQL, usage in JS). */
export async function offersByRestaurant(
  db: D1Database,
  restaurantIds: string[],
  now: number,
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
       ORDER BY ends_at IS NULL, ends_at ASC`,
    )
    .bind(...restaurantIds, now, now)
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
export async function cuisinesByRestaurant(db: D1Database, restaurantIds: string[]): Promise<Map<string, string>> {
  const out = new Map<string, string>();
  if (restaurantIds.length === 0) return out;
  const placeholders = restaurantIds.map(() => "?").join(", ");
  const rows = await db
    .prepare(
      `SELECT restaurant_id, name FROM categories WHERE restaurant_id IN (${placeholders}) ORDER BY sort_order, name`,
    )
    .bind(...restaurantIds)
    .all<{ restaurant_id: string; name: string }>();
  for (const r of rows.results ?? []) {
    if (!out.has(r.restaurant_id)) out.set(r.restaurant_id, r.name);
  }
  return out;
}

export function slimRestaurant(
  origin: string,
  r: DiscoveryRestaurantRow,
  offer: Record<string, unknown> | null,
  cuisine: string | null,
) {
  return {
    id: r.id,
    name: r.name,
    imageUrl: r.image_url,
    logoUrl: imageUrl(origin, r.logo_image_id),
    coverUrl: imageUrl(origin, r.cover_image_id),
    ratingAvg: r.rating_avg,
    ratingCount: r.rating_count,
    minOrderPoisha: r.min_order_poisha,
    deliveryMode: r.delivery_mode,
    etaMinutes: r.eta_minutes,
    cuisine,
    offer,
  };
}

export async function slimRestaurants(
  db: D1Database,
  origin: string,
  rows: DiscoveryRestaurantRow[],
  now: number,
): Promise<Array<ReturnType<typeof slimRestaurant>>> {
  const ids = rows.map((r) => r.id);
  const [offers, cuisines] = await Promise.all([
    offersByRestaurant(db, ids, now),
    cuisinesByRestaurant(db, ids),
  ]);
  return rows.map((r) => slimRestaurant(origin, r, offers.get(r.id) ?? null, cuisines.get(r.id) ?? null));
}

interface PlacementRow {
  id: string;
  section_key: string;
  restaurant_id: string | null;
  menu_item_id: string | null;
  sort_order: number;
}

async function activePlacements(db: D1Database, now: number): Promise<PlacementRow[]> {
  const rows = await db
    .prepare(
      `SELECT id, section_key, restaurant_id, menu_item_id, sort_order FROM home_placements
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

app.get("/home", async (c) => {
  const db = c.env.DB;
  const origin = new URL(c.req.url).origin;
  const now = Date.now();
  const placements = await activePlacements(db, now);
  const bySection = (key: string) => placements.filter((pl) => pl.section_key === key);
  const usedRestaurantIds = new Set<string>();

  type Section = { key: string; title: string; type: string; order: number; items: unknown[] };
  const sections: Section[] = [];

  // ── Popular restaurants: pinned placements first, rating auto-fill ──────
  {
    const pinnedIds = bySection("popular_restaurants")
      .map((pl) => pl.restaurant_id)
      .filter((v): v is string => !!v);
    const rows: DiscoveryRestaurantRow[] = [];
    const seen = new Set<string>();
    if (pinnedIds.length > 0) {
      const placeholders = pinnedIds.map(() => "?").join(", ");
      const pinned = await db
        .prepare(`SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants WHERE id IN (${placeholders}) AND is_active = 1 AND is_open = 1`)
        .bind(...pinnedIds)
        .all<DiscoveryRestaurantRow>();
      const byId = new Map((pinned.results ?? []).map((r) => [r.id, r]));
      for (const id of pinnedIds) {
        const r = byId.get(id);
        if (r && !seen.has(r.id)) { seen.add(r.id); rows.push(r); }
      }
    }
    if (rows.length < 10) {
      const auto = await db
        .prepare(
          `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
           WHERE is_active = 1 AND is_open = 1 ORDER BY rating_avg DESC, rating_count DESC LIMIT 12`,
        )
        .all<DiscoveryRestaurantRow>();
      for (const r of auto.results ?? []) {
        if (rows.length >= 10) break;
        if (!seen.has(r.id)) { seen.add(r.id); rows.push(r); }
      }
    }
    if (rows.length > 0) {
      rows.forEach((r) => usedRestaurantIds.add(r.id));
      sections.push({
        key: "popular_restaurants",
        title: "Popular Restaurants",
        type: "restaurant_carousel",
        order: 10,
        items: await slimRestaurants(db, origin, rows, now),
      });
    }
  }

  // ── Promotional collections: currently-valid promos (shared validity) ──
  {
    const rows = await db
      .prepare(
        `SELECT p.*, r.name AS restaurant_name, r.image_url AS restaurant_image_url
         FROM promos p LEFT JOIN restaurants r ON r.id = p.restaurant_id
         WHERE p.is_active = 1 AND (p.starts_at IS NULL OR p.starts_at <= ?) AND (p.ends_at IS NULL OR p.ends_at > ?)
           AND (p.restaurant_id IS NULL OR (r.is_active = 1 AND r.is_open = 1))
         ORDER BY p.ends_at IS NULL, p.ends_at ASC LIMIT 24`,
      )
      .bind(now, now)
      .all<PromoRow & { description: string | null; campaign_name: string | null; restaurant_name: string | null; restaurant_image_url: string | null }>();
    const valid = (rows.results ?? []).filter((r) => isPromoCurrentlyValid(r, now)).slice(0, 8);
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
  {
    const pinned = bySection("featured_products").filter((pl) => pl.menu_item_id);
    if (pinned.length > 0) {
      const itemIds = pinned.map((pl) => pl.menu_item_id as string);
      const placeholders = itemIds.map(() => "?").join(", ");
      const rows = await db
        .prepare(
          `SELECT mi.id, mi.name, mi.image_url, mi.price_poisha, mi.compare_at_poisha, mi.is_veg,
                  mi.is_available, mi.stock_status, mi.prep_time_min, mi.restaurant_id, r.name AS restaurant_name
           FROM menu_items mi JOIN restaurants r ON r.id = mi.restaurant_id
           WHERE mi.id IN (${placeholders}) AND IFNULL(mi.is_hidden, 0) = 0 AND r.is_active = 1 AND r.is_open = 1`,
        )
        .bind(...itemIds)
        .all<Record<string, unknown>>();
      const byId = new Map((rows.results ?? []).map((r) => [String(r.id), r]));
      const ordered = itemIds
        .map((id) => byId.get(id))
        .filter((v): v is Record<string, unknown> => !!v);

      // Batched modifiers for exactly these items (same shape as the menu endpoint).
      const modByItem = new Map<string, Array<Record<string, unknown>>>();
      if (ordered.length > 0) {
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
        for (const [itemId, byGroup] of groups) modByItem.set(itemId, [...byGroup.values()]);
      }

      if (ordered.length > 0) {
        sections.push({
          key: "featured_products",
          title: "Featured Products",
          type: "product_carousel",
          order: 30,
          items: ordered.map((r) => ({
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
          })),
        });
      }
    }
  }

  // ── Try Something New: deterministic low-exposure discovery ─────────────
  {
    const rows = await db
      .prepare(
        `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
         WHERE is_active = 1 AND is_open = 1 ORDER BY rating_count ASC, rating_avg DESC LIMIT 24`,
      )
      .all<DiscoveryRestaurantRow>();
    const fresh = (rows.results ?? []).filter((r) => !usedRestaurantIds.has(r.id)).slice(0, 8);
    const picked = fresh.length > 0 ? fresh : (rows.results ?? []).slice(0, 8);
    if (picked.length > 0) {
      picked.forEach((r) => usedRestaurantIds.add(r.id));
      sections.push({
        key: "try_something_new",
        title: "Try Something New",
        type: "restaurant_carousel",
        order: 40,
        items: await slimRestaurants(db, origin, picked, now),
      });
    }
  }

  // ── Fast Delivery: only restaurants with a real ETA estimate ────────────
  {
    const rows = await db
      .prepare(
        `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
         WHERE is_active = 1 AND is_open = 1 AND eta_minutes IS NOT NULL ORDER BY eta_minutes ASC LIMIT 24`,
      )
      .all<DiscoveryRestaurantRow>();
    const all = rows.results ?? [];
    const fresh = all.filter((r) => !usedRestaurantIds.has(r.id)).slice(0, 8);
    const picked = fresh.length > 0 ? fresh : all.slice(0, 8);
    if (picked.length > 0) {
      sections.push({
        key: "fast_delivery",
        title: "Fast Delivery",
        type: "restaurant_carousel",
        order: 50,
        items: await slimRestaurants(db, origin, picked, now),
      });
    }
  }

  // ── Late Night: only in BD late-night hours, only actually-open places ──
  {
    const hour = dhakaHour(now);
    if (hour >= 22 || hour < 6) {
      const pinnedIds = bySection("late_night")
        .map((pl) => pl.restaurant_id)
        .filter((v): v is string => !!v);
      const rows = await db
        .prepare(
          `SELECT ${RESTAURANT_SELECT}, opens_at, closes_at FROM restaurants
           WHERE is_active = 1 AND is_open = 1 ORDER BY rating_avg DESC, rating_count DESC LIMIT 24`,
        )
        .all<DiscoveryRestaurantRow>();
      const minutes = Math.floor((now / 60000 + 360) % 1440);
      const eligible = (rows.results ?? []).filter((r) => isOpenAt(r.opens_at, r.closes_at, minutes));
      const byId = new Map(eligible.map((r) => [r.id, r]));
      const ordered: DiscoveryRestaurantRow[] = [];
      const seen = new Set<string>();
      for (const id of pinnedIds) {
        const r = byId.get(id);
        if (r && !seen.has(r.id)) { seen.add(r.id); ordered.push(r); }
      }
      for (const r of eligible) {
        if (ordered.length >= 8) break;
        if (!seen.has(r.id)) { seen.add(r.id); ordered.push(r); }
      }
      if (ordered.length > 0) {
        sections.push({
          key: "late_night",
          title: "Late Night",
          type: "banner",
          order: 60,
          items: await slimRestaurants(db, origin, ordered, now),
        });
      }
    }
  }

  sections.sort((a, b) => a.order - b.order);
  return c.json(
    { sections, generatedAt: now },
    200,
    { "Cache-Control": "public, max-age=60" },
  );
});

export default app;
