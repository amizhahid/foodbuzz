import { Hono, type Context } from "hono";
import type { Env, UserRow } from "../env";
import { requireUser } from "../lib/auth";
import { canTransition, eventStatement } from "../lib/orderStatus";
import { haversineKm } from "../lib/pricing";
import { serializeOrder } from "./orders";
import { pushInBackground, sendPushToUser } from "../lib/push";

type Ctx = Context<{ Bindings: Env }>;

/** Returns {user} or an error status: 401 unauthenticated, 403 non-admin. */
async function requireAdmin(c: Ctx): Promise<{ user: UserRow | null; status: 200 | 401 | 403 }> {
  const user = await requireUser(c);
  if (!user) return { user: null, status: 401 };
  if (user.role !== "admin") return { user: null, status: 403 };
  return { user, status: 200 };
}

const app = new Hono<{ Bindings: Env }>();

app.get("/stats", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const db = c.env.DB;
  const since = Date.now() - 24 * 60 * 60 * 1000;
  const [ordersToday, pendingClaims, activeOrders, ridersOnline, revenue, codDue] = await Promise.all([
    db.prepare("SELECT COUNT(*) AS n FROM orders WHERE placed_at >= ?").bind(since).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM payment_claims WHERE status = 'pending'").first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM orders WHERE status NOT IN ('delivered','cancelled','rejected')").first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM riders WHERE is_online = 1 AND is_verified = 1").first<{ n: number }>(),
    db.prepare("SELECT IFNULL(SUM(total_poisha),0) AS s FROM orders WHERE payment_status = 'paid'").first<{ s: number }>(),
    db.prepare("SELECT IFNULL(SUM(total_poisha),0) AS s FROM orders WHERE payment_status = 'cod_due'").first<{ s: number }>(),
  ]);
  return c.json({
    ordersToday: ordersToday?.n ?? 0,
    pendingClaims: pendingClaims?.n ?? 0,
    activeOrders: activeOrders?.n ?? 0,
    ridersOnline: ridersOnline?.n ?? 0,
    paidRevenuePoisha: revenue?.s ?? 0,
    codDuePoisha: codDue?.s ?? 0,
  });
});

// ── Manual bKash/Nagad verification queue ──────────────────────────────────

app.get("/payment-claims", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const claimStatus = c.req.query("status") ?? "pending";
  const rows = await c.env.DB.prepare(
    `SELECT pc.id, pc.order_id, pc.method, pc.trx_id, pc.sender_number, pc.amount_poisha, pc.status, pc.created_at,
            o.order_code, o.total_poisha, o.status AS order_status, o.payment_status,
            r.name AS restaurant_name, u.email AS customer_email
     FROM payment_claims pc
     JOIN orders o ON o.id = pc.order_id
     JOIN restaurants r ON r.id = o.restaurant_id
     JOIN users u ON u.id = o.user_id
     WHERE pc.status = ?
     ORDER BY pc.created_at ASC LIMIT 100`,
  ).bind(claimStatus).all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    orderId: r.order_id,
    orderCode: r.order_code,
    method: r.method,
    trxId: r.trx_id,
    senderNumber: r.sender_number,
    amountPoisha: r.amount_poisha,
    status: r.status,
    createdAt: r.created_at,
    orderTotalPoisha: r.total_poisha,
    orderStatus: r.order_status,
    paymentStatus: r.payment_status,
    restaurantName: r.restaurant_name,
    customerEmail: r.customer_email,
  }));
  return c.json({ items });
});

