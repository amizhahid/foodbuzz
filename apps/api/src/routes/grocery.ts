import { Hono } from "hono";
import type { Env } from "../env";
import { RESTAURANT_SELECT, slimRestaurants, type DiscoveryRestaurantRow } from "./discovery";

/**
 * Grocery storefront API (business_type='grocery' only). Food surfaces stay
 * restaurant-only server-side; grocery products reuse menu_items so partner
 * management, cart, checkout, promos and orders keep one implementation.
 */
const app = new Hono<{ Bindings: Env }>();

/**
 * Customer-facing shop image for search results: the shop's legacy photo
 * (absolutized when server-relative), falling back to its Store Details
 * logo when no legacy photo exists. Shops that only configured branding
 * (e.g. FoodBuzz Mart) have image_url = null, so keying off it alone made
 * their search thumbnails blank.
 */
export function groceryShopImageUrl(origin: string, imageUrl: unknown, logoImageId: unknown): string | null {
  if (typeof imageUrl === "string" && imageUrl.startsWith("/")) return `${origin}${imageUrl}`;
  if (typeof imageUrl === "string" && imageUrl) return imageUrl;
  if (typeof logoImageId === "string" && logoImageId) return `${origin}/v1/partner/images/${logoImageId}`;
  return null;
}

app.get("/shops", async (c) => {
  const q = (c.req.query("q") ?? "").trim();
  const limit = Math.min(50, Math.max(1, Number(c.req.query("limit") ?? 50) || 50));
  const offset = Math.max(0, Number(c.req.query("offset") ?? 0) || 0);
  const where: string[] = ["business_type = 'grocery'", "is_active = 1"];
  const binds: Array<string | number> = [];
  if (q) { where.push("(name LIKE ? OR description LIKE ? OR address_text LIKE ?)"); binds.push(`%${q}%`, `%${q}%`, `%${q}%`); }
  const cuisine = (c.req.query("cuisine") ?? "").trim();
  if (cuisine) {
    where.push("EXISTS (SELECT 1 FROM menu_items mi WHERE mi.restaurant_id = restaurants.id AND mi.global_category_id = ? AND IFNULL(mi.is_hidden, 0) = 0)");
    binds.push(cuisine);
  }
  const whereSql = where.join(" AND ");
  const [rows, totalRow] = await Promise.all([
    c.env.DB.prepare(`SELECT ${RESTAURANT_SELECT} FROM restaurants WHERE ${whereSql} ORDER BY rating_avg DESC, rating_count DESC LIMIT ? OFFSET ?`)
      .bind(...binds, limit, offset)
      .all<DiscoveryRestaurantRow>(),
    c.env.DB.prepare(`SELECT COUNT(*) AS n FROM restaurants WHERE ${whereSql}`).bind(...binds).first<{ n: number }>(),
  ]);
  const origin = new URL(c.req.url).origin;
  const items = await slimRestaurants(c.env.DB, origin, rows.results ?? [], Date.now(), undefined, { includeGrocery: true });
  return c.json({ items, total: totalRow?.n ?? items.length, limit, offset });
});

app.get("/shops/:id", async (c) => {
  const origin = new URL(c.req.url).origin;
  const row = await c.env.DB.prepare(
    `SELECT ${RESTAURANT_SELECT} FROM restaurants WHERE id = ? AND business_type = 'grocery' AND is_active = 1`,
  ).bind(c.req.param("id")).first<DiscoveryRestaurantRow>();
  if (!row) return c.json({ error: "shop_not_found" }, 404);
  // Shop serialization and the product list are independent reads.
  const [shops, itemRows] = await Promise.all([
    slimRestaurants(c.env.DB, origin, [row], Date.now(), undefined, { includeGrocery: true }),
    c.env.DB.prepare(
      `SELECT mi.id, mi.name, mi.description, mi.price_poisha, mi.compare_at_poisha, mi.image_url,
              mi.is_veg, mi.is_available, mi.stock_status, mi.prep_time_min, mi.category_id,
              cat.name AS category_name, mi.global_category_id, gc.name AS global_category_name
       FROM menu_items mi
       LEFT JOIN categories cat ON cat.id = mi.category_id
       LEFT JOIN global_categories gc ON gc.id = mi.global_category_id
       WHERE mi.restaurant_id = ? AND IFNULL(mi.is_hidden, 0) = 0
         AND (mi.category_id IS NULL OR IFNULL(cat.is_hidden, 0) = 0)
       ORDER BY mi.sort_order, mi.name`,
    ).bind(row.id).all<Record<string, unknown>>(),
  ]);
  const items = (itemRows.results ?? []).map((i) => ({
    id: i.id,
    name: i.name,
    description: i.description ?? null,
    pricePoisha: i.price_poisha,
    compareAtPoisha: i.compare_at_poisha ?? null,
    imageUrl: typeof i.image_url === "string" && i.image_url.startsWith("/") ? `${origin}${i.image_url}` : (i.image_url ?? null),
    isVeg: i.is_veg === 1,
    isAvailable: i.is_available === 1,
    stockStatus: i.stock_status,
    prepTimeMin: i.prep_time_min ?? null,
    categoryId: i.category_id ?? null,
    categoryName: i.category_name ?? i.global_category_name ?? null,
    globalCategoryId: i.global_category_id ?? null,
  }));
  return c.json({ shop: shops[0] ?? null, businessType: "grocery", items });
});

