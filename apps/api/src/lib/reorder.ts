/**
 * Pure reorder planner: decides, per historical order line group, whether
 * the product can be re-added to the cart right now and at what CURRENT
 * price. All DB access happens in the caller (routes/orders.ts); this
 * function only maps resolved rows to add/skip decisions so the rules are
 * unit-testable without a database.
 *
 * Prices are never taken from the client or the historical snapshot for
 * the final cart — `currentUnitPricePoisha` is recomputed from the current
 * product price plus current modifier deltas, and the authoritative cart
 * write re-validates everything in cart.ts (`addLineToCart`).
 */

export interface ReorderSourceLine {
  menuItemId: string | null;
  /** Snapshot name at order time (display fallback when the product is gone). */
  name: string;
  /** Snapshot per-unit price at order time (incl. modifiers then). */
  unitPricePoisha: number;
  qty: number;
  /** Modifier option ids captured at order time. */
  modifierOptionIds: string[];
  note: string | null;
  restaurantId: string;
}

export interface ReorderProductRow {
  id: string;
  restaurant_id: string;
  name: string;
  price_poisha: number;
  is_available: number;
  stock_status: string;
  is_hidden: number;
  stock_quantity: number | null;
}

export interface ReorderVendorRow {
  id: string;
  name: string;
  is_open: number;
  is_active: number;
}

export interface ReorderOptionRow {
  id: string;
  name: string;
  price_delta_poisha: number;
}

export interface PlannedReorderAdd {
  menuItemId: string;
  /** Current product name. */
  name: string;
  restaurantId: string;
  restaurantName: string;
  /** Quantity that will actually be added (after stock/limit clamping). */
  qty: number;
  /** Quantity originally ordered for this group. */
  requestedQty: number;
  previousUnitPricePoisha: number;
  currentUnitPricePoisha: number;
  optionIds: string[];
  note: string | null;
}

export interface PlannedReorderSkip {
  menuItemId: string | null;
  name: string;
  restaurantName: string | null;
  reason:
    | "product_deleted"
    | "product_unavailable"
    | "restaurant_inactive"
    | "restaurant_closed"
    | "out_of_stock"
    | "modifier_unavailable"
    | "qty_limit";
}

export const REORDER_MAX_QTY = 20;

function groupKey(line: ReorderSourceLine): string {
  const opts = [...new Set(line.modifierOptionIds)].sort().join(",");
  return `${line.menuItemId ?? ""}|${opts}|${line.note ?? ""}|${line.unitPricePoisha}`;
}

/** Merge key the cart itself uses (current snapshot), for existing-qty lookup. */
export function reorderMergeKey(menuItemId: string, optionIds: string[], note: string | null): string {
  return `${menuItemId}|${[...new Set(optionIds)].sort().join(",")}|${note ?? ""}`;
}

export function planReorder(args: {
  lines: ReorderSourceLine[];
  productsById: Map<string, ReorderProductRow>;
  vendorsById: Map<string, ReorderVendorRow>;
  optionsById: Map<string, ReorderOptionRow>;
  /** Existing cart quantity per reorderMergeKey (current snapshot basis). */
  existingQtyByMergeKey: Map<string, number>;
}): { adds: PlannedReorderAdd[]; skipped: PlannedReorderSkip[] } {
  const { productsById, vendorsById, optionsById, existingQtyByMergeKey } = args;

  // Group identical historical lines (same product/options/note/old price),
  // e.g. the same item bought from two sub-orders of one parent order.
  const groups = new Map<string, { line: ReorderSourceLine; qty: number }>();
  for (const line of args.lines) {
    const key = groupKey(line);
    const existing = groups.get(key);
    if (existing) existing.qty += line.qty;
    else groups.set(key, { line, qty: line.qty });
  }

  const adds: PlannedReorderAdd[] = [];
  const skipped: PlannedReorderSkip[] = [];

  for (const { line, qty: requestedQty } of groups.values()) {
    const vendor = vendorsById.get(line.restaurantId) ?? null;
    const vendorName = vendor?.name ?? null;
    const skip = (reason: PlannedReorderSkip["reason"], name: string = line.name) => {
      skipped.push({ menuItemId: line.menuItemId, name, restaurantName: vendorName, reason });
    };

    if (!line.menuItemId) {
      skip("product_deleted");
      continue;
    }
    const product = productsById.get(line.menuItemId);
    if (!product) {
      skip("product_deleted");
      continue;
    }
    if (!vendor || vendor.is_active !== 1) {
      skip("restaurant_inactive", product.name);
      continue;
    }
    if (vendor.is_open !== 1) {
      skip("restaurant_closed", product.name);
      continue;
    }
    if (product.is_hidden === 1 || product.is_available !== 1) {
      skip("product_unavailable", product.name);
      continue;
    }
    if (product.stock_status === "out_of_stock" || product.stock_quantity === 0) {
      skip("out_of_stock", product.name);
      continue;
    }

    // Historical modifier selection must still resolve against CURRENT
    // options; a missing/unavailable option skips the line rather than
    // silently changing what the customer ordered.
    const optionIds = [...new Set(line.modifierOptionIds)];
    let deltaSum = 0;
    let missingOption = false;
    for (const id of optionIds) {
      const opt = optionsById.get(id);
      if (!opt) {
        missingOption = true;
        break;
      }
      deltaSum += opt.price_delta_poisha;
    }
    if (missingOption) {
      skip("modifier_unavailable", product.name);
      continue;
    }

    const existingQty = existingQtyByMergeKey.get(reorderMergeKey(line.menuItemId, optionIds, line.note)) ?? 0;
    const roomByLimit = REORDER_MAX_QTY - existingQty;
    if (roomByLimit <= 0) {
      skip("qty_limit", product.name);
      continue;
    }
    let qty = Math.min(requestedQty, roomByLimit);
    if (product.stock_quantity != null) qty = Math.min(qty, Math.max(0, product.stock_quantity - existingQty));
    if (qty <= 0) {
      skip(product.stock_quantity != null && product.stock_quantity <= existingQty ? "out_of_stock" : "qty_limit", product.name);
      continue;
    }

    adds.push({
      menuItemId: product.id,
      name: product.name,
      restaurantId: product.restaurant_id,
      restaurantName: vendor.name,
      qty,
      requestedQty,
      previousUnitPricePoisha: line.unitPricePoisha,
      currentUnitPricePoisha: product.price_poisha + deltaSum,
      optionIds,
      note: line.note,
    });
  }

  return { adds, skipped };
}

/** Maps cart-add validation failures to reorder skip reasons. */
export function reorderReasonForCartError(error: string): PlannedReorderSkip["reason"] {
  switch (error) {
    case "item_unavailable":
      return "product_unavailable";
    case "item_out_of_stock":
    case "insufficient_stock":
      return "out_of_stock";
    case "restaurant_unavailable":
      return "restaurant_inactive";
    case "restaurant_closed":
      return "restaurant_closed";
    case "invalid_modifier":
    case "invalid_modifier_selection":
      return "modifier_unavailable";
    case "qty_limit_exceeded":
      return "qty_limit";
    default:
      return "product_unavailable";
  }
}
