import { Hono, type Context } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";

const app = new Hono<{ Bindings: Env }>();

/** ONE authoritative rating aggregation: visible reviews -> stored columns. */
export async function recomputeRestaurantRating(db: D1Database, restaurantId: string): Promise<void> {
  const agg = await db
    .prepare(
      "SELECT AVG(rating) AS avg_rating, COUNT(*) AS cnt FROM reviews WHERE restaurant_id = ? AND is_hidden = 0",
    )
    .bind(restaurantId)
    .first<{ avg_rating: number | null; cnt: number }>();
  await db
    .prepare("UPDATE restaurants SET rating_avg = ?, rating_count = ?, updated_at = ? WHERE id = ?")
    .bind(agg?.avg_rating ?? 0, agg?.cnt ?? 0, Date.now(), restaurantId)
    .run();
}

function serializeReview(
  r: { id: string; rating: number; comment: string | null; created_at: number; user_id?: string; order_id?: string | null; display_name?: string | null; owner_reply?: string | null; owner_reply_at?: number | null },
  callerUserId: string | null,
) {
  return {
    id: r.id,
    userId: r.user_id ?? null,
    orderId: r.order_id ?? null,
    isVerified: r.order_id != null,
    rating: r.rating,
    comment: r.comment,
    customerName: r.display_name ?? "Customer",
    createdAt: r.created_at,
    ownerReply: r.owner_reply ?? null,
    ownerReplyAt: r.owner_reply_at ?? null,
    mine: callerUserId != null && r.user_id === callerUserId,
  };
}

async function dbRestaurant(c: Context<{ Bindings: Env }>, restaurantId: string) {
  return c.env.DB.prepare(
    "SELECT id, rating_avg, rating_count FROM restaurants WHERE id = ? AND is_active = 1",
  )
    .bind(restaurantId)
    .first<{ id: string; rating_avg: number; rating_count: number }>();
}

// ── Reviews ─────────────────────────────────────────────────────────────────

app.post("/orders/:id/review", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const orderId = c.req.param("id");
  const order = await c.env.DB.prepare("SELECT id, user_id, restaurant_id, status FROM orders WHERE id = ?")
    .bind(orderId)
    .first<{ id: string; user_id: string; restaurant_id: string; status: string }>();
  if (!order || (order.user_id !== user.id && user.role !== "admin")) {
    return c.json({ error: "order_not_found" }, 404);
  }
  if (order.status !== "delivered") return c.json({ error: "order_not_delivered" }, 422);

  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const rating = b.rating;
  if (typeof rating !== "number" || !Number.isInteger(rating) || rating < 1 || rating > 5) {
    return c.json({ error: "valid_rating_required" }, 400);
  }
  const comment = typeof b.comment === "string" ? b.comment.slice(0, 500) : null;
  const id = randomId();
  const now = Date.now();
  try {
    await c.env.DB.prepare(
      "INSERT INTO reviews (id, order_id, user_id, restaurant_id, rating, comment, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
    )
      .bind(id, orderId, user.id, order.restaurant_id, rating, comment, now)
      .run();
  } catch (e) {
    if (e instanceof Error && e.message.includes("UNIQUE")) {
      return c.json({ error: "already_reviewed" }, 409);
    }
    throw e;
  }

  await recomputeRestaurantRating(c.env.DB, order.restaurant_id);

  return c.json(
    { review: { id, orderId, rating, comment, createdAt: now } },
    201,
  );
});

app.get("/orders/:id/review", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const order = await c.env.DB.prepare("SELECT user_id FROM orders WHERE id = ?")
    .bind(c.req.param("id"))
    .first<{ user_id: string }>();
  if (!order || (order.user_id !== user.id && user.role !== "admin")) {
    return c.json({ error: "order_not_found" }, 404);
  }
  const review = await c.env.DB.prepare("SELECT id, rating, comment, created_at FROM reviews WHERE order_id = ?")
    .bind(c.req.param("id"))
    .first<{ id: string; rating: number; comment: string | null; created_at: number }>();
  return c.json({
    review: review
      ? { id: review.id, rating: review.rating, comment: review.comment, createdAt: review.created_at }
      : null,
  });
});