app.post("/payment-claims/:id/verify", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const claimId = c.req.param("id");
  const claim = await c.env.DB.prepare("SELECT * FROM payment_claims WHERE id = ?").bind(claimId).first<Record<string, unknown>>();
  if (!claim || claim.status !== "pending") return c.json({ error: "claim_not_pending" }, 409);
  const now = Date.now();
  await c.env.DB.batch([
    c.env.DB.prepare("UPDATE payment_claims SET status = 'verified', verified_by = ?, verified_at = ? WHERE id = ?")
      .bind(user.id, now, claimId),
    c.env.DB.prepare("UPDATE orders SET payment_status = 'paid', updated_at = ? WHERE id = ?")
      .bind(now, String(claim.order_id)),
    eventStatement(c.env.DB, String(claim.order_id), "payment_verified", `${String(claim.method).toUpperCase()} payment verified (TrxID ${String(claim.trx_id)})`, "admin", user.id, now),
  ]);
  const verifiedOrder = await c.env.DB.prepare("SELECT user_id FROM orders WHERE id = ?")
    .bind(String(claim.order_id))
    .first<{ user_id: string }>();
  if (verifiedOrder) {
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, verifiedOrder.user_id, "Payment verified", "Your payment is confirmed — the restaurant can now start your order.", { orderId: String(claim.order_id), type: "payment_verified" }),
    );
  }
  return c.json({ ok: true, order: await serializeOrder(c.env.DB, String(claim.order_id)) });
});

app.post("/payment-claims/:id/reject", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const claimId = c.req.param("id");
  const claim = await c.env.DB.prepare("SELECT * FROM payment_claims WHERE id = ?").bind(claimId).first<Record<string, unknown>>();
  if (!claim || claim.status !== "pending") return c.json({ error: "claim_not_pending" }, 409);
  const body = await c.req.json().catch(() => ({}));
  const reason = typeof (body as Record<string, unknown>).reason === "string"
    ? ((body as Record<string, unknown>).reason as string).slice(0, 200)
    : "Payment could not be verified";
  const now = Date.now();
  await c.env.DB.batch([
    c.env.DB.prepare("UPDATE payment_claims SET status = 'rejected', reject_reason = ?, verified_by = ?, verified_at = ? WHERE id = ?")
      .bind(reason, user.id, now, claimId),
    c.env.DB.prepare("UPDATE orders SET payment_status = 'unpaid', updated_at = ? WHERE id = ?")
      .bind(now, String(claim.order_id)),
    eventStatement(c.env.DB, String(claim.order_id), "payment_rejected", reason, "admin", user.id, now),
  ]);
  const rejectedOrder = await c.env.DB.prepare("SELECT user_id FROM orders WHERE id = ?")
    .bind(String(claim.order_id))
    .first<{ user_id: string }>();
  if (rejectedOrder) {
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, rejectedOrder.user_id, "Payment needs attention", reason, { orderId: String(claim.order_id), type: "payment_rejected" }),
    );
  }
  return c.json({ ok: true, order: await serializeOrder(c.env.DB, String(claim.order_id)) });
});

// ── Orders + dispatch ───────────────────────────────────────────────────────

app.get("/orders", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const statusFilter = c.req.query("status");
  const typeFilter = c.req.query("deliveryType");
  const clauses: string[] = [];
  const binds: Array<string | number> = [];
  if (statusFilter) { clauses.push("status = ?"); binds.push(statusFilter); }
  if (typeFilter) { clauses.push("delivery_type = ?"); binds.push(typeFilter); }
  const where = clauses.length ? `WHERE ${clauses.join(" AND ")}` : "";
  const rows = await c.env.DB.prepare(`SELECT id FROM orders ${where} ORDER BY placed_at DESC LIMIT 100`)
    .bind(...binds)
    .all<{ id: string }>();
  const orders = [];
  for (const r of rows.results ?? []) {
    const o = await serializeOrder(c.env.DB, r.id);
    if (o) orders.push(o);
  }
  return c.json({ items: orders });
});

interface RiderCandidate {
  id: string;
  user_id: string;
  current_lat: number | null;
  current_lng: number | null;
  last_seen_at: number | null;
}

async function assignRiderToOrder(
  db: D1Database,
  orderId: string,
  riderId: string,
  adminId: string,
  note: string,
) {
  const now = Date.now();
  await db.batch([
    db.prepare("UPDATE orders SET rider_id = ?, updated_at = ? WHERE id = ?").bind(riderId, now, orderId),
    eventStatement(db, orderId, "rider_assigned", note, "admin", adminId, now),
  ]);
}

