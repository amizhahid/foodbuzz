import { Hono } from "hono";
import type { Env, UserRow } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";
import {
  computeTotals,
  deliveryFeePoisha,
  haversineKm,
  isInBangladesh,
  type LatLng,
} from "../lib/pricing";
import { isValidLatLng, isValidPhone } from "../lib/validate";
import {
  isPromoCurrentlyValid,
  loadCartState,
  parseModifiers,
  validatePromoEligibility,
  type PromoRow,
} from "./cart";
import { getOrderLocation } from "../lib/tracking";
import { pushInBackground, sendPushToUser } from "../lib/push";

interface OrderRow {
  id: string;
  order_code: string;
  user_id: string;
  restaurant_id: string;
  restaurant_name: string;
  address_text: string | null;
  lat: number | null;
  lng: number | null;
  customer_name: string | null;
  customer_phone: string | null;
  delivery_instructions: string | null;
  subtotal_poisha: number;
  discount_poisha: number;
  delivery_fee_poisha: number;
  total_poisha: number;
  promo_code: string | null;
  distance_km: number | null;
  payment_method: string;
  payment_status: string;
  status: string;
  delivery_type: string;
  rider_id: string | null;
  restaurant_rider_name: string | null;
  restaurant_rider_phone: string | null;
  scheduled_at: number | null;
  placed_at: number;
  updated_at: number;
  business_type?: string | null;
}

const ORDER_SELECT = `
  SELECT o.*, r.name AS restaurant_name
  FROM orders o JOIN restaurants r ON r.id = o.restaurant_id
  WHERE o.id = ?`;

type OrderItemRow = { name: string; unit_price_poisha: number; qty: number; modifiers_json: string | null; note: string | null; image_url?: string | null };
type OrderEventRow = { status: string; note: string | null; actor_type: string; created_at: number };

function composeOrder(
  order: OrderRow,
  items: OrderItemRow[],
  events: OrderEventRow[],
  claim: Record<string, unknown> | null,
  riderAvatarUrl: string | null,
  riderName: string | null = null,
  assignmentStatus: string = "none",
) {
  return {
    id: order.id,
    orderCode: order.order_code,
    status: order.status,
    paymentMethod: order.payment_method,
    paymentStatus: order.payment_status,
    deliveryType: order.delivery_type,
    restaurantId: order.restaurant_id,
    businessType: order.business_type === "grocery" ? "grocery" : "restaurant",
    restaurantName: order.restaurant_name,
    customerName: order.customer_name,
    customerPhone: order.customer_phone,
    addressText: order.address_text,
    lat: order.lat,
    lng: order.lng,
    deliveryInstructions: order.delivery_instructions,
    subtotalPoisha: order.subtotal_poisha,
    discountPoisha: order.discount_poisha,
    deliveryFeePoisha: order.delivery_fee_poisha,
    totalPoisha: order.total_poisha,
    promoCode: order.promo_code,
    distanceKm: order.distance_km,
    riderId: order.rider_id,
    riderName,
    riderAvatarUrl,
    assignmentStatus,
    restaurantRiderName: order.restaurant_rider_name,
    restaurantRiderPhone: order.restaurant_rider_phone,
    scheduledAt: order.scheduled_at,
    placedAt: order.placed_at,
    updatedAt: order.updated_at,
    items: items.map((i) => ({
      name: i.name,
      imageUrl: i.image_url ?? null,
      unitPricePoisha: i.unit_price_poisha,
      qty: i.qty,
      modifiers: parseModifiers(i.modifiers_json),
      note: i.note,
      lineTotalPoisha: i.unit_price_poisha * i.qty,
    })),
    events: events.map((e) => ({
      status: e.status,
      note: e.note,
      actorType: e.actor_type,
      createdAt: e.created_at,
    })),
    paymentClaim: claim
      ? {
          id: claim.id,
          method: claim.method,
          trxId: claim.trx_id,
          senderNumber: claim.sender_number,
          amountPoisha: claim.amount_poisha,
          status: claim.status,
          createdAt: claim.created_at,
        }
      : null,
  };
}