app.get("/restaurants/:id/reviews", async (c) => {
  const restaurantId = c.req.param("id");
  const restaurant = await dbRestaurant(c, restaurantId);
  if (!restaurant) return c.json({ error: "restaurant_not_found" }, 404);
  const caller = await requireUser(c).catch(() => null);
  const sort = c.req.query("sort") === "highest" ? "highest" : "newest";
  const orderBy = sort === "highest" ? "rv.rating DESC, rv.created_at DESC" : "rv.created_at DESC";
  const rows = await c.env.DB.prepare(
    `SELECT rv.id, rv.user_id, rv.order_id, rv.rating, rv.comment, rv.created_at, rv.owner_reply, rv.owner_reply_at, u.display_name
     FROM reviews rv JOIN users u ON u.id = rv.user_id
     WHERE rv.restaurant_id = ? AND IFNULL(rv.is_hidden, 0) = 0
     ORDER BY ${orderBy} LIMIT 30`,
  )
    .bind(restaurantId)
    .all<Record<string, unknown>>();
  const distRows = await c.env.DB.prepare(
    "SELECT rating, COUNT(*) AS n FROM reviews WHERE restaurant_id = ? AND is_hidden = 0 GROUP BY rating",
  )
    .bind(restaurantId)
    .all<{ rating: number; n: number }>();
  const distribution: Record<string, number> = { "5": 0, "4": 0, "3": 0, "2": 0, "1": 0 };
  for (const r of distRows.results ?? []) distribution[String(r.rating)] = r.n;
  return c.json({
    ratingAvg: restaurant.rating_avg,
    ratingCount: restaurant.rating_count,
    distribution,
    sort,
    items: (rows.results ?? []).map((r) =>
      serializeReview(r as Parameters<typeof serializeReview>[0], caller?.id ?? null),
    ),
  });
});

// ── Submit review from restaurant page (verified-order auto-attach) ─────────

app.post("/restaurants/:id/reviews", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const restaurantId = c.req.param("id");
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const rating = body.rating;
  if (typeof rating !== "number" || !Number.isInteger(rating) || rating < 1 || rating > 5) {
    return c.json({ error: "valid_rating_required" }, 400);
  }
  const comment = typeof body.comment === "string" ? body.comment.slice(0, 500) : null;

  const restaurant = await dbRestaurant(c, restaurantId);
  if (!restaurant) return c.json({ error: "restaurant_not_found" }, 404);

  const db = c.env.DB;
  let orderId: string;
  if (typeof body.orderId === "string" && body.orderId) {
    const order = await db
      .prepare("SELECT id, user_id, restaurant_id, status FROM orders WHERE id = ?")
      .bind(body.orderId)
      .first<{ id: string; user_id: string; restaurant_id: string; status: string }>();
    if (!order || order.user_id !== user.id) return c.json({ error: "order_not_found" }, 404);
    if (order.restaurant_id !== restaurantId) return c.json({ error: "order_restaurant_mismatch" }, 422);
    if (order.status !== "delivered") return c.json({ error: "order_not_delivered" }, 422);
    orderId = order.id;
  } else {
    const order = await db
      .prepare(
        `SELECT id FROM orders WHERE user_id = ? AND restaurant_id = ? AND status = 'delivered'
         ORDER BY placed_at DESC LIMIT 1`,
      )
      .bind(user.id, restaurantId)
      .first<{ id: string }>();
    if (!order) return c.json({ error: "no_completed_order" }, 422);
    orderId = order.id;
  }

  const id = randomId();
  const now = Date.now();
  try {
    await db
      .prepare(
        "INSERT INTO reviews (id, order_id, user_id, restaurant_id, rating, comment, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
      )
      .bind(id, orderId, user.id, restaurantId, rating, comment, now)
      .run();
  } catch (e) {
    if (e instanceof Error && e.message.includes("UNIQUE")) {
      return c.json({ error: "already_reviewed" }, 409);
    }
    throw e;
  }
  await recomputeRestaurantRating(db, restaurantId);
  return c.json(
    { review: { id, orderId, userId: user.id, isVerified: true, rating, comment, createdAt: now, mine: true } },
    201,
  );
});

// ── Edit / delete own review ──────────────────────────────────────────────────

