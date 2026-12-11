import type { Env } from "../env";
import { haversineKm, ROAD_FACTOR, type LatLng } from "./pricing";

/**
 * Centralized delivery pricing (single authoritative backend engine).
 *
 * Configuration lives in remote config (`deliveryPricing` section,
 * draft→publish→rollback with audit) so Android Admin and Web Admin edit
 * the same document. Money is integer poisha. When `enabled` is false,
 * single-vendor orders keep legacy zone fees; multi-vendor parents always
 * price through this engine (published values or safe defaults).
 *
 * Route distance is a straight-line estimate over the pickup sequence,
 * scaled by the existing ROAD_FACTOR (1.35) — documented fallback, not
 * road routing. Stops without coordinates are excluded from distance.
 */
export interface DeliveryPricingConfig {
  enabled: boolean;
  baseFeePoisha: number;
  perKmPoisha: number;
  restaurantPickupFeePoisha: number;
  groceryPickupFeePoisha: number;
  mixedPickupFeePoisha: number;
  minFeePoisha: number;
  maxFeePoisha: number | null;
  multiVendorEnabled: boolean;
  restaurantMultiPickupEnabled: boolean;
  groceryMultiPickupEnabled: boolean;
  mixedOrdersEnabled: boolean;
}

export const DELIVERY_PRICING_DEFAULTS: DeliveryPricingConfig = {
  enabled: false,
  baseFeePoisha: 3000,
  perKmPoisha: 1200,
  restaurantPickupFeePoisha: 0,
  groceryPickupFeePoisha: 0,
  mixedPickupFeePoisha: 0,
  minFeePoisha: 3000,
  maxFeePoisha: null,
  multiVendorEnabled: true,
  restaurantMultiPickupEnabled: true,
  groceryMultiPickupEnabled: true,
  mixedOrdersEnabled: true,
};

function envName(env: Env): string {
  const raw = (env.ENVIRONMENT ?? "local").trim();
  return ["staging", "production", "local"].includes(raw) ? raw : "local";
}

function clampInt(v: unknown, min: number, max: number, fallback: number): number {
  return typeof v === "number" && Number.isFinite(v)
    ? Math.min(max, Math.max(min, Math.round(v)))
    : fallback;
}

/** Reads the published delivery-pricing config (defaults when unpublished/malformed). */
export async function getDeliveryPricing(db: D1Database, env: Env): Promise<DeliveryPricingConfig> {
  try {
    const row = await db
      .prepare(
        "SELECT v.config_json FROM remote_config_current cur JOIN remote_config_versions v ON v.environment = cur.environment AND v.version = cur.version WHERE cur.environment = ?",
      )
      .bind(envName(env))
      .first<{ config_json: string }>();
    if (!row) return { ...DELIVERY_PRICING_DEFAULTS };
    const cfg = JSON.parse(row.config_json) as Record<string, unknown>;
    const d = (cfg.deliveryPricing ?? {}) as Record<string, unknown>;
    const out: DeliveryPricingConfig = {
      enabled: d.enabled === true,
      baseFeePoisha: clampInt(d.baseFeePoisha, 0, 1_000_000, DELIVERY_PRICING_DEFAULTS.baseFeePoisha),
      perKmPoisha: clampInt(d.perKmPoisha, 0, 1_000_000, DELIVERY_PRICING_DEFAULTS.perKmPoisha),
      restaurantPickupFeePoisha: clampInt(d.restaurantPickupFeePoisha, 0, 1_000_000, 0),
      groceryPickupFeePoisha: clampInt(d.groceryPickupFeePoisha, 0, 1_000_000, 0),
      mixedPickupFeePoisha: clampInt(d.mixedPickupFeePoisha, 0, 1_000_000, 0),
      minFeePoisha: clampInt(d.minFeePoisha, 0, 1_000_000, DELIVERY_PRICING_DEFAULTS.minFeePoisha),
      maxFeePoisha:
        d.maxFeePoisha === null || d.maxFeePoisha === undefined
          ? null
          : clampInt(d.maxFeePoisha, 0, 1_000_000, DELIVERY_PRICING_DEFAULTS.minFeePoisha),
      multiVendorEnabled: d.multiVendorEnabled !== false,
      restaurantMultiPickupEnabled: d.restaurantMultiPickupEnabled !== false,
      groceryMultiPickupEnabled: d.groceryMultiPickupEnabled !== false,
      mixedOrdersEnabled: d.mixedOrdersEnabled !== false,
    };
    if (out.maxFeePoisha != null && out.maxFeePoisha < out.minFeePoisha) {
      out.maxFeePoisha = out.minFeePoisha;
    }
    return out;
  } catch {
    return { ...DELIVERY_PRICING_DEFAULTS };
  }
}