export async function serializeOrder(db: D1Database, orderId: string) {
  const order = await db.prepare(ORDER_SELECT).bind(orderId).first<OrderRow>();
  if (!order) return null;
  const [itemsRes, eventsRes] = await Promise.all([
    db
      .prepare(
        "SELECT oi.name, oi.unit_price_poisha, oi.qty, oi.modifiers_json, oi.note, mi.image_url FROM order_items oi LEFT JOIN menu_items mi ON mi.id = oi.menu_item_id WHERE oi.order_id = ? ORDER BY oi.rowid",
      )
      .bind(orderId)
      .all<OrderItemRow>(),
    db
      .prepare(
        "SELECT status, note, actor_type, created_at FROM order_events WHERE order_id = ? ORDER BY created_at, rowid",
      )
      .bind(orderId)
      .all<OrderEventRow>(),
  ]);
  const claim = await db
    .prepare(
      "SELECT id, method, trx_id, sender_number, amount_poisha, status, created_at FROM payment_claims WHERE order_id = ? ORDER BY created_at DESC LIMIT 1",
    )
    .bind(orderId)
    .first<Record<string, unknown>>();

  let riderAvatarUrl: string | null = null;
  let riderName: string | null = null;
  if (order.rider_id) {
    const riderRow = await db
      .prepare("SELECT u.avatar_url AS avatar_url, u.display_name AS display_name FROM riders rd JOIN users u ON u.id = rd.user_id WHERE rd.id = ?")
      .bind(order.rider_id)
      .first<{ avatar_url: string | null; display_name: string | null }>();
    riderAvatarUrl = riderRow?.avatar_url ?? null;
    riderName = riderRow?.display_name ?? null;
  }

  let latestOffer: { status: string } | null = null;
  try {
    latestOffer = await db
      .prepare("SELECT status FROM rider_assignment_offers WHERE order_id = ? ORDER BY created_at DESC LIMIT 1")
      .bind(orderId)
      .first<{ status: string }>();
  } catch {
    // Table absent (migration not yet applied in this env): treat as none.
    latestOffer = null;
  }
  const dispatchableNow = order.delivery_type === "platform" && ["accepted", "preparing", "ready"].includes(order.status);
  const assignmentStatus = order.rider_id
    ? "assigned"
    : latestOffer?.status === "offered"
      ? "offered"
      : dispatchableNow
        ? "waiting"
        : "none";
  return composeOrder(order, itemsRes.results ?? [], eventsRes.results ?? [], claim ?? null, riderAvatarUrl, riderName, assignmentStatus);
}

/**
 * Batch serializer for order lists: a constant number of queries total
 * (orders, items, events, latest claims, rider avatars) instead of ~5 per
 * order. Preserves the input ID order and skips missing orders, matching
 * serializeOrder output exactly.
 */
export async function serializeOrders(db: D1Database, orderIds: string[]) {
  if (orderIds.length === 0) return [];
  const ph = orderIds.map(() => "?").join(",");
  const orderRows = await db
    .prepare(
      `SELECT o.*, r.name AS restaurant_name FROM orders o JOIN restaurants r ON r.id = o.restaurant_id WHERE o.id IN (${ph})`,
    )
    .bind(...orderIds)
    .all<OrderRow>();
  const byId = new Map<string, OrderRow>();
  for (const o of orderRows.results ?? []) byId.set(o.id, o);
  const uniqueIds = [...new Set(orderIds.filter((id) => byId.has(id)))];
  if (uniqueIds.length === 0) return [];
  const ph2 = uniqueIds.map(() => "?").join(",");
  const [itemsRes, eventsRes, claimsRes] = await Promise.all([
    db
      .prepare(
        `SELECT oi.order_id, oi.name, oi.unit_price_poisha, oi.qty, oi.modifiers_json, oi.note, mi.image_url FROM order_items oi LEFT JOIN menu_items mi ON mi.id = oi.menu_item_id WHERE oi.order_id IN (${ph2}) ORDER BY oi.order_id, oi.rowid`,
      )
      .bind(...uniqueIds)
      .all<OrderItemRow & { order_id: string }>(),
    db
      .prepare(
        `SELECT order_id, status, note, actor_type, created_at FROM order_events WHERE order_id IN (${ph2}) ORDER BY order_id, created_at, rowid`,
      )
      .bind(...uniqueIds)
      .all<OrderEventRow & { order_id: string }>(),
    db
      .prepare(
        `SELECT order_id, id, method, trx_id, sender_number, amount_poisha, status, created_at FROM payment_claims WHERE order_id IN (${ph2}) ORDER BY order_id, created_at DESC`,
      )
      .bind(...uniqueIds)
      .all<Record<string, unknown> & { order_id: string }>(),
  ]);
  const itemsBy = new Map<string, OrderItemRow[]>();
  for (const i of itemsRes.results ?? []) {
    const list = itemsBy.get(i.order_id) ?? [];
    list.push(i);
    itemsBy.set(i.order_id, list);
  }
  const eventsBy = new Map<string, OrderEventRow[]>();
  for (const e of eventsRes.results ?? []) {
    const list = eventsBy.get(e.order_id) ?? [];
    list.push(e);
    eventsBy.set(e.order_id, list);
  }
  const claimBy = new Map<string, Record<string, unknown> & { order_id: string }>();
  for (const cl of claimsRes.results ?? []) {
    if (!claimBy.has(cl.order_id)) claimBy.set(cl.order_id, cl);
  }
  const riderIds = [...new Set(uniqueIds.map((id) => byId.get(id)?.rider_id).filter((v): v is string => !!v))];
  const avatarBy = new Map<string, string | null>();
  const riderNameBy = new Map<string, string | null>();
  if (riderIds.length > 0) {
    const ph3 = riderIds.map(() => "?").join(",");
    const avatars = await db
      .prepare(`SELECT rd.id AS rider_id, u.avatar_url AS avatar_url, u.display_name AS display_name FROM riders rd JOIN users u ON u.id = rd.user_id WHERE rd.id IN (${ph3})`)
      .bind(...riderIds)
      .all<{ rider_id: string; avatar_url: string | null; display_name: string | null }>();
    for (const a of avatars.results ?? []) {
      avatarBy.set(a.rider_id, a.avatar_url);
      riderNameBy.set(a.rider_id, a.display_name);
    }
  }
  let offerResults: Array<{ order_id: string; status: string }> = [];
  try {
    const offerRows = await db
      .prepare(`SELECT order_id, status FROM rider_assignment_offers WHERE order_id IN (${ph2}) ORDER BY order_id, created_at DESC`)
      .bind(...uniqueIds)
      .all<{ order_id: string; status: string }>();
    offerResults = offerRows.results ?? [];
  } catch {
    offerResults = [];
  }
  const latestOfferBy = new Map<string, string>();
  for (const r of offerResults) {
    if (!latestOfferBy.has(r.order_id)) latestOfferBy.set(r.order_id, r.status);
  }
  const out: Array<ReturnType<typeof composeOrder>> = [];
  for (const id of orderIds) {
    const o = byId.get(id);
    if (!o) continue;
    const latest = latestOfferBy.get(id);
    const assignmentStatus = o.rider_id
      ? "assigned"
      : latest === "offered"
        ? "offered"
        : o.delivery_type === "platform" && ["accepted", "preparing", "ready"].includes(o.status)
          ? "waiting"
          : "none";
    out.push(composeOrder(
      o,
      itemsBy.get(id) ?? [],
      eventsBy.get(id) ?? [],
      claimBy.get(id) ?? null,
      o.rider_id ? (avatarBy.get(o.rider_id) ?? null) : null,
      o.rider_id ? (riderNameBy.get(o.rider_id) ?? null) : null,
      assignmentStatus,
    ));
  }
  return out;
}

