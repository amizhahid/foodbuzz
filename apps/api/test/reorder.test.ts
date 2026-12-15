import { describe, expect, it } from "vitest";
import {
  planReorder,
  reorderMergeKey,
  reorderReasonForCartError,
  type ReorderOptionRow,
  type ReorderProductRow,
  type ReorderSourceLine,
  type ReorderVendorRow,
} from "../src/lib/reorder";

const vendor = (over: Partial<ReorderVendorRow> = {}): ReorderVendorRow => ({
  id: "r1",
  name: "Kacchi Lovers",
  is_open: 1,
  is_active: 1,
  ...over,
});

const product = (over: Partial<ReorderProductRow> = {}): ReorderProductRow => ({
  id: "mi1",
  restaurant_id: "r1",
  name: "Chicken Biryani",
  price_poisha: 30000,
  is_available: 1,
  stock_status: "in_stock",
  is_hidden: 0,
  stock_quantity: null,
  ...over,
});

const line = (over: Partial<ReorderSourceLine> = {}): ReorderSourceLine => ({
  menuItemId: "mi1",
  name: "Chicken Biryani",
  unitPricePoisha: 30000,
  qty: 1,
  modifierOptionIds: [],
  note: null,
  restaurantId: "r1",
  ...over,
});

const plan = (lines: ReorderSourceLine[], over: Partial<Parameters<typeof planReorder>[0]> = {}) =>
  planReorder({
    lines,
    productsById: new Map([["mi1", product()]]),
    vendorsById: new Map([["r1", vendor()]]),
    optionsById: new Map(),
    existingQtyByMergeKey: new Map(),
    ...over,
  });

