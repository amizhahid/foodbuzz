// Loyalty points + subscription helpers (pure math + earn-credit statements).
//
// Default earn: 1 point per taka of delivered order total (total_poisha / 100),
// scaled by the active subscription multiplier (x100 basis: 150 = 1.5x).
// Redeem: 100 points = ৳1 (100 poisha) credited to the FoodBuzz Wallet —
// converting to wallet balance keeps checkout money math untouched.
// Balances are derived from the append-only loyalty_ledger (SUM(points)).

import { randomId } from "./crypto";

export const POINTS_PER_TAKA = 1;
export const REDEEM_POINTS_PER_TAKA = 100;
export const MIN_REDEEM_POINTS = 100;
export const DAY_MS = 86_400_000;

export async function deliveryRate(db: D1Database) {
  const row = await db.prepare(`SELECT version, points_per_100 AS pointsPer100,
    pro_points_per_100 AS proPointsPer100, plus_points_per_100 AS plusPointsPer100
    FROM delivery_reward_rates ORDER BY version DESC LIMIT 1`)
    .first<{ version: number; pointsPer100: number; proPointsPer100: number | null; plusPointsPer100: number | null }>();
  return row ?? { version: 0, pointsPer100: POINTS_PER_TAKA * 100, proPointsPer100: null, plusPointsPer100: null };
}

export function tierRate(rate: Awaited<ReturnType<typeof deliveryRate>>, planId?: string | null) {
  return planId === "plan-pro" ? rate.proPointsPer100 : planId === "plan-plus" ? rate.plusPointsPer100 : null;
}

function deliveryPoints(total: number, rate: Awaited<ReturnType<typeof deliveryRate>>, membership: { planId: string | null; mult: number }) {
  const fixed = tierRate(rate, membership.planId);
  return fixed == null ? earnPointsFor(total, membership.mult, rate.pointsPer100) : earnPointsFor(total, 100, fixed);
}