function genOrderCode(): string {
  const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  const bytes = crypto.getRandomValues(new Uint8Array(6));
  let code = "";
  for (const b of bytes) code += alphabet[b % alphabet.length];
  return `FB-${code}`;
}

interface ZoneRow {
  id: string;
  polygon_json: string;
  fee_base_poisha: number;
  fee_per_km_poisha: number;
}

type ZoneFeeResult =
  | { feePoisha: number; distanceKm: number }
  | { outsideBangladesh: true }
  | null;

/**
 * Nationwide delivery: any dropoff inside Bangladesh is deliverable.
 * The fee uses the restaurant's own zone rates (or the cheapest zone's rates
 * when a restaurant has no zone) with the tiered distance formula.
 */
async function findZoneAndFee(
  db: D1Database,
  restaurant: { lat: number | null; lng: number | null; zone_id?: string | null },
  dropoff: LatLng,
): Promise<ZoneFeeResult> {
  if (!isInBangladesh(dropoff)) return { outsideBangladesh: true };
  if (restaurant.lat == null || restaurant.lng == null) return null;
  const distanceKm = haversineKm({ lat: restaurant.lat, lng: restaurant.lng }, dropoff);
  const zones = restaurant.zone_id
    ? await db
        .prepare("SELECT id, polygon_json, fee_base_poisha, fee_per_km_poisha FROM delivery_zones WHERE is_active = 1 AND id = ?")
        .bind(restaurant.zone_id)
        .all<ZoneRow>()
    : await db
        .prepare("SELECT id, polygon_json, fee_base_poisha, fee_per_km_poisha FROM delivery_zones WHERE is_active = 1 ORDER BY fee_base_poisha ASC")
        .all<ZoneRow>();
  const rates = (zones.results ?? [])[0];
  if (!rates) return null;
  return {
    feePoisha: deliveryFeePoisha(distanceKm, rates.fee_base_poisha, rates.fee_per_km_poisha),
    distanceKm,
  };
}

const app = new Hono<{ Bindings: Env }>();

