import { Hono, type Context } from "hono";
import type { Env, UserRow } from "../env";
import { requireUser } from "../lib/auth";
import { randomId, randomToken, sha256Hex } from "../lib/crypto";
import { canTransition, eventStatement } from "../lib/orderStatus";
import { serializeOrder } from "./orders";
import { pushInBackground, sendPushToUser } from "../lib/push";

interface RestaurantRow {
  id: string;
  owner_user_id: string | null;
  name: string;
  slug: string;
  description: string | null;
  image_url: string | null;
  address_text: string | null;
  delivery_mode: string;
  commission_percent: number;
  is_open: number;
  is_active: number;
  rating_avg: number;
  rating_count: number;
  min_order_poisha: number;
}

const serializeRestaurant = (r: RestaurantRow) => ({
  id: r.id,
  name: r.name,
  slug: r.slug,
  description: r.description,
  imageUrl: r.image_url,
  addressText: r.address_text,
  deliveryMode: r.delivery_mode,
  commissionPercent: r.commission_percent,
  isOpen: r.is_open === 1,
  isActive: r.is_active === 1,
  ratingAvg: r.rating_avg,
  ratingCount: r.rating_count,
  minOrderPoisha: r.min_order_poisha,
});

async function ownedRestaurant(
  db: D1Database,
  user: UserRow,
): Promise<RestaurantRow | null> {
  return db
    .prepare("SELECT * FROM restaurants WHERE owner_user_id = ? ORDER BY created_at LIMIT 1")
    .bind(user.id)
    .first<RestaurantRow>();
}

const app = new Hono<{ Bindings: Env }>();

async function requirePartner(c: Context<{ Bindings: Env }>) {
  const user = await requireUser(c);
  if (!user) return { user: null, restaurant: null, status: 401 as const };
  const restaurant = await ownedRestaurant(c.env.DB, user);
  if (!restaurant) return { user, restaurant: null, status: 404 as const };
  return { user, restaurant, status: 200 as const };
}

app.get("/restaurant", async (c) => {
  const { user, restaurant, status } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, status);
  return c.json({ restaurant: serializeRestaurant(restaurant) });
});