describe("planReorder", () => {
  it("adds an in-stock item at the current price", () => {
    const { adds, skipped } = plan([line({ qty: 2 })]);
    expect(skipped).toEqual([]);
    expect(adds).toHaveLength(1);
    expect(adds[0]).toMatchObject({
      menuItemId: "mi1",
      qty: 2,
      requestedQty: 2,
      previousUnitPricePoisha: 30000,
      currentUnitPricePoisha: 30000,
      restaurantName: "Kacchi Lovers",
    });
  });

  it("reports a price change against the historical snapshot", () => {
    const { adds } = plan([line()], {
      productsById: new Map([["mi1", product({ price_poisha: 32000 })]]),
    });
    expect(adds[0].previousUnitPricePoisha).toBe(30000);
    expect(adds[0].currentUnitPricePoisha).toBe(32000);
  });

  it("uses current modifier deltas in the current unit price", () => {
    const opts = new Map<string, ReorderOptionRow>([
      ["o1", { id: "o1", name: "Extra meat", price_delta_poisha: 5000 }],
    ]);
    const { adds } = plan([line({ modifierOptionIds: ["o1"], unitPricePoisha: 33000 })], {
      optionsById: opts,
      productsById: new Map([["mi1", product({ price_poisha: 31000 })]]),
    });
    expect(adds[0].currentUnitPricePoisha).toBe(36000);
    expect(adds[0].optionIds).toEqual(["o1"]);
  });

  it("skips deleted products (null id and missing row)", () => {
    const { adds, skipped } = plan([
      line({ menuItemId: null, name: "Old Burger" }),
      line({ menuItemId: "gone", name: "Ghost Wings" }),
    ]);
    expect(adds).toEqual([]);
    expect(skipped).toEqual([
      { menuItemId: null, name: "Old Burger", restaurantName: "Kacchi Lovers", reason: "product_deleted" },
      { menuItemId: "gone", name: "Ghost Wings", restaurantName: "Kacchi Lovers", reason: "product_deleted" },
    ]);
  });

  it("skips inactive and closed vendors distinctly", () => {
    const inactive = plan([line()], {
      vendorsById: new Map([["r1", vendor({ is_active: 0 })]]),
    });
    expect(inactive.skipped[0].reason).toBe("restaurant_inactive");

    const closed = plan([line()], {
      vendorsById: new Map([["r1", vendor({ is_open: 0 })]]),
    });
    expect(closed.skipped[0].reason).toBe("restaurant_closed");
  });

  it("skips hidden, unavailable, and out-of-stock products", () => {
    const hidden = plan([line()], {
      productsById: new Map([["mi1", product({ is_hidden: 1 })]]),
    });
    expect(hidden.skipped[0].reason).toBe("product_unavailable");

    const unavailable = plan([line()], {
      productsById: new Map([["mi1", product({ is_available: 0 })]]),
    });
    expect(unavailable.skipped[0].reason).toBe("product_unavailable");

    const oos = plan([line()], {
      productsById: new Map([["mi1", product({ stock_status: "out_of_stock" })]]),
    });
    expect(oos.skipped[0].reason).toBe("out_of_stock");

    const zeroStock = plan([line()], {
      productsById: new Map([["mi1", product({ stock_quantity: 0 })]]),
    });
    expect(zeroStock.skipped[0].reason).toBe("out_of_stock");
  });

  it("skips lines whose historical modifiers no longer resolve", () => {
    const { skipped } = plan([line({ modifierOptionIds: ["o-gone"] })]);
    expect(skipped[0].reason).toBe("modifier_unavailable");
  });

  it("clamps to remaining stock and to the cart quantity limit", () => {
    const stocked = plan([line({ qty: 5 })], {
      productsById: new Map([["mi1", product({ stock_quantity: 2 })]]),
    });
    expect(stocked.adds[0].qty).toBe(2);
    expect(stocked.adds[0].requestedQty).toBe(5);

    const key = reorderMergeKey("mi1", [], null);
    const limited = plan([line({ qty: 5 })], {
      existingQtyByMergeKey: new Map([[key, 19]]),
    });
    expect(limited.adds[0].qty).toBe(1);

    const full = plan([line()], {
      existingQtyByMergeKey: new Map([[key, 20]]),
    });
    expect(full.adds).toEqual([]);
    expect(full.skipped[0].reason).toBe("qty_limit");
  });

  it("groups identical lines across sub-orders of a parent order", () => {
    const { adds } = plan([
      line({ qty: 1 }),
      line({ qty: 2 }),
      line({ qty: 1, note: "less spicy" }),
    ]);
    expect(adds).toHaveLength(2);
    expect(adds.find((a) => a.note === null)?.qty).toBe(3);
    expect(adds.find((a) => a.note === "less spicy")?.qty).toBe(1);
  });

  it("plans multi-vendor lines independently", () => {
    const { adds, skipped } = plan(
      [
        line({ menuItemId: "mi1" }),
        line({ menuItemId: "mi2", name: "Apple", restaurantId: "r2", unitPricePoisha: 35000 }),
      ],
      {
        productsById: new Map([
          ["mi1", product()],
          ["mi2", product({ id: "mi2", restaurant_id: "r2", name: "Apple", price_poisha: 35000 })],
        ]),
        vendorsById: new Map([
          ["r1", vendor()],
          ["r2", vendor({ id: "r2", name: "FoodBuzz Mart" })],
        ]),
      },
    );
    expect(skipped).toEqual([]);
    expect(adds.map((a) => a.restaurantName).sort()).toEqual(["FoodBuzz Mart", "Kacchi Lovers"]);
  });

  it("handles an empty historical order", () => {
    expect(plan([])).toEqual({ adds: [], skipped: [] });
  });
});

describe("reorderReasonForCartError", () => {
  it("maps cart-add failures to skip reasons", () => {
    expect(reorderReasonForCartError("item_unavailable")).toBe("product_unavailable");
    expect(reorderReasonForCartError("item_out_of_stock")).toBe("out_of_stock");
    expect(reorderReasonForCartError("insufficient_stock")).toBe("out_of_stock");
    expect(reorderReasonForCartError("restaurant_unavailable")).toBe("restaurant_inactive");
    expect(reorderReasonForCartError("restaurant_closed")).toBe("restaurant_closed");
    expect(reorderReasonForCartError("invalid_modifier")).toBe("modifier_unavailable");
    expect(reorderReasonForCartError("invalid_modifier_selection")).toBe("modifier_unavailable");
    expect(reorderReasonForCartError("qty_limit_exceeded")).toBe("qty_limit");
    expect(reorderReasonForCartError("anything_else")).toBe("product_unavailable");
  });
});
