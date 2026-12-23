import { Hono, type Context } from "hono";
import type { Env, UserRow } from "../env";
import { requireUser } from "../lib/auth";
import { generateOtpCode, randomId } from "../lib/crypto";
import { MAX_DELIVERY_OTP_ATTEMPTS } from "../lib/deliveryOtp";
import {
  computePromo,
  computeTotals,
  deliveryFeePoisha,
  haversineKm,
  isInBangladesh,
  type LatLng,
} from "../lib/pricing";
import { isValidLatLng, isValidPhone } from "../lib/validate";
import {
  CART_PRODUCT_SELECT,
  ensureCart,
  executeAddLine,
  isPromoCurrentlyValid,
  loadCartState, promoBaseSubtotal,
  parseModifiers,
  resolveAddLine,
  serializeCart,
  type KnownOptionRow,
  type KnownProductRow,
  syncCartRestaurant,
  validatePromoEligibility,
  type PromoRow,
} from "./cart";
import {
  planReorder,
  reorderMergeKey,
  reorderReasonForCartError,
  type PlannedReorderAdd,
  type PlannedReorderSkip,
  type ReorderOptionRow,
  type ReorderVendorRow,
} from "../lib/reorder";
import { getOrderLocation } from "../lib/tracking";
import {
  effectiveVoucherStatus,
  loadMembershipVoucher,
  membershipUsageStatements,
  resolveMembershipApplication,
} from "../lib/membership";
import {
  creditEntryStatement,
  debitAmountForOrder,
  debitAmountForParent,
  debitStatement,
  ensureWalletAccount,
  releaseReservation,
  reserveWalletFunds,
  reverseParentWalletOverpayment,
} from "../lib/wallet";
import { createNextOffer } from "../lib/assignment";
import { getOrderRoutingConfig, responseWindowStatements } from "../lib/orderRouting";
import {
  computeDeliveryFee,
  getDeliveryPricing,
  multiVendorGateError,
  orderPickupStops,
  routeDistanceKm,
  type DeliveryPricingConfig,
} from "../lib/deliveryPricing";
import { pushInBackground, sendPushToUser } from "../lib/push";
import { isUniqueConstraintError, normalizeTrxId } from "../lib/paymentClaims";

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
  tender_type: string | null;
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
  delivery_otp?: string | null;
  delivery_otp_attempts?: number | null;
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
    paymentMethod: order.tender_type ?? order.payment_method,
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
    parentOrderId: (order as { parent_order_id?: string | null }).parent_order_id ?? null,
    deliveryOtpRequired: !!order.delivery_otp,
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

  // Multi-store suborders carry no rider of their own: the rider is
  // assigned to (and delivers) the parent order.
  let effectiveRiderId = order.rider_id;
  const parentOrderId = (order as { parent_order_id?: string | null }).parent_order_id ?? null;
  if (!effectiveRiderId && parentOrderId) {
    const parent = await db.prepare("SELECT rider_id FROM parent_orders WHERE id = ?")
      .bind(parentOrderId).first<{ rider_id: string | null }>().catch(() => null);
    effectiveRiderId = parent?.rider_id ?? null;
  }
  let riderAvatarUrl: string | null = null;
  let riderName: string | null = null;
  if (effectiveRiderId) {
    const riderRow = await db
      .prepare("SELECT u.avatar_url AS avatar_url, u.display_name AS display_name FROM riders rd JOIN users u ON u.id = rd.user_id WHERE rd.id = ?")
      .bind(effectiveRiderId)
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
  const assignmentStatus = effectiveRiderId
    ? "assigned"
    : latestOffer?.status === "offered"
      ? "offered"
      : dispatchableNow
        ? "waiting"
        : "none";
  return composeOrder({ ...order, rider_id: effectiveRiderId }, itemsRes.results ?? [], eventsRes.results ?? [], claim ?? null, riderAvatarUrl, riderName, assignmentStatus);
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
  const parentRiderBy = new Map<string, string>();
  const parentIds = [...new Set(uniqueIds
    .map((id) => byId.get(id))
    .filter((o): o is OrderRow => !!o && !o.rider_id && !!(o as { parent_order_id?: string | null }).parent_order_id)
    .map((o) => (o as { parent_order_id?: string | null }).parent_order_id as string))];
  if (parentIds.length > 0) {
    const phP = parentIds.map(() => "?").join(",");
    const parents = await db.prepare(`SELECT id, rider_id FROM parent_orders WHERE id IN (${phP}) AND rider_id IS NOT NULL`)
      .bind(...parentIds).all<{ id: string; rider_id: string }>().catch(() => ({ results: [] as { id: string; rider_id: string }[] }));
    for (const pr of parents.results ?? []) parentRiderBy.set(pr.id, pr.rider_id);
  }
  const effectiveRiderOf = (o: OrderRow): string | null =>
    o.rider_id ?? parentRiderBy.get((o as { parent_order_id?: string | null }).parent_order_id ?? "") ?? null;
  const riderIds = [...new Set(uniqueIds.map((id) => { const o = byId.get(id); return o ? effectiveRiderOf(o) : null; }).filter((v): v is string => !!v))];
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
    const effRider = effectiveRiderOf(o);
    const assignmentStatus = effRider
      ? "assigned"
      : latest === "offered"
        ? "offered"
        : o.delivery_type === "platform" && ["accepted", "preparing", "ready"].includes(o.status)
          ? "waiting"
          : "none";
    out.push(composeOrder(
      { ...o, rider_id: effRider },
      itemsBy.get(id) ?? [],
      eventsBy.get(id) ?? [],
      claimBy.get(id) ?? null,
      effRider ? (avatarBy.get(effRider) ?? null) : null,
      effRider ? (riderNameBy.get(effRider) ?? null) : null,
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

// Both preview paths use the same current store rows, route and pricing rules.
async function previewDelivery(c: Context<{ Bindings: Env }>, ids: string[], lat: number, lng: number, requested: unknown) {
  const pricing = await getDeliveryPricing(c.env.DB, c.env);
  const bizRows = await c.env.DB.prepare(
    `SELECT id, business_type, lat, lng, zone_id, delivery_mode, is_open, is_active FROM restaurants
     WHERE id IN (${ids.map(() => "?").join(",")})`,
  )
    .bind(...ids)
    .all<{ id: string; business_type: string; lat: number | null; lng: number | null; zone_id: string | null; delivery_mode: string; is_open: number; is_active: number }>();
  const bizById = new Map((bizRows.results ?? []).map((r) => [r.id, r]));
  if (bizById.size !== ids.length || [...bizById.values()].some((r) => r.is_active !== 1)) {
    return c.json({ error: "restaurant_unavailable" }, 404);
  }
  const businesses = ids.map(restaurantId => ({restaurantId, businessType: bizById.get(restaurantId)!.business_type}));
  const gateError = multiVendorGateError(pricing, businesses.map((b) => b.businessType));
  if (gateError) return c.json({ error: gateError }, 409);
  const restaurant = businesses.length === 1 ? bizById.get(businesses[0].restaurantId)! : null;

  const destLat = lat as number;
  const destLng = lng as number;
  let deliveryFeePoisha: number;
  let distanceKm: number;
  let deliveryType: string;
  let routeKmValue: number | null = null;
  if (businesses.length === 1 && !pricing.enabled) {
    const zoneFee = await findZoneAndFee(c.env.DB, restaurant!, { lat: destLat, lng: destLng });
    if (!zoneFee) return c.json({ error: "outside_delivery_zone" }, 422);
    if ("outsideBangladesh" in zoneFee) return c.json({ error: "outside_bangladesh" }, 422);
    deliveryFeePoisha = zoneFee.feePoisha;
    distanceKm = zoneFee.distanceKm;
    deliveryType =
      restaurant!.delivery_mode === "restaurant"
        ? "restaurant"
        : restaurant!.delivery_mode === "platform"
          ? "platform"
          : requested === "restaurant"
            ? "restaurant"
            : "platform";
  } else {
    if (!isInBangladesh({ lat: destLat, lng: destLng })) {
      return c.json({ error: "outside_bangladesh" }, 422);
    }
    if (
      businesses.length > 1 &&
      businesses.some((biz) => bizById.get(biz.restaurantId)?.delivery_mode === "restaurant")
    ) {
      return c.json({ error: "multi_vendor_platform_only" }, 422);
    }
    const stops = orderPickupStops(
      businesses.map((biz) => {
        const row = bizById.get(biz.restaurantId);
        return { businessId: biz.restaurantId, lat: row?.lat ?? null, lng: row?.lng ?? null };
      }),
      { lat: destLat, lng: destLng },
    );
    routeKmValue = routeDistanceKm(stops, { lat: destLat, lng: destLng });
    const restCount = businesses.filter((biz) => biz.businessType !== "grocery").length;
    const grocCount = businesses.length - restCount;
    deliveryFeePoisha = computeDeliveryFee(pricing, routeKmValue, restCount, grocCount);
    distanceKm = routeKmValue;
    deliveryType =
      businesses.length === 1
        ? restaurant!.delivery_mode === "restaurant"
          ? "restaurant"
          : restaurant!.delivery_mode === "platform"
            ? "platform"
            : requested === "restaurant"
              ? "restaurant"
              : "platform"
        : "platform";
  }

  return { deliveryFeePoisha, distanceKm, deliveryType, routeKmValue };
}

app.post("/guest-fee", async (c) => {
  const b = await c.req.json().catch(() => null);
  if (!Array.isArray(b?.ids) || !b.ids.length || b.ids.length > 20 ||
      b.ids.some((id: unknown) => typeof id !== "string" || !id || id.length > 128) ||
      new Set(b.ids).size !== b.ids.length || !isValidLatLng(b.lat,b.lng)) return c.json({ error: "invalid_request" },400);
  const fee = await previewDelivery(c,b.ids,b.lat,b.lng,null);
  if (fee instanceof Response) return fee;
  return c.json({deliveryFeePoisha:fee.deliveryFeePoisha});
});

// POST /v1/orders/quote — fee/total preview for the checkout screen (same math as checkout)
app.post("/quote", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;

  const state = await loadCartState(c.env.DB, user.id);
  if (!state.cart || state.items.length === 0 || state.businesses.length === 0) {
    return c.json({ error: "cart_empty" }, 422);
  }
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

  const fee = await previewDelivery(c,state.businesses.map(biz => biz.restaurantId),lat,lng,b.deliveryType);
  if (fee instanceof Response) return fee;
  const { deliveryFeePoisha, distanceKm, deliveryType, routeKmValue } = fee;

  let promo: PromoRow | null = null;
  if (state.promo) {
    const eligibilityError = await validatePromoEligibility(c.env.DB, state.promo, user.id, state.businesses.map((b) => b.restaurantId));
    if (eligibilityError === "invalid_promo") return c.json({ error: "promo_no_longer_valid" }, 422);
    if (eligibilityError) return c.json({ error: eligibilityError }, 422);
    promo = state.promo;
  }
  const totals = computeTotals({
    subtotalPoisha: state.subtotalPoisha,
    deliveryFeePoisha,
    promo,
    promoBaseSubtotalPoisha: promo ? promoBaseSubtotal(state) : undefined,
  });
  if (promo && !totals.promoApplicable) {
    return c.json({ error: "promo_min_order_not_met", minOrderPoisha: promo.min_order_poisha }, 422);
  }

  // Membership benefits preview (Test 25): server-side engine, same rules
  // as order creation. A supplied voucher code is validated (not consumed).
  const membershipVoucherCode =
    typeof b.membershipVoucherCode === "string" && b.membershipVoucherCode.trim()
      ? b.membershipVoucherCode.trim()
      : null;
  const membershipResolved = await resolveMembershipApplication(c.env.DB, {
    userId: user.id,
    businesses: state.businesses.map((biz) => ({
      restaurantId: biz.restaurantId,
      businessType: biz.businessType,
      subtotalPoisha: biz.subtotalPoisha,
      memberDiscountEnabled: biz.memberDiscountEnabled,
    })),
    deliveryFeePoisha,
    feeWaivedPoisha: totals.feeWaivedPoisha,
    hasPromo: !!promo,
    voucherCode: membershipVoucherCode,
  });
  if (!membershipResolved.ok) {
    return c.json({ error: membershipResolved.error }, membershipResolved.status as 400 | 404 | 409 | 422);
  }
  const mApp = membershipResolved.application;
  const membershipItemDiscount = mApp?.itemDiscountTotalPoisha ?? 0;
  const membershipDeliveryDiscount = mApp?.deliveryDiscountPoisha ?? 0;

  return c.json({
    subtotalPoisha: state.subtotalPoisha,
    discountPoisha: totals.discountPoisha + membershipItemDiscount + membershipDeliveryDiscount,
    deliveryFeePoisha,
    totalPoisha: totals.totalPoisha - membershipItemDiscount - membershipDeliveryDiscount,
    membershipPreview: membershipResolved.membership && mApp
      ? {
          planName: membershipResolved.membership.plan.name,
          restaurantDiscountPoisha: mApp.restaurantDiscountPoisha,
          groceryDiscountPoisha: mApp.groceryDiscountPoisha,
          voucherDiscountPoisha: mApp.voucherDiscountPoisha,
          deliveryDiscountPoisha: mApp.deliveryDiscountPoisha,
          deliveryUsesRemaining: mApp.deliveryUsesRemaining,
        }
      : null,
    distanceKm: Math.round(distanceKm * 100) / 100,
    routeDistanceKm: routeKmValue != null ? Math.round(routeKmValue * 100) / 100 : null,
    isMultiVendor: state.businesses.length > 1,
    businesses: state.businesses.map((biz) => ({
      restaurantId: biz.restaurantId,
      name: biz.name,
      businessType: biz.businessType,
      subtotalPoisha: biz.subtotalPoisha,
    })),
    deliveryType,
    promoCode: promo?.code ?? null,
  });
});


/**
 * Multi-vendor checkout: ONE parent delivery order + one vendor sub-order
 * (existing orders row) per business, ONE delivery fee from the pricing
 * engine, ONE rider assignment on the parent. Single-vendor checkout keeps
 * the legacy path below byte-for-byte.
 */
async function handleMultiVendorCheckout(
  c: Context<{ Bindings: Env }>,
  user: UserRow,
  b: Record<string, unknown>,
  state: Awaited<ReturnType<typeof loadCartState>>,
  opts: {
    paymentMethod: string;
    customerName: string | null;
    customerPhone: string;
    instructions: string | null;
    scheduledAt: number | null;
    idempotencyKey?: string;
  },
): Promise<Response> {
  const { paymentMethod, customerPhone, instructions, scheduledAt, idempotencyKey } = opts;
  const customerName = opts.customerName ?? user.display_name;
  if (!state.cart) return c.json({ error: "cart_empty" }, 422);
  const pricing = await getDeliveryPricing(c.env.DB, c.env);
  const gateError = multiVendorGateError(pricing, state.businesses.map((x) => x.businessType));
  if (gateError) return c.json({ error: gateError }, 409);

  // Address resolution (mirrors the single-vendor flow).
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
  if (!isInBangladesh({ lat, lng })) return c.json({ error: "outside_bangladesh" }, 422);

  // Every vendor must be active/open and platform-capable (one FoodBuzz rider).
  const bizRows = await c.env.DB.prepare(
    `SELECT id, name, lat, lng, delivery_mode, is_open, is_active, owner_user_id FROM restaurants
     WHERE id IN (${state.businesses.map(() => "?").join(",")})`,
  )
    .bind(...state.businesses.map((x) => x.restaurantId))
    .all<Record<string, unknown>>();
  const bizById = new Map((bizRows.results ?? []).map((r) => [String(r.id), r]));
  for (const biz of state.businesses) {
    const row = bizById.get(biz.restaurantId);
    if (!row || row.is_active !== 1) return c.json({ error: "restaurant_unavailable", businessId: biz.restaurantId }, 404);
    if (row.is_open !== 1) return c.json({ error: "business_closed", businessId: biz.restaurantId }, 409);
    if (row.delivery_mode === "restaurant") {
      return c.json({ error: "multi_vendor_platform_only", businessId: biz.restaurantId }, 422);
    }
  }

  // Stock revalidation (same semantics as single-vendor checkout).
  const stockById = new Map<string, number | null>();
  {
    const ids = [...new Set(state.items.map((i) => i.menuItemId))];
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

  // Route + authoritative delivery fee.
  const dest = { lat: lat as number, lng: lng as number };
  const stops = orderPickupStops(
    state.businesses.map((biz) => ({
      businessId: biz.restaurantId,
      lat: (bizById.get(biz.restaurantId)?.lat as number | null) ?? null,
      lng: (bizById.get(biz.restaurantId)?.lng as number | null) ?? null,
    })),
    dest,
  );
  const routeKm = routeDistanceKm(stops, dest);
  const restCount = state.businesses.filter((x) => x.businessType !== "grocery").length;
  const grocCount = state.businesses.length - restCount;
  const deliveryFeePoisha = computeDeliveryFee(pricing, routeKm, restCount, grocCount);

  // Promo: scoped eligibility + per-vendor/global allocation.
  let promo: PromoRow | null = null;
  let itemDiscountTotal = 0;
  let feeWaived = 0;
  const allocations = new Map<string, number>();
  if (state.promo) {
    const eligibilityError = await validatePromoEligibility(
      c.env.DB, state.promo, user.id, state.businesses.map((x) => x.restaurantId),
    );
    if (eligibilityError === "invalid_promo") return c.json({ error: "promo_no_longer_valid" }, 422);
    if (eligibilityError) return c.json({ error: eligibilityError }, 422);
    promo = state.promo;
    const result = computePromo(promo, promoBaseSubtotal(state), deliveryFeePoisha);
    if (!result.applicable) {
      return c.json({ error: "promo_min_order_not_met", minOrderPoisha: promo.min_order_poisha }, 422);
    }
    itemDiscountTotal = result.itemDiscountPoisha;
    feeWaived = result.feeWaivedPoisha;
    if (itemDiscountTotal > 0) {
      if (promo.restaurant_id) {
        allocations.set(promo.restaurant_id, itemDiscountTotal);
      } else {
        const grand = state.subtotalPoisha;
        let assigned = 0;
        for (const biz of state.businesses) {
          const share = grand > 0
            ? Math.min(biz.subtotalPoisha, Math.floor((itemDiscountTotal * biz.subtotalPoisha) / grand))
            : 0;
          allocations.set(biz.restaurantId, share);
          assigned += share;
        }
        let remainder = itemDiscountTotal - assigned;
        const bySize = [...state.businesses].sort((x, y) => y.subtotalPoisha - x.subtotalPoisha);
        let guard = 0;
        while (remainder > 0 && guard++ < 10000) {
          let progressed = false;
          for (const biz of bySize) {
            if (remainder <= 0) break;
            const cur = allocations.get(biz.restaurantId) ?? 0;
            if (cur < biz.subtotalPoisha) {
              allocations.set(biz.restaurantId, cur + 1);
              remainder--;
              progressed = true;
            }
          }
          if (!progressed) break;
        }
      }
    }
  }
  // Membership benefits (Test 25): server-side only. Item tier is exclusive
  // with promo/voucher (engine-enforced); delivery tier stacks only with
  // item tier. Client-sent totals are never trusted.
  const membershipVoucherCode =
    typeof b.membershipVoucherCode === "string" && b.membershipVoucherCode.trim()
      ? b.membershipVoucherCode.trim()
      : null;
  const membershipResolved = await resolveMembershipApplication(c.env.DB, {
    userId: user.id,
    businesses: state.businesses.map((biz) => ({
      restaurantId: biz.restaurantId,
      businessType: biz.businessType,
      subtotalPoisha: biz.subtotalPoisha,
      memberDiscountEnabled: biz.memberDiscountEnabled,
    })),
    deliveryFeePoisha,
    feeWaivedPoisha: feeWaived,
    hasPromo: !!promo,
    voucherCode: membershipVoucherCode,
  });
  if (!membershipResolved.ok) {
    // Promo usage is only incremented later (just before the batch), so no
    // compensation is needed here.
    return c.json({ error: membershipResolved.error }, membershipResolved.status as 400 | 404 | 409 | 422);
  }
  const mApp = membershipResolved.application;
  if (mApp && membershipResolved.membership) {
    for (const [bizId, amount] of mApp.perBusiness) {
      if (amount > 0) allocations.set(bizId, (allocations.get(bizId) ?? 0) + amount);
    }
    itemDiscountTotal += mApp.itemDiscountTotalPoisha;
  }
  const membershipDeliveryDiscount = mApp?.deliveryDiscountPoisha ?? 0;

  const grandSubtotal = state.subtotalPoisha;
  const totalPoisha = grandSubtotal - itemDiscountTotal + (deliveryFeePoisha - feeWaived - membershipDeliveryDiscount);
  const discountPoisha = itemDiscountTotal + feeWaived + membershipDeliveryDiscount;

  const now = Date.now();
  const parentId = randomId();
  const parentCode = genOrderCode();
  const deliveryOtp = generateOtpCode();
  const paymentStatus = paymentMethod === "cod" ? "cod_due" : paymentMethod === "wallet" ? "paid" : "unpaid";
  const legacyPaymentMethod = paymentMethod === "wallet" ? "cod" : paymentMethod;
  const statements: D1PreparedStatement[] = [
    c.env.DB.prepare(
      `INSERT INTO parent_orders (id, order_code, user_id, customer_name, customer_phone, address_id, address_text, lat, lng,
         delivery_instructions, subtotal_poisha, discount_poisha, delivery_fee_poisha, total_poisha,
         promo_id, promo_code, payment_method, tender_type, payment_status, status, rider_id, route_distance_km,
         scheduled_at, placed_at, updated_at, created_at, delivery_otp)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'placed', NULL, ?, ?, ?, ?, ?, ?)`,
    ).bind(
      parentId, parentCode, user.id, customerName, customerPhone, addressId, addressText, lat, lng,
      instructions, grandSubtotal, discountPoisha, deliveryFeePoisha, totalPoisha,
      promo?.id ?? null, promo?.code ?? null, legacyPaymentMethod, paymentMethod, paymentStatus,
      Math.round(routeKm * 100) / 100, scheduledAt, now, now, now, deliveryOtp,
    ),
  ];

  const seqByBiz = new Map(stops.map((s, idx) => [s.businessId, idx]));
  const subIdByBiz = new Map<string, string>();
  for (const biz of state.businesses) {
    const seq = seqByBiz.get(biz.restaurantId) ?? 0;
    const subId = randomId();
    subIdByBiz.set(biz.restaurantId, subId);
    const alloc = allocations.get(biz.restaurantId) ?? 0;
    const isPromoVendor = promo?.restaurant_id === biz.restaurantId;
    statements.push(
      c.env.DB.prepare(
        `INSERT INTO orders (id, order_code, user_id, restaurant_id, business_type, address_id, address_text, lat, lng,
           customer_name, customer_phone, delivery_instructions,
           subtotal_poisha, discount_poisha, delivery_fee_poisha, total_poisha,
           promo_id, promo_code, distance_km,
           payment_method, tender_type, payment_status, status, delivery_type, scheduled_at, placed_at, updated_at, parent_order_id, pickup_sequence)
         VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'placed', 'platform', ?, ?, ?, ?, ?)`,
      ).bind(
        subId, `${parentCode}-${seq + 1}`, user.id, biz.restaurantId, biz.businessType,
        addressId, addressText, lat, lng, customerName, customerPhone, instructions,
        biz.subtotalPoisha, alloc, 0, biz.subtotalPoisha - alloc,
        isPromoVendor ? promo!.id : null, isPromoVendor ? promo!.code : null,
        Math.round(routeKm * 100) / 100,
        legacyPaymentMethod, paymentMethod, paymentStatus, scheduledAt, now, now, parentId, seq,
      ),
      c.env.DB.prepare(
        "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'placed', ?, 'customer', ?, ?)",
      ).bind(randomId(), subId, paymentMethod === "cod" ? "Cash on delivery" : paymentMethod === "wallet" ? "Paid with FoodBuzz Wallet" : "Awaiting bKash/Nagad payment", user.id, now),
    );
    for (const item of biz.items) {
      statements.push(
        c.env.DB.prepare(
          "INSERT INTO order_items (id, order_id, menu_item_id, name, unit_price_poisha, qty, modifiers_json, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
        ).bind(
          randomId(), subId, item.menuItemId, item.name, item.unitPricePoisha, item.qty,
          JSON.stringify(item.modifiers), item.note,
        ),
      );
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
  }

  let promoIncrementedId: string | null = null;
  if (promo) {
    const firstSubId = subIdByBiz.get(stops[0]?.businessId ?? state.businesses[0].restaurantId)!;
    const incr = await c.env.DB.prepare(
      "UPDATE promos SET used_count = used_count + 1 WHERE id = ? AND (usage_limit IS NULL OR used_count < usage_limit)",
    ).bind(promo.id).run();
    if ((incr.meta?.changes ?? 0) === 0) return c.json({ error: "promo_usage_limit_reached" }, 422);
    promoIncrementedId = promo.id;
    statements.push(
      c.env.DB.prepare(
        "INSERT INTO promo_redemptions (id, promo_id, user_id, order_id, discount_poisha, created_at) VALUES (?, ?, ?, ?, ?, ?)",
      ).bind(randomId(), promo.id, user.id, firstSubId, discountPoisha, now),
    );
  }
  // Membership benefit claims ride the same atomic batch: delivery slot
  // and voucher uniqueness are DB-enforced, so a concurrent loser aborts
  // the whole order batch instead of double-spending a benefit.
  if (membershipResolved.membership && mApp) {
    statements.push(
      ...membershipUsageStatements(c.env.DB, {
        membership: membershipResolved.membership,
        application: mApp,
        voucherId: membershipResolved.voucherId,
        parentOrderId: parentId,
        now,
      }),
    );
  }
  statements.push(
    c.env.DB.prepare("DELETE FROM cart_items WHERE cart_id = ?").bind(state.cart!.id),
    c.env.DB.prepare("UPDATE carts SET restaurant_id = NULL, promo_id = NULL, updated_at = ? WHERE id = ?")
      .bind(now, state.cart!.id),
  );
  if (idempotencyKey) {
    // FK: idempotency_keys.order_id references orders(id) — a parent id is
    // NOT in orders and would fail the whole batch. Store the anchor sub.
    const anchorSubId = subIdByBiz.get(stops[0]?.businessId ?? state.businesses[0].restaurantId)!;
    statements.push(
      c.env.DB.prepare("INSERT INTO idempotency_keys (key, user_id, order_id, created_at) VALUES (?, ?, ?, ?)")
        .bind(idempotencyKey, user.id, anchorSubId, now),
    );
  }

  // Wallet: reserve before the batch (funds gate), debit inside it so
  // the debit commits atomically with the order rows.
  let walletReservationId: string | null = null;
  let walletReservationFresh = false;
  if (paymentMethod === "wallet") {
    if (!idempotencyKey) return c.json({ error: "wallet_idempotency_key_required" }, 400);
    const res = await reserveWalletFunds(c.env.DB, user.id, totalPoisha, {
      orderId: parentId, parentOrderId: parentId, idempotencyKey,
    });
    if (!res.ok) {
      if (promoIncrementedId) {
        await c.env.DB.prepare("UPDATE promos SET used_count = MAX(used_count - 1, 0) WHERE id = ?")
          .bind(promoIncrementedId).run().catch(() => undefined);
      }
      return c.json({ error: res.error }, res.status as 409);
    }
    walletReservationId = res.reservationId;
    walletReservationFresh = !res.alreadyExisted;
    statements.push(debitStatement(c.env.DB, user.id, res.reservationId, totalPoisha, { parentOrderId: parentId }));
  }

  const routing = await getOrderRoutingConfig(c.env.DB,c.env);
  statements.push(...responseWindowStatements(c.env.DB, parentId, routing, now));
  try {
    await c.env.DB.batch(statements);
  } catch (err) {
    if (promoIncrementedId) {
      await c.env.DB.prepare("UPDATE promos SET used_count = MAX(used_count - 1, 0) WHERE id = ?")
        .bind(promoIncrementedId).run().catch(() => undefined);
    }
    if (walletReservationFresh && walletReservationId) {
      await releaseReservation(c.env.DB, user.id, walletReservationId, "Order placement failed").catch(() => undefined);
    }
    if (String(err).includes("partner_limit_reached")) return c.json({error:"business_closed"},409);
    // Lost a concurrent same-key race: the winner's batch committed; return
    // its bundle instead of surfacing the PK violation as a 500.
    if (idempotencyKey) {
      const raced = await c.env.DB.prepare(
        "SELECT order_id FROM idempotency_keys WHERE user_id = ? AND key = ?",
      ).bind(user.id, idempotencyKey).first<{ order_id: string }>().catch(() => null);
      const racedSub = raced
        ? await c.env.DB.prepare("SELECT parent_order_id FROM orders WHERE id = ?").bind(raced.order_id).first<{ parent_order_id: string | null }>().catch(() => null)
        : null;
      if (racedSub?.parent_order_id) {
        const racedParent = await loadParentOrder(c.env.DB, racedSub.parent_order_id);
        if (racedParent) {
          const bundle = await serializeParentBundle(c.env.DB, racedParent);
          return c.json({ order: bundle.order, parent: bundle.parent, subOrders: bundle.subOrders, reused: true }, 200);
        }
      }
    }
    if (membershipVoucherCode) {
      const voucherNow = await loadMembershipVoucher(c.env.DB, user.id, membershipVoucherCode).catch(() => null);
      if (voucherNow && effectiveVoucherStatus(voucherNow, Date.now()) === "used") {
        return c.json({ error: "voucher_already_used" }, 409);
      }
    }
    throw err;
  }

  const ownerIds = [...new Set(
    state.businesses
      .map((biz) => bizById.get(biz.restaurantId)?.owner_user_id as string | undefined)
      .filter((v): v is string => !!v),
  )];
  for (const ownerId of ownerIds) {
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, ownerId, `New order ${parentCode}`, "A multi-store order was placed", { orderId: parentId, type: "order_placed" }),
    );
  }

  // Smart routing: restaurant-first waits for acceptance; rider-first and
  // parallel begin matching immediately while the restaurant is notified.
  if (!routing.enabled || routing.strategy !== "restaurant_first") {
    pushInBackground(c, (async () => {
      try {
        const kick = await createNextOffer(c.env.DB, c.env, c, parentId, { allowPlaced: true });
        console.log(JSON.stringify({ evt: "placement_assignment", orderId: parentId, kind: "parent", strategy:routing.strategy, result: kick.status }));
      } catch (e) { console.error("placement assignment kickoff failed", parentId, e); }
    })());
  }

  const parent = await loadParentOrder(c.env.DB, parentId);
  const bundle = parent ? await serializeParentBundle(c.env.DB, parent) : null;
  return c.json(
    bundle ? { order: bundle.order, parent: bundle.parent, subOrders: bundle.subOrders } : { order: null },
    201,
  );
}

// POST /v1/orders — checkout (server recomputes every price; client totals are never trusted)
app.post("/", async (c) => {
  const user: UserRow | null = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;

  const paymentMethod = typeof b.paymentMethod === "string" ? b.paymentMethod : "";
  if (!["cod", "bkash", "nagad", "wallet"].includes(paymentMethod)) {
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
      const existingParent = await loadParentOrder(c.env.DB, existing.order_id);
      if (existingParent) {
        const bundle = await serializeParentBundle(c.env.DB, existingParent);
        return c.json({ order: bundle.order, parent: bundle.parent, subOrders: bundle.subOrders, reused: true });
      }
      // Multi-vendor keys store the anchor SUB-order id (FK to orders);
      // resolve sub → parent so a retry returns the parent bundle.
      const existingSub = await c.env.DB.prepare("SELECT parent_order_id FROM orders WHERE id = ?")
        .bind(existing.order_id)
        .first<{ parent_order_id: string | null }>();
      if (existingSub?.parent_order_id) {
        const parentBySub = await loadParentOrder(c.env.DB, existingSub.parent_order_id);
        if (parentBySub) {
          const bundle = await serializeParentBundle(c.env.DB, parentBySub);
          return c.json({ order: bundle.order, parent: bundle.parent, subOrders: bundle.subOrders, reused: true });
        }
      }
      const order = await serializeOrder(c.env.DB, existing.order_id);
      if (order) return c.json({ order, reused: true });
    }
  }

  const state = await loadCartState(c.env.DB, user.id);
  if (!state.cart || state.items.length === 0 || state.businesses.length === 0) {
    return c.json({ error: "cart_empty" }, 422);
  }
  if (state.businesses.length > 1) {
    return handleMultiVendorCheckout(c, user, b, state, {
      paymentMethod,
      customerName,
      customerPhone,
      instructions,
      scheduledAt,
      idempotencyKey,
    });
  }
  if (!state.restaurant) {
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

  const pricing = await getDeliveryPricing(c.env.DB, c.env);
  const zoneFee = await findZoneAndFee(c.env.DB, restaurant, { lat, lng });
  if (!pricing.enabled) {
    if (!zoneFee) return c.json({ error: "outside_delivery_zone" }, 422);
    if ("outsideBangladesh" in zoneFee) return c.json({ error: "outside_bangladesh" }, 422);
  }
  let checkoutFeePoisha = zoneFee && "feePoisha" in zoneFee ? zoneFee.feePoisha : 0;
  let checkoutDistanceKm = zoneFee && "distanceKm" in zoneFee ? zoneFee.distanceKm : 0;
  if (pricing.enabled) {
    if (!isInBangladesh({ lat, lng })) return c.json({ error: "outside_bangladesh" }, 422);
    const stops = orderPickupStops(
      [{ businessId: restaurant.id, lat: restaurant.lat, lng: restaurant.lng }],
      { lat, lng },
    );
    const routeKm = routeDistanceKm(stops, { lat, lng });
    const isGroceryBiz = (restaurant as { business_type?: string | null }).business_type === "grocery";
    checkoutFeePoisha = computeDeliveryFee(pricing, routeKm, isGroceryBiz ? 0 : 1, isGroceryBiz ? 1 : 0);
    checkoutDistanceKm = routeKm;
  }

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
    const eligibilityError = await validatePromoEligibility(c.env.DB, state.promo, user.id, state.businesses.map((b) => b.restaurantId));
    if (eligibilityError === "invalid_promo") return c.json({ error: "promo_no_longer_valid" }, 422);
    if (eligibilityError) return c.json({ error: eligibilityError }, 422);
    promo = state.promo;
  }
  const totals = computeTotals({
    subtotalPoisha: state.subtotalPoisha,
    deliveryFeePoisha: checkoutFeePoisha,
    promo,
    promoBaseSubtotalPoisha: promo ? promoBaseSubtotal(state) : undefined,
  });
  if (promo && !totals.promoApplicable) {
    return c.json({ error: "promo_min_order_not_met", minOrderPoisha: promo.min_order_poisha }, 422);
  }

  // Membership benefits (Test 25) — legacy single-vendor path, same engine.
  const membershipVoucherCode =
    typeof b.membershipVoucherCode === "string" && b.membershipVoucherCode.trim()
      ? b.membershipVoucherCode.trim()
      : null;
  const membershipResolved = await resolveMembershipApplication(c.env.DB, {
    userId: user.id,
    businesses: state.businesses.map((biz) => ({
      restaurantId: biz.restaurantId,
      businessType: biz.businessType,
      subtotalPoisha: biz.subtotalPoisha,
      memberDiscountEnabled: biz.memberDiscountEnabled,
    })),
    deliveryFeePoisha: checkoutFeePoisha,
    feeWaivedPoisha: totals.feeWaivedPoisha,
    hasPromo: !!promo,
    voucherCode: membershipVoucherCode,
  });
  if (!membershipResolved.ok) {
    return c.json({ error: membershipResolved.error }, membershipResolved.status as 400 | 404 | 409 | 422);
  }
  const mApp = membershipResolved.application;
  const membershipItemDiscount = mApp?.itemDiscountTotalPoisha ?? 0;
  const membershipDeliveryDiscount = mApp?.deliveryDiscountPoisha ?? 0;
  const finalDiscountPoisha = totals.discountPoisha + membershipItemDiscount + membershipDeliveryDiscount;
  const finalTotalPoisha = totals.totalPoisha - membershipItemDiscount - membershipDeliveryDiscount;

  const now = Date.now();
  const orderId = randomId();
  const orderCode = genOrderCode();
  const deliveryOtp = generateOtpCode();
  const paymentStatus = paymentMethod === "cod" ? "cod_due" : paymentMethod === "wallet" ? "paid" : "unpaid";
  const legacyPaymentMethod = paymentMethod === "wallet" ? "cod" : paymentMethod;

  let promoIncrementedId: string | null = null;
  const statements: D1PreparedStatement[] = [
    c.env.DB.prepare(
      `INSERT INTO orders (id, order_code, user_id, restaurant_id, business_type, address_id, address_text, lat, lng,
         customer_name, customer_phone, delivery_instructions,
         subtotal_poisha, discount_poisha, delivery_fee_poisha, total_poisha,
         promo_id, promo_code, distance_km,
         payment_method, tender_type, payment_status, status, delivery_type, scheduled_at, placed_at, updated_at, delivery_otp)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'placed', ?, ?, ?, ?, ?)`,
    ).bind(
      orderId, orderCode, user.id, restaurant.id,
      (restaurant as { business_type?: string | null }).business_type === "grocery" ? "grocery" : "restaurant",
      addressId, addressText, lat, lng,
      customerName, customerPhone, instructions,
      state.subtotalPoisha, finalDiscountPoisha, checkoutFeePoisha, finalTotalPoisha,
      promo?.id ?? null, promo?.code ?? null, Math.round(checkoutDistanceKm * 100) / 100,
      legacyPaymentMethod, paymentMethod, paymentStatus, deliveryType, scheduledAt, now, now, deliveryOtp,
    ),
    c.env.DB.prepare(
      "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'placed', ?, 'customer', ?, ?)",
    ).bind(randomId(), orderId, paymentMethod === "cod" ? "Cash on delivery" : paymentMethod === "wallet" ? "Paid with FoodBuzz Wallet" : "Awaiting bKash/Nagad payment", user.id, now),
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
  if (membershipResolved.membership && mApp) {
    statements.push(
      ...membershipUsageStatements(c.env.DB, {
        membership: membershipResolved.membership,
        application: mApp,
        voucherId: membershipResolved.voucherId,
        parentOrderId: orderId,
        now,
      }),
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

  // Wallet: reserve before the batch (funds gate), debit inside it.
  let walletReservationId: string | null = null;
  let walletReservationFresh = false;
  if (paymentMethod === "wallet") {
    if (!idempotencyKey) return c.json({ error: "wallet_idempotency_key_required" }, 400);
    const res = await reserveWalletFunds(c.env.DB, user.id, finalTotalPoisha, {
      orderId, idempotencyKey,
    });
    if (!res.ok) {
      if (promoIncrementedId) {
        await c.env.DB.prepare("UPDATE promos SET used_count = MAX(used_count - 1, 0) WHERE id = ?")
          .bind(promoIncrementedId).run().catch(() => undefined);
      }
      return c.json({ error: res.error }, res.status as 409);
    }
    walletReservationId = res.reservationId;
    walletReservationFresh = !res.alreadyExisted;
    statements.push(debitStatement(c.env.DB, user.id, res.reservationId, finalTotalPoisha, { orderId }));
  }

  const routing = deliveryType === "platform" ? await getOrderRoutingConfig(c.env.DB,c.env) : null;
  if (routing) statements.push(...responseWindowStatements(c.env.DB, orderId, routing, now));
  try {
    await c.env.DB.batch(statements);
  } catch (err) {
    if (promoIncrementedId) {
      await c.env.DB.prepare("UPDATE promos SET used_count = MAX(used_count - 1, 0) WHERE id = ?")
        .bind(promoIncrementedId)
        .run()
        .catch(() => undefined);
    }
    if (walletReservationFresh && walletReservationId) {
      await releaseReservation(c.env.DB, user.id, walletReservationId, "Order placement failed").catch(() => undefined);
    }
    if (String(err).includes("partner_limit_reached")) return c.json({error:"restaurant_closed"},409);
    // Concurrent same-key race: return the winner's order instead of a 500.
    if (idempotencyKey) {
      const raced = await c.env.DB.prepare(
        "SELECT order_id FROM idempotency_keys WHERE user_id = ? AND key = ?",
      ).bind(user.id, idempotencyKey).first<{ order_id: string }>().catch(() => null);
      if (raced) {
        const racedOrder = await serializeOrder(c.env.DB, raced.order_id).catch(() => null);
        if (racedOrder) return c.json({ order: racedOrder, reused: true }, 200);
      }
    }
    if (membershipVoucherCode) {
      const voucherNow = await loadMembershipVoucher(c.env.DB, user.id, membershipVoucherCode).catch(() => null);
      if (voucherNow && effectiveVoucherStatus(voucherNow, Date.now()) === "used") {
        return c.json({ error: "voucher_already_used" }, 409);
      }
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

  // Smart routing applies only to platform delivery. Restaurant-first
  // holds rider matching until restaurant acceptance; other modes match now.
  if (routing) {
    if (!routing.enabled || routing.strategy !== "restaurant_first") {
      pushInBackground(c, (async () => {
        try {
          const kick = await createNextOffer(c.env.DB, c.env, c, orderId, { allowPlaced: true });
          console.log(JSON.stringify({ evt: "placement_assignment", orderId, kind: "order", strategy:routing.strategy, result: kick.status }));
        } catch (e) { console.error("placement assignment kickoff failed", orderId, e); }
      })());
    }
  }

  const order = await serializeOrder(c.env.DB, orderId);
  return c.json({ order }, 201);
});

app.get("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const limit = Math.min(Math.max(parseInt(c.req.query("limit") ?? "50", 10) || 50, 1), 100);
  const offset = Math.max(parseInt(c.req.query("offset") ?? "0", 10) || 0, 0);
  const window = limit + offset;
  const [singleRows, parentRows] = await Promise.all([
    c.env.DB.prepare(
      "SELECT id FROM orders WHERE user_id = ? AND parent_order_id IS NULL ORDER BY placed_at DESC LIMIT ?",
    )
      .bind(user.id, window)
      .all<{ id: string }>(),
    c.env.DB.prepare(
      "SELECT id FROM parent_orders WHERE user_id = ? ORDER BY placed_at DESC LIMIT ?",
    )
      .bind(user.id, window)
      .all<{ id: string }>(),
  ]);
  const singles = await serializeOrders(c.env.DB, (singleRows.results ?? []).map((r) => r.id));
  const parents = await Promise.all(
    (parentRows.results ?? []).map(async (r) => {
      const parent = await loadParentOrder(c.env.DB, r.id);
      return parent ? serializeParentAsOrder(c.env.DB, parent) : null;
    }),
  );
  const merged = [...singles, ...parents.filter((p): p is Record<string, unknown> => p != null)]
    .sort((a, b) => (b.placedAt as number) - (a.placedAt as number))
    .slice(offset, offset + limit);
  return c.json({ items: merged });
});

app.get("/:id", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const parentRow = await loadParentOrder(c.env.DB, c.req.param("id"));
  if (parentRow) {
    if (parentRow.user_id !== user.id && user.role !== "admin") {
      return c.json({ error: "order_not_found" }, 404);
    }
    const bundle = await serializeParentBundle(c.env.DB, parentRow);
    // The delivery code is exposed only to the owning customer here (never
    // in list/rider/partner serializers).
    if (parentRow.user_id === user.id) {
      bundle.order.deliveryOtp = parentRow.delivery_otp ?? null;
      (bundle.parent as Record<string, unknown>).deliveryOtp = parentRow.delivery_otp ?? null;
      const locked = (parentRow.delivery_otp_attempts ?? 0) >= MAX_DELIVERY_OTP_ATTEMPTS;
      bundle.order.deliveryOtpLocked = locked;
      (bundle.parent as Record<string, unknown>).deliveryOtpLocked = locked;
    }
    return c.json(bundle);
  }
  const row = await c.env.DB.prepare("SELECT user_id FROM orders WHERE id = ?")
    .bind(c.req.param("id"))
    .first<{ user_id: string }>();
  if (!row || (row.user_id !== user.id && user.role !== "admin")) {
    return c.json({ error: "order_not_found" }, 404);
  }
  const order = await serializeOrder(c.env.DB, c.req.param("id"));
  if (order && row.user_id === user.id) {
    const otpRow = await c.env.DB.prepare("SELECT delivery_otp, delivery_otp_attempts FROM orders WHERE id = ?")
      .bind(c.req.param("id"))
      .first<{ delivery_otp: string | null; delivery_otp_attempts: number | null }>();
    (order as Record<string, unknown>).deliveryOtp = otpRow?.delivery_otp ?? null;
    (order as Record<string, unknown>).deliveryOtpLocked =
      (otpRow?.delivery_otp_attempts ?? 0) >= MAX_DELIVERY_OTP_ATTEMPTS;
  }
  return c.json({ order });
});

// POST /v1/orders/:id/reorder — "Buy again": re-adds a delivered order's
// items to the caller's cart at CURRENT prices/stock, merging with any
// existing identical cart lines (multi-vendor carts supported natively).
// Owner-only (404 for anyone else's order).
//
// Execution is crash-safe and resumable: with an Idempotency-Key the
// computed plan is first CLAIMED into reorder_requests (status='pending'),
// then each line executes as ONE D1 batch containing the cart mutation
// and its reorder_line_progress marker. A crash/retry/concurrent duplicate
// therefore replays or resumes instead of double-adding: completed lines
// are skipped via their progress rows, and a batch PK conflict means
// another executor already applied that line atomically. The claim is
// finalized to status='complete' with the stored result for replay.
app.post("/:id/reorder", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const db = c.env.DB;
  const orderId = c.req.param("id");
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const idemRaw = typeof body.idempotencyKey === "string" ? body.idempotencyKey : "";
  const idemKey = idemRaw.length >= 8 && idemRaw.length <= 128 ? idemRaw : null;
  // Phase timing (counts/durations only — never ids, tokens, or contents).
  const tStart = Date.now();
  const phases: Record<string, number> = {};
  let lastMark = tStart;
  const mark = (label: string) => {
    const now = Date.now();
    phases[label] = now - lastMark;
    lastMark = now;
  };
  const logTiming = (extra: Record<string, unknown>) =>
    console.log(JSON.stringify({ evt: "reorder_timing", totalMs: Date.now() - tStart, phases, ...extra }));

  // Resolve target sub-orders: a parent expands to its delivered subs
  // (cancelled/rejected subs contribute nothing).
  let subOrderIds: string[] = [];
  const parent = await loadParentOrder(db, orderId);
  if (parent) {
    if (parent.user_id !== user.id) return c.json({ error: "order_not_found" }, 404);
    const subs = await db.prepare("SELECT id, status FROM orders WHERE parent_order_id = ?")
      .bind(parent.id).all<{ id: string; status: string }>();
    subOrderIds = (subs.results ?? []).filter((r) => r.status === "delivered").map((r) => r.id);
    if (subOrderIds.length === 0) return c.json({ error: "order_not_delivered" }, 409);
  } else {
    const row = await db.prepare("SELECT id, user_id, status FROM orders WHERE id = ?")
      .bind(orderId).first<{ id: string; user_id: string; status: string }>();
    if (!row || row.user_id !== user.id) return c.json({ error: "order_not_found" }, 404);
    if (row.status !== "delivered") return c.json({ error: "order_not_delivered" }, 409);
    subOrderIds = [row.id];
  }

  mark("ownership");
  interface PlanShape { adds: PlannedReorderAdd[]; skipped: PlannedReorderSkip[] }
  const loadClaim = async () => idemKey
    ? db.prepare("SELECT result_json, status FROM reorder_requests WHERE user_id = ? AND idempotency_key = ?")
        .bind(user.id, idemKey).first<{ result_json: string; status: string }>()
    : null;
  const replayResponse = async (stored: { added: unknown[]; skipped: unknown[] }) => {
    mark("claim_lookup");
    logTiming({ replayed: true, adds: stored.added.length, skipped: stored.skipped.length });
    return c.json({
      added: stored.added,
      skipped: stored.skipped,
      replayed: true,
      cart: serializeCart(await loadCartState(db, user.id)),
    });
  };

  let plan: PlanShape | null = null;
  let knownCartId: string | null = null;
  let knownProductsById: Map<string, KnownProductRow> | null = null;
  let knownVendorsById: Map<string, ReorderVendorRow> | null = null;
  let knownOptionsByMenuItemId: Map<string, KnownOptionRow[]> | null = null;
  let knownExistingByExactMergeKey: Map<string, { id: string; qty: number }> | null = null;
  const prior = await loadClaim();
  if (prior?.status === "complete") {
    return replayResponse(JSON.parse(prior.result_json) as { added: unknown[]; skipped: unknown[] });
  }
  if (prior) {
    plan = (JSON.parse(prior.result_json) as { plan: PlanShape }).plan;
  }

  mark("claim_lookup");
  if (!plan) {
    const placeholders = subOrderIds.map(() => "?").join(",");
    const lineRows = await db.prepare(
      `SELECT oi.menu_item_id, oi.name, oi.unit_price_poisha, oi.qty, oi.modifiers_json, oi.note, o.restaurant_id
       FROM order_items oi JOIN orders o ON o.id = oi.order_id
       WHERE o.id IN (${placeholders}) ORDER BY oi.id`,
    ).bind(...subOrderIds).all<{
      menu_item_id: string | null; name: string; unit_price_poisha: number; qty: number;
      modifiers_json: string | null; note: string | null; restaurant_id: string;
    }>();
    mark("lines_load");
    const sourceLines = (lineRows.results ?? []).map((r) => ({
      menuItemId: r.menu_item_id,
      name: r.name,
      unitPricePoisha: r.unit_price_poisha,
      qty: r.qty,
      modifierOptionIds: parseModifiers(r.modifiers_json).map((m) => m.optionId),
      note: r.note,
      restaurantId: r.restaurant_id,
    }));

    const fetchIds = async <T>(ids: string[], sql: string): Promise<T[]> =>
      ids.length ? (((await db.prepare(sql).bind(...ids).all<T>()).results ?? []) as T[]) : [];
    const inList = (ids: string[]) => ids.map(() => "?").join(",");
    const productIds = [...new Set(sourceLines.map((l) => l.menuItemId).filter((x): x is string => !!x))];
    const vendorIds = [...new Set(sourceLines.map((l) => l.restaurantId))];
    const optionIds = [...new Set(sourceLines.flatMap((l) => l.modifierOptionIds))];
    // Cart creation overlaps the resolution batches (independent reads).
    const cartPromise = ensureCart(db, user.id);
    const [products, vendors, optionRows] = await Promise.all([
      fetchIds<KnownProductRow>(productIds, `${CART_PRODUCT_SELECT} WHERE id IN (${inList(productIds)})`),
      fetchIds<ReorderVendorRow>(vendorIds, `SELECT id, name, is_open, is_active FROM restaurants WHERE id IN (${inList(vendorIds)})`),
      fetchIds<KnownOptionRow & { menu_item_id: string }>(optionIds, `SELECT o.id AS option_id, o.name AS name, o.price_delta_poisha, g.menu_item_id AS menu_item_id, g.id AS group_id, g.name AS group_name, g.min_select, g.max_select FROM modifier_options o JOIN modifier_groups g ON g.id = o.group_id WHERE o.id IN (${inList(optionIds)}) AND o.is_available = 1`),
    ]);
    const options: ReorderOptionRow[] = optionRows.map((o) => ({ id: o.option_id, name: o.name, price_delta_poisha: o.price_delta_poisha }));
    const optionsByMenuItemId = new Map<string, KnownOptionRow[]>();
    for (const o of optionRows) {
      const list = optionsByMenuItemId.get(o.menu_item_id) ?? [];
      list.push(o);
      optionsByMenuItemId.set(o.menu_item_id, list);
    }

    mark("resolve_batches");
    const cart = await cartPromise;
    const cartRows = await db.prepare(
      "SELECT id, menu_item_id, qty, modifiers_json, note FROM cart_items WHERE cart_id = ?",
    ).bind(cart.id).all<{ id: string; menu_item_id: string; qty: number; modifiers_json: string | null; note: string | null }>();
    const existingQtyByMergeKey = new Map<string, number>();
    const existingByExactMergeKey = new Map<string, { id: string; qty: number }>();
    for (const r of cartRows.results ?? []) {
      const key = reorderMergeKey(r.menu_item_id, parseModifiers(r.modifiers_json).map((m) => m.optionId), r.note);
      existingQtyByMergeKey.set(key, (existingQtyByMergeKey.get(key) ?? 0) + r.qty);
      const exactKey = `${r.menu_item_id}|${r.modifiers_json ?? "[]"}|${r.note ?? ""}`;
      const prev = existingByExactMergeKey.get(exactKey);
      if (!prev || r.qty > prev.qty) existingByExactMergeKey.set(exactKey, { id: r.id, qty: r.qty });
    }
    knownCartId = cart.id;
    knownProductsById = new Map(products.map((r) => [r.id, r]));
    knownVendorsById = new Map(vendors.map((r) => [r.id, r]));
    knownOptionsByMenuItemId = optionsByMenuItemId;
    knownExistingByExactMergeKey = existingByExactMergeKey;

    mark("cart_load");
    plan = planReorder({
      lines: sourceLines,
      productsById: new Map(products.map((r) => [r.id, r])),
      vendorsById: new Map(vendors.map((r) => [r.id, r])),
      optionsById: new Map(options.map((r) => [r.id, r])),
      existingQtyByMergeKey,
    });

    if (idemKey) {
      try {
        await db.prepare(
          "INSERT INTO reorder_requests (user_id, idempotency_key, order_id, result_json, status, created_at) VALUES (?, ?, ?, ?, 'pending', ?)",
        ).bind(user.id, idemKey, orderId, JSON.stringify({ pending: true, plan }), Date.now()).run();
      } catch {
        // Concurrent claim won: discard our plan and resume/replay theirs.
        const raced = await loadClaim();
        if (raced?.status === "complete") {
          return replayResponse(JSON.parse(raced.result_json) as { added: unknown[]; skipped: unknown[] });
        }
        if (raced) plan = (JSON.parse(raced.result_json) as { plan: PlanShape }).plan;
      }
    }
  }

  mark("plan_and_claim");
  const lineKeyOf = (add: PlannedReorderAdd) =>
    `${add.menuItemId}|${[...new Set(add.optionIds)].sort().join(",")}|${add.note ?? ""}|${add.previousUnitPricePoisha}`;
  const progress = new Set<string>();
  if (idemKey) {
    const rows = await db.prepare(
      "SELECT line_key FROM reorder_line_progress WHERE user_id = ? AND idempotency_key = ?",
    ).bind(user.id, idemKey).all<{ line_key: string }>();
    for (const r of rows.results ?? []) progress.add(r.line_key);
  }

  const toAdded = (add: PlannedReorderAdd) => ({
    menuItemId: add.menuItemId,
    name: add.name,
    restaurantId: add.restaurantId,
    restaurantName: add.restaurantName,
    qty: add.qty,
    requestedQty: add.requestedQty,
    previousUnitPricePoisha: add.previousUnitPricePoisha,
    currentUnitPricePoisha: add.currentUnitPricePoisha,
  });
  type AddOutcome =
    | { kind: "added"; add: PlannedReorderAdd }
    | { kind: "skipped"; skip: PlannedReorderSkip };
  const outcomes: AddOutcome[] = new Array(plan.adds.length);
  const cartId = knownCartId ?? (await ensureCart(db, user.id)).id;
  const knownContext = knownCartId
    ? {
        cartId,
        productsById: knownProductsById ?? undefined,
        vendorsById: knownVendorsById ?? undefined,
        optionsByMenuItemId: knownOptionsByMenuItemId ?? undefined,
        existingByMergeKey: knownExistingByExactMergeKey ?? undefined,
      }
    : { cartId };
  const processAdd = async (add: PlannedReorderAdd, idx: number) => {
    const lineKey = lineKeyOf(add);
    if (progress.has(lineKey)) {
      outcomes[idx] = { kind: "added", add };
      return;
    }
    const resolved = await resolveAddLine(db, user.id, {
      menuItemId: add.menuItemId,
      qty: add.qty,
      note: add.note,
      optionIds: add.optionIds,
    }, knownContext);
    if (!resolved.ok) {
      outcomes[idx] = {
        kind: "skipped",
        skip: {
          menuItemId: add.menuItemId,
          name: add.name,
          restaurantName: add.restaurantName,
          reason: reorderReasonForCartError(resolved.error),
        },
      };
      return;
    }
    const makeExtras = () => idemKey
      ? [db.prepare(
          "INSERT INTO reorder_line_progress (user_id, idempotency_key, line_key, created_at) SELECT ?, ?, ?, ? WHERE changes()=1",
        ).bind(user.id, idemKey, lineKeyOf(add), Date.now())]
      : undefined;
    const appliedElsewhere = async () => idemKey && await db.prepare(
      "SELECT line_key FROM reorder_line_progress WHERE user_id = ? AND idempotency_key = ? AND line_key = ?",
    ).bind(user.id, idemKey, lineKey).first();
    try {
      const applied = await executeAddLine(db, resolved.resolved, { syncRestaurant: false, extraStatements: makeExtras() });
      if (!applied && !await appliedElsewhere()) {
        // Merge guard tripped (quantity ceiling under concurrency).
        outcomes[idx] = {
          kind: "skipped",
          skip: { menuItemId: add.menuItemId, name: add.name, restaurantName: add.restaurantName, reason: "qty_limit" },
        };
        return;
      }
      outcomes[idx] = { kind: "added", add };
    } catch (e) {
      // Batch conflict means a concurrent executor already applied this
      // line atomically (its progress row exists); anything else is a
      // genuine failure. Confirm via the progress table before deciding.
      if (await appliedElsewhere()) {
        outcomes[idx] = { kind: "added", add };
        return;
      }
      const msg = e instanceof Error ? e.message : String(e);
      if (!msg.includes("UNIQUE")) throw new Error("reorder_line_execution_failed");
      // A concurrent insert of the same merge key won: re-resolve from the
      // DB (no stale known-context) and take the atomic merge path.
      const retry = await resolveAddLine(db, user.id, {
        menuItemId: add.menuItemId, qty: add.qty, note: add.note, optionIds: add.optionIds,
      });
      if (!retry.ok) {
        outcomes[idx] = {
          kind: "skipped",
          skip: {
            menuItemId: add.menuItemId, name: add.name, restaurantName: add.restaurantName,
            reason: reorderReasonForCartError(retry.error),
          },
        };
        return;
      }
      const applied2 = await executeAddLine(db, retry.resolved, { syncRestaurant: false, extraStatements: makeExtras() });
      if (applied2 || await appliedElsewhere()) {
        outcomes[idx] = { kind: "added", add };
      } else {
        outcomes[idx] = {
          kind: "skipped",
          skip: { menuItemId: add.menuItemId, name: add.name, restaurantName: add.restaurantName, reason: "qty_limit" },
        };
      }
    }
  };
  mark("execute_begin");
  for (let base = 0; base < plan.adds.length; base += 8) {
    await Promise.all(plan.adds.slice(base, base + 8).map((add, k) => processAdd(add, base + k)));
  }
  const added: ReturnType<typeof toAdded>[] = [];
  const skipped: PlannedReorderSkip[] = [...plan.skipped];
  for (const outcome of outcomes) {
    if (outcome.kind === "added") added.push(toAdded(outcome.add));
    else skipped.push(outcome.skip);
  }
  mark("execute");
  const result = { added, skipped };
  // Finalize writes are independent: overlap the cart-anchor sync with
  // the claim completion update.
  await Promise.all([
    added.length > 0 ? syncCartRestaurant(db, cartId) : Promise.resolve(),
    idemKey
      ? db.prepare(
          "UPDATE reorder_requests SET result_json = ?, status = 'complete' WHERE user_id = ? AND idempotency_key = ?",
        ).bind(JSON.stringify(result), user.id, idemKey).run()
      : Promise.resolve(),
  ]);
  mark("finalize_and_cart");
  logTiming({ adds: result.added.length, skipped: result.skipped.length, lines: plan.adds.length + plan.skipped.length });
  return c.json({ ...result, cart: serializeCart(await loadCartState(db, user.id)) });
});

// GET /v1/orders/:id/track — latest rider GPS from the order's Durable Object (owner/admin).
// Pols every ~10s from the customer app while picked_up/on_the_way (WebSocket upgrade is Phase 3).
app.get("/:id/track", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const parentTrack = await loadParentOrder(c.env.DB, c.req.param("id"));
  if (parentTrack) {
    if (parentTrack.user_id !== user.id && user.role !== "admin") {
      return c.json({ error: "order_not_found" }, 404);
    }
    const loc = await getOrderLocation(c.env, parentTrack.id);
    if (!loc) return c.json({ available: false, status: parentTrack.status });
    const distanceKm =
      parentTrack.lat != null && parentTrack.lng != null
        ? Math.round(haversineKm({ lat: parentTrack.lat, lng: parentTrack.lng }, loc) * 100) / 100
        : null;
    return c.json({
      available: true,
      status: parentTrack.status,
      lat: loc.lat,
      lng: loc.lng,
      updatedAt: loc.updatedAt,
      distanceKm,
    });
  }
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

// Best-effort audit for a blocked duplicate TrxID submission. The DB
// UNIQUE(method, trx_id) constraint already rejected the insert (clean 409
// to the customer); this makes cross-order reuse attempts visible to ops
// via audit_logs without leaking whose order the TrxID belongs to (the
// metadata records same-order vs cross-order only, never the other order).
async function recordBlockedTrxDuplicate(
  db: D1Database,
  info: { userId: string; orderId: string; parentOrderId: string | null; method: string; trxId: string },
): Promise<void> {
  try {
    const existing = await db.prepare(
      "SELECT id, order_id, parent_order_id, status FROM payment_claims WHERE method = ? AND trx_id = ?",
    ).bind(info.method, info.trxId).first<{ id: string; order_id: string; parent_order_id: string | null; status: string }>().catch(() => null);
    const sameOrder = !!existing && (
      existing.order_id === info.orderId ||
      (!!info.parentOrderId && (existing.parent_order_id ?? null) === info.parentOrderId)
    );
    await db.prepare(
      "INSERT INTO audit_logs (id, actor_type, actor_id, action, entity_type, entity_id, metadata_json, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
    ).bind(
      randomId(), "customer", info.userId, "payment_trx_duplicate_blocked",
      info.parentOrderId ? "parent_order" : "order", info.parentOrderId ?? info.orderId,
      JSON.stringify({
        method: info.method,
        trxId: info.trxId,
        duplicateKind: existing ? (sameOrder ? "same_order" : "cross_order") : "unknown",
        existingClaimStatus: existing?.status ?? null,
      }),
      Date.now(),
    ).run();
  } catch {
    // Audit is best-effort: it must never change the duplicate response.
  }
}

// Manual bKash/Nagad: customer submits TrxID; admin verifies before the restaurant preps (Phase 2 UI).
app.post("/:id/payment/claim", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const orderId = c.req.param("id");
  const parentClaim = await loadParentOrder(c.env.DB, orderId);
  if (parentClaim) {
    if (parentClaim.user_id !== user.id) return c.json({ error: "order_not_found" }, 404);
    if (parentClaim.status === "cancelled") return c.json({ error: "order_cancelled" }, 409);
    if (parentClaim.payment_status !== "unpaid") {
      return c.json({ error: "order_not_awaiting_manual_payment", paymentStatus: parentClaim.payment_status }, 409);
    }
    const pbody = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
    const pmethod = typeof pbody.method === "string" ? pbody.method : "";
    const ptrxId = normalizeTrxId(pbody.trxId);
    const psender = typeof pbody.senderNumber === "string" ? pbody.senderNumber.trim() : "";
    if (pmethod !== parentClaim.payment_method || (pmethod !== "bkash" && pmethod !== "nagad")) {
      return c.json({ error: "payment_method_mismatch" }, 422);
    }
    if (!/^[A-Z0-9]{6,20}$/.test(ptrxId)) return c.json({ error: "valid_trx_id_required" }, 400);
    if (!isValidPhone(psender)) return c.json({ error: "valid_sender_number_required" }, 400);
    if (pbody.amountPoisha !== undefined && pbody.amountPoisha !== parentClaim.total_poisha) {
      return c.json({ error: "amount_mismatch", expectedPoisha: parentClaim.total_poisha }, 422);
    }
    const firstSub = await c.env.DB.prepare(
      "SELECT id FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC, placed_at ASC LIMIT 1",
    ).bind(parentClaim.id).first<{ id: string }>();
    if (!firstSub) return c.json({ error: "order_not_found" }, 404);
    const pNow = Date.now();
    const pClaimId = randomId();
    try {
      await c.env.DB.batch([
        c.env.DB.prepare(
          "INSERT INTO payment_claims (id, order_id, parent_order_id, method, trx_id, sender_number, amount_poisha, status, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, 'pending', ?)",
        ).bind(pClaimId, firstSub.id, parentClaim.id, pmethod, ptrxId, psender, parentClaim.total_poisha, pNow),
        c.env.DB.prepare("UPDATE parent_orders SET payment_status = 'pending_verification', updated_at = ? WHERE id = ?")
          .bind(pNow, parentClaim.id),
        c.env.DB.prepare("UPDATE orders SET payment_status = 'pending_verification', updated_at = ? WHERE parent_order_id = ?")
          .bind(pNow, parentClaim.id),
        c.env.DB.prepare(
          "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'payment_claimed', ?, 'customer', ?, ?)",
        ).bind(randomId(), firstSub.id, `${pmethod.toUpperCase()} TrxID submitted for verification`, user.id, pNow),
      ]);
    } catch (e) {
      if (isUniqueConstraintError(e)) {
        // Same TrxID resubmitted after an admin rejection (e.g. wrong sender
        // number first time): resurrect THAT claim for re-verification
        // instead of burning the TrxID forever. A TrxID tied to another
        // order/customer stays rejected.
        const existing = await c.env.DB.prepare(
          "SELECT id, status FROM payment_claims WHERE method = ? AND trx_id = ?",
        ).bind(pmethod, ptrxId).first<{ id: string; status: string }>().catch(() => null);
        if (existing && existing.status === "rejected") {
          const belongs = await c.env.DB.prepare(
            "SELECT id FROM payment_claims WHERE id = ? AND parent_order_id = ?",
          ).bind(existing.id, parentClaim.id).first<{ id: string }>().catch(() => null);
          if (belongs) {
            await c.env.DB.batch([
              c.env.DB.prepare(
                "UPDATE payment_claims SET status = 'pending', sender_number = ?, amount_poisha = ?, verified_by = NULL, verified_at = NULL, reject_reason = NULL, created_at = ? WHERE id = ?",
              ).bind(psender, parentClaim.total_poisha, pNow, existing.id),
              c.env.DB.prepare("UPDATE parent_orders SET payment_status = 'pending_verification', updated_at = ? WHERE id = ?")
                .bind(pNow, parentClaim.id),
              c.env.DB.prepare(
                "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'payment_claimed', ?, 'customer', ?, ?)",
              ).bind(randomId(), firstSub.id, `${pmethod.toUpperCase()} TrxID resubmitted for verification`, user.id, pNow),
            ]);
            return c.json({
              claim: { id: existing.id, method: pmethod, trxId: ptrxId, senderNumber: psender, amountPoisha: parentClaim.total_poisha, status: "pending" },
              paymentStatus: "pending_verification",
            }, 201);
          }
        }
        await recordBlockedTrxDuplicate(c.env.DB, { userId: user.id, orderId: firstSub.id, parentOrderId: parentClaim.id, method: pmethod, trxId: ptrxId });
        return c.json({ error: "trx_already_used" }, 409);
      }
      throw e;
    }
    return c.json({
      claim: { id: pClaimId, method: pmethod, trxId: ptrxId, senderNumber: psender, amountPoisha: parentClaim.total_poisha, status: "pending" },
      paymentStatus: "pending_verification",
    }, 201);
  }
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
  const trxId = normalizeTrxId(b.trxId);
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
    if (isUniqueConstraintError(e)) {
      // Resubmit-after-rejection for the SAME order (see parent claim path).
      const existing = await c.env.DB.prepare(
        "SELECT id, status FROM payment_claims WHERE method = ? AND trx_id = ? AND order_id = ?",
      ).bind(method, trxId, orderId).first<{ id: string; status: string }>().catch(() => null);
      if (existing && existing.status === "rejected") {
        await c.env.DB.batch([
          c.env.DB.prepare(
            "UPDATE payment_claims SET status = 'pending', sender_number = ?, amount_poisha = ?, verified_by = NULL, verified_at = NULL, reject_reason = NULL, created_at = ? WHERE id = ?",
          ).bind(senderNumber, order.total_poisha, now, existing.id),
          c.env.DB.prepare("UPDATE orders SET payment_status = 'pending_verification', updated_at = ? WHERE id = ?")
            .bind(now, orderId),
          c.env.DB.prepare(
            "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'payment_claimed', ?, 'customer', ?, ?)",
          ).bind(randomId(), orderId, `${method} TrxID resubmitted for verification`, user.id, now),
        ]);
        return c.json({
          claim: { id: existing.id, method, trxId, senderNumber, amountPoisha: order.total_poisha, status: "pending" },
          paymentStatus: "pending_verification",
        }, 201);
      }
      await recordBlockedTrxDuplicate(c.env.DB, { userId: user.id, orderId, parentOrderId: null, method, trxId });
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

export interface ParentOrderRow {
  id: string;
  order_code: string;
  user_id: string;
  customer_name: string | null;
  customer_phone: string | null;
  address_id: string | null;
  address_text: string;
  lat: number | null;
  lng: number | null;
  delivery_instructions: string | null;
  subtotal_poisha: number;
  discount_poisha: number;
  delivery_fee_poisha: number;
  total_poisha: number;
  promo_id: string | null;
  promo_code: string | null;
  payment_method: string;
  tender_type: string | null;
  payment_status: string;
  status: string;
  rider_id: string | null;
  route_distance_km: number | null;
  scheduled_at: number | null;
  placed_at: number;
  updated_at: number;
  delivered_at?: number | null;
  loyalty_points_earned?: number | null;
  delivered_actor_type?: string | null;
  delivered_actor_id?: string | null;
  delivery_otp?: string | null;
  delivery_otp_attempts?: number | null;
}

export async function loadParentOrder(db: D1Database, parentId: string): Promise<ParentOrderRow | null> {
  return db
    .prepare("SELECT * FROM parent_orders WHERE id = ?")
    .bind(parentId)
    .first<ParentOrderRow>();
}

const PARENT_TERMINAL = ["delivered", "cancelled"];

/**
 * Re-derives the parent status from its vendor sub-orders (pre-departure
 * phases only; on_the_way/delivered are set explicitly by rider actions).
 * All-active-rejected/cancelled collapses the parent to cancelled.
 */
export async function recomputeParentStatus(db: D1Database, parentId: string): Promise<void> {
  const parent = await loadParentOrder(db, parentId);
  if (!parent || parent.status === "on_the_way" || PARENT_TERMINAL.includes(parent.status)) return;
  const rows = await db
    .prepare("SELECT status FROM orders WHERE parent_order_id = ?")
    .bind(parentId)
    .all<{ status: string }>();
  const subs = (rows.results ?? []).map((r) => r.status);
  const active = subs.filter((st) => st !== "rejected" && st !== "cancelled");
  let next: string;
  if (active.length === 0) next = "cancelled";
  else if (active.some((st) => st === "picked_up")) next = "picked_up";
  else if (active.every((st) => st === "ready")) next = "ready";
  else if (active.some((st) => st === "preparing" || st === "ready")) next = "preparing";
  else if (active.some((st) => st === "accepted")) next = "accepted";
  else next = "placed";
  if (next !== parent.status) {
    await db
      .prepare("UPDATE parent_orders SET status = ?, updated_at = ? WHERE id = ?")
      .bind(next, Date.now(), parentId)
      .run();
  }
}

/**
 * Recomputes parent totals from remaining (non-rejected/cancelled)
 * sub-orders after a vendor rejection or admin sub-cancel. Delivery fee
 * stays locked on the parent at its checkout value; the free-delivery
 * waiver and promo minimum-order eligibility are re-derived from the
 * REMAINING subtotal — a global promo whose minimum is no longer met is
 * dropped (remaining subs' discounts zeroed, usage released). When no
 * active sub remains the parent total is 0 (never a bare delivery fee).
 * A prepaid parent already verified paid whose total drops below the
 * verified claim amount is flagged payment_status='refund_due' (manual
 * bKash/Nagad send-back stays off-platform; admin clears via
 * refund-complete). Idempotent: safe to call repeatedly.
 */
export async function recomputeParentTotals(db: D1Database, parentId: string): Promise<void> {
  const parent = await loadParentOrder(db, parentId);
  if (!parent) return;
  const rows = await db
    .prepare(
      "SELECT id, restaurant_id, subtotal_poisha, discount_poisha, status FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC, placed_at ASC",
    )
    .bind(parentId)
    .all<{ id: string; restaurant_id: string; subtotal_poisha: number; discount_poisha: number; status: string }>();
  const subs = rows.results ?? [];
  const active = subs.filter((r) => r.status !== "rejected" && r.status !== "cancelled");
  const now = Date.now();

  const releasePromoUsage = async () => {
    if (!parent.promo_id) return;
    const del = await db
      .prepare(
        "DELETE FROM promo_redemptions WHERE promo_id = ? AND order_id IN (SELECT id FROM orders WHERE parent_order_id = ?)",
      )
      .bind(parent.promo_id, parentId)
      .run();
    if ((del.meta?.changes ?? 0) > 0) {
      await db
        .prepare("UPDATE promos SET used_count = MAX(used_count - 1, 0) WHERE id = ?")
        .bind(parent.promo_id)
        .run();
    }
  };

  if (active.length === 0) {
    await releasePromoUsage();
    await db
      .prepare(
        "UPDATE parent_orders SET subtotal_poisha = 0, discount_poisha = 0, total_poisha = 0, updated_at = ? WHERE id = ?",
      )
      .bind(now, parentId)
      .run();
    await flagPrepaidRefundDue(db, parent, 0);
    return;
  }

  const subtotal = active.reduce((sum, r) => sum + r.subtotal_poisha, 0);
  let itemDiscount = active.reduce((sum, r) => sum + r.discount_poisha, 0);
  let feeWaived = 0;
  if (parent.promo_id) {
    const promo = await db
      .prepare("SELECT type, min_order_poisha, restaurant_id, max_discount_poisha FROM promos WHERE id = ?")
      .bind(parent.promo_id)
      .first<{ type: string; min_order_poisha: number; restaurant_id: string | null; max_discount_poisha: number | null }>();
    if (promo) {
      // Promo base mirrors checkout: vendor-scoped → that vendor's subtotal
      // (unchanged while it stays active); global → remaining subtotal.
      const base = promo.restaurant_id != null
        ? (active.find((r) => r.restaurant_id === promo.restaurant_id)?.subtotal_poisha ?? 0)
        : subtotal;
      if (base < promo.min_order_poisha) {
        // Minimum no longer met after rejection: drop the promo entirely.
        itemDiscount = 0;
        feeWaived = 0;
        await db
          .prepare(
            "UPDATE orders SET discount_poisha = 0, updated_at = ? WHERE parent_order_id = ? AND status NOT IN ('rejected','cancelled')",
          )
          .bind(now, parentId)
          .run();
        await releasePromoUsage();
      } else {
        if (promo.type === "free_delivery") {
          feeWaived =
            promo.max_discount_poisha != null
              ? Math.min(parent.delivery_fee_poisha, promo.max_discount_poisha)
              : parent.delivery_fee_poisha;
        }
        // Keep the redemption record consistent with the surviving discount.
        await db
          .prepare(
            "UPDATE promo_redemptions SET discount_poisha = ? WHERE promo_id = ? AND order_id IN (SELECT id FROM orders WHERE parent_order_id = ?)",
          )
          .bind(itemDiscount + feeWaived, parent.promo_id, parentId)
          .run();
      }
    }
  }
  const total = subtotal - itemDiscount + (parent.delivery_fee_poisha - feeWaived);
  await db
    .prepare(
      "UPDATE parent_orders SET subtotal_poisha = ?, discount_poisha = ?, total_poisha = ?, updated_at = ? WHERE id = ?",
    )
    .bind(subtotal, itemDiscount + feeWaived, total, now, parentId)
    .run();
  await flagPrepaidRefundDue(db, parent, total);
}

/**
 * If this prepaid parent was verified paid but its total has since dropped
 * below the verified claim amount (vendor rejection after payment), flag
 * payment_status='refund_due' so the delta is reconciled manually instead
 * of silently over-collecting. Transition paid → refund_due happens once.
 */
async function flagPrepaidRefundDue(
  db: D1Database,
  parent: ParentOrderRow,
  newTotalPoisha: number,
): Promise<void> {
  // Wallet-paid parents settle overpayments automatically via reversal
  // credits (below) — they never enter the manual refund_due queue.
  if ((parent.tender_type ?? parent.payment_method) === "wallet") {
    await reverseParentWalletOverpayment(db, parent, newTotalPoisha);
    return;
  }
  if (parent.payment_method === "cod" || parent.payment_status !== "paid") return;
  const claim = await db
    .prepare(
      "SELECT amount_poisha FROM payment_claims WHERE parent_order_id = ? AND status = 'verified' ORDER BY created_at DESC LIMIT 1",
    )
    .bind(parent.id)
    .first<{ amount_poisha: number }>();
  if (!claim || claim.amount_poisha <= newTotalPoisha) return;
  const res = await db
    .prepare(
      "UPDATE parent_orders SET payment_status = 'refund_due', updated_at = ? WHERE id = ? AND payment_status = 'paid'",
    )
    .bind(Date.now(), parent.id)
    .run();
  if ((res.meta?.changes ?? 0) > 0) {
    const anchor = await db
      .prepare("SELECT id FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC, placed_at ASC LIMIT 1")
      .bind(parent.id)
      .first<{ id: string }>();
    if (anchor) {
      await db
        .prepare(
          "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, ?, ?, 'system', NULL, ?)",
        )
        .bind(
          randomId(), anchor.id, parent.status,
          `Refund due: customer paid ${claim.amount_poisha} but adjusted total is ${newTotalPoisha} (delta ${claim.amount_poisha - newTotalPoisha} to return manually)`,
          Date.now(),
        )
        .run();
    }
  }
}

/**
 * Single (non-parent) prepaid refund obligation: a verified bkash/nagad
 * payment whose order was then rejected/cancelled. Singles cannot store
 * payment_status='refund_due' (the 0001 CHECK enum has no such value and
 * the table cannot be rebuilt safely on D1), so the obligation is
 * DERIVED: verified claim + terminal rejected/cancelled status + no
 * wallet refund_credit yet (see admin refund-complete). This helper
 * records the audit event in the CALLER's batch, atomically with the
 * reject/cancel; the wallet credit happens only at admin confirmation,
 * mirroring the parent lifecycle. Wallet-paid and COD singles never
 * flag here (wallet settles via reversal entries).
 */
export async function singlePrepaidRefundStatements(
  db: D1Database,
  order: { id: string; payment_method: string; tender_type?: string | null; payment_status: string; status: string },
  now: number,
): Promise<{ statements: D1PreparedStatement[]; claimAmountPoisha: number; claimId: string | null }> {
  const tender = order.tender_type ?? order.payment_method;
  if (tender === "cod" || tender === "wallet" || order.payment_status !== "paid") {
    return { statements: [], claimAmountPoisha: 0, claimId: null };
  }
  const claim = await db.prepare(
    "SELECT id, amount_poisha FROM payment_claims WHERE order_id = ? AND status = 'verified' ORDER BY created_at DESC LIMIT 1",
  ).bind(order.id).first<{ id: string; amount_poisha: number }>();
  if (!claim || claim.amount_poisha <= 0) return { statements: [], claimAmountPoisha: 0, claimId: null };
  return {
    claimAmountPoisha: claim.amount_poisha,
    claimId: claim.id,
    statements: [
      db.prepare(
        "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, ?, ?, 'system', NULL, ?)",
      ).bind(
        randomId(), order.id, order.status,
        `Refund due: customer paid ${claim.amount_poisha} but the order will not be fulfilled (wallet credit on admin confirmation)`,
        now,
      ),
    ],
  };
}

/** Serializes a parent delivery in the legacy order shape (old clients stay safe). */
export async function serializeParentAsOrder(
  db: D1Database,
  parent: ParentOrderRow,
  prefetchedSubs?: Awaited<ReturnType<typeof serializeOrders>>,
): Promise<Record<string, unknown>> {
  const subs = prefetchedSubs ?? (await (async () => {
    const subRows = await db
      .prepare(
        "SELECT id, restaurant_id, order_code, status, subtotal_poisha, discount_poisha, total_poisha, pickup_sequence FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC, placed_at ASC",
      )
      .bind(parent.id)
      .all<{ id: string; restaurant_id: string; order_code: string; status: string; subtotal_poisha: number; discount_poisha: number; total_poisha: number; pickup_sequence: number | null }>();
    return serializeOrders(db, (subRows.results ?? []).map((r) => r.id));
  })());
  const bizRows = subs.length
    ? await db
        .prepare(
          `SELECT id, business_type FROM restaurants WHERE id IN (${subs.map(() => "?").join(",")})`,
        )
        .bind(...subs.map((s) => s.restaurantId))
        .all<{ id: string; business_type: string | null }>()
    : null;
  const bizTypeById = new Map((bizRows?.results ?? []).map((r) => [r.id, r.business_type]));
  const allGrocery = subs.length > 0 && subs.every((s) => bizTypeById.get(s.restaurantId) === "grocery");

  let riderAvatarUrl: string | null = null;
  let riderName: string | null = null;
  if (parent.rider_id) {
    const riderRow = await db
      .prepare("SELECT u.avatar_url AS avatar_url, u.display_name AS display_name FROM riders rd JOIN users u ON u.id = rd.user_id WHERE rd.id = ?")
      .bind(parent.rider_id)
      .first<{ avatar_url: string | null; display_name: string | null }>();
    riderAvatarUrl = riderRow?.avatar_url ?? null;
    riderName = riderRow?.display_name ?? null;
  }
  let assignmentStatus = "none";
  if (parent.rider_id) {
    assignmentStatus = "assigned";
  } else {
    let latestOffer: { status: string } | null = null;
    try {
      latestOffer = await db
        .prepare("SELECT status FROM rider_assignment_offers WHERE parent_order_id = ? ORDER BY created_at DESC LIMIT 1")
        .bind(parent.id)
        .first<{ status: string }>();
    } catch {
      latestOffer = null;
    }
    const dispatchable = ["accepted", "preparing", "ready"].includes(parent.status);
    assignmentStatus =
      latestOffer?.status === "offered" ? "offered" : dispatchable ? "waiting" : "none";
  }
  const claim = await db
    .prepare(
      "SELECT id, method, trx_id, sender_number, amount_poisha, status, created_at FROM payment_claims WHERE parent_order_id = ? ORDER BY created_at DESC LIMIT 1",
    )
    .bind(parent.id)
    .first<Record<string, unknown>>();

  const events = subs
    .flatMap((s) => s.events)
    .sort((a, b) => a.createdAt - b.createdAt);

  return {
    id: parent.id,
    orderCode: parent.order_code,
    status: parent.status,
    paymentMethod: parent.tender_type ?? parent.payment_method,
    paymentStatus: parent.payment_status,
    deliveryType: "platform",
    restaurantId: subs[0]?.restaurantId ?? null,
    businessType: allGrocery ? "grocery" : "restaurant",
    restaurantName:
      subs.length === 1 ? (subs[0].restaurantName as string) : `${subs.length} stores`,
    customerName: parent.customer_name,
    customerPhone: parent.customer_phone,
    addressText: parent.address_text,
    lat: parent.lat,
    lng: parent.lng,
    deliveryInstructions: parent.delivery_instructions,
    subtotalPoisha: parent.subtotal_poisha,
    discountPoisha: parent.discount_poisha,
    deliveryFeePoisha: parent.delivery_fee_poisha,
    totalPoisha: parent.total_poisha,
    promoCode: parent.promo_code,
    distanceKm: parent.route_distance_km,
    riderId: parent.rider_id,
    riderName,
    riderAvatarUrl,
    assignmentStatus,
    parentOrderId: parent.id,
    deliveryOtpRequired: !!parent.delivery_otp,
    restaurantRiderName: null,
    restaurantRiderPhone: null,
    scheduledAt: parent.scheduled_at,
    placedAt: parent.placed_at,
    updatedAt: parent.updated_at,
    items: subs.flatMap((s) => s.items),
    events,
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

/** Full parent bundle for the customer order-detail screen. */
export async function serializeParentBundle(db: D1Database, parent: ParentOrderRow) {
  const subRows = await db
    .prepare(
      `SELECT o.id, o.order_code, o.status, o.subtotal_poisha, o.discount_poisha, o.total_poisha,
              o.pickup_sequence, o.restaurant_id, o.business_type, o.payment_status,
              r.name AS restaurant_name, r.address_text AS pickup_address, r.lat AS r_lat, r.lng AS r_lng
       FROM orders o JOIN restaurants r ON r.id = o.restaurant_id
       WHERE o.parent_order_id = ? ORDER BY o.pickup_sequence ASC, o.placed_at ASC`,
    )
    .bind(parent.id)
    .all<Record<string, unknown>>();
  const subs = await serializeOrders(db, (subRows.results ?? []).map((r) => String(r.id)));
  const subById = new Map(subs.map((s) => [s.id, s]));
  const asOrder = await serializeParentAsOrder(db, parent, subs);
  return {
    order: asOrder,
    parent: {
      id: parent.id,
      orderCode: parent.order_code,
      status: parent.status,
      subtotalPoisha: parent.subtotal_poisha,
      discountPoisha: parent.discount_poisha,
      deliveryFeePoisha: parent.delivery_fee_poisha,
      totalPoisha: parent.total_poisha,
      promoCode: parent.promo_code,
      paymentMethod: parent.tender_type ?? parent.payment_method,
      paymentStatus: parent.payment_status,
      riderId: parent.rider_id,
      routeDistanceKm: parent.route_distance_km,
      placedAt: parent.placed_at,
      subOrders: (subRows.results ?? []).map((r) => ({
        id: r.id,
        orderCode: r.order_code,
        businessId: r.restaurant_id,
        businessType: r.business_type,
        businessName: r.restaurant_name,
        pickupAddress: r.pickup_address,
        pickupLat: r.r_lat,
        pickupLng: r.r_lng,
        pickupSequence: r.pickup_sequence,
        status: r.status,
        subtotalPoisha: r.subtotal_poisha,
        discountPoisha: r.discount_poisha,
        totalPoisha: r.total_poisha,
        paymentStatus: r.payment_status,
        items: subById.get(String(r.id))?.items ?? [],
      })),
    },
    subOrders: subs,
  };
}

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
  const parentCancel = await loadParentOrder(c.env.DB, orderId);
  if (parentCancel) {
    if (parentCancel.user_id !== user.id) return c.json({ error: "order_not_found" }, 404);
    if (parentCancel.status !== "placed") return c.json({ error: "order_cannot_be_cancelled" }, 409);
    const walletParent = (parentCancel.tender_type ?? parentCancel.payment_method) === "wallet" && parentCancel.payment_status === "paid";
    if (parentCancel.payment_status === "paid" && !walletParent) return c.json({ error: "paid_order_needs_support" }, 409);
    const subRows = await c.env.DB.prepare(
      "SELECT id, status FROM orders WHERE parent_order_id = ?",
    ).bind(parentCancel.id).all<{ id: string; status: string }>();
    // Only subs still 'placed' transition (a previously rejected sub keeps
    // its status/payment trail and must NOT be restocked a second time).
    const transitionable = (subRows.results ?? []).filter((r) => r.status === "placed");
    const nowC = Date.now();
    const cancelBody = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
    const cancelReason = typeof cancelBody?.reason === "string" && cancelBody.reason.trim() ? cancelBody.reason.trim().slice(0, 200) : null;
    const stmts: D1PreparedStatement[] = [
      c.env.DB.prepare("UPDATE parent_orders SET status = 'cancelled', payment_status = ?, cancel_reason = ?, updated_at = ? WHERE id = ?")
        .bind(walletParent ? "refunded" : "unpaid", cancelReason, nowC, parentCancel.id),
      // A pending claim on a cancelled parent must never become verifiable:
      // reject it like the single-order cancel path does.
      c.env.DB.prepare(
        "UPDATE payment_claims SET status = 'rejected', reject_reason = 'cancelled_by_customer' WHERE parent_order_id = ? AND status = 'pending'",
      ).bind(parentCancel.id),
    ];
    for (const sub of transitionable) {
      stmts.push(
        c.env.DB.prepare("UPDATE orders SET status = 'cancelled', payment_status = ?, updated_at = ? WHERE id = ? AND status = 'placed'")
          .bind(walletParent ? "refunded" : "unpaid", nowC, sub.id),
        c.env.DB.prepare(
          "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'cancelled', 'Cancelled by customer', 'customer', ?, ?)",
        ).bind(randomId(), sub.id, user.id, nowC),
      );
    }
    if (walletParent) {
      const debitAmt = await debitAmountForParent(c.env.DB, parentCancel.id);
      if (debitAmt > 0) {
        await ensureWalletAccount(c.env.DB, user.id);
        stmts.push(creditEntryStatement(c.env.DB, user.id, {
          kind: "reversal", amountPoisha: debitAmt,
          sourceKey: `wallet-reversal:parent:${parentCancel.id}:full`, parentOrderId: parentCancel.id,
        }));
      }
    }
    // The customer gets their coupon slot back when they cancel a placed order.
    if (parentCancel.promo_id) {
      const used = await c.env.DB.prepare(
        "SELECT 1 AS x FROM promo_redemptions WHERE promo_id = ? AND order_id IN (SELECT id FROM orders WHERE parent_order_id = ?)",
      ).bind(parentCancel.promo_id, parentCancel.id).first();
      if (used) {
        stmts.push(
          c.env.DB.prepare("DELETE FROM promo_redemptions WHERE promo_id = ? AND order_id IN (SELECT id FROM orders WHERE parent_order_id = ?)").bind(parentCancel.promo_id, parentCancel.id),
          c.env.DB.prepare("UPDATE promos SET used_count = MAX(used_count - 1, 0) WHERE id = ?").bind(parentCancel.promo_id),
        );
      }
    }
    const batchResults = await c.env.DB.batch(stmts);
    for (let i = 0; i < transitionable.length; i++) {
      // Batch results align with statement order (2 header stmts, then pairs).
      const meta = (batchResults?.[2 + i * 2] as { meta?: { changes?: number } } | undefined)?.meta;
      const changed = meta?.changes == null ? true : meta.changes > 0;
      if (changed) {
        await restockOrderStock(c.env.DB, transitionable[i].id).catch(() => undefined);
      }
    }
    const ownerRows = await c.env.DB.prepare(
      "SELECT DISTINCT r.owner_user_id AS owner_id FROM orders o JOIN restaurants r ON r.id = o.restaurant_id WHERE o.parent_order_id = ? AND r.owner_user_id IS NOT NULL",
    ).bind(parentCancel.id).all<{ owner_id: string }>();
    for (const ow of ownerRows.results ?? []) {
      pushInBackground(
        c,
        sendPushToUser(c.env.DB, c.env, ow.owner_id, "Order cancelled", "The customer cancelled a multi-store order", { orderId: parentCancel.id, type: "partner_cancelled" }),
      );
    }
    const updatedParent = await loadParentOrder(c.env.DB, parentCancel.id);
    return c.json({ order: updatedParent ? await serializeParentAsOrder(c.env.DB, updatedParent) : null });
  }
  const order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ? AND user_id = ?")
    .bind(orderId, user.id)
    .first<{ id: string; status: string; payment_status: string; payment_method: string; tender_type: string | null; restaurant_id: string; promo_id: string | null }>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.status !== "placed") return c.json({ error: "order_cannot_be_cancelled" }, 409);
  const walletSingle = (order.tender_type ?? order.payment_method) === "wallet" && order.payment_status === "paid";
  if (order.payment_status === "paid" && !walletSingle) {
    return c.json({ error: "paid_order_needs_support" }, 409);
  }
  const now = Date.now();
  const cancelBody = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const cancelReason = typeof cancelBody?.reason === "string" && cancelBody.reason.trim() ? cancelBody.reason.trim().slice(0, 200) : null;
  const cancelStmts: D1PreparedStatement[] = [
    c.env.DB.prepare("UPDATE orders SET status = 'cancelled', payment_status = ?, cancel_reason = ?, updated_at = ? WHERE id = ?")
      .bind(walletSingle ? "refunded" : "unpaid", cancelReason, now, orderId),
    c.env.DB.prepare(
      "UPDATE payment_claims SET status = 'rejected', reject_reason = 'cancelled_by_customer' WHERE order_id = ? AND status = 'pending'",
    ).bind(orderId),
    c.env.DB.prepare(
      "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'cancelled', 'Cancelled by customer', 'customer', ?, ?)",
    ).bind(randomId(), orderId, user.id, now),
  ];
  if (walletSingle) {
    const debitAmt = await debitAmountForOrder(c.env.DB, orderId);
    if (debitAmt > 0) {
      await ensureWalletAccount(c.env.DB, user.id);
      cancelStmts.push(creditEntryStatement(c.env.DB, user.id, {
        kind: "reversal", amountPoisha: debitAmt,
        sourceKey: `wallet-reversal:order:${orderId}`, orderId,
      }));
    }
  }
  // The customer gets their coupon slot back when they cancel a placed order.
  if (order.promo_id) {
    const used = await c.env.DB.prepare("SELECT 1 AS x FROM promo_redemptions WHERE promo_id = ? AND order_id = ?")
      .bind(order.promo_id, orderId).first();
    if (used) {
      cancelStmts.push(
        c.env.DB.prepare("DELETE FROM promo_redemptions WHERE promo_id = ? AND order_id = ?").bind(order.promo_id, orderId),
        c.env.DB.prepare("UPDATE promos SET used_count = MAX(used_count - 1, 0) WHERE id = ?").bind(order.promo_id),
      );
    }
  }
  await c.env.DB.batch(cancelStmts);
  await restockOrderStock(c.env.DB, orderId).catch(() => undefined);
  const cancelOwner = await c.env.DB.prepare("SELECT owner_user_id FROM restaurants WHERE id = ?")
    .bind(order.restaurant_id)
    .first<{ owner_user_id: string | null }>();
  if (cancelOwner?.owner_user_id) {
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, cancelOwner.owner_user_id, "Order cancelled", "The customer cancelled an order", { orderId, type: "partner_cancelled" }),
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