app.patch("/restaurant", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (typeof b.isOpen === "boolean") { updates.push("is_open = ?"); values.push(b.isOpen ? 1 : 0); }
  if (typeof b.name === "string" && b.name.trim()) { updates.push("name = ?"); values.push(b.name.trim().slice(0, 120)); }
  if (typeof b.description === "string") { updates.push("description = ?"); values.push(b.description.slice(0, 500)); }
  if (typeof b.minOrderPoisha === "number" && Number.isInteger(b.minOrderPoisha) && b.minOrderPoisha >= 0) {
    updates.push("min_order_poisha = ?"); values.push(b.minOrderPoisha);
  }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), restaurant.id);
  await c.env.DB.prepare(`UPDATE restaurants SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  const updated = await c.env.DB.prepare("SELECT * FROM restaurants WHERE id = ?").bind(restaurant.id).first<RestaurantRow>();
  return c.json({ restaurant: updated ? serializeRestaurant(updated) : null });
});

app.get("/menu", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const categories = await c.env.DB.prepare(
    "SELECT id, name, sort_order FROM categories WHERE restaurant_id = ? ORDER BY sort_order, name",
  ).bind(restaurant.id).all();
  const items = await c.env.DB.prepare(
    "SELECT id, category_id, name, description, price_poisha, image_url, is_veg, is_available FROM menu_items WHERE restaurant_id = ? ORDER BY sort_order, name",
  ).bind(restaurant.id).all();
  return c.json({ categories: categories.results, items: items.results });
});

app.post("/categories", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const body = await c.req.json().catch(() => ({}));
  const name = typeof (body as Record<string, unknown>).name === "string"
    ? ((body as Record<string, unknown>).name as string).trim().slice(0, 80)
    : "";
  if (!name) return c.json({ error: "category_name_required" }, 400);
  const id = randomId();
  await c.env.DB.prepare("INSERT INTO categories (id, restaurant_id, name, sort_order) VALUES (?, ?, ?, ?)")
    .bind(id, restaurant.id, name, 0)
    .run();
  return c.json({ category: { id, name } }, 201);
});

app.post("/menu-items", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const name = typeof b.name === "string" ? b.name.trim().slice(0, 160) : "";
  const pricePoisha = b.pricePoisha;
  if (!name || typeof pricePoisha !== "number" || !Number.isInteger(pricePoisha) || pricePoisha <= 0) {
    return c.json({ error: "valid_name_and_price_required" }, 400);
  }
  let categoryId: string | null = null;
  if (typeof b.categoryId === "string" && b.categoryId) {
    const cat = await c.env.DB.prepare("SELECT id FROM categories WHERE id = ? AND restaurant_id = ?")
      .bind(b.categoryId, restaurant.id)
      .first<{ id: string }>();
    if (!cat) return c.json({ error: "category_not_found" }, 422);
    categoryId = cat.id;
  }
  const now = Date.now();
  const id = randomId();
  await c.env.DB.prepare(
    `INSERT INTO menu_items (id, restaurant_id, category_id, name, description, price_poisha, image_url, is_veg, is_available, sort_order, created_at, updated_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, 1, 0, ?, ?)`,
  )
    .bind(
      id, restaurant.id, categoryId, name,
      typeof b.description === "string" ? b.description.slice(0, 500) : null,
      pricePoisha,
      typeof b.imageUrl === "string" ? b.imageUrl : null,
      b.isVeg === true ? 1 : 0,
      now, now,
    )
    .run();
  return c.json({ item: { id, name, pricePoisha } }, 201);
});

app.patch("/menu-items/:id", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const itemId = c.req.param("id");
  const owned = await c.env.DB.prepare("SELECT id FROM menu_items WHERE id = ? AND restaurant_id = ?")
    .bind(itemId, restaurant.id)
    .first<{ id: string }>();
  if (!owned) return c.json({ error: "item_not_found" }, 404);

  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (typeof b.name === "string" && b.name.trim()) { updates.push("name = ?"); values.push(b.name.trim().slice(0, 160)); }
  if (typeof b.description === "string") { updates.push("description = ?"); values.push(b.description.slice(0, 500)); }
  if (typeof b.pricePoisha === "number" && Number.isInteger(b.pricePoisha) && b.pricePoisha > 0) {
    updates.push("price_poisha = ?"); values.push(b.pricePoisha);
  }
  if (typeof b.isAvailable === "boolean") { updates.push("is_available = ?"); values.push(b.isAvailable ? 1 : 0); }
  if (typeof b.isVeg === "boolean") { updates.push("is_veg = ?"); values.push(b.isVeg ? 1 : 0); }
  if (typeof b.imageUrl === "string" || b.imageUrl === null) { updates.push("image_url = ?"); values.push(b.imageUrl as string | null); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), itemId);
  await c.env.DB.prepare(`UPDATE menu_items SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  return c.json({ ok: true });
});

app.get("/orders", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const filter = c.req.query("filter") ?? "active";
  const where =
    filter === "history"
      ? "status IN ('delivered','cancelled','rejected')"
      : filter === "new"
        ? "status = 'placed'"
        : "status NOT IN ('delivered','cancelled','rejected')";
  const rows = await c.env.DB.prepare(
    `SELECT id FROM orders WHERE restaurant_id = ? AND ${where} ORDER BY placed_at DESC LIMIT 100`,
  ).bind(restaurant.id).all<{ id: string }>();
  const orders = [];
  for (const r of rows.results ?? []) {
    const o = await serializeOrder(c.env.DB, r.id);
    if (o) orders.push(o);
  }
  return c.json({ items: orders });
});

const ACTION_TO_STATUS: Record<string, string> = {
  accept: "accepted",
  reject: "rejected",
  preparing: "preparing",
  ready: "ready",
  handover: "picked_up",
  "on-the-way": "on_the_way",
  delivered: "delivered",
};