app.post("/orders/:id/auto-dispatch", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const orderId = c.req.param("id");
  const order = await c.env.DB.prepare(
    "SELECT o.*, r.lat AS r_lat, r.lng AS r_lng FROM orders o JOIN restaurants r ON r.id = o.restaurant_id WHERE o.id = ?",
  ).bind(orderId).first<Record<string, unknown>>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.delivery_type !== "platform") return c.json({ error: "restaurant_delivery_order" }, 409);
  if (!["accepted", "preparing", "ready"].includes(String(order.status))) {
    return c.json({ error: "order_not_ready_for_dispatch", status: order.status }, 409);
  }
  if (order.rider_id) return c.json({ error: "rider_already_assigned" }, 409);

  // Free riders: verified, active, online, and not already on a picked-up delivery.
  const candidates = await c.env.DB.prepare(
    `SELECT rd.id, rd.user_id, rd.current_lat, rd.current_lng, rd.last_seen_at
     FROM riders rd
     WHERE rd.is_verified = 1 AND rd.is_active = 1 AND rd.is_online = 1
       AND NOT EXISTS (
         SELECT 1 FROM orders o2
         WHERE o2.rider_id = rd.id AND o2.status IN ('picked_up','on_the_way')
       )`,
  ).all<RiderCandidate>();
  const list = candidates.results ?? [];
  if (list.length === 0) return c.json({ error: "no_rider_available" }, 409);

  const rLat = order.r_lat as number | null;
  const rLng = order.r_lng as number | null;
  let chosen = list[0];
  let chosenDistance: number | null = null;
  if (rLat != null && rLng != null) {
    let best: number | null = null;
    for (const rider of list) {
      if (rider.current_lat == null || rider.current_lng == null) continue;
      const d = haversineKm({ lat: rLat, lng: rLng }, { lat: rider.current_lat, lng: rider.current_lng });
      if (best == null || d < best) { best = d; chosen = rider; chosenDistance = d; }
    }
  }

  await assignRiderToOrder(c.env.DB, orderId, chosen.id, user.id, "Rider auto-assigned (nearest available)");
  return c.json({
    order: await serializeOrder(c.env.DB, orderId),
    rider: { id: chosen.id, userId: chosen.user_id, distanceKm: chosenDistance != null ? Math.round(chosenDistance * 100) / 100 : null },
  });
});

app.post("/orders/:id/assign-rider", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = await c.req.json().catch(() => ({}));
  const riderId = typeof (body as Record<string, unknown>).riderId === "string" ? (body as Record<string, unknown>).riderId as string : "";
  if (!riderId) return c.json({ error: "rider_id_required" }, 400);
  const order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ?").bind(c.req.param("id")).first<Record<string, unknown>>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.delivery_type !== "platform") return c.json({ error: "restaurant_delivery_order" }, 409);
  const rider = await c.env.DB.prepare("SELECT id, is_verified, is_active FROM riders WHERE id = ?")
    .bind(riderId)
    .first<{ id: string; is_verified: number; is_active: number }>();
  if (!rider || rider.is_active !== 1) return c.json({ error: "rider_not_found" }, 404);
  if (rider.is_verified !== 1) return c.json({ error: "rider_not_verified" }, 422);
  await assignRiderToOrder(c.env.DB, c.req.param("id"), riderId, user.id, "Rider assigned by admin");
  return c.json({ order: await serializeOrder(c.env.DB, c.req.param("id")) });
});

// Admin cancel (any non-terminal order) — refunds for paid orders stay manual (bKash send-back) in Phase 2.
app.post("/orders/:id/cancel", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ?").bind(c.req.param("id")).first<Record<string, unknown>>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (!canTransition(String(order.status), "cancelled")) return c.json({ error: "order_cannot_be_cancelled" }, 409);
  const now = Date.now();
  await c.env.DB.batch([
    c.env.DB.prepare("UPDATE orders SET status = 'cancelled', updated_at = ? WHERE id = ?").bind(now, c.req.param("id")),
    eventStatement(c.env.DB, c.req.param("id"), "cancelled", "Cancelled by admin", "admin", user.id, now),
  ]);
  return c.json({ order: await serializeOrder(c.env.DB, c.req.param("id")) });
});

// ── Customers / users ───────────────────────────────────────────────────────

