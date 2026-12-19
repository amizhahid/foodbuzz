// Partner Busy Mode (rush-hour prep-time override) — pure helpers.
//
// A restaurant in busy mode has busy_until (epoch ms) in the future. While
// busy, its customer-facing ETA rises by busy_boost_minutes (default +15)
// and partner accepts add the same boost to prep_time_min. Expiry is lazy:
// once now >= busy_until the restaurant is automatically back to normal —
// no cron/write-back needed and is_open/eta_minutes are never mutated.

export const BUSY_BOOST_MINUTES = 15;
export const BUSY_MIN_DURATION_MINUTES = 5;
export const BUSY_MAX_DURATION_MINUTES = 240;
export const BUSY_MAX_BOOST_MINUTES = 60;

export interface BusyFields {
  eta_minutes?: number | null;
  busy_until?: number | null;
  busy_boost_minutes?: number | null;
}

export function isBusy(row: BusyFields | null | undefined, now: number = Date.now()): boolean {
  return !!row && typeof row.busy_until === "number" && row.busy_until > now;
}

/** Boost minutes to apply right now (0 when not busy). Invalid stored boosts fall back to +15. */
export function busyBoostMinutes(row: BusyFields | null | undefined, now: number = Date.now()): number {
  if (!isBusy(row, now)) return 0;
  const boost = row?.busy_boost_minutes;
  if (typeof boost === "number" && Number.isInteger(boost) && boost >= 1 && boost <= BUSY_MAX_BOOST_MINUTES) {
    return boost;
  }
  return BUSY_BOOST_MINUTES;
}

export function busyRemainingMinutes(row: BusyFields | null | undefined, now: number = Date.now()): number {
  if (!isBusy(row, now)) return 0;
  return Math.max(1, Math.ceil(((row?.busy_until as number) - now) / 60_000));
}

/** Customer-facing ETA: stored eta_minutes plus the busy boost while busy. Null stays null. */
export function effectiveEtaMinutes(row: BusyFields | null | undefined, now: number = Date.now()): number | null {
  if (!row || row.eta_minutes == null) return null;
  return row.eta_minutes + busyBoostMinutes(row, now);
}

/** Partner accept prep time with the busy boost applied server-side (idempotent replays never reach this). */
export function prepTimeWithBusyBoost(prepTimeMin: number, row: BusyFields | null | undefined, now: number = Date.now()): number {
  return prepTimeMin + busyBoostMinutes(row, now);
}

/**
 * Validate a busy-mode request body.
 * Returns { durationMinutes, boostMinutes } to enable, { clear: true } to
 * disable, or { error } for invalid input. Duration defaults to 60 min and
 * boost to +15 min; both are bounded integers.
 */
export function parseBusyModeBody(body: Record<string, unknown>): { durationMinutes: number; boostMinutes: number } | { clear: true } | { error: string } {
  if (body.enabled === false) return { clear: true };
  const duration = body.durationMinutes ?? 60;
  if (!Number.isInteger(duration) || (duration as number) < BUSY_MIN_DURATION_MINUTES || (duration as number) > BUSY_MAX_DURATION_MINUTES) {
    return { error: "valid_busy_duration_required" };
  }
  const boost = body.boostMinutes ?? BUSY_BOOST_MINUTES;
  if (!Number.isInteger(boost) || (boost as number) < 1 || (boost as number) > BUSY_MAX_BOOST_MINUTES) {
    return { error: "valid_busy_boost_required" };
  }
  return { durationMinutes: duration as number, boostMinutes: boost as number };
}
