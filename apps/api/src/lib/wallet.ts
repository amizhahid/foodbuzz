import { randomId } from "./crypto";

/**
 * FoodBuzz Wallet ledger core.
 *
 * Money model (integer poisha everywhere, derived balances):
 * - Credits increase available: refund_credit, reversal, release,
 *   manual_adjustment (signed).
 * - Reservations decrease available and increase reserved-outstanding:
 *   available -= amount, reservedOutstanding += amount.
 * - Debits consume a reservation (reservedOutstanding -= amount,
 *   available unchanged — funds already left available at reservation).
 * Released reservations return funds: reservedOutstanding -= amount,
 * available += amount.
 * So: available = SUM(effects), where effects are
 *   refund_credit/reversal/release: +amount
 *   manual_adjustment: amount (signed)
 *   reservation: -amount
 *   debit: 0
 * and reservedOutstanding = SUM(reservations) - SUM(debits) - SUM(releases)
 * (debit/release amounts always equal their reservation amount).
 *
 * Every mutation is a ledger INSERT guarded by the
 * (user_id, kind, source_key) unique index where a source key exists, or
 * by a single conditional INSERT...SELECT against the derived balance for
 * reservations/negative adjustments — atomic overspend protection with no
 * stored counters to drift. Ledger rows are never updated or deleted;
 * corrections are compensating entries.
 */

export const WALLET_RESERVATION_TTL_MS = 30 * 60_000;

export const WALLET_EFFECT_SQL = `CASE
  WHEN kind IN ('refund_credit', 'reversal', 'release') THEN amount_poisha
  WHEN kind = 'manual_adjustment' THEN amount_poisha
  WHEN kind = 'reservation' THEN -amount_poisha
  ELSE 0
END`;

export interface WalletBalances {
  availablePoisha: number;
  reservedPoisha: number;
}

export async function walletBalances(db: D1Database, userId: string): Promise<WalletBalances> {
  const row = await db.prepare(
    `SELECT
       COALESCE(SUM(${WALLET_EFFECT_SQL}), 0) AS available,
       COALESCE(SUM(CASE WHEN kind = 'reservation' THEN amount_poisha
                         WHEN kind IN ('debit', 'release') THEN -amount_poisha
                         ELSE 0 END), 0) AS reserved
     FROM wallet_ledger WHERE user_id = ?`,
  ).bind(userId).first<{ available: number; reserved: number }>();
  return {
    availablePoisha: row?.available ?? 0,
    reservedPoisha: row?.reserved ?? 0,
  };
}

export async function ensureWalletAccount(db: D1Database, userId: string): Promise<void> {
  const now = Date.now();
  await db.prepare(
    "INSERT OR IGNORE INTO wallet_accounts (user_id, created_at, updated_at) VALUES (?, ?, ?)",
  ).bind(userId, now, now).run();
}

export interface WalletEntryInput {
  kind: "refund_credit" | "manual_adjustment" | "reversal";
  amountPoisha: number;
  /** Exactly-once key within (user, kind); null disables dedupe (never persisted as null in practice). */
  sourceKey: string;
  orderId?: string | null;
  parentOrderId?: string | null;
  refundId?: string | null;
  adminId?: string | null;
  reason?: string | null;
}