app.patch("/reviews/:id", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const db = c.env.DB;
  const review = await db
    .prepare("SELECT id, user_id, restaurant_id FROM reviews WHERE id = ?")
    .bind(c.req.param("id"))
    .first<{ id: string; user_id: string; restaurant_id: string }>();
  if (!review || review.user_id !== user.id) return c.json({ error: "review_not_found" }, 404);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (body.rating !== undefined) {
    const rating = body.rating;
    if (typeof rating !== "number" || !Number.isInteger(rating) || rating < 1 || rating > 5) {
      return c.json({ error: "valid_rating_required" }, 400);
    }
    updates.push("rating = ?");
    values.push(rating);
  }
  if (body.comment !== undefined) {
    updates.push("comment = ?");
    values.push(typeof body.comment === "string" ? body.comment.slice(0, 500) : null);
  }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  values.push(review.id);
  await db.prepare(`UPDATE reviews SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  await recomputeRestaurantRating(db, review.restaurant_id);
  return c.json({ ok: true });
});

app.delete("/reviews/:id", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const db = c.env.DB;
  const review = await db
    .prepare("SELECT id, user_id, restaurant_id FROM reviews WHERE id = ?")
    .bind(c.req.param("id"))
    .first<{ id: string; user_id: string; restaurant_id: string }>();
  if (!review || review.user_id !== user.id) return c.json({ error: "review_not_found" }, 404);
  await db.prepare("DELETE FROM reviews WHERE id = ?").bind(review.id).run();
  await recomputeRestaurantRating(db, review.restaurant_id);
  return c.json({ ok: true });
});

// ── Favourites ──────────────────────────────────────────────────────────────

app.get("/favourites", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rows = await c.env.DB.prepare(
    `SELECT r.id, r.name, r.slug, r.description, r.image_url, r.delivery_mode, r.rating_avg, r.rating_count, r.min_order_poisha, r.business_type
     FROM favourites f JOIN restaurants r ON r.id = f.restaurant_id
     WHERE f.user_id = ? AND r.is_active = 1 AND IFNULL(r.business_type, 'restaurant') = 'restaurant'
     ORDER BY f.created_at DESC`,
  )
    .bind(user.id)
    .all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    name: r.name,
    slug: r.slug,
    description: r.description ?? null,
    imageUrl: r.image_url ?? null,
    deliveryMode: r.delivery_mode,
    ratingAvg: r.rating_avg,
    ratingCount: r.rating_count,
    minOrderPoisha: r.min_order_poisha,
    businessType: (r as { business_type?: string | null }).business_type === "grocery" ? "grocery" : "restaurant",
  }));
  return c.json({ items });
});

app.post("/favourites", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const restaurantId = typeof (body as Record<string, unknown>).restaurantId === "string"
    ? ((body as Record<string, unknown>).restaurantId as string)
    : "";
  if (!restaurantId) return c.json({ error: "restaurant_id_required" }, 400);
  const restaurant = await c.env.DB.prepare("SELECT id FROM restaurants WHERE id = ? AND is_active = 1")
    .bind(restaurantId)
    .first<{ id: string }>();
  if (!restaurant) return c.json({ error: "restaurant_not_found" }, 404);
  await c.env.DB.prepare(
    "INSERT OR IGNORE INTO favourites (id, user_id, restaurant_id, created_at) VALUES (?, ?, ?, ?)",
  )
    .bind(randomId(), user.id, restaurantId, Date.now())
    .run();
  return c.json({ ok: true, favourite: true }, 201);
});

app.delete("/favourites/:restaurantId", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  await c.env.DB.prepare("DELETE FROM favourites WHERE user_id = ? AND restaurant_id = ?")
    .bind(user.id, c.req.param("restaurantId"))
    .run();
  return c.json({ ok: true, favourite: false });
});


/**
 * Unified favourites hub. Restaurant saves use the original favourites table;
 * food and grocery saves use menu_item_favourites. Prices and availability
 * are always read live from the catalogue.
 */
app.get("/favorites", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const type = c.req.query("type");
  if (type && !["restaurant", "food", "grocery"].includes(type)) {
    return c.json({ error: "invalid_favorite_type" }, 400);
  }
  const db = c.env.DB;
  const [restaurantRows, productRows] = await Promise.all([
    type && type !== "restaurant"
      ? Promise.resolve({ results: [] as Record<string, unknown>[] })
      : db.prepare(`SELECT r.id,r.name,r.description,r.image_url,r.logo_image_id,r.cover_image_id,r.delivery_mode,
          r.rating_avg,r.rating_count,r.min_order_poisha,r.is_open,r.business_type
        FROM favourites f JOIN restaurants r ON r.id=f.restaurant_id
        WHERE f.user_id=? AND r.is_active=1 ORDER BY f.created_at DESC`)
        .bind(user.id).all<Record<string, unknown>>(),
    type === "restaurant"
      ? Promise.resolve({ results: [] as Record<string, unknown>[] })
      : db.prepare(`SELECT mi.id,mi.name,mi.description,mi.price_poisha,mi.compare_at_poisha,mi.image_url,
          mi.is_available,mi.stock_status,mi.stock_quantity,EXISTS(SELECT 1 FROM modifier_groups mg WHERE mg.menu_item_id=mi.id) AS has_modifiers,r.id AS store_id,r.name AS store_name,
          r.image_url AS store_image_url,r.is_open,r.business_type, mf.created_at
        FROM menu_item_favourites mf JOIN menu_items mi ON mi.id=mf.menu_item_id
        JOIN restaurants r ON r.id=mi.restaurant_id
        WHERE mf.user_id=? AND r.is_active=1 AND IFNULL(mi.is_hidden,0)=0
          AND ((r.business_type='grocery' AND ?) OR (r.business_type<>'grocery' AND ?))
        ORDER BY mf.created_at DESC`)
        .bind(user.id,type === "grocery" ? 1 : type ? 0 : 1,type === "food" ? 1 : type ? 0 : 1)
        .all<Record<string, unknown>>(),
  ]);
  const origin = new URL(c.req.url).origin;
  const image = (value: unknown) => typeof value === "string" && value.startsWith("/") ? origin + value : value ?? null;
  const restaurants = (restaurantRows.results ?? []).map(r => ({
    id:r.id,type:"restaurant",name:r.name,description:r.description ?? null,
    imageUrl:image(r.image_url),
    logoUrl:r.logo_image_id ? `${origin}/v1/partner/images/${r.logo_image_id}` : null,
    coverUrl:r.cover_image_id ? `${origin}/v1/partner/images/${r.cover_image_id}` : null,
    deliveryMode:r.delivery_mode,ratingAvg:r.rating_avg,ratingCount:r.rating_count,
    minOrderPoisha:r.min_order_poisha,isOpen:r.is_open === 1,businessType:r.business_type ?? "restaurant",
  }));
  const products = (productRows.results ?? []).map(r => ({
    id:r.id,type:r.business_type === "grocery" ? "grocery" : "food",name:r.name,
    description:r.description ?? null,pricePoisha:r.price_poisha,
    compareAtPoisha:r.compare_at_poisha ?? null,imageUrl:image(r.image_url),
    isAvailable:r.is_available === 1 && r.stock_status !== "out_of_stock" && (r.stock_quantity == null || Number(r.stock_quantity) > 0),
    stockStatus:r.stock_status ?? "in_stock",hasModifiers:r.has_modifiers === 1,storeId:r.store_id,storeName:r.store_name,
    storeImageUrl:image(r.store_image_url),storeOpen:r.is_open === 1,
  }));
  return c.json({ restaurants, food:products.filter(p=>p.type==="food"), grocery:products.filter(p=>p.type==="grocery") });
});

app.post("/favorites", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({})) as Record<string, unknown>;
  const type = body.type, id = typeof body.id === "string" ? body.id.trim() : "";
  if (!id || !["restaurant","food","grocery"].includes(String(type))) return c.json({error:"favorite_type_and_id_required"},400);
  if (type === "restaurant") {
    const row=await c.env.DB.prepare("SELECT id FROM restaurants WHERE id=? AND is_active=1").bind(id).first();
    if(!row) return c.json({error:"restaurant_not_found"},404);
    await c.env.DB.prepare("INSERT OR IGNORE INTO favourites(id,user_id,restaurant_id,created_at) VALUES(?,?,?,?)").bind(randomId(),user.id,id,Date.now()).run();
  } else {
    const row=await c.env.DB.prepare(`SELECT mi.id,r.business_type FROM menu_items mi JOIN restaurants r ON r.id=mi.restaurant_id
      WHERE mi.id=? AND r.is_active=1 AND IFNULL(mi.is_hidden,0)=0`).bind(id).first<{id:string;business_type:string}>();
    if(!row) return c.json({error:"product_not_found"},404);
    const actual=row.business_type==="grocery"?"grocery":"food";
    if(type!==actual) return c.json({error:"favorite_type_mismatch"},422);
    await c.env.DB.prepare("INSERT OR IGNORE INTO menu_item_favourites(id,user_id,menu_item_id,created_at) VALUES(?,?,?,?)").bind(randomId(),user.id,id,Date.now()).run();
  }
  return c.json({ok:true,favorite:true},201);
});

app.delete("/favorites/:type/:id", async (c) => {
  const user=await requireUser(c);
  if(!user) return c.json({error:"unauthorized"},401);
  const type=c.req.param("type"), id=c.req.param("id");
  if(type==="restaurant") await c.env.DB.prepare("DELETE FROM favourites WHERE user_id=? AND restaurant_id=?").bind(user.id,id).run();
  else if(type==="food" || type==="grocery") {
    await c.env.DB.prepare(`DELETE FROM menu_item_favourites WHERE user_id=? AND menu_item_id=? AND EXISTS(
      SELECT 1 FROM menu_items mi JOIN restaurants r ON r.id=mi.restaurant_id
      WHERE mi.id=menu_item_favourites.menu_item_id AND ((?='grocery' AND r.business_type='grocery') OR (?='food' AND r.business_type<>'grocery'))
    )`).bind(user.id,id,type,type).run();
  } else return c.json({error:"invalid_favorite_type"},400);
  return c.json({ok:true,favorite:false});
});

export default app;
