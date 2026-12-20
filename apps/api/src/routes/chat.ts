import { Hono, type Context } from "hono";
import type { Env, UserRow } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";
import { isUniqueConstraintError } from "../lib/paymentClaims";
import { pushInBackground, sendPushToUser } from "../lib/push";
import { loadParentOrder } from "./orders";

// In-app order chat (Item 7, privacy model revised in remediation P5 / AI1 H6).
//
// Conversation model — vendor-scoped threads, never one group thread:
//   - Delivery thread: keyed by the PARENT order id. Participants:
//     customer, assigned rider, admin. NOT accessible to restaurant
//     partners at all (404, existence not leaked) — restaurant partners
//     use their own vendor thread below.
//   - Vendor thread: keyed by a SUB-ORDER id inside a parent order.
//     Participants: customer, the parent's assigned rider, the restaurant
//     owning that sub-order, admin. One vendor can never read another
//     vendor's thread (404) or learn its contents server-side.
//   - Legacy single order: one thread keyed by the order id (customer,
//     assigned rider, owning restaurant, admin) — unchanged.
// Reads: customer/rider/admin reading a PARENT id get the merged timeline
// (delivery thread + every vendor thread) because they are parties to all
// of them; a restaurant reading a parent id is denied, and reading a
// sub-order id only ever returns that one vendor's thread.
// Writes: POST to a parent id (customer/rider/admin) goes to the delivery
// thread unless body.vendorOrderId routes it to that vendor's thread;
// restaurants post only via their sub-order id. Push recipients are scoped
// the same way (a vendor only ever notifies customer/rider on its thread).
// Policies: cancelled/rejected orders or sub-orders are read-only
// (POST -> 409 chat_closed); delivered orders stay writable for support.
// Push bodies are generic (no message text, per AI1 M2). Sends accept an
// optional clientMessageId for exactly-once retry semantics (M3), and
// polls use a composite (created_at, id) cursor so same-millisecond
// messages can never be skipped (M4).

type Ctx = Context<{ Bindings: Env }>;
type SenderRole = "customer" | "rider" | "restaurant" | "admin";

interface ChatOrderRow {
  id: string;
  order_code: string;
  user_id: string;
  restaurant_id: string;
  rider_id: string | null;
  parent_order_id: string | null;
  status: string;
}

interface SubInfo {
  id: string;
  restaurant_id: string;
  status: string;
}

interface ResolvedChat {
  /** Response kind: parent target (merged delivery context) vs one order thread. */
  kind: "single" | "parent";
  /** Requested target id (parent id, sub id, or single order id). */
  targetId: string;
  orderCode: string;
  senderRole: SenderRole;
  participantRoles: SenderRole[];
  customerUserId: string;
  riderUserId: string | null;
  /** Parent context: all sub-orders + their restaurant owner user ids. */
  subs: SubInfo[];
  vendorOwnerBySubId: Map<string, string>;
  vendorNamesBySubId: Map<string, string>;
  /** True when a non-parent target is a multi-vendor sub-order thread. */
  isSubOrder: boolean;
  /** Default thread key for this resolution (parent id or order/sub id). */
  threadKey: string;
  /** Status used for the chat_closed write policy. */
  threadStatus: string;
  /** Recipients for a post to threadKey (vendor-scoped where applicable). */
  recipientUserIds: string[];
}