// POST /v1/orders/quote — fee/total preview for the checkout screen (same math as checkout)
app.post("/quote", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;

  const state = await loadCartState(c.env.DB, user.id);
  if (!state.cart || state.items.length === 0 || !state.restaurant) {
    return c.json({ error: "cart_empty" }, 422);
  }
  const restaurant = await c.env.DB.prepare(
    "SELECT id, lat, lng, zone_id, delivery_mode FROM restaurants WHERE id = ?",
  )
    .bind(state.restaurant.id)
    .first<{ id: string; lat: number | null; lng: number | null; zone_id: string | null; delivery_mode: string }>();
  if (!restaurant) return c.json({ error: "restaurant_unavailable" }, 404);

  let lat: number | null = null;
  let lng: number | null = null;
  if (typeof b.addressId === "string" && b.addressId) {
    const saved = await c.env.DB.prepare("SELECT lat, lng FROM addresses WHERE id = ? AND user_id = ?")
      .bind(b.addressId, user.id)
      .first<{ lat: number | null; lng: number | null }>();
    if (!saved) return c.json({ error: "address_not_found" }, 404);
    lat = saved.lat;
    lng = saved.lng;
  } else if (isValidLatLng(b.lat, b.lng)) {
    lat = b.lat as number;
    lng = b.lng as number;
  }
  if (lat == null || lng == null) return c.json({ error: "address_pin_required" }, 422);

  const zoneFee = await findZoneAndFee(c.env.DB, restaurant, { lat, lng });
  if (!zoneFee) return c.json({ error: "outside_delivery_zone" }, 422);
  if ("outsideBangladesh" in zoneFee) return c.json({ error: "outside_bangladesh" }, 422);

  let promo: PromoRow | null = null;
  if (state.promo) {
    const eligibilityError = await validatePromoEligibility(c.env.DB, state.promo, user.id, state.cart?.restaurant_id ?? null);
    if (eligibilityError === "invalid_promo") return c.json({ error: "promo_no_longer_valid" }, 422);
    if (eligibilityError) return c.json({ error: eligibilityError }, 422);
    promo = state.promo;
  }
  const totals = computeTotals({
    subtotalPoisha: state.subtotalPoisha,
    deliveryFeePoisha: zoneFee.feePoisha,
    promo,
  });
  if (promo && !totals.promoApplicable) {
    return c.json({ error: "promo_min_order_not_met", minOrderPoisha: promo.min_order_poisha }, 422);
  }

  const deliveryType =
    restaurant.delivery_mode === "restaurant"
      ? "restaurant"
      : restaurant.delivery_mode === "platform"
        ? "platform"
        : b.deliveryType === "restaurant"
          ? "restaurant"
          : "platform";

  return c.json({
    subtotalPoisha: state.subtotalPoisha,
    discountPoisha: totals.discountPoisha,
    deliveryFeePoisha: zoneFee.feePoisha,
    totalPoisha: totals.totalPoisha,
    distanceKm: Math.round(zoneFee.distanceKm * 100) / 100,
    deliveryType,
    promoCode: promo?.code ?? null,
  });
});

