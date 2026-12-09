import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";

const app = new Hono<{ Bindings: Env }>();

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

  // Refresh the restaurant's cached rating.
  const agg = await c.env.DB.prepare(
    "SELECT AVG(rating) AS avg_rating, COUNT(*) AS cnt FROM reviews WHERE restaurant_id = ?",
  )
    .bind(order.restaurant_id)
    .first<{ avg_rating: number | null; cnt: number }>();
  await c.env.DB.prepare("UPDATE restaurants SET rating_avg = ?, rating_count = ?, updated_at = ? WHERE id = ?")
    .bind(agg?.avg_rating ?? 0, agg?.cnt ?? 0, now, order.restaurant_id)
    .run();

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
  const restaurant = await c.env.DB.prepare(
    "SELECT id, rating_avg, rating_count FROM restaurants WHERE id = ? AND is_active = 1",
  )
    .bind(restaurantId)
    .first<{ id: string; rating_avg: number; rating_count: number }>();
  if (!restaurant) return c.json({ error: "restaurant_not_found" }, 404);
  const rows = await c.env.DB.prepare(
    `SELECT rv.id, rv.rating, rv.comment, rv.created_at, u.display_name
     FROM reviews rv JOIN users u ON u.id = rv.user_id
     WHERE rv.restaurant_id = ?
     ORDER BY rv.created_at DESC LIMIT 20`,
  )
    .bind(restaurantId)
    .all<{ id: string; rating: number; comment: string | null; created_at: number; display_name: string | null }>();
  return c.json({
    ratingAvg: restaurant.rating_avg,
    ratingCount: restaurant.rating_count,
    items: (rows.results ?? []).map((r) => ({
      id: r.id,
      rating: r.rating,
      comment: r.comment,
      customerName: r.display_name ?? "Customer",
      createdAt: r.created_at,
    })),
  });
});

// ── Favourites ──────────────────────────────────────────────────────────────

app.get("/favourites", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rows = await c.env.DB.prepare(
    `SELECT r.id, r.name, r.slug, r.description, r.image_url, r.delivery_mode, r.rating_avg, r.rating_count, r.min_order_poisha
     FROM favourites f JOIN restaurants r ON r.id = f.restaurant_id
     WHERE f.user_id = ? AND r.is_active = 1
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

export default app;