app.get("/users", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const q = (c.req.query("q") ?? "").trim();
  const rows = q
    ? await c.env.DB.prepare(
        `SELECT id, email, display_name, phone, role, email_verified_at, is_active, created_at
         FROM users WHERE email LIKE ? OR display_name LIKE ? OR phone LIKE ?
         ORDER BY created_at DESC LIMIT 100`,
      ).bind(`%${q}%`, `%${q}%`, `%${q}%`).all<Record<string, unknown>>()
    : await c.env.DB.prepare(
        `SELECT id, email, display_name, phone, role, email_verified_at, is_active, created_at
         FROM users ORDER BY created_at DESC LIMIT 100`,
      ).all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((u) => ({
    id: u.id,
    email: u.email,
    name: u.display_name ?? null,
    phone: u.phone ?? null,
    role: u.role,
    emailVerified: u.email_verified_at != null,
    isActive: u.is_active === 1,
    createdAt: u.created_at,
  }));
  return c.json({ items });
});

// ── Riders ──────────────────────────────────────────────────────────────────

app.get("/riders", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rows = await c.env.DB.prepare(
    `SELECT rd.id, rd.user_id, rd.vehicle_type, rd.vehicle_number, rd.is_online, rd.is_verified, rd.is_active,
            rd.current_lat, rd.current_lng, rd.last_seen_at, u.email, u.display_name, u.phone
     FROM riders rd JOIN users u ON u.id = rd.user_id
     ORDER BY rd.created_at DESC LIMIT 100`,
  ).all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    userId: r.user_id,
    name: r.display_name,
    email: r.email,
    phone: r.phone,
    vehicleType: r.vehicle_type,
    vehicleNumber: r.vehicle_number,
    isOnline: r.is_online === 1,
    isVerified: r.is_verified === 1,
    isActive: r.is_active === 1,
    currentLat: r.current_lat,
    currentLng: r.current_lng,
    lastSeenAt: r.last_seen_at,
  }));
  return c.json({ items });
});

app.patch("/riders/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<number | string> = [];
  if (typeof b.isVerified === "boolean") { updates.push("is_verified = ?"); values.push(b.isVerified ? 1 : 0); }
  if (typeof b.isActive === "boolean") { updates.push("is_active = ?"); values.push(b.isActive ? 1 : 0); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), c.req.param("id"));
  await c.env.DB.prepare(`UPDATE riders SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  return c.json({ ok: true });
});

// ── Restaurants ─────────────────────────────────────────────────────────────

app.get("/restaurants", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rows = await c.env.DB.prepare(
    `SELECT r.id, r.name, r.slug, r.delivery_mode, r.commission_percent, r.is_open, r.is_active, r.rating_avg,
            u.email AS owner_email
     FROM restaurants r LEFT JOIN users u ON u.id = r.owner_user_id
     ORDER BY r.created_at DESC LIMIT 100`,
  ).all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    name: r.name,
    slug: r.slug,
    deliveryMode: r.delivery_mode,
    commissionPercent: r.commission_percent,
    isOpen: r.is_open === 1,
    isActive: r.is_active === 1,
    ratingAvg: r.rating_avg,
    ownerEmail: r.owner_email ?? null,
  }));
  return c.json({ items });
});

app.patch("/restaurants/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<number | string> = [];
  if (typeof b.commissionPercent === "number" && b.commissionPercent >= 0 && b.commissionPercent <= 50) {
    updates.push("commission_percent = ?"); values.push(b.commissionPercent);
  }
  if (b.deliveryMode === "platform" || b.deliveryMode === "restaurant" || b.deliveryMode === "both") {
    updates.push("delivery_mode = ?"); values.push(b.deliveryMode);
  }
  if (typeof b.isOpen === "boolean") { updates.push("is_open = ?"); values.push(b.isOpen ? 1 : 0); }
  if (typeof b.isActive === "boolean") { updates.push("is_active = ?"); values.push(b.isActive ? 1 : 0); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), c.req.param("id"));
  await c.env.DB.prepare(`UPDATE restaurants SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  return c.json({ ok: true });
});

export default app;