export interface PickupStop {
  businessId: string;
  lat: number | null;
  lng: number | null;
}

/**
 * Greedy nearest-neighbour pickup order starting from the stop farthest
 * from the customer (minimises backtracking on a single delivery route).
 * Stops without coordinates keep their relative input order at the end.
 */
export function orderPickupStops<T extends PickupStop>(stops: T[], dest: LatLng): T[] {
  const withCoords = stops.filter((s) => s.lat != null && s.lng != null);
  const without = stops.filter((s) => s.lat == null || s.lng == null);
  if (withCoords.length === 0) return [...stops];
  const remaining = [...withCoords];
  let current: LatLng = dest;
  const ordered: T[] = [];
  // First leg: farthest stop from the destination.
  let firstIdx = 0;
  let firstDist = -1;
  remaining.forEach((s, i) => {
    const d = haversineKm(dest, { lat: s.lat as number, lng: s.lng as number });
    if (d > firstDist) {
      firstDist = d;
      firstIdx = i;
    }
  });
  const first = remaining.splice(firstIdx, 1)[0];
  ordered.push(first);
  current = { lat: first.lat as number, lng: first.lng as number };
  while (remaining.length > 0) {
    let bestIdx = 0;
    let bestDist = Number.POSITIVE_INFINITY;
    remaining.forEach((s, i) => {
      const d = haversineKm(current, { lat: s.lat as number, lng: s.lng as number });
      if (d < bestDist) {
        bestDist = d;
        bestIdx = i;
      }
    });
    const next = remaining.splice(bestIdx, 1)[0];
    ordered.push(next);
    current = { lat: next.lat as number, lng: next.lng as number };
  }
  return [...ordered, ...without];
}

/** Straight-line route distance (pickups in sequence → destination) × ROAD_FACTOR. */
export function routeDistanceKm(orderedStops: PickupStop[], dest: LatLng): number {
  const coords = orderedStops.filter((s) => s.lat != null && s.lng != null) as Array<{ lat: number; lng: number }>;
  if (coords.length === 0) return 0;
  let total = 0;
  let prev: LatLng = coords[0];
  for (let i = 1; i < coords.length; i++) {
    total += haversineKm(prev, coords[i]);
    prev = coords[i];
  }
  total += haversineKm(prev, dest);
  return total * ROAD_FACTOR;
}

/**
 * Authoritative delivery fee:
 * base + perKm×route + extra-restaurant-pickup fees + extra-grocery-pickup
 * fees + mixed-order fee (when both types present), clamped to [min, max].
 * "Extra" pickups are beyond the first pickup of that type.
 */
export function computeDeliveryFee(
  cfg: DeliveryPricingConfig,
  routeKm: number,
  restaurantPickups: number,
  groceryPickups: number,
): number {
  const safeKm = Number.isFinite(routeKm) && routeKm > 0 ? routeKm : 0;
  const extraRestaurants = Math.max(0, restaurantPickups - 1);
  const extraGroceries = Math.max(0, groceryPickups - 1);
  const mixed = restaurantPickups > 0 && groceryPickups > 0;
  let fee =
    cfg.baseFeePoisha +
    Math.round(cfg.perKmPoisha * safeKm) +
    extraRestaurants * cfg.restaurantPickupFeePoisha +
    extraGroceries * cfg.groceryPickupFeePoisha +
    (mixed ? cfg.mixedPickupFeePoisha : 0);
  fee = Math.max(cfg.minFeePoisha, fee);
  if (cfg.maxFeePoisha != null) fee = Math.min(cfg.maxFeePoisha, fee);
  return fee;
}

/** Checkout gates from the pricing toggles. Returns an error code or null. */
export function multiVendorGateError(
  cfg: DeliveryPricingConfig,
  businessTypes: string[],
): string | null {
  if (businessTypes.length <= 1) return null;
  if (!cfg.multiVendorEnabled) return "multi_vendor_disabled";
  const restaurants = businessTypes.filter((t) => t !== "grocery").length;
  const groceries = businessTypes.filter((t) => t === "grocery").length;
  if (restaurants > 1 && !cfg.restaurantMultiPickupEnabled) return "restaurant_multi_pickup_disabled";
  if (groceries > 1 && !cfg.groceryMultiPickupEnabled) return "grocery_multi_pickup_disabled";
  if (restaurants > 0 && groceries > 0 && !cfg.mixedOrdersEnabled) return "mixed_orders_disabled";
  return null;
}
