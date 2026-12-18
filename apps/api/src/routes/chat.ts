import { Hono, type Context } from "hono";
import type { Env, UserRow } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";
import { pushInBackground, sendPushToUser } from "../lib/push";
import { loadParentOrder } from "./orders";

// In-app order chat (Item 7). One conversation per customer-facing
// delivery: a single order id, or a parent (multi-vendor) order id.
// Access is participant-only and resolved server-side for every request:
//   - customer: the order/parent owner (orders.user_id / parent.user_id)
//   - rider:    the assigned platform rider (riders.user_id -> rider_id)
//   - restaurant: a partner owning the restaurant (single) or any vendor
//                 restaurant in the parent's sub-orders (parent)
//   - admin:    platform admins (support)
// Non-participants (and unknown ids) get the same 404, so chat existence
// is never leaked. Push is best-effort to the other participants.

type Ctx = Context<{ Bindings: Env }>;
type SenderRole = "customer" | "rider" | "restaurant" | "admin";

interface ChatOrderRow {
  id: string;
  order_code: string;
  user_id: string;
  restaurant_id: string;
  rider_id: string | null;
}

interface ResolvedChat {
  kind: "single" | "parent";
  targetId: string;
  orderCode: string;
  senderRole: SenderRole;
  /** User ids to notify on send (excluding the sender, resolved at send time). */
  recipientUserIds: string[];
}

async function riderIdForUser(db: D1Database, userId: string): Promise<string | null> {
  const rider = await db
    .prepare("SELECT id FROM riders WHERE user_id = ?")
    .bind(userId)
    .first<{ id: string }>()
    .catch(() => null);
  return rider?.id ?? null;
}

async function userIdForRider(db: D1Database, riderId: string | null): Promise<string | null> {
  if (!riderId) return null;
  const rider = await db
    .prepare("SELECT user_id FROM riders WHERE id = ?")
    .bind(riderId)
    .first<{ user_id: string }>()
    .catch(() => null);
  return rider?.user_id ?? null;
}

async function ownedRestaurantId(db: D1Database, userId: string): Promise<string | null> {
  const restaurant = await db
    .prepare("SELECT id FROM restaurants WHERE owner_user_id = ? ORDER BY created_at LIMIT 1")
    .bind(userId)
    .first<{ id: string }>()
    .catch(() => null);
  return restaurant?.id ?? null;
}

async function restaurantOwnerUserId(db: D1Database, restaurantId: string): Promise<string | null> {
  const restaurant = await db
    .prepare("SELECT owner_user_id FROM restaurants WHERE id = ?")
    .bind(restaurantId)
    .first<{ owner_user_id: string | null }>()
    .catch(() => null);
  return restaurant?.owner_user_id ?? null;
}

/**
 * Resolve the conversation for [targetId] (single order id or parent id)
 * and this user's role in it. Null = unknown target or non-participant.
 */
async function resolveChat(c: Ctx, user: UserRow, targetId: string): Promise<ResolvedChat | null> {
  const db = c.env.DB;
  const parent = await loadParentOrder(db, targetId);
  if (parent) {
    const subs = await db
      .prepare("SELECT restaurant_id FROM orders WHERE parent_order_id = ?")
      .bind(parent.id)
      .all<{ restaurant_id: string }>()
      .catch(() => ({ results: [] as Array<{ restaurant_id: string }> }));
    const restaurantIds = [...new Set((subs.results ?? []).map((s) => s.restaurant_id))];
    const myRestaurantId = await ownedRestaurantId(db, user.id);
    const isRestaurant = !!myRestaurantId && restaurantIds.includes(myRestaurantId);
    const myRiderId = await riderIdForUser(db, user.id);
    const isRider = !!parent.rider_id && myRiderId === parent.rider_id;
    const isCustomer = user.id === parent.user_id;
    if (!isCustomer && !isRider && !isRestaurant && user.role !== "admin") return null;
    const senderRole: SenderRole = isCustomer ? "customer" : isRider ? "rider" : isRestaurant ? "restaurant" : "admin";
    const owners: string[] = [];
    for (const rid of restaurantIds) {
      const owner = await restaurantOwnerUserId(db, rid);
      if (owner) owners.push(owner);
    }
    const riderUserId = await userIdForRider(db, parent.rider_id);
    return {
      kind: "parent",
      targetId: parent.id,
      orderCode: parent.order_code,
      senderRole,
      recipientUserIds: [parent.user_id, riderUserId, ...owners].filter((id): id is string => !!id),
    };
  }

  const order = await db
    .prepare("SELECT * FROM orders WHERE id = ?")
    .bind(targetId)
    .first<ChatOrderRow>()
    .catch(() => null);
  if (!order) return null;
  const myRestaurantId = await ownedRestaurantId(db, user.id);
  const isRestaurant = !!myRestaurantId && myRestaurantId === order.restaurant_id;
  const myRiderId = await riderIdForUser(db, user.id);
  const isRider = !!order.rider_id && myRiderId === order.rider_id;
  const isCustomer = user.id === order.user_id;
  if (!isCustomer && !isRider && !isRestaurant && user.role !== "admin") return null;
  const senderRole: SenderRole = isCustomer ? "customer" : isRider ? "rider" : isRestaurant ? "restaurant" : "admin";
  const owner = await restaurantOwnerUserId(db, order.restaurant_id);
  const riderUserId = await userIdForRider(db, order.rider_id);
  return {
    kind: "single",
    targetId: order.id,
    orderCode: order.order_code,
    senderRole,
    recipientUserIds: [order.user_id, riderUserId, owner].filter((id): id is string => !!id),
  };
}

