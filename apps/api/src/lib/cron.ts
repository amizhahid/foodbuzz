/**
 * Cron maintenance: expire stale rider offers and surface stuck orders.
 *
 * Runs from the Worker's scheduled handler (see src/index.ts) every five
 * minutes and is also readable on demand via GET /v1/admin/stuck-orders.
 * Read-mostly: the only mutations are expiring rider assignment offers whose
 * response window has lapsed (the same transition expireStaleOffer applies
 * per-order in lib/assignment.ts, done here for all orders at once) and the
 * idempotent loyalty-earnings backfill sweep (lib/loyalty.ts), which repairs
 * delivered orders whose earn entry was lost to a crash between the
 * delivery-claim UPDATE and its side-effects batch (AI1 H4).
 */

import { backfillLoyaltyEarnings } from "./loyalty";

/** How long an order may sit in each status (by last update) before it is stuck. */
export const DEFAULT_STUCK_THRESHOLDS_MS = {
  placed: 10 * 60_000,
  accepted: 35 * 60_000,
  preparing: 35 * 60_000,
  ready: 15 * 60_000,
} as const;

export type StuckStatus = keyof typeof DEFAULT_STUCK_THRESHOLDS_MS;

const STUCK_STATUSES: readonly string[] = Object.keys(DEFAULT_STUCK_THRESHOLDS_MS);

// Parent orders carry no delivery_type column; a parent delivery is always a
// platform delivery (see serializeParentAsOrder in routes/orders.ts).
const PARENT_DELIVERY_TYPE = "platform";

export interface StuckOrderItem {
  kind: "single" | "parent";
  id: string;
  status: string;
  deliveryType: string;
  stuckMinutes: number;
  placedAt: number;
  updatedAt: number;
}

export interface MaintenanceCronResult {
  expiredOffersCount: number;
  stuckOrdersCount: number;
  platformStuckCount: number;
  restaurantStuckCount: number;
  /** Loyalty earn entries credited by this pass's backfill sweep. */
  loyaltyBackfilledCount: number;
  /** Delivered COD orders whose collection status this pass repaired. */
  loyaltyCodRepairedCount: number;
  /** Delivery event rows reconstructed after a status-claim/side-effect crash. */
  loyaltyEventsRepairedCount: number;
  /** Parent sub-orders whose delivered status was recovered by this pass. */
  loyaltySubStatusesRepairedCount: number;
  /** Per-row failures deferred to the next cursor wrap/retry. */
  loyaltyBackfillErrors: number;
  /** A concurrent sweep advanced the cursor before this pass could checkpoint. */
  loyaltyCursorConflicts: number;
  checkedAt: number;
}

/**
 * Expires every still-open rider offer whose window has lapsed
 * (`expires_at <= now`). Returns how many offers were expired.
 */
export async function expireAllStaleOffers(db: D1Database, now = Date.now()): Promise<number> {
  const res = await db
    .prepare(
      "UPDATE rider_assignment_offers SET status = 'expired', responded_at = ?, updated_at = ? WHERE status = 'offered' AND expires_at <= ?",
    )
    .bind(now, now, now)
    .run();
  return res.meta?.changes ?? 0;
}

interface StuckCandidateRow {
  id: string;
  status: string;
  delivery_type?: string | null;
  placed_at: number;
  updated_at: number | null;
  parent_order_id?: string | null;
}

function toStuckItem(
  kind: "single" | "parent",
  row: StuckCandidateRow,
  deliveryType: string,
  now: number,
): StuckOrderItem | null {
  // Sub-orders are represented by their parent; never list them directly.
  if (kind === "single" && row.parent_order_id != null) return null;
  const threshold = DEFAULT_STUCK_THRESHOLDS_MS[row.status as StuckStatus];
  if (threshold === undefined) return null;
  const updatedAt = row.updated_at ?? row.placed_at;
  const ageMs = now - updatedAt;
  if (ageMs < threshold) return null;
  return {
    kind,
    id: row.id,
    status: row.status,
    deliveryType,
    stuckMinutes: Math.floor(ageMs / 60_000),
    placedAt: row.placed_at,
    updatedAt,
  };
}

/**
 * Lists legacy single orders (parent_order_id IS NULL) and parent orders in
 * a pre-dispatch status whose last update (COALESCE(updated_at, placed_at))
 * is older than that status's threshold, oldest (longest stuck) first.
 */
export async function listStuckOrders(db: D1Database, now = Date.now()): Promise<StuckOrderItem[]> {
  const inStatuses = STUCK_STATUSES.map((s) => `'${s}'`).join(", ");
  const [singles, parents] = await Promise.all([
    db
      .prepare(
        `SELECT id, status, delivery_type, placed_at, updated_at FROM orders WHERE parent_order_id IS NULL AND status IN (${inStatuses})`,
      )
      .all<StuckCandidateRow>(),
    db
      .prepare(
        `SELECT id, status, placed_at, updated_at FROM parent_orders WHERE status IN (${inStatuses})`,
      )
      .all<StuckCandidateRow>(),
  ]);

  const items: StuckOrderItem[] = [];
  for (const row of singles.results ?? []) {
    const item = toStuckItem("single", row, row.delivery_type ?? PARENT_DELIVERY_TYPE, now);
    if (item) items.push(item);
  }
  for (const row of parents.results ?? []) {
    const item = toStuckItem("parent", row, PARENT_DELIVERY_TYPE, now);
    if (item) items.push(item);
  }
  items.sort((a, b) => a.updatedAt - b.updatedAt || a.placedAt - b.placedAt);
  return items;
}

/** One maintenance pass: expire stale offers, summarise stuck orders, backfill loyalty earnings. */
export async function runMaintenanceCron(db: D1Database, now = Date.now()): Promise<MaintenanceCronResult> {
  const expiredOffersCount = await expireAllStaleOffers(db, now);
  const stuck = await listStuckOrders(db, now);
  let loyaltyBackfilledCount = 0;
  let loyaltyCodRepairedCount = 0;
  let loyaltyEventsRepairedCount = 0;
  let loyaltySubStatusesRepairedCount = 0;
  let loyaltyBackfillErrors = 0;
  let loyaltyCursorConflicts = 0;
  try {
    const backfill = await backfillLoyaltyEarnings(db, { now });
    loyaltyBackfilledCount = backfill.credited;
    loyaltyCodRepairedCount = backfill.codRepaired;
    loyaltyEventsRepairedCount = backfill.eventsRepaired;
    loyaltySubStatusesRepairedCount = backfill.subStatusesRepaired;
    loyaltyBackfillErrors = backfill.errors;
    loyaltyCursorConflicts = backfill.cursorConflicts;
  } catch (e) {
    // The sweep is self-healing next pass; never fail the whole cron for it.
    console.error("loyalty backfill sweep failed", e instanceof Error ? e.message : String(e));
  }
  return {
    expiredOffersCount,
    stuckOrdersCount: stuck.length,
    platformStuckCount: stuck.filter((i) => i.deliveryType === "platform").length,
    restaurantStuckCount: stuck.filter((i) => i.deliveryType === "restaurant").length,
    loyaltyBackfilledCount,
    loyaltyCodRepairedCount,
    loyaltyEventsRepairedCount,
    loyaltySubStatusesRepairedCount,
    loyaltyBackfillErrors,
    loyaltyCursorConflicts,
    checkedAt: now,
  };
}
