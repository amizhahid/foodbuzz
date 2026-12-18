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
