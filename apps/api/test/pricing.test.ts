import { describe, expect, it } from "vitest";
import {
  computePromo,
  computeTotals,
  deliveryFeePoisha,
  haversineKm,
  isInBangladesh,
  pointInPolygon,
} from "../src/lib/pricing";

const MIRPUR = { lat: 23.8069, lng: 90.3687 };
const NEARBY = { lat: 23.8223, lng: 90.379 }; // ~1.9km away

describe("geo", () => {
  it("haversine gives a sane distance", () => {
    const d = haversineKm(MIRPUR, NEARBY);
    expect(d).toBeGreaterThan(1.4);
    expect(d).toBeLessThan(2.4);
    expect(haversineKm(MIRPUR, MIRPUR)).toBe(0);
  });

  it("point-in-polygon (lng,lat pairs)", () => {
    const square: Array<[number, number]> = [
      [90.35, 23.78],
      [90.4, 23.78],
      [90.4, 23.83],
      [90.35, 23.83],
    ];
    expect(pointInPolygon(MIRPUR, square)).toBe(true);
    expect(pointInPolygon({ lat: 23.7, lng: 90.37 }, square)).toBe(false);
    expect(pointInPolygon(MIRPUR, [])).toBe(false);
  });

  it("delivery fee = base + per-km * road distance", () => {
    expect(deliveryFeePoisha(0, 4000, 1500)).toBe(4000);
    expect(deliveryFeePoisha(2, 4000, 1500)).toBe(4000 + Math.round(1500 * 2 * 1.35));
  });

  it("long-distance tier discounts kilometres beyond 5 road-km", () => {
    // 130km straight-line -> 175.5 road-km: 5km at full rate + 170.5km at 40%
    expect(deliveryFeePoisha(130, 4000, 1500)).toBe(4000 + Math.round(1500 * 5 + 1500 * 0.4 * 170.5));
  });

  it("Bangladesh bounding box", () => {
    expect(isInBangladesh({ lat: 23.239157, lng: 90.680671 })).toBe(true); // Chandpur
    expect(isInBangladesh({ lat: 23.8103, lng: 90.4125 })).toBe(true); // Dhaka
    expect(isInBangladesh({ lat: 28.6139, lng: 77.209 })).toBe(false); // Delhi
    expect(isInBangladesh({ lat: 1.3521, lng: 103.8198 })).toBe(false); // Singapore
  });
});

describe("promo", () => {
  it("percent with cap", () => {
    const r = computePromo(
      { type: "percent", value: 10, max_discount_poisha: 10000, min_order_poisha: 30000 },
      50000,
      6000,
    );
    expect(r.applicable).toBe(true);
    expect(r.itemDiscountPoisha).toBe(5000);
    const capped = computePromo(
      { type: "percent", value: 50, max_discount_poisha: 10000, min_order_poisha: 0 },
      50000,
      6000,
    );
    expect(capped.itemDiscountPoisha).toBe(10000);
  });

  it("below minimum order is not applicable", () => {
    const r = computePromo(
      { type: "flat", value: 5000, max_discount_poisha: null, min_order_poisha: 30000 },
      20000,
      6000,
    );
    expect(r.applicable).toBe(false);
    expect(r.itemDiscountPoisha).toBe(0);
  });

  it("free_delivery waives the fee, not the subtotal", () => {
    const r = computePromo(
      { type: "free_delivery", value: 0, max_discount_poisha: null, min_order_poisha: 0 },
      50000,
      6000,
    );
    expect(r.feeWaivedPoisha).toBe(6000);
    expect(r.itemDiscountPoisha).toBe(0);
  });
});

describe("totals", () => {
  it("free delivery: total = subtotal, discount includes waived fee", () => {
    const t = computeTotals({
      subtotalPoisha: 50000,
      deliveryFeePoisha: 6000,
      promo: { type: "free_delivery", value: 0, max_discount_poisha: null, min_order_poisha: 0 },
    });
    expect(t.totalPoisha).toBe(50000);
    expect(t.discountPoisha).toBe(6000);
    expect(t.deliveryFeeChargedPoisha).toBe(0);
  });

  it("percent promo math", () => {
    const t = computeTotals({
      subtotalPoisha: 35000,
      deliveryFeePoisha: 5000,
      promo: { type: "percent", value: 10, max_discount_poisha: 10000, min_order_poisha: 0 },
    });
    expect(t.totalPoisha).toBe(35000 - 3500 + 5000);
  });
});
