// Manual bKash/Nagad claim hardening helpers (pure, shared by orders + admin).
//
// Duplicate TrxID safety ultimately rests on the DB UNIQUE(method, trx_id)
// constraint on payment_claims (migration 0001) — it is global across all
// orders/customers, so one payment can never settle two orders. These
// helpers make every driver-specific unique-violation shape recognisable
// (so races between any pre-check and the insert still map to a clean 409
// instead of a 500) and give the admin verification queue a claim SLA:
// a pending claim older than CLAIM_SLA_MINUTES is overdue and surfaced.

export const CLAIM_SLA_MINUTES = 30;

/** Case-insensitive UNIQUE-constraint detection across D1/SQLite drivers. */
export function isUniqueConstraintError(e: unknown): boolean {
  if (!e) return false;
  const message =
    e instanceof Error ? e.message : typeof e === "string" ? e : String((e as { message?: unknown })?.message ?? "");
  return /unique/i.test(message);
}

/** Whole minutes a claim has been waiting; invalid/future timestamps clamp to 0. */
export function claimAgeMinutes(createdAt: unknown, now: number = Date.now()): number {
  const created = Number(createdAt ?? 0);
  if (!Number.isFinite(created) || created <= 0) return 0;
  return Math.max(0, Math.floor((now - created) / 60_000));
}

/** A pending claim breaches the SLA once its age exceeds CLAIM_SLA_MINUTES. */
export function isClaimSlaOverdue(status: unknown, createdAt: unknown, now: number = Date.now()): boolean {
  return status === "pending" && claimAgeMinutes(createdAt, now) > CLAIM_SLA_MINUTES;
}

/** Canonical TrxID form stored/compared everywhere (claim IDs are per-method). */
export function normalizeTrxId(raw: unknown): string {
  return typeof raw === "string" ? raw.trim().toUpperCase() : "";
}