// POST /v1/orders — checkout (server recomputes every price; client totals are never trusted)
app.post("/", async (c) => {
  const user: UserRow | null = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;

  const paymentMethod = typeof b.paymentMethod === "string" ? b.paymentMethod : "";
  if (!["cod", "bkash", "nagad"].includes(paymentMethod)) {
    return c.json({ error: "valid_payment_method_required" }, 400);
  }
  const customerPhone = typeof b.customerPhone === "string" ? b.customerPhone.trim() : "";
  if (!isValidPhone(customerPhone)) return c.json({ error: "valid_customer_phone_required" }, 400);
  const customerName =
    typeof b.customerName === "string" && b.customerName.trim()
      ? b.customerName.trim().slice(0, 80)
      : user.display_name;
  const instructions = typeof b.deliveryInstructions === "string" ? b.deliveryInstructions.slice(0, 300) : null;

  // Optional scheduled order: epoch ms, at least 1 minute ahead, at most 7 days out.
  let scheduledAt: number | null = null;
  if (b.scheduledAt !== undefined && b.scheduledAt !== null) {
    const now0 = Date.now();
    if (
      typeof b.scheduledAt !== "number" ||
      !Number.isInteger(b.scheduledAt) ||
      b.scheduledAt < now0 + 60_000 ||
      b.scheduledAt > now0 + 7 * 24 * 60 * 60 * 1000
    ) {
      return c.json({ error: "invalid_scheduled_time" }, 422);
    }
    scheduledAt = b.scheduledAt;
  }

  // Idempotent retry: same key + user returns the order created the first time.
  const idempotencyKey = c.req.header("Idempotency-Key");
  if (idempotencyKey) {
    const existing = await c.env.DB.prepare(
      "SELECT order_id FROM idempotency_keys WHERE user_id = ? AND key = ?",
    )
      .bind(user.id, idempotencyKey)
      .first<{ order_id: string }>();
    if (existing) {
      const order = await serializeOrder(c.env.DB, existing.order_id);
      if (order) return c.json({ order, reused: true });
    }
  }

  const state = await loadCartState(c.env.DB, user.id);
  if (!state.cart || state.items.length === 0 || !state.restaurant) {
    return c.json({ error: "cart_empty" }, 422);
  }
  const restaurant = await c.env.DB.prepare(
    "SELECT id, name, lat, lng, zone_id, delivery_mode, is_open, is_active, business_type FROM restaurants WHERE id = ?",
  )
    .bind(state.restaurant.id)
    .first<{ id: string; name: string; lat: number | null; lng: number | null; zone_id: string | null; delivery_mode: string; is_open: number; is_active: number }>();
  if (!restaurant || restaurant.is_active !== 1) return c.json({ error: "restaurant_unavailable" }, 404);
  if (restaurant.is_open !== 1) return c.json({ error: "restaurant_closed" }, 409);

  // Delivery type: restaurant mode constrains it; 'both' lets the customer choose (default platform).
  let deliveryType: "platform" | "restaurant";
  if (restaurant.delivery_mode === "platform") deliveryType = "platform";
  else if (restaurant.delivery_mode === "restaurant") deliveryType = "restaurant";
  else deliveryType = b.deliveryType === "restaurant" ? "restaurant" : "platform";

  // Address: saved addressId or inline pin + text.
  let addressId: string | null = null;
  let addressText = typeof b.addressText === "string" ? b.addressText.trim().slice(0, 300) : "";
  let lat: number | null = null;
  let lng: number | null = null;
  if (typeof b.addressId === "string" && b.addressId) {
    const saved = await c.env.DB.prepare("SELECT * FROM addresses WHERE id = ? AND user_id = ?")
      .bind(b.addressId, user.id)
      .first<{ id: string; address_text: string; lat: number | null; lng: number | null }>();
    if (!saved) return c.json({ error: "address_not_found" }, 404);
    addressId = saved.id;
    addressText = saved.address_text;
    lat = saved.lat;
    lng = saved.lng;
  } else {
    if (!addressText) return c.json({ error: "address_text_required" }, 400);
    if (isValidLatLng(b.lat, b.lng)) {
      lat = b.lat as number;
      lng = b.lng as number;
    }
  }
  if (lat == null || lng == null) return c.json({ error: "address_pin_required" }, 422);

  const zoneFee = await findZoneAndFee(c.env.DB, restaurant, { lat, lng });
  if (!zoneFee) return c.json({ error: "outside_delivery_zone" }, 422);
  if ("outsideBangladesh" in zoneFee) return c.json({ error: "outside_bangladesh" }, 422);

  // Items revalidation at checkout: every cart item must still exist, be
  // available, in stock and not hidden (prices themselves were computed
  // server-side at add-to-cart time and are never client-supplied).
  const stockById = new Map<string, number | null>();
  {
    const ids = [...new Set(state.items.map((i) => i.menuItemId))];
    if (ids.length) {
      const placeholders = ids.map(() => "?").join(",");
      const availRows = await c.env.DB.prepare(
        `SELECT id, is_available, stock_status, is_hidden, stock_quantity FROM menu_items WHERE id IN (${placeholders})`,
      ).bind(...ids).all<{ id: string; is_available: number; stock_status: string; is_hidden: number; stock_quantity: number | null }>();
      const availById = new Map((availRows.results ?? []).map((r) => [r.id, r]));
      const qtyById = new Map<string, number>();
      for (const item of state.items) {
        qtyById.set(item.menuItemId, (qtyById.get(item.menuItemId) ?? 0) + item.qty);
      }
      for (const item of state.items) {
        const row = availById.get(item.menuItemId);
        if (!row || row.is_available !== 1 || row.is_hidden === 1 || row.stock_status === "out_of_stock") {
          return c.json({ error: "item_no_longer_available", itemName: item.name }, 422);
        }
        stockById.set(item.menuItemId, row.stock_quantity ?? null);
        if (row.stock_quantity != null && (qtyById.get(item.menuItemId) ?? 0) > row.stock_quantity) {
          return c.json({ error: "insufficient_stock", itemName: item.name }, 409);
        }
      }
    }
  }

  // Promo revalidation at checkout (applicability + usage limits may have changed).
  let promo: PromoRow | null = null;
  if (state.promo) {
    const eligibilityError = await validatePromoEligibility(c.env.DB, state.promo, user.id, state.cart?.restaurant_id ?? null);
    if (eligibilityError === "invalid_promo") return c.json({ error: "promo_no_longer_valid" }, 422);
    if (eligibilityError) return c.json({ error: eligibilityError }, 422);
    promo = state.promo;
  }
  const totals = computeTotals({
    subtotalPoisha: state.subtotalPoisha,
    deliveryFeePoisha: zoneFee.feePoisha,
    promo,
  });
  if (promo && !totals.promoApplicable) {
    return c.json({ error: "promo_min_order_not_met", minOrderPoisha: promo.min_order_poisha }, 422);
  }

  const now = Date.now();
  const orderId = randomId();
  const orderCode = genOrderCode();
  const paymentStatus = paymentMethod === "cod" ? "cod_due" : "unpaid";

  let promoIncrementedId: string | null = null;
  const statements: D1PreparedStatement[] = [
    c.env.DB.prepare(
      `INSERT INTO orders (id, order_code, user_id, restaurant_id, business_type, address_id, address_text, lat, lng,
         customer_name, customer_phone, delivery_instructions,
         subtotal_poisha, discount_poisha, delivery_fee_poisha, total_poisha,
         promo_id, promo_code, distance_km,
         payment_method, payment_status, status, delivery_type, scheduled_at, placed_at, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'placed', ?, ?, ?, ?)`,
    ).bind(
      orderId, orderCode, user.id, restaurant.id,
      (restaurant as { business_type?: string | null }).business_type === "grocery" ? "grocery" : "restaurant",
      addressId, addressText, lat, lng,
      customerName, customerPhone, instructions,
      state.subtotalPoisha, totals.discountPoisha, zoneFee.feePoisha, totals.totalPoisha,
      promo?.id ?? null, promo?.code ?? null, Math.round(zoneFee.distanceKm * 100) / 100,
      paymentMethod, paymentStatus, deliveryType, scheduledAt, now, now,
    ),
    c.env.DB.prepare(
      "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'placed', ?, 'customer', ?, ?)",
    ).bind(randomId(), orderId, paymentMethod === "cod" ? "Cash on delivery" : "Awaiting bKash/Nagad payment", user.id, now),
  ];

  for (const item of state.items) {
    statements.push(
      c.env.DB.prepare(
        "INSERT INTO order_items (id, order_id, menu_item_id, name, unit_price_poisha, qty, modifiers_json, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
      ).bind(
        randomId(), orderId, item.menuItemId, item.name, item.unitPricePoisha, item.qty,
        JSON.stringify(item.modifiers), item.note,
      ),
    );
    // Reserve tracked stock atomically with order creation (grocery items
    // with stock_quantity set; untracked restaurant items unaffected).
    if (stockById.get(item.menuItemId) != null) {
      statements.push(
        c.env.DB.prepare(
          `UPDATE menu_items SET stock_quantity = MAX(stock_quantity - ?, 0),
             stock_status = CASE WHEN stock_quantity - ? <= 0 THEN 'out_of_stock' ELSE 'in_stock' END,
             updated_at = ? WHERE id = ?`,
        ).bind(item.qty, item.qty, now, item.menuItemId),
      );
    }
  }
  if (promo) {
    // Transaction-safe usage cap: conditional increment first; the order
    // batch below includes the redemption ledger row recording the exact
    // discount this order consumed.
    const incr = await c.env.DB.prepare(
      "UPDATE promos SET used_count = used_count + 1 WHERE id = ? AND (usage_limit IS NULL OR used_count < usage_limit)",
    ).bind(promo.id).run();
    if ((incr.meta?.changes ?? 0) === 0) return c.json({ error: "promo_usage_limit_reached" }, 422);
    promoIncrementedId = promo.id;
    statements.push(
      c.env.DB.prepare(
        "INSERT INTO promo_redemptions (id, promo_id, user_id, order_id, discount_poisha, created_at) VALUES (?, ?, ?, ?, ?, ?)",
      ).bind(randomId(), promo.id, user.id, orderId, totals.discountPoisha, now),
    );
  }
  statements.push(
    c.env.DB.prepare("DELETE FROM cart_items WHERE cart_id = ?").bind(state.cart.id),
    c.env.DB.prepare("UPDATE carts SET restaurant_id = NULL, promo_id = NULL, updated_at = ? WHERE id = ?")
      .bind(now, state.cart.id),
  );
  if (idempotencyKey) {
    statements.push(
      c.env.DB.prepare("INSERT INTO idempotency_keys (key, user_id, order_id, created_at) VALUES (?, ?, ?, ?)")
        .bind(idempotencyKey, user.id, orderId, now),
    );
  }

  try {
    await c.env.DB.batch(statements);
  } catch (err) {
    if (promoIncrementedId) {
      await c.env.DB.prepare("UPDATE promos SET used_count = MAX(used_count - 1, 0) WHERE id = ?")
        .bind(promoIncrementedId)
        .run()
        .catch(() => undefined);
    }
    throw err;
  }

  const ownerRow = await c.env.DB.prepare("SELECT owner_user_id FROM restaurants WHERE id = ?")
    .bind(restaurant.id)
    .first<{ owner_user_id: string | null }>();
  if (ownerRow?.owner_user_id) {
    pushInBackground(
      c,
      sendPushToUser(
        c.env.DB,
        c.env,
        ownerRow.owner_user_id,
        `New order ${orderCode}`,
        scheduledAt
          ? `Scheduled order placed (${paymentMethod.toUpperCase()})`
          : paymentMethod === "cod"
            ? "Cash on delivery order placed"
            : "Prepaid order — verify payment before accepting",
        { orderId, type: "order_placed" },
      ),
    );
  }

  const order = await serializeOrder(c.env.DB, orderId);
  return c.json({ order }, 201);
});