// A single login can be both the buyer and the assigned rider or shop.
// Only offer roles established from this order, never the account role alone.
function participants(customer: boolean, rider: boolean, shop: boolean): SenderRole[] {
  const roles: SenderRole[] = [];
  if (customer) roles.push("customer");
  if (rider) roles.push("rider");
  if (shop) roles.push("restaurant");
  return roles;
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

async function restaurantOwnerAndName(
  db: D1Database,
  restaurantId: string,
): Promise<{ ownerUserId: string | null; name: string | null }> {
  const restaurant = await db
    .prepare("SELECT owner_user_id, name FROM restaurants WHERE id = ?")
    .bind(restaurantId)
    .first<{ owner_user_id: string | null; name: string | null }>()
    .catch(() => null);
  return {
    ownerUserId: restaurant?.owner_user_id ?? null,
    name: restaurant?.name ?? null,
  };
}

function dedupe(ids: Array<string | null | undefined>): string[] {
  return [...new Set(ids.filter((id): id is string => !!id))];
}

/**
 * Resolve [targetId] (single order, sub-order, or parent id) plus this
 * user's role. Null = unknown target or not a participant of the thread
 * that target addresses (restaurant partners addressing a parent id are
 * deliberately null here: their thread is their sub-order id).
 */
async function resolveChat(c: Ctx, user: UserRow, targetId: string): Promise<ResolvedChat | null> {
  const db = c.env.DB;
  const parent = await loadParentOrder(db, targetId);
  if (parent) {
    const subs = await db
      .prepare("SELECT id, restaurant_id, status FROM orders WHERE parent_order_id = ?")
      .bind(parent.id)
      .all<SubInfo>()
      .catch(() => ({ results: [] as SubInfo[] }));
    const subList = subs.results ?? [];
    const myRestaurantId = await ownedRestaurantId(db, user.id);
    const mySub = myRestaurantId ? subList.find((s) => s.restaurant_id === myRestaurantId) : undefined;
    const myRiderId = await riderIdForUser(db, user.id);
    const isRider = !!parent.rider_id && myRiderId === parent.rider_id;
    const isCustomer = user.id === parent.user_id;
    const isAdmin = user.role === "admin";
    // Restaurant partners never join the parent delivery thread (P5 policy):
    // their conversation is their sub-order thread (target = sub id).
    if (!isCustomer && !isRider && !isAdmin) return null;
    const senderRole: SenderRole = isCustomer ? "customer" : isRider ? "rider" : "admin";
    const vendorOwnerBySubId = new Map<string, string>();
    const vendorNamesBySubId = new Map<string, string>();
    for (const sub of subList) {
      const meta = await restaurantOwnerAndName(db, sub.restaurant_id);
      if (meta.ownerUserId) vendorOwnerBySubId.set(sub.id, meta.ownerUserId);
      if (meta.name) vendorNamesBySubId.set(sub.id, meta.name);
    }
    const riderUserId = await userIdForRider(db, parent.rider_id);
    return {
      kind: "parent",
      targetId: parent.id,
      orderCode: parent.order_code,
      senderRole,
      participantRoles: participants(isCustomer, isRider, false),
      customerUserId: parent.user_id,
      riderUserId,
      subs: subList,
      vendorOwnerBySubId,
      vendorNamesBySubId,
      isSubOrder: false,
      threadKey: parent.id,
      threadStatus: parent.status,
      recipientUserIds: dedupe([parent.user_id, riderUserId]),
    };
  }

  const order = await db
    .prepare("SELECT * FROM orders WHERE id = ?")
    .bind(targetId)
    .first<ChatOrderRow>()
    .catch(() => null);
  if (!order) return null;
  // Sub-order threads inherit the parent's assigned rider.
  let riderIdEff = order.rider_id;
  if (!riderIdEff && order.parent_order_id) {
    const parent = await loadParentOrder(db, order.parent_order_id).catch(() => null);
    riderIdEff = parent?.rider_id ?? null;
  }
  const myRestaurantId = await ownedRestaurantId(db, user.id);
  const isRestaurant = !!myRestaurantId && myRestaurantId === order.restaurant_id;
  const myRiderId = await riderIdForUser(db, user.id);
  const isRider = !!riderIdEff && myRiderId === riderIdEff;
  const isCustomer = user.id === order.user_id;
  const isAdmin = user.role === "admin";
  if (!isCustomer && !isRider && !isRestaurant && !isAdmin) return null;
  const senderRole: SenderRole = isCustomer ? "customer" : isRider ? "rider" : isRestaurant ? "restaurant" : "admin";
  const restaurant = await restaurantOwnerAndName(db, order.restaurant_id);
  const isSubOrder = !!order.parent_order_id;
  const vendorNamesBySubId = new Map<string, string>();
  if (restaurant.name) vendorNamesBySubId.set(order.id, restaurant.name);
  const riderUserId = await userIdForRider(db, riderIdEff);
  return {
    kind: "single",
    targetId: order.id,
    orderCode: order.order_code,
    senderRole,
    participantRoles: participants(isCustomer, isRider, isRestaurant),
    customerUserId: order.user_id,
    riderUserId,
    subs: [],
    vendorOwnerBySubId: new Map(),
    vendorNamesBySubId,
    isSubOrder,
    threadKey: order.id,
    threadStatus: order.status,
    recipientUserIds: dedupe([order.user_id, riderUserId, restaurant.ownerUserId]),
  };
}

const app = new Hono<{ Bindings: Env }>();

interface ChatThreadMeta {
  threadKind: "delivery" | "vendor" | "order";
  threadId: string;
  vendorOrderId: string | null;
  vendorName: string | null;
}

function threadMetaFor(row: Record<string, unknown>, resolved: ResolvedChat): ChatThreadMeta {
  const orderId = typeof row.order_id === "string" && row.order_id ? row.order_id : null;
  const parentOrderId = typeof row.parent_order_id === "string" && row.parent_order_id ? row.parent_order_id : null;
  if (resolved.kind === "parent") {
    if (orderId) {
      return {
        threadKind: "vendor",
        threadId: orderId,
        vendorOrderId: orderId,
        vendorName: resolved.vendorNamesBySubId.get(orderId) ?? null,
      };
    }
    return {
      threadKind: "delivery",
      threadId: parentOrderId ?? resolved.targetId,
      vendorOrderId: null,
      vendorName: null,
    };
  }
  if (resolved.isSubOrder) {
    const subId = orderId ?? resolved.targetId;
    return {
      threadKind: "vendor",
      threadId: subId,
      vendorOrderId: subId,
      vendorName: resolved.vendorNamesBySubId.get(subId) ?? null,
    };
  }
  return {
    threadKind: "order",
    threadId: orderId ?? resolved.targetId,
    vendorOrderId: null,
    vendorName: null,
  };
}

function serializeMessage(m: Record<string, unknown>, userId: string, resolved: ResolvedChat) {
  return {
    id: m.id,
    senderUserId: m.sender_user_id,
    senderRole: m.sender_role,
    body: m.body,
    createdAt: m.created_at,
    isMine: m.sender_user_id === userId,
    ...threadMetaFor(m, resolved),
    ...(m.sender_role === "restaurant" && resolved.kind === "single" && !resolved.isSubOrder
      ? { vendorName: resolved.vendorNamesBySubId.get(resolved.targetId) ?? null } : {}),
  };
}

app.get("/:targetId/messages", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const resolved = await resolveChat(c, user, c.req.param("targetId"));
  if (!resolved) return c.json({ error: "order_not_found" }, 404);
  const afterRaw = Number(c.req.query("after") ?? 0);
  const after = Number.isFinite(afterRaw) && afterRaw > 0 ? Math.trunc(afterRaw) : 0;
  const afterId = typeof c.req.query("afterId") === "string" ? String(c.req.query("afterId")) : "";
  const limitRaw = Number(c.req.query("limit") ?? 100);
  const limit = Number.isFinite(limitRaw) ? Math.min(200, Math.max(1, Math.trunc(limitRaw) || 100)) : 100;
  // Composite (created_at, id) cursor: same-millisecond neighbours are
  // never skipped (AI1 M4). Binds end with [after, after, afterId, limit].
  const cursorSql = "(created_at > ? OR (created_at = ? AND id > ?))";
  let sql: string;
  let binds: unknown[];
  if (resolved.kind === "parent") {
    // Merged timeline for customer/rider/admin: delivery thread + vendor threads.
    const subIds = resolved.subs.map((s) => s.id);
    const threadSql = subIds.length
      ? `(parent_order_id = ? OR order_id IN (${subIds.map(() => "?").join(", ")}))`
      : "parent_order_id = ?";
    sql = `SELECT id, sender_user_id, sender_role, body, created_at, order_id, parent_order_id FROM order_messages WHERE ${threadSql} AND ${cursorSql} ORDER BY created_at ASC, id ASC LIMIT ?`;
    binds = [resolved.threadKey, ...subIds, after, after, afterId, limit];
  } else {
    sql = `SELECT id, sender_user_id, sender_role, body, created_at, order_id, parent_order_id FROM order_messages WHERE order_id = ? AND ${cursorSql} ORDER BY created_at ASC, id ASC LIMIT ?`;
    binds = [resolved.threadKey, after, after, afterId, limit];
  }
  const rows = await c.env.DB.prepare(sql).bind(...binds).all<Record<string, unknown>>();
  const messages = (rows.results ?? []).map((m) => serializeMessage(m, user.id, resolved));
  // Reply targets for customers/riders/admins reading a merged parent
  // timeline: each sub-order is a private vendor thread that can be
  // addressed by POSTing vendorOrderId to the parent target.
  const vendors = resolved.kind === "parent"
    ? resolved.subs.map((sub) => ({
      vendorOrderId: sub.id,
      restaurantId: sub.restaurant_id,
      restaurantName: resolved.vendorNamesBySubId.get(sub.id) ?? null,
      status: sub.status,
    }))
    : [];
  return c.json({
    targetId: resolved.targetId,
    kind: resolved.kind,
    orderCode: resolved.orderCode,
    messages,
    vendors,
  });
});