/** Prepared INSERT OR IGNORE for a credit-type entry (batch-safe, exactly-once by source_key). */
export function creditEntryStatement(db: D1Database, userId: string, entry: WalletEntryInput): D1PreparedStatement {
  return db.prepare(
    `INSERT OR IGNORE INTO wallet_ledger
       (id, user_id, kind, amount_poisha, source_key, order_id, parent_order_id, refund_id, admin_id, reason, idempotency_key, created_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
  ).bind(
    randomId(), userId, entry.kind, entry.amountPoisha, entry.sourceKey,
    entry.orderId ?? null, entry.parentOrderId ?? null, entry.refundId ?? null,
    entry.adminId ?? null, entry.reason ?? null, entry.sourceKey, Date.now(),
  );
}

/** Credits exactly once per sourceKey. Returns whether this call applied it. */
export async function creditWalletEntry(
  db: D1Database,
  userId: string,
  entry: WalletEntryInput,
): Promise<{ applied: boolean; entryId: string | null }> {
  await ensureWalletAccount(db, userId);
  const res = await creditEntryStatement(db, userId, entry).run();
  if ((res.meta?.changes ?? 0) > 0) return { applied: true, entryId: null };
  const existing = await db.prepare(
    "SELECT id FROM wallet_ledger WHERE user_id = ? AND kind = ? AND source_key = ?",
  ).bind(userId, entry.kind, entry.sourceKey).first<{ id: string }>();
  return { applied: false, entryId: existing?.id ?? null };
}

/** Prepared release INSERT (exactly-once per reservation via source_key). */
export function releaseStatement(
  db: D1Database,
  userId: string,
  reservationId: string,
  amountPoisha: number,
  reason: string,
): D1PreparedStatement {
  return db.prepare(
    `INSERT OR IGNORE INTO wallet_ledger
       (id, user_id, kind, amount_poisha, source_key, reservation_id, reason, created_at)
     VALUES (?, ?, 'release', ?, ?, ?, ?, ?)`,
  ).bind(randomId(), userId, amountPoisha, `release:${reservationId}`, reservationId, reason, Date.now());
}

/** Releases a reservation exactly once (no-op if already debited/released). */
export async function releaseReservation(
  db: D1Database,
  userId: string,
  reservationId: string,
  reason: string = "Reservation released",
): Promise<boolean> {
  const settled = await db.prepare(
    "SELECT id FROM wallet_ledger WHERE user_id = ? AND reservation_id = ? AND kind IN ('debit', 'release') LIMIT 1",
  ).bind(userId, reservationId).first<{ id: string }>();
  if (settled) return false;
  const row = await db.prepare("SELECT amount_poisha FROM wallet_ledger WHERE id = ? AND user_id = ?")
    .bind(reservationId, userId).first<{ amount_poisha: number }>();
  if (!row) return false;
  const res = await releaseStatement(db, userId, reservationId, row.amount_poisha, reason).run();
  return (res.meta?.changes ?? 0) > 0;
}

/** Releases reservations older than the TTL that were never debited/released. */
export async function expireStaleReservations(db: D1Database, userId: string): Promise<number> {
  const cutoff = Date.now() - WALLET_RESERVATION_TTL_MS;
  const rows = await db.prepare(
    `SELECT r.id, r.amount_poisha FROM wallet_ledger r
     WHERE r.user_id = ? AND r.kind = 'reservation' AND r.created_at < ?
       AND NOT EXISTS (SELECT 1 FROM wallet_ledger s WHERE s.reservation_id = r.id AND s.kind IN ('debit', 'release'))`,
  ).bind(userId, cutoff).all<{ id: string; amount_poisha: number }>();
  let released = 0;
  for (const r of rows.results ?? []) {
    const res = await releaseStatement(db, userId, r.id, r.amount_poisha, "Reservation expired").run();
    if ((res.meta?.changes ?? 0) > 0) released++;
  }
  return released;
}

export type ReserveResult =
  | { ok: true; reservationId: string; alreadyExisted: boolean }
  | { ok: false; status: number; error: string };

/**
 * Atomically reserves funds iff derived available >= amount (single
 * conditional INSERT...SELECT — concurrent spenders serialize on the
 * write and can never overspend). Same source_key replays the existing
 * reservation instead of reserving twice.
 */
export async function reserveWalletFunds(
  db: D1Database,
  userId: string,
  amountPoisha: number,
  links: { orderId?: string | null; parentOrderId?: string | null; idempotencyKey?: string | null },
): Promise<ReserveResult> {
  if (!Number.isInteger(amountPoisha) || amountPoisha <= 0) {
    return { ok: false, status: 400, error: "valid_wallet_amount_required" };
  }
  await expireStaleReservations(db, userId);
  await ensureWalletAccount(db, userId);
  const sourceKey = links.idempotencyKey ? `wallet-reservation:${links.idempotencyKey}` : null;
  const insertStmt = db.prepare(
    `INSERT INTO wallet_ledger
       (id, user_id, kind, amount_poisha, source_key, order_id, parent_order_id, idempotency_key, created_at)
     SELECT ?, ?, 'reservation', ?, ?, ?, ?, ?, ?
     WHERE (SELECT COALESCE(SUM(${WALLET_EFFECT_SQL}), 0) FROM wallet_ledger WHERE user_id = ?) >= ?`,
  ).bind(
    // Order links stay NULL at reservation time: the order row does not
    // exist yet (FK), and the debit entry written with the placement
    // batch carries the order/parent references.
    randomId(), userId, amountPoisha, sourceKey,
    null, null, links.idempotencyKey ?? null, Date.now(),
    userId, amountPoisha,
  );
  try {
    const res = await insertStmt.run();
    if ((res.meta?.changes ?? 0) > 0) {
      const row = await db.prepare(
        "SELECT id FROM wallet_ledger WHERE user_id = ? AND kind = 'reservation' AND source_key = ?",
      ).bind(userId, sourceKey).first<{ id: string }>();
      return { ok: true, reservationId: row!.id, alreadyExisted: false };
    }
  } catch (e) {
    // Unique source_key conflict: fall through to the existing-reservation
    // load. Other errors also land here; log the cause (no payload/PII).
    console.error("wallet reserve insert failed", e instanceof Error ? e.message : String(e));
  }
  if (sourceKey) {
    const existing = await db.prepare(
      `SELECT r.id, r.amount_poisha,
              EXISTS (SELECT 1 FROM wallet_ledger d WHERE d.user_id = r.user_id AND d.reservation_id = r.id AND d.kind = 'debit') AS has_debit,
              EXISTS (SELECT 1 FROM wallet_ledger x WHERE x.user_id = r.user_id AND x.reservation_id = r.id AND x.kind = 'release') AS has_release
       FROM wallet_ledger r
       WHERE r.user_id = ? AND r.kind = 'reservation' AND r.source_key = ?`,
    ).bind(userId, sourceKey).first<{
      id: string;
      amount_poisha: number;
      has_debit: number | boolean;
      has_release: number | boolean;
    }>();
    if (existing) {
      if (existing.amount_poisha !== amountPoisha) {
        return { ok: false, status: 409, error: "wallet_reservation_conflict" };
      }
      if (Boolean(existing.has_release)) {
        // A released hold is terminal. Replaying its source key must never
        // turn the historical reservation into a new debit.
        return { ok: false, status: 409, error: "wallet_reservation_expired" };
      }
      if (Boolean(existing.has_debit)) {
        return { ok: false, status: 409, error: "wallet_reservation_consumed" };
      }
      return { ok: true, reservationId: existing.id, alreadyExisted: true };
    }
  }
  return { ok: false, status: 409, error: "insufficient_wallet_balance" };
}

/** Prepared debit INSERT for batch inclusion (exactly-once per reservation). */
export function debitStatement(
  db: D1Database,
  userId: string,
  reservationId: string,
  amountPoisha: number,
  links: { orderId?: string | null; parentOrderId?: string | null },
): D1PreparedStatement {
  return db.prepare(
    `INSERT OR IGNORE INTO wallet_ledger
       (id, user_id, kind, amount_poisha, source_key, order_id, parent_order_id, reservation_id, created_at)
     VALUES (?, ?, 'debit', ?, ?, ?, ?, ?, ?)`,
  ).bind(
    randomId(), userId, amountPoisha, `debit:${reservationId}`,
    links.orderId ?? null, links.parentOrderId ?? null, reservationId, Date.now(),
  );
}

export interface ManualAdjustmentInput {
  amountPoisha: number;
  reason: string;
  idempotencyKey: string;
}

/** Pure validation for admin manual adjustments (unit-testable). */
export function validateManualAdjustment(input: ManualAdjustmentInput): string | null {
  if (!Number.isInteger(input.amountPoisha) || input.amountPoisha === 0) {
    return "valid_adjustment_amount_required";
  }
  if (Math.abs(input.amountPoisha) > 10_000_000) {
    return "adjustment_amount_too_large";
  }
  const reason = input.reason?.trim() ?? "";
  if (reason.length < 3 || reason.length > 200) {
    return "adjustment_reason_required";
  }
  if (!input.idempotencyKey || input.idempotencyKey.length < 8 || input.idempotencyKey.length > 128) {
    return "valid_idempotency_key_required";
  }
  return null;
}

/**
 * Applies an admin manual adjustment exactly once per idempotency key.
 * Negative adjustments are guarded atomically against the derived
 * balance (single conditional INSERT...SELECT), so an adjustment can
 * never drive available negative or race a concurrent spend.
 */
export async function applyManualAdjustment(
  db: D1Database,
  adminId: string,
  userId: string,
  input: ManualAdjustmentInput,
): Promise<{ ok: true; entryId: string; replayed: boolean } | { ok: false; status: number; error: string }> {
  const invalid = validateManualAdjustment(input);
  if (invalid) return { ok: false, status: 400, error: invalid };
  await expireStaleReservations(db, userId);
  await ensureWalletAccount(db, userId);
  const entryId = randomId();
  const sourceKey = `adjustment:${input.idempotencyKey}`;
  try {
    const res = await db.prepare(
      `INSERT INTO wallet_ledger
         (id, user_id, kind, amount_poisha, source_key, admin_id, reason, idempotency_key, created_at)
       SELECT ?, ?, 'manual_adjustment', ?, ?, ?, ?, ?, ?
       WHERE (SELECT COALESCE(SUM(${WALLET_EFFECT_SQL}), 0) FROM wallet_ledger WHERE user_id = ?) + ? >= 0`,
    ).bind(
      entryId, userId, input.amountPoisha, sourceKey, adminId, input.reason.trim(), input.idempotencyKey, Date.now(),
      userId, input.amountPoisha,
    ).run();
    if ((res.meta?.changes ?? 0) > 0) return { ok: true, entryId, replayed: false };
  } catch {
    // fall through to existing-entry load
  }
  const existing = await db.prepare(
    "SELECT id, amount_poisha FROM wallet_ledger WHERE user_id = ? AND kind = 'manual_adjustment' AND source_key = ?",
  ).bind(userId, sourceKey).first<{ id: string; amount_poisha: number }>();
  if (existing) {
    if (existing.amount_poisha !== input.amountPoisha) {
      return { ok: false, status: 409, error: "wallet_adjustment_conflict" };
    }
    return { ok: true, entryId: existing.id, replayed: true };
  }
  return { ok: false, status: 409, error: "insufficient_wallet_balance" };
}

/** Total debited from wallet for one order (0 when not wallet-paid). */
export async function debitAmountForOrder(db: D1Database, orderId: string): Promise<number> {
  const row = await db.prepare(
    "SELECT COALESCE(SUM(amount_poisha), 0) AS s FROM wallet_ledger WHERE order_id = ? AND kind = 'debit'",
  ).bind(orderId).first<{ s: number }>();
  return row?.s ?? 0;
}

/** Total debited from wallet for a parent order. */
export async function debitAmountForParent(db: D1Database, parentId: string): Promise<number> {
  const row = await db.prepare(
    "SELECT COALESCE(SUM(amount_poisha), 0) AS s FROM wallet_ledger WHERE parent_order_id = ? AND kind = 'debit'",
  ).bind(parentId).first<{ s: number }>();
  return row?.s ?? 0;
}

/**
 * Parent recompute hook (orders.ts recomputeParentTotals): when a vendor
 * rejection/admin sub-cancel drops a wallet-paid parent's total, reverses
 * the over-debited delta back to the wallet exactly once per resulting
 * total (source_key includes the new total, so repeated recomputes at
 * the same total conflict-skip, and further drops reverse further).
 */
export async function reverseParentWalletOverpayment(
  db: D1Database,
  parent: { id: string; user_id: string },
  newTotalPoisha: number,
): Promise<void> {
  const [debited, reversedRow] = await Promise.all([
    debitAmountForParent(db, parent.id),
    db.prepare(
      "SELECT COALESCE(SUM(amount_poisha), 0) AS s FROM wallet_ledger WHERE parent_order_id = ? AND kind = 'reversal'",
    ).bind(parent.id).first<{ s: number }>(),
  ]);
  const alreadyReversed = reversedRow?.s ?? 0;
  const due = debited - newTotalPoisha - alreadyReversed;
  if (due <= 0) return;
  await ensureWalletAccount(db, parent.user_id);
  await creditEntryStatement(db, parent.user_id, {
    kind: "reversal",
    amountPoisha: due,
    sourceKey: `wallet-reversal:parent:${parent.id}:${newTotalPoisha}`,
    parentOrderId: parent.id,
  }).run();
}
