// Loyalty points + subscription helpers (pure math + earn-credit statements).
//
// Earn: 1 point per taka of delivered order total (total_poisha / 100),
// scaled by the active subscription multiplier (x100 basis: 150 = 1.5x).
// Redeem: 100 points = ৳1 (100 poisha) credited to the FoodBuzz Wallet —
// converting to wallet balance keeps checkout money math untouched.
// Balances are derived from the append-only loyalty_ledger (SUM(points)).

import { randomId } from "./crypto";

export const POINTS_PER_TAKA = 1;
export const REDEEM_POINTS_PER_TAKA = 100;
export const MIN_REDEEM_POINTS = 100;
export const DAY_MS = 86_400_000;

export function earnPointsFor(totalPoisha: number, multiplierX100: number): number {
  const taka = Math.floor(Math.max(0, totalPoisha) / 100);
  const mult = Number.isInteger(multiplierX100) && multiplierX100 >= 100 && multiplierX100 <= 1000 ? multiplierX100 : 100;
  return Math.floor((taka * POINTS_PER_TAKA * mult) / 100);
}

export function redeemValuePoisha(points: number): number {
  if (!Number.isFinite(points) || points < MIN_REDEEM_POINTS) return 0;
  return Math.floor(points / REDEEM_POINTS_PER_TAKA) * 100;
}

export function redeemablePoints(points: number): number {
  if (!Number.isFinite(points) || points < MIN_REDEEM_POINTS) return 0;
  return Math.floor(points / REDEEM_POINTS_PER_TAKA) * REDEEM_POINTS_PER_TAKA;
}

export function isValidIdempotencyKey(key: unknown): key is string {
  return typeof key === "string" && key.length >= 8 && key.length <= 128;
}

/** Active subscription multiplier for a user right now (100 = no plan / 1x). */
export async function activeSubscriptionMultiplierX100(
  db: D1Database,
  userId: string,
  now: number = Date.now(),
): Promise<number> {
  const row = await db
    .prepare(
      `SELECT p.earn_multiplier_x100 AS mult
       FROM user_subscriptions s JOIN subscription_plans p ON p.id = s.plan_id
       WHERE s.user_id = ? AND s.status = 'active' AND s.starts_at <= ? AND s.ends_at > ?
       ORDER BY s.ends_at DESC LIMIT 1`,
    )
    .bind(userId, now, now)
    .first<{ mult: number }>()
    .catch(() => null);
  const mult = row?.mult;
  return typeof mult === "number" && mult >= 100 && mult <= 1000 ? mult : 100;
}

/**
 * Prepared exactly-once earn INSERT for inclusion in a delivery batch
 * (INSERT OR IGNORE against the (user,kind,source_key) unique index), or
 * null when the delivery earns 0 points. The caller resolves the
 * multiplier first (see loyaltyEarnStatementForDelivery).
 */
export function loyaltyEarnStatement(
  db: D1Database,
  input: { userId: string; points: number; sourceKey: string; orderId?: string | null; parentOrderId?: string | null; now?: number },
): D1PreparedStatement | null {
  if (!Number.isInteger(input.points) || input.points <= 0) return null;
  return db.prepare(
    `INSERT OR IGNORE INTO loyalty_ledger
       (id, user_id, kind, points, source_key, order_id, parent_order_id, created_at)
     VALUES (?, ?, 'earn', ?, ?, ?, ?, ?)`,
  ).bind(
    randomId(), input.userId, input.points, input.sourceKey,
    input.orderId ?? null, input.parentOrderId ?? null, input.now ?? Date.now(),
  );
}

/** Earn statement for a delivered order/parent, applying any subscription multiplier. */
export async function loyaltyEarnStatementForDelivery(
  db: D1Database,
  input: { userId: string; totalPoisha: number; sourceKey: string; orderId?: string | null; parentOrderId?: string | null; now?: number },
): Promise<D1PreparedStatement | null> {
  const now = input.now ?? Date.now();
  const mult = await activeSubscriptionMultiplierX100(db, input.userId, now);
  const points = earnPointsFor(input.totalPoisha, mult);
  return loyaltyEarnStatement(db, { ...input, points, now });
}

export const earnSourceKeyForOrder = (orderId: string): string => `earn:order:${orderId}`;
export const earnSourceKeyForParent = (parentOrderId: string): string => `earn:parent:${parentOrderId}`;

export interface DeliveredEarnCandidate {
  id: string;
  user_id: string;
  total_poisha: number;
  status?: string | null;
  payment_method?: string | null;
  tender_type?: string | null;
  payment_status?: string | null;
}

function effectiveTenderOf(row: DeliveredEarnCandidate): string {
  return String(row.tender_type ?? row.payment_method ?? "").toLowerCase();
}

/**
 * Repair the side effects a crashed delivery may have missed for ONE
 * already-delivered order/parent: exactly-once loyalty earn (INSERT OR
 * IGNORE on the earn source key) and COD cash collection
 * (cod_due -> paid, conditional updates). Safe to call repeatedly and
 * concurrently: earn dedupes on the unique source key, COD updates are
 * conditional on still being cod_due. Never throws for a single row's
 * SQL failure mid-repair beyond the caller's awareness — returns what it
 * managed; callers (sweep/retry paths) treat failures as retryable later.
 */