const app = new Hono<{ Bindings: Env }>();

app.get("/:targetId/messages", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const resolved = await resolveChat(c, user, c.req.param("targetId"));
  if (!resolved) return c.json({ error: "order_not_found" }, 404);
  const afterRaw = Number(c.req.query("after") ?? 0);
  const after = Number.isFinite(afterRaw) && afterRaw > 0 ? Math.trunc(afterRaw) : 0;
  const limitRaw = Number(c.req.query("limit") ?? 100);
  const limit = Number.isFinite(limitRaw) ? Math.min(200, Math.max(1, Math.trunc(limitRaw) || 100)) : 100;
  const sql =
    resolved.kind === "parent"
      ? "SELECT id, sender_user_id, sender_role, body, created_at FROM order_messages WHERE parent_order_id = ? AND created_at > ? ORDER BY created_at ASC, id ASC LIMIT ?"
      : "SELECT id, sender_user_id, sender_role, body, created_at FROM order_messages WHERE order_id = ? AND created_at > ? ORDER BY created_at ASC, id ASC LIMIT ?";
  const rows = await c.env.DB.prepare(sql).bind(resolved.targetId, after, limit).all<Record<string, unknown>>();
  const messages = (rows.results ?? []).map((m) => ({
    id: m.id,
    senderUserId: m.sender_user_id,
    senderRole: m.sender_role,
    body: m.body,
    createdAt: m.created_at,
    isMine: m.sender_user_id === user.id,
  }));
  return c.json({ targetId: resolved.targetId, kind: resolved.kind, orderCode: resolved.orderCode, messages });
});

app.post("/:targetId/messages", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const resolved = await resolveChat(c, user, c.req.param("targetId"));
  if (!resolved) return c.json({ error: "order_not_found" }, 404);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const text = typeof body.body === "string" ? body.body.trim() : "";
  if (!text) return c.json({ error: "valid_message_required" }, 400);
  if (text.length > 1000) return c.json({ error: "message_too_long" }, 400);
  const now = Date.now();
  const id = randomId();
  if (resolved.kind === "parent") {
    await c.env.DB.prepare(
      "INSERT INTO order_messages (id, order_id, parent_order_id, sender_user_id, sender_role, body, created_at) VALUES (?, NULL, ?, ?, ?, ?, ?)",
    ).bind(id, resolved.targetId, user.id, resolved.senderRole, text, now).run();
  } else {
    await c.env.DB.prepare(
      "INSERT INTO order_messages (id, order_id, parent_order_id, sender_user_id, sender_role, body, created_at) VALUES (?, ?, NULL, ?, ?, ?, ?)",
    ).bind(id, resolved.targetId, user.id, resolved.senderRole, text, now).run();
  }
  const titleByRole: Record<SenderRole, string> = {
    customer: "New message from the customer",
    rider: "New message from your rider",
    restaurant: "New message from the restaurant",
    admin: "New message from FoodBuzz support",
  };
  for (const recipientId of [...new Set(resolved.recipientUserIds)]) {
    if (recipientId === user.id) continue;
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, recipientId, titleByRole[resolved.senderRole], `${resolved.orderCode}: ${text.slice(0, 120)}`, {
        orderId: resolved.targetId,
        type: "chat_message",
      }),
    );
  }
  return c.json({
    message: {
      id,
      senderUserId: user.id,
      senderRole: resolved.senderRole,
      body: text,
      createdAt: now,
      isMine: true,
    },
  }, 201);
});

export default app;