app.get("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const limit = Math.min(Math.max(parseInt(c.req.query("limit") ?? "50", 10) || 50, 1), 100);
  const offset = Math.max(parseInt(c.req.query("offset") ?? "0", 10) || 0, 0);
  const rows = await c.env.DB.prepare(
    "SELECT id FROM orders WHERE user_id = ? ORDER BY placed_at DESC LIMIT ? OFFSET ?",
  )
    .bind(user.id, limit, offset)
    .all<{ id: string }>();
  const orders = await serializeOrders(c.env.DB, (rows.results ?? []).map((r) => r.id));
  return c.json({ items: orders });
});

app.get("/:id", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const row = await c.env.DB.prepare("SELECT user_id FROM orders WHERE id = ?")
    .bind(c.req.param("id"))
    .first<{ user_id: string }>();
  if (!row || (row.user_id !== user.id && user.role !== "admin")) {
    return c.json({ error: "order_not_found" }, 404);
  }
  return c.json({ order: await serializeOrder(c.env.DB, c.req.param("id")) });
});

// GET /v1/orders/:id/track — latest rider GPS from the order's Durable Object (owner/admin).
// Pols every ~10s from the customer app while picked_up/on_the_way (WebSocket upgrade is Phase 3).
app.get("/:id/track", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const order = await c.env.DB.prepare("SELECT user_id, status, lat, lng FROM orders WHERE id = ?")
    .bind(c.req.param("id"))
    .first<{ user_id: string; status: string; lat: number | null; lng: number | null }>();
  if (!order || (order.user_id !== user.id && user.role !== "admin")) {
    return c.json({ error: "order_not_found" }, 404);
  }
  const loc = await getOrderLocation(c.env, c.req.param("id"));
  if (!loc) return c.json({ available: false, status: order.status });
  const distanceKm =
    order.lat != null && order.lng != null
      ? Math.round(haversineKm({ lat: order.lat, lng: order.lng }, loc) * 100) / 100
      : null;
  return c.json({
    available: true,
    status: order.status,
    lat: loc.lat,
    lng: loc.lng,
    updatedAt: loc.updatedAt,
    distanceKm,
  });
});