export async function repairDeliveredSideEffects(
  db: D1Database,
  kind: "order" | "parent",
  row: DeliveredEarnCandidate,
  now: number = Date.now(),
): Promise<{ earned: boolean; codRepaired: boolean }> {
  let earned = false;
  let codRepaired = false;
  if (String(row.status ?? "") !== "delivered") return { earned, codRepaired };
  const userId = String(row.user_id ?? "");
  if (!userId) return { earned, codRepaired };

  const earnStmt = await loyaltyEarnStatementForDelivery(db, {
    userId,
    totalPoisha: Number(row.total_poisha ?? 0),
    sourceKey: kind === "parent" ? earnSourceKeyForParent(row.id) : earnSourceKeyForOrder(row.id),
    orderId: kind === "order" ? row.id : null,
    parentOrderId: kind === "parent" ? row.id : null,
    now,
  });
  if (earnStmt) {
    const res = await earnStmt.run();
    earned = (res.meta?.changes ?? 0) > 0;
  }

  if (effectiveTenderOf(row) === "cod") {
    if (kind === "order") {
      const res = await db
        .prepare(
          "UPDATE orders SET payment_status = 'paid', updated_at = ? WHERE id = ? AND status = 'delivered' AND payment_status = 'cod_due'",
        )
        .bind(now, row.id)
        .run();
      codRepaired = (res.meta?.changes ?? 0) > 0;
    } else {
      const parentRes = await db
        .prepare(
          "UPDATE parent_orders SET payment_status = 'paid', updated_at = ? WHERE id = ? AND status = 'delivered' AND payment_status = 'cod_due'",
        )
        .bind(now, row.id)
        .run();
      const subsRes = await db
        .prepare(
          "UPDATE orders SET payment_status = 'paid', updated_at = ? WHERE parent_order_id = ? AND payment_status = 'cod_due'",
        )
        .bind(now, row.id)
        .run();
      codRepaired = (parentRes.meta?.changes ?? 0) + (subsRes.meta?.changes ?? 0) > 0;
    }
  }
  return { earned, codRepaired };
}

export interface LoyaltyBackfillResult {
  singlesScanned: number;
  parentsScanned: number;
  credited: number;
  alreadyCredited: number;
  zeroPoints: number;
  codRepaired: number;
  errors: number;
}

/**
 * Idempotent reconciliation sweep (AI1 H4): every delivered single order
 * (parent_order_id IS NULL — sub-orders NEVER earn directly, preventing
 * parent/sub double-counting) and every delivered parent that is missing
 * its earn entry (crash between the standalone delivery-claim UPDATE and
 * the side-effects batch, or pre-loyalty historical deliveries) gets earn
 * (+ COD collection repair) applied exactly once via source keys.
 * Per-row failures are counted and skipped so one bad row cannot block
 * the sweep; the next cron pass retries it.
 */
export async function backfillLoyaltyEarnings(
  db: D1Database,
  opts: { now?: number; limitPerKind?: number } = {},
): Promise<LoyaltyBackfillResult> {
  const now = opts.now ?? Date.now();
  const limit = Math.min(1000, Math.max(1, Math.trunc(opts.limitPerKind ?? 200) || 200));
  const result: LoyaltyBackfillResult = {
    singlesScanned: 0,
    parentsScanned: 0,
    credited: 0,
    alreadyCredited: 0,
    zeroPoints: 0,
    codRepaired: 0,
    errors: 0,
  };

  const singles = await db
    .prepare(
      "SELECT id, user_id, total_poisha, status, payment_method, tender_type, payment_status FROM orders WHERE status = 'delivered' AND parent_order_id IS NULL ORDER BY placed_at ASC LIMIT ?",
    )
    .bind(limit)
    .all<DeliveredEarnCandidate>();
  for (const row of singles.results ?? []) {
    if (String(row.status ?? "") !== "delivered" || !row.user_id) continue;
    result.singlesScanned += 1;
    try {
      const hadEntry = await hasEarnEntry(db, earnSourceKeyForOrder(String(row.id)));
      const repaired = await repairDeliveredSideEffects(db, "order", row, now);
      if (repaired.codRepaired) result.codRepaired += 1;
      if (repaired.earned) result.credited += 1;
      else if (hadEntry) result.alreadyCredited += 1;
      else if (earnPointsFor(Number(row.total_poisha ?? 0), 100) > 0) result.alreadyCredited += 1;
      else result.zeroPoints += 1;
    } catch {
      result.errors += 1;
    }
  }

  const parents = await db
    .prepare(
      "SELECT id, user_id, total_poisha, status, payment_method, tender_type, payment_status FROM parent_orders WHERE status = 'delivered' ORDER BY placed_at ASC LIMIT ?",
    )
    .bind(limit)
    .all<DeliveredEarnCandidate>();
  for (const row of parents.results ?? []) {
    if (String(row.status ?? "") !== "delivered" || !row.user_id) continue;
    result.parentsScanned += 1;
    try {
      const hadEntry = await hasEarnEntry(db, earnSourceKeyForParent(String(row.id)));
      const repaired = await repairDeliveredSideEffects(db, "parent", row, now);
      if (repaired.codRepaired) result.codRepaired += 1;
      if (repaired.earned) result.credited += 1;
      else if (hadEntry) result.alreadyCredited += 1;
      else if (earnPointsFor(Number(row.total_poisha ?? 0), 100) > 0) result.alreadyCredited += 1;
      else result.zeroPoints += 1;
    } catch {
      result.errors += 1;
    }
  }
  return result;
}

async function hasEarnEntry(db: D1Database, sourceKey: string): Promise<boolean> {
  const row = await db
    .prepare("SELECT id FROM loyalty_ledger WHERE kind = 'earn' AND source_key = ?")
    .bind(sourceKey)
    .first<{ id: string }>()
    .catch(() => null);
  return !!row;
}