app.post("/:targetId/messages", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const resolved = await resolveChat(c, user, c.req.param("targetId"));
  if (!resolved) return c.json({ error: "order_not_found" }, 404);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  // Old clients omit workspace and retain the original role precedence.
  if (body.workspace !== undefined) {
    const role = resolved.participantRoles.find(role => role === body.workspace);
    if (!role) return c.json({ error: "invalid_chat_workspace" }, 403);
    resolved.senderRole = role;
  }
  const text = typeof body.body === "string" ? body.body.trim() : "";
  if (!text) return c.json({ error: "valid_message_required" }, 400);
  if (text.length > 1000) return c.json({ error: "message_too_long" }, 400);
  // Optional key for legacy/no-retry API callers: omitting it is accepted
  // but provides NO exactly-once retry protection. The shipped Android client
  // always supplies a valid key (AI1 M3).
  const clientMessageId =
    body.clientMessageId === undefined || body.clientMessageId === null
      ? null
      : typeof body.clientMessageId === "string" && /^[A-Za-z0-9-]{8,128}$/.test(body.clientMessageId)
        ? body.clientMessageId
        : undefined;
  if (clientMessageId === undefined) return c.json({ error: "valid_client_message_id_required" }, 400);
  const vendorOrderId = typeof body.vendorOrderId === "string" && body.vendorOrderId ? body.vendorOrderId : null;

  // Thread routing (P5): parent posts default to the delivery thread;
  // vendorOrderId routes customer/rider/admin posts into that vendor's
  // private thread. Restaurant senders only ever reach their sub thread
  // (their resolved threadKey), never the parent delivery thread.
  let threadKey = resolved.threadKey;
  let threadIsParent = resolved.kind === "parent";
  let recipients = resolved.recipientUserIds;
  let writeStatus = resolved.threadStatus;
  if (resolved.kind === "parent" && vendorOrderId) {
    const sub = resolved.subs.find((s) => s.id === vendorOrderId);
    if (!sub) return c.json({ error: "order_not_found" }, 404);
    threadKey = sub.id;
    threadIsParent = false;
    writeStatus = sub.status;
    recipients = dedupe([resolved.customerUserId, resolved.riderUserId, resolved.vendorOwnerBySubId.get(sub.id) ?? null]);
  }
  // Terminal write policy (AI1 M6): cancelled/rejected threads are
  // read-only; delivered stays open for support messages.
  if (writeStatus === "cancelled" || writeStatus === "rejected") {
    return c.json({ error: "chat_closed" }, 409);
  }

  const findByClientId = async () => {
    if (!clientMessageId) return null;
    const sql = threadIsParent
      ? "SELECT id, sender_user_id, sender_role, body, created_at, order_id, parent_order_id FROM order_messages WHERE sender_user_id = ? AND parent_order_id = ? AND client_message_id = ?"
      : "SELECT id, sender_user_id, sender_role, body, created_at, order_id, parent_order_id FROM order_messages WHERE sender_user_id = ? AND order_id = ? AND client_message_id = ?";
    return c.env.DB.prepare(sql).bind(user.id, threadKey, clientMessageId).first<Record<string, unknown>>().catch(() => null);
  };

  if (clientMessageId) {
    const existing = await findByClientId();
    if (existing) {
      if (String(existing.body ?? "") !== text || (body.workspace !== undefined && existing.sender_role !== resolved.senderRole)) return c.json({ error: "client_message_id_conflict" }, 409);
      return c.json({ message: serializeMessage(existing, user.id, resolved), replayed: true });
    }
  }

  const now = Date.now();
  const id = randomId();
  try {
    if (threadIsParent) {
      await c.env.DB.prepare(
        "INSERT INTO order_messages (id, order_id, parent_order_id, sender_user_id, sender_role, body, created_at, client_message_id) VALUES (?, NULL, ?, ?, ?, ?, ?, ?)",
      ).bind(id, threadKey, user.id, resolved.senderRole, text, now, clientMessageId).run();
    } else {
      await c.env.DB.prepare(
        "INSERT INTO order_messages (id, order_id, parent_order_id, sender_user_id, sender_role, body, created_at, client_message_id) VALUES (?, ?, NULL, ?, ?, ?, ?, ?)",
      ).bind(id, threadKey, user.id, resolved.senderRole, text, now, clientMessageId).run();
    }
  } catch (e) {
    if (clientMessageId && isUniqueConstraintError(e)) {
      const existing = await findByClientId();
      if (existing) {
        if (String(existing.body ?? "") !== text || (body.workspace !== undefined && existing.sender_role !== resolved.senderRole)) return c.json({ error: "client_message_id_conflict" }, 409);
        return c.json({ message: serializeMessage(existing, user.id, resolved), replayed: true });
      }
    }
    throw e;
  }

  const titleByRole: Record<SenderRole, string> = {
    customer: "New message from the customer",
    rider: "New message from your rider",
    restaurant: "New message from the restaurant",
    admin: "New message from FoodBuzz support",
  };
  for (const recipientId of [...new Set(recipients)]) {
    if (recipientId === user.id) continue;
    // AI1 M2: notifications never carry message text (lock-screen privacy).
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, recipientId, titleByRole[resolved.senderRole], `${resolved.orderCode}: open the chat to read the message`, {
        orderId: threadKey,
        orderCode: resolved.orderCode,
        workspace: recipientId === resolved.customerUserId ? "customer" : recipientId === resolved.riderUserId ? "rider" : "restaurant",
        type: "chat_message",
      }),
    );
  }
  return c.json({
    message: serializeMessage({
      id,
      sender_user_id: user.id,
      sender_role: resolved.senderRole,
      body: text,
      created_at: now,
      order_id: threadIsParent ? null : threadKey,
      parent_order_id: threadIsParent ? threadKey : null,
    }, user.id, resolved),
  }, 201);
});

export default app;