app.get("/search", async (c) => {
  const q = (c.req.query("q") ?? "").trim();
  const origin = new URL(c.req.url).origin;
  if (!q) return c.json({ shops: [], products: [] });
  const like = `%${q}%`;
  const [shopRows, productRows] = await Promise.all([
    c.env.DB.prepare(
      `SELECT ${RESTAURANT_SELECT} FROM restaurants
       WHERE business_type = 'grocery' AND is_active = 1
         AND (name LIKE ? OR description LIKE ? OR address_text LIKE ?
           OR EXISTS (
             SELECT 1 FROM menu_items mi2
             LEFT JOIN global_categories gc2 ON gc2.id = mi2.global_category_id
             LEFT JOIN categories cat2 ON cat2.id = mi2.category_id
             WHERE mi2.restaurant_id = restaurants.id AND IFNULL(mi2.is_hidden, 0) = 0 AND mi2.is_available = 1
               AND IFNULL(mi2.stock_status, 'in_stock') <> 'out_of_stock'
               AND (mi2.name LIKE ? OR mi2.description LIKE ? OR gc2.name LIKE ? OR cat2.name LIKE ?)
           ))
       ORDER BY rating_avg DESC, rating_count DESC LIMIT 20`,
    ).bind(like, like, like, like, like, like, like).all<DiscoveryRestaurantRow>(),
    c.env.DB.prepare(
      `SELECT mi.id, mi.name, mi.description, mi.price_poisha, mi.image_url,
              r.id AS shop_id, r.name AS shop_name, r.image_url AS shop_image_url,
              r.logo_image_id AS shop_logo_image_id
       FROM menu_items mi JOIN restaurants r ON r.id = mi.restaurant_id
       LEFT JOIN global_categories gc ON gc.id = mi.global_category_id
       LEFT JOIN categories cat ON cat.id = mi.category_id
       WHERE r.business_type = 'grocery' AND r.is_active = 1
         AND IFNULL(mi.is_hidden, 0) = 0 AND mi.is_available = 1
         AND IFNULL(mi.stock_status, 'in_stock') <> 'out_of_stock'
         AND (mi.name LIKE ? OR mi.description LIKE ? OR gc.name LIKE ? OR cat.name LIKE ?)
       ORDER BY (mi.name LIKE ?) DESC, mi.name LIMIT 20`,
    ).bind(like, like, like, like, like).all<Record<string, unknown>>(),
  ]);
  const shops = await slimRestaurants(c.env.DB, origin, shopRows.results ?? [], Date.now(), undefined, { includeGrocery: true });
  const products = (productRows.results ?? []).map((i) => ({
    id: i.id,
    name: i.name,
    description: i.description ?? null,
    pricePoisha: i.price_poisha,
    imageUrl: typeof i.image_url === "string" && i.image_url.startsWith("/") ? `${origin}${i.image_url}` : (i.image_url ?? null),
    shopId: i.shop_id,
    shopName: i.shop_name,
    shopImageUrl: groceryShopImageUrl(origin, i.shop_image_url, i.shop_logo_image_id),
  }));
  return c.json({ shops, products });
});

export default app;