app.post("/orders/:id/transition", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const orderId = c.req.param("id");
  const order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ? AND restaurant_id = ?")
    .bind(orderId, restaurant.id)
    .first<Record<string, unknown>>();
  if (!order) return c.json({ error: "order_not_found" }, 404);

  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const action = typeof b.action === "string" ? b.action : "";
  const now = Date.now();

  // Assigning the restaurant's OWN rider doesn't change status — it enables handover + tracking link.
  if (action === "assign-rider") {
    if (order.delivery_type !== "restaurant") return c.json({ error: "platform_delivery_order" }, 409);
    const riderName = typeof b.riderName === "string" ? b.riderName.trim().slice(0, 80) : "";
    const riderPhone = typeof b.riderPhone === "string" ? b.riderPhone.trim().slice(0, 20) : "";
    if (!riderName || !riderPhone) return c.json({ error: "rider_name_and_phone_required" }, 400);
    await c.env.DB.batch([
      c.env.DB.prepare("UPDATE orders SET restaurant_rider_name = ?, restaurant_rider_phone = ?, updated_at = ? WHERE id = ?")
        .bind(riderName, riderPhone, now, orderId),
      eventStatement(c.env.DB, orderId, String(order.status), `Restaurant rider assigned: ${riderName}`, "restaurant", user.id, now),
    ]);
    return c.json({ order: await serializeOrder(c.env.DB, orderId) });
  }

  const toStatus = ACTION_TO_STATUS[action];
  if (!toStatus) return c.json({ error: "invalid_action" }, 400);

  // Prepaid (bKash/Nagad) orders must be verified paid before the kitchen accepts.
  if (action === "accept" && order.payment_method !== "cod" && order.payment_status !== "paid") {
    return c.json({ error: "payment_not_verified" }, 409);
  }
  if (action === "handover") {
    if (order.delivery_type !== "restaurant") return c.json({ error: "platform_delivery_use_rider_app" }, 409);
    if (!order.restaurant_rider_name) return c.json({ error: "assign_rider_first" }, 422);
  }
  if (!canTransition(String(order.status), toStatus)) {
    return c.json({ error: "invalid_status_transition", from: order.status, to: toStatus }, 409);
  }

  const notes: Record<string, string | null> = {
    accept: "Restaurant accepted the order",
    reject: typeof b.reason === "string" ? b.reason.slice(0, 200) : "Rejected by restaurant",
    preparing: "Preparing your food",
    ready: "Ready for pickup",
    handover: `Handed to restaurant rider ${String(order.restaurant_rider_name ?? "")}`.trim(),
    "on-the-way": "On the way",
    delivered: "Delivered",
  };

  const statements: D1PreparedStatement[] = [
    c.env.DB.prepare("UPDATE orders SET status = ?, updated_at = ? WHERE id = ?").bind(toStatus, now, orderId),
    eventStatement(c.env.DB, orderId, toStatus, notes[action] ?? null, "restaurant", user.id, now),
  ];
  if (action === "accept" && typeof b.prepTimeMin === "number") {
    statements.push(
      c.env.DB.prepare("UPDATE orders SET prep_time_min = ? WHERE id = ?").bind(b.prepTimeMin, orderId),
    );
  }
  await c.env.DB.batch(statements);
  pushInBackground(
    c,
    sendPushToUser(
      c.env.DB,
      c.env,
      String(order.user_id),
      `Order ${String(order.order_code)} update`,
      notes[action] ?? toStatus,
      { orderId, type: "order_status", status: toStatus },
    ),
  );
  return c.json({ order: await serializeOrder(c.env.DB, orderId) });
});

// Browser tracking link for the restaurant's own rider (no app install needed).
app.post("/orders/:id/tracking-link", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const orderId = c.req.param("id");
  const order = await c.env.DB.prepare("SELECT delivery_type FROM orders WHERE id = ? AND restaurant_id = ?")
    .bind(orderId, restaurant.id)
    .first<{ delivery_type: string }>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.delivery_type !== "restaurant") return c.json({ error: "platform_delivery_uses_rider_app" }, 409);
  const token = randomToken(24);
  await c.env.DB.prepare("UPDATE orders SET tracking_token_hash = ? WHERE id = ?")
    .bind(await sha256Hex(token), orderId)
    .run();
  return c.json({ token, path: `/track.html?token=${token}&mode=rider` });
});

export default app;
