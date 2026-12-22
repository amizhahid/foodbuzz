/** Pure pricing/geo helpers — unit-tested, no I/O. All money is integer poisha. */

export interface LatLng {
  lat: number;
  lng: number;
}

const R_EARTH_KM = 6371;

export function haversineKm(a: LatLng, b: LatLng): number {
  const toRad = (deg: number) => (deg * Math.PI) / 180;
  const dLat = toRad(b.lat - a.lat);
  const dLng = toRad(b.lng - a.lng);
  const h =
    Math.sin(dLat / 2) ** 2 +
    Math.cos(toRad(a.lat)) * Math.cos(toRad(b.lat)) * Math.sin(dLng / 2) ** 2;
  return 2 * R_EARTH_KM * Math.asin(Math.sqrt(h));
}

/** Zone polygons are stored as [[lng, lat], ...] (GeoJSON order). Ray-casting point-in-polygon. */
export function pointInPolygon(point: LatLng, polygon: Array<[number, number]>): boolean {
  if (polygon.length < 3) return false;
  let inside = false;
  const { lng: x, lat: y } = point;
  for (let i = 0, j = polygon.length - 1; i < polygon.length; j = i++) {
    const [xi, yi] = polygon[i];
    const [xj, yj] = polygon[j];
    const intersects = yi > y !== yj > y && x < ((xj - xi) * (y - yi)) / (yj - yi) + xi;
    if (intersects) inside = !inside;
  }
  return inside;
}

/** Straight-line distance is optimistic; road distance in BD cities is longer. */
export const ROAD_FACTOR = 1.35;

/** Approximate Bangladesh bounding box (delivery is enabled nationwide). */
export function isInBangladesh(point: LatLng): boolean {
  return point.lat >= 20.5 && point.lat <= 26.8 && point.lng >= 88.0 && point.lng <= 92.7;
}

/**
 * Delivery fee: base + per-km for the first 5 road-km, then a discounted
 * long-distance per-km rate (40%) so inter-city demo orders stay sane.
 */
export function deliveryFeePoisha(
  distanceKm: number,
  feeBasePoisha: number,
  feePerKmPoisha: number,
): number {
  const roadKm = distanceKm * ROAD_FACTOR;
  const nearKm = Math.min(roadKm, 5);
  const farKm = Math.max(0, roadKm - 5);
  return feeBasePoisha + Math.round(feePerKmPoisha * nearKm + feePerKmPoisha * 0.4 * farKm);
}

export interface PromoLike {
  type: "percent" | "flat" | "free_delivery";
  value: number;
  max_discount_poisha: number | null;
  min_order_poisha: number;
}

export interface PromoResult {
  applicable: boolean;
  /** Discount against the subtotal (0 for free_delivery). */
  itemDiscountPoisha: number;
  /** Amount waived from the delivery fee (free_delivery only). */
  feeWaivedPoisha: number;
}

export function computePromo(
  promo: PromoLike,
  subtotalPoisha: number,
  deliveryFeePoishaValue: number,
): PromoResult {
  if (subtotalPoisha < promo.min_order_poisha) {
    return { applicable: false, itemDiscountPoisha: 0, feeWaivedPoisha: 0 };
  }
  if (promo.type === "free_delivery") {
    // Waive the delivery fee, capped by max_discount_poisha when set
    // ("free delivery up to ৳60"): the customer pays any remainder.
    const waived =
      promo.max_discount_poisha != null
        ? Math.min(deliveryFeePoishaValue, promo.max_discount_poisha)
        : deliveryFeePoishaValue;
    return { applicable: true, itemDiscountPoisha: 0, feeWaivedPoisha: waived };
  }
  let discount =
    promo.type === "percent"
      ? Math.round((subtotalPoisha * promo.value) / 100)
      : promo.value; // flat, in poisha
  if (promo.max_discount_poisha != null) discount = Math.min(discount, promo.max_discount_poisha);
  discount = Math.min(discount, subtotalPoisha);
  return { applicable: true, itemDiscountPoisha: discount, feeWaivedPoisha: 0 };
}

/**
 * Order totals. Single source of truth, used by cart preview and checkout.
 * `discount_poisha` stored on the order = item discount + waived delivery fee,
 * so total = subtotal - discount + delivery_fee(original).
 */
export function computeTotals(input: {
  subtotalPoisha: number;
  deliveryFeePoisha: number;
  promo: PromoLike | null;
  /** Subtotal the promo applies to (vendor-scoped promos in multi-vendor carts). */
  promoBaseSubtotalPoisha?: number;
}) {
  const promoResult = input.promo
    ? computePromo(input.promo, input.promoBaseSubtotalPoisha ?? input.subtotalPoisha, input.deliveryFeePoisha)
    : { applicable: false, itemDiscountPoisha: 0, feeWaivedPoisha: 0 };
  const discountPoisha = promoResult.itemDiscountPoisha + promoResult.feeWaivedPoisha;
  const deliveryFeeCharged = input.deliveryFeePoisha - promoResult.feeWaivedPoisha;
  const totalPoisha = input.subtotalPoisha - promoResult.itemDiscountPoisha + deliveryFeeCharged;
  return {
    promoApplicable: input.promo ? promoResult.applicable : false,
    itemDiscountPoisha: promoResult.itemDiscountPoisha,
    feeWaivedPoisha: promoResult.feeWaivedPoisha,
    discountPoisha,
    deliveryFeeChargedPoisha: deliveryFeeCharged,
    totalPoisha,
  };
}