// Manual bKash/Nagad: customer submits TrxID; admin verifies before the restaurant preps (Phase 2 UI).
app.post("/:id/payment/claim", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const orderId = c.req.param("id");
  const order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ? AND user_id = ?")
    .bind(orderId, user.id)
    .first<{ id: string; payment_method: string; payment_status: string; total_poisha: number; status: string; restaurant_id: string }>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.status === "cancelled") return c.json({ error: "order_cancelled" }, 409);
  if (order.payment_status !== "unpaid") {
    return c.json({ error: "order_not_awaiting_manual_payment", paymentStatus: order.payment_status }, 409);
  }

  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const method = typeof b.method === "string" ? b.method : "";
  const trxId = typeof b.trxId === "string" ? b.trxId.trim().toUpperCase() : "";
  const senderNumber = typeof b.senderNumber === "string" ? b.senderNumber.trim() : "";
  if (method !== order.payment_method || (method !== "bkash" && method !== "nagad")) {
    return c.json({ error: "payment_method_mismatch" }, 422);
  }
  if (!/^[A-Z0-9]{6,20}$/.test(trxId)) return c.json({ error: "valid_trx_id_required" }, 400);
  if (!isValidPhone(senderNumber)) return c.json({ error: "valid_sender_number_required" }, 400);
  if (b.amountPoisha !== undefined && b.amountPoisha !== order.total_poisha) {
    return c.json({ error: "amount_mismatch", expectedPoisha: order.total_poisha }, 422);
  }

  const now = Date.now();
  const claimId = randomId();
  try {
    await c.env.DB.batch([
      c.env.DB.prepare(
        "INSERT INTO payment_claims (id, order_id, method, trx_id, sender_number, amount_poisha, status, created_at) VALUES (?, ?, ?, ?, ?, ?, 'pending', ?)",
      ).bind(claimId, orderId, method, trxId, senderNumber, order.total_poisha, now),
      c.env.DB.prepare("UPDATE orders SET payment_status = 'pending_verification', updated_at = ? WHERE id = ?")
        .bind(now, orderId),
      c.env.DB.prepare(
        "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'payment_claimed', ?, 'customer', ?, ?)",
      ).bind(randomId(), orderId, `${method} TrxID submitted for verification`, user.id, now),
    ]);
  } catch (e) {
    if (e instanceof Error && e.message.includes("UNIQUE")) {
      return c.json({ error: "trx_already_used" }, 409);
    }
    throw e;
  }
  const claimOwner = await c.env.DB.prepare("SELECT owner_user_id FROM restaurants WHERE id = ?")
    .bind(order.restaurant_id)
    .first<{ owner_user_id: string | null }>();
  if (claimOwner?.owner_user_id) {
    pushInBackground(
      c,
      sendPushToUser(
        c.env.DB,
        c.env,
        claimOwner.owner_user_id,
        "Payment submitted",
        `${method.toUpperCase()} TrxID submitted — waiting for admin verification`,
        { orderId, type: "payment_claimed" },
      ),
    );
  }

  return c.json({
    claim: { id: claimId, method, trxId, senderNumber, amountPoisha: order.total_poisha, status: "pending" },
    paymentStatus: "pending_verification",
  }, 201);
});