export function earnPointsFor(totalPoisha: number, multiplierX100: number, pointsPer100 = POINTS_PER_TAKA * 100): number {
  const taka = Math.floor(Math.max(0, totalPoisha) / 100);
  const mult = Number.isInteger(multiplierX100) && multiplierX100 >= 100 && multiplierX100 <= 1000 ? multiplierX100 : 100;
  return Math.floor((taka * pointsPer100 * mult) / 10000);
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

/** Active subscription multiplier for a user at [now] (100 = no plan / 1x). */
async function activeSubscriptionForEarn(
  db: D1Database,
  userId: string,
  now: number,
): Promise<{ mult: number; subscriptionId: string | null; planId: string | null }> {
  const row = await db
    .prepare(
      `SELECT s.id AS subscription_id, s.plan_id, p.earn_multiplier_x100 AS mult
       FROM user_subscriptions s JOIN subscription_plans p ON p.id = s.plan_id
       WHERE s.user_id = ? AND s.status = 'active' AND s.starts_at <= ? AND s.ends_at > ?
       ORDER BY s.ends_at DESC LIMIT 1`,
    )
    .bind(userId, now, now)
    .first<{ mult: number; subscription_id: string; plan_id: string }>();
  const mult = row?.mult;
  return { mult: mult ?? 100, subscriptionId: row?.subscription_id ?? null, planId: row?.plan_id ?? null };
}

export async function activeSubscriptionMultiplierX100(
  db: D1Database,
  userId: string,
  now: number = Date.now(),
): Promise<number> {
  return (await activeSubscriptionForEarn(db, userId, now)).mult;
}

/** Active subscription id at earn time (recorded on the ledger row so the
 *  applied multiplier is auditable via the plan join; Test 25). */
export async function activeSubscriptionId(
  db: D1Database,
  userId: string,
  now: number = Date.now(),
): Promise<string | null> {
  return (await activeSubscriptionForEarn(db, userId, now)).subscriptionId;
}

/** Snapshot the multiplier at the delivery transition and persist the result on the order. */
export async function loyaltyPointsForDelivery(
  db: D1Database,
  input: { userId: string; totalPoisha: number; now?: number },
): Promise<number> {
  const now = input.now ?? Date.now();
  const membership = await activeSubscriptionForEarn(db, input.userId, now);
  return deliveryPoints(input.totalPoisha, await deliveryRate(db), membership);
}

/**
 * Prepared exactly-once earn INSERT for inclusion in a delivery side-effect
 * batch. Callers pass the persisted delivery-time points snapshot, never
 * re-read a subscription during crash recovery.
 */
export function loyaltyEarnStatement(
  db: D1Database,
  input: { userId: string; points: number; sourceKey: string; orderId?: string | null; parentOrderId?: string | null; subscriptionId?: string | null; now?: number },
): D1PreparedStatement | null {
  if (!Number.isInteger(input.points) || input.points <= 0) return null;
  return db.prepare(
    `INSERT OR IGNORE INTO loyalty_ledger
       (id, user_id, kind, points, source_key, order_id, parent_order_id, subscription_id, created_at)
     VALUES (?, ?, 'earn', ?, ?, ?, ?, ?, ?)`,
  ).bind(
    randomId(), input.userId, input.points, input.sourceKey,
    input.orderId ?? null, input.parentOrderId ?? null, input.subscriptionId ?? null, input.now ?? Date.now(),
  );
}

/** Compatibility helper for tests/callers that calculate and insert together. */
export async function loyaltyEarnStatementForDelivery(
  db: D1Database,
  input: { userId: string; totalPoisha: number; sourceKey: string; orderId?: string | null; parentOrderId?: string | null; now?: number },
): Promise<D1PreparedStatement | null> {
  const now = input.now ?? Date.now();
  const membership = await activeSubscriptionForEarn(db, input.userId, now);
  const points = deliveryPoints(input.totalPoisha, await deliveryRate(db), membership);
  return loyaltyEarnStatement(db, { ...input, points, subscriptionId: membership.subscriptionId, now });
}

export const earnSourceKeyForOrder = (orderId: string): string => `earn:order:${orderId}`;
export const earnSourceKeyForParent = (parentOrderId: string): string => `earn:parent:${parentOrderId}`;
export const deliveredEventKeyForOrder = (orderId: string): string => `delivery-event:order:${orderId}`;
export const deliveredEventKeyForParent = (parentOrderId: string): string => `delivery-event:parent:${parentOrderId}`;

/** Stable delivered event ID: normal completion and recovery share one unique id. */
export function deliveredEventStatement(
  db: D1Database,
  input: { eventKey: string; orderId: string; actorType: string; actorId: string | null; now?: number },
): D1PreparedStatement {
  const actorType = input.actorType || "system";
  const note = actorType === "restaurant" ? "Delivered" : actorType === "rider" ? "Delivered by rider" : "Delivery completed";
  return db.prepare(
    "INSERT OR IGNORE INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, 'delivered', ?, ?, ?, ?)",
  ).bind(input.eventKey, input.orderId, note, actorType, input.actorId, input.now ?? Date.now());
}

export interface DeliveredEarnCandidate {
  id: string;
  user_id: string;
  total_poisha: number;
  status?: string | null;
  payment_method?: string | null;
  tender_type?: string | null;
  payment_status?: string | null;
  delivered_at?: number | null;
  loyalty_points_earned?: number | null;
  delivered_actor_type?: string | null;
  delivered_actor_id?: string | null;
}

function effectiveTenderOf(row: DeliveredEarnCandidate): string {
  return String(row.tender_type ?? row.payment_method ?? "").toLowerCase();
}

export interface DeliveredRepairResult {
  earned: boolean;
  codRepaired: boolean;
  eventRepaired: boolean;
  subStatusesRepaired: boolean;
}

/**
 * Repair the durable side effects for a post-launch delivered order. New
 * delivery status claims persist delivered_at + loyalty_points_earned first;
 * pre-launch rows have NULL markers and are deliberately outside automatic
 * accrual. Earn, status, COD, and the stable delivery event are committed in
 * one D1 batch. Inserts/conditional updates make concurrent repairs idempotent.
 */
export async function repairDeliveredSideEffects(
  db: D1Database,
  kind: "order" | "parent",
  row: DeliveredEarnCandidate,
  now: number = Date.now(),
): Promise<DeliveredRepairResult> {
  const empty: DeliveredRepairResult = { earned: false, codRepaired: false, eventRepaired: false, subStatusesRepaired: false };
  if (
    String(row.status ?? "") !== "delivered" ||
    !row.user_id ||
    row.delivered_at == null ||
    row.loyalty_points_earned == null
  ) return empty;

  const statements: D1PreparedStatement[] = [];
  let earnIndex = -1;
  let eventIndex = -1;
  const codIndexes: number[] = [];
  let subStatusIndex = -1;
  const points = Number(row.loyalty_points_earned);
  if (Number.isInteger(points) && points > 0) {
    const earn = loyaltyEarnStatement(db, {
      userId: String(row.user_id),
      points,
      sourceKey: kind === "parent" ? earnSourceKeyForParent(row.id) : earnSourceKeyForOrder(row.id),
      orderId: kind === "order" ? row.id : null,
      parentOrderId: kind === "parent" ? row.id : null,
      now,
    });
    if (earn) {
      earnIndex = statements.length;
      statements.push(earn);
    }
  }

  if (kind === "order") {
    if (effectiveTenderOf(row) === "cod") {
      codIndexes.push(statements.length);
      statements.push(db.prepare(
        "UPDATE orders SET payment_status = 'paid', updated_at = ? WHERE id = ? AND status = 'delivered' AND payment_status = 'cod_due'",
      ).bind(now, row.id));
    }
    eventIndex = statements.length;
    statements.push(deliveredEventStatement(db, {
      eventKey: deliveredEventKeyForOrder(row.id),
      orderId: row.id,
      actorType: String(row.delivered_actor_type ?? "system"),
      actorId: row.delivered_actor_id ?? null,
      now,
    }));
  } else {
    // Parent delivery marks any still-active sub-order delivered. This repairs
    // the same transition batch if the Worker crashed after the parent claim.
    subStatusIndex = statements.length;
    statements.push(db.prepare(
      "UPDATE orders SET status = 'delivered', updated_at = ? WHERE parent_order_id = ? AND status IN ('picked_up','on_the_way','ready','preparing','accepted')",
    ).bind(now, row.id));
    if (effectiveTenderOf(row) === "cod") {
      codIndexes.push(statements.length);
      statements.push(db.prepare(
        "UPDATE parent_orders SET payment_status = 'paid', updated_at = ? WHERE id = ? AND status = 'delivered' AND payment_status = 'cod_due'",
      ).bind(now, row.id));
      codIndexes.push(statements.length);
      statements.push(db.prepare(
        "UPDATE orders SET payment_status = 'paid', updated_at = ? WHERE parent_order_id = ? AND payment_status = 'cod_due'",
      ).bind(now, row.id));
    }
    const anchor = await db.prepare(
      "SELECT id FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC, placed_at ASC LIMIT 1",
    ).bind(row.id).first<{ id: string }>();
    if (anchor) {
      eventIndex = statements.length;
      statements.push(deliveredEventStatement(db, {
        eventKey: deliveredEventKeyForParent(row.id),
        orderId: anchor.id,
        actorType: String(row.delivered_actor_type ?? "system"),
        actorId: row.delivered_actor_id ?? null,
        now,
      }));
    }
  }

  if (statements.length === 0) return empty;
  const results = await db.batch(statements);
  const changes = (i: number) => Number((results[i] as { meta?: { changes?: number } } | undefined)?.meta?.changes ?? 0);
  return {
    earned: earnIndex >= 0 && changes(earnIndex) > 0,
    codRepaired: codIndexes.some((i) => changes(i) > 0),
    eventRepaired: eventIndex >= 0 && changes(eventIndex) > 0,
    subStatusesRepaired: subStatusIndex >= 0 && changes(subStatusIndex) > 0,
  };
}

export interface LoyaltyBackfillResult {
  singlesScanned: number;
  parentsScanned: number;
  credited: number;
  alreadyCredited: number;
  zeroPoints: number;
  codRepaired: number;
  eventsRepaired: number;
  subStatusesRepaired: number;
  errors: number;
  cursorConflicts: number;
}

interface BackfillCursor {
  kind: "order" | "parent";
  cursor_delivered_at: number | null;
  cursor_id: string | null;
  generation: number;
}

async function getBackfillCursor(db: D1Database, kind: BackfillCursor["kind"]): Promise<BackfillCursor> {
  let cursor = await db.prepare(
    "SELECT kind, cursor_delivered_at, cursor_id, generation FROM loyalty_backfill_cursors WHERE kind = ?",
  ).bind(kind).first<BackfillCursor>();
  if (!cursor) {
    await db.prepare(
      "INSERT OR IGNORE INTO loyalty_backfill_cursors (kind, cursor_delivered_at, cursor_id, generation, updated_at) VALUES (?, NULL, NULL, 0, ?)",
    ).bind(kind, Date.now()).run();
    cursor = await db.prepare(
      "SELECT kind, cursor_delivered_at, cursor_id, generation FROM loyalty_backfill_cursors WHERE kind = ?",
    ).bind(kind).first<BackfillCursor>();
  }
  if (!cursor) throw new Error(`loyalty backfill cursor missing for ${kind}`);
  return cursor;
}

async function updateBackfillCursor(
  db: D1Database,
  cursor: BackfillCursor,
  deliveredAt: number | null,
  id: string | null,
  now: number,
): Promise<boolean> {
  const result = await db.prepare(
    `UPDATE loyalty_backfill_cursors
     SET cursor_delivered_at = ?, cursor_id = ?, generation = generation + 1, updated_at = ?
     WHERE kind = ? AND generation = ?`,
  ).bind(deliveredAt, id, now, cursor.kind, cursor.generation).run();
  return Number(result.meta?.changes ?? 0) > 0;
}

async function fetchBackfillCandidates(
  db: D1Database,
  cursor: BackfillCursor,
  limit: number,
): Promise<DeliveredEarnCandidate[]> {
  const cursorClause = cursor.cursor_delivered_at == null || cursor.cursor_id == null
    ? ""
    : " AND (t.delivered_at > ? OR (t.delivered_at = ? AND t.id > ?))";
  const cursorBinds: unknown[] = cursorClause
    ? [cursor.cursor_delivered_at, cursor.cursor_delivered_at, cursor.cursor_id]
    : [];
  if (cursor.kind === "order") {
    const rows = await db.prepare(
      `SELECT t.id, t.user_id, t.total_poisha, t.status, t.payment_method, t.tender_type, t.payment_status,
              t.delivered_at, t.loyalty_points_earned, t.delivered_actor_type, t.delivered_actor_id
       FROM orders t
       WHERE t.status = 'delivered' AND t.parent_order_id IS NULL
         AND t.delivered_at IS NOT NULL AND t.loyalty_points_earned IS NOT NULL
         AND (
           (t.loyalty_points_earned > 0 AND NOT EXISTS (
             SELECT 1 FROM loyalty_ledger e WHERE e.user_id = t.user_id AND e.kind = 'earn'
               AND e.source_key = 'earn:order:' || t.id
           ))
           OR (COALESCE(t.tender_type, t.payment_method) = 'cod' AND t.payment_status = 'cod_due')
           OR NOT EXISTS (SELECT 1 FROM order_events e WHERE e.id = 'delivery-event:order:' || t.id)
         )
         ${cursorClause}
       ORDER BY t.delivered_at ASC, t.id ASC LIMIT ?`,
    ).bind(...cursorBinds, limit).all<DeliveredEarnCandidate>();
    return rows.results ?? [];
  }
  const rows = await db.prepare(
    `SELECT t.id, t.user_id, t.total_poisha, t.status, t.payment_method, t.tender_type, t.payment_status,
            t.delivered_at, t.loyalty_points_earned, t.delivered_actor_type, t.delivered_actor_id
     FROM parent_orders t
     WHERE t.status = 'delivered'
       AND t.delivered_at IS NOT NULL AND t.loyalty_points_earned IS NOT NULL
       AND (
         (t.loyalty_points_earned > 0 AND NOT EXISTS (
           SELECT 1 FROM loyalty_ledger e WHERE e.user_id = t.user_id AND e.kind = 'earn'
             AND e.source_key = 'earn:parent:' || t.id
         ))
         OR (COALESCE(t.tender_type, t.payment_method) = 'cod' AND (
           t.payment_status = 'cod_due' OR EXISTS (
             SELECT 1 FROM orders s WHERE s.parent_order_id = t.id AND s.payment_status = 'cod_due'
           )
         ))
         OR (EXISTS (SELECT 1 FROM orders a WHERE a.parent_order_id = t.id)
             AND NOT EXISTS (SELECT 1 FROM order_events e WHERE e.id = 'delivery-event:parent:' || t.id))
         OR EXISTS (
           SELECT 1 FROM orders s WHERE s.parent_order_id = t.id
             AND s.status IN ('picked_up','on_the_way','ready','preparing','accepted')
         )
       )
       ${cursorClause}
     ORDER BY t.delivered_at ASC, t.id ASC LIMIT ?`,
  ).bind(...cursorBinds, limit).all<DeliveredEarnCandidate>();
  return rows.results ?? [];
}

/**
 * Recoverable, exactly-once sweep for post-migration deliveries. Delivery-time
 * points are snapshotted with the delivered status. Successful rows are
 * filtered out; a compare-and-swap keyset cursor ensures a repeatedly failing
 * early row cannot starve later work. When a pass reaches the end it wraps to
 * the beginning, so errors retry without unbounded repeated reads.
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
    eventsRepaired: 0,
    subStatusesRepaired: 0,
    errors: 0,
    cursorConflicts: 0,
  };

  for (const kind of ["order", "parent"] as const) {
    let cursor = await getBackfillCursor(db, kind);
    let candidates = await fetchBackfillCandidates(db, cursor, limit);
    if (candidates.length === 0 && (cursor.cursor_delivered_at != null || cursor.cursor_id != null)) {
      // Wrap only if this invocation still owns the cursor generation.
      const reset = await updateBackfillCursor(db, cursor, null, null, now);
      if (!reset) {
        result.cursorConflicts++;
        continue;
      }
      cursor = { ...cursor, cursor_delivered_at: null, cursor_id: null, generation: cursor.generation + 1 };
      candidates = await fetchBackfillCandidates(db, cursor, limit);
    }
    if (candidates.length === 0) continue;

    for (const row of candidates) {
      if (String(row.status ?? "") !== "delivered" || !row.user_id || row.delivered_at == null || row.loyalty_points_earned == null) continue;
      if (kind === "order") result.singlesScanned++;
      else result.parentsScanned++;
      try {
        const repaired = await repairDeliveredSideEffects(db, kind, row, now);
        if (repaired.earned) result.credited++;
        else if (Number(row.loyalty_points_earned) > 0) result.alreadyCredited++;
        else result.zeroPoints++;
        if (repaired.codRepaired) result.codRepaired++;
        if (repaired.eventRepaired) result.eventsRepaired++;
        if (repaired.subStatusesRepaired) result.subStatusesRepaired++;
      } catch {
        // Failed rows remain eligible; the cursor moves past this batch and
        // wraps later so a failed low-key row cannot block the queue.
        result.errors++;
      }
    }
    const last = candidates[candidates.length - 1];
    if (!(await updateBackfillCursor(db, cursor, Number(last.delivered_at), String(last.id), now))) {
      result.cursorConflicts++;
    }
  }
  return result;
}