/**
 * Returns reserved stock for a cancelled/rejected order (tracked items only).
 * Status is re-derived from the restored quantity.
 */
export async function restockOrderStock(db: D1Database, orderId: string): Promise<void> {
  const rows = await db
    .prepare(
      `SELECT oi.menu_item_id, oi.qty, mi.stock_quantity
       FROM order_items oi JOIN menu_items mi ON mi.id = oi.menu_item_id
       WHERE oi.order_id = ? AND mi.stock_quantity IS NOT NULL`,
    )
    .bind(orderId)
    .all<{ menu_item_id: string; qty: number; stock_quantity: number }>();
  const list = rows.results ?? [];
  if (list.length === 0) return;
  const now = Date.now();
  await db.batch(
    list.map((r) =>
      db
        .prepare(
          `UPDATE menu_items SET stock_quantity = stock_quantity + ?,
             stock_status = CASE WHEN stock_quantity + ? <= 0 THEN 'out_of_stock' ELSE 'in_stock' END,
             updated_at = ? WHERE id = ?`,
        )
        .bind(r.qty, r.qty, now, r.menu_item_id),
    ),
  );
}

app.post("/:id/cancel", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const orderId = c.req.param("id");
  const order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ? AND user_id = ?")
    .bind(orderId, user.id)
    .first<{ id: string; status: string; payment_status: string; restaurant_id: string }>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.status !== "placed") return c.json({ error: "order_cannot_be_cancelled" }, 409);
  if (order.payment_status === "paid") {
    return c.json({ error: "paid_order_needs_support" }, 409);
  }
  const now = Date.now();
  await c.env.DB.batch([
    c.env.DB.prepare("UPDATE orders SET status = 'cancelled', payment_status = 'unpaid', updated_at = ? WHERE id = ?")
      .bind(now, orderId),
    c.env.DB.prepare(
      "UPDATE payment_claims SET status = 'rejected', reject_reason = 'cancelled_by_customer' WHERE order_id = ? AND status = 'pending'",
    ).bind(orderId),
    c.env.DB.prepare(
      "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'cancelled', 'Cancelled by customer', 'customer', ?, ?)",
    ).bind(randomId(), orderId, user.id, now),
  ]);
  await restockOrderStock(c.env.DB, orderId).catch(() => undefined);
  const cancelOwner = await c.env.DB.prepare("SELECT owner_user_id FROM restaurants WHERE id = ?")
    .bind(order.restaurant_id)
    .first<{ owner_user_id: string | null }>();
  if (cancelOwner?.owner_user_id) {
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, cancelOwner.owner_user_id, "Order cancelled", "The customer cancelled an order", { orderId, type: "order_cancelled" }),
    );
  }
  return c.json({ order: await serializeOrder(c.env.DB, orderId) });
});

export default app;

/** Public wallet config for the manual bKash/Nagad checkout screen. */
export const paymentsApp = new Hono<{ Bindings: Env }>();
paymentsApp.get("/config", (c) =>
  c.json({
    methods: ["cod", "bkash", "nagad"],
    bkash: { number: c.env.BKASH_BUSINESS_NUMBER ?? null },
    nagad: { number: c.env.NAGAD_BUSINESS_NUMBER ?? null },
  }),
);
