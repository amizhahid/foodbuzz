import type { Env } from "../env";

const DAY = 86_400_000;
const DHAKA = 21_600_000;

/** Environment-specific analytics boundary, never a ledger or order-history filter. */
export function reportWindow(env: Pick<Env, "REPORTING_START_BD">, days: number, now: number) {
  const value = env.REPORTING_START_BD?.trim();
  let launchAt = 0;
  if (value) {
    const date = Date.parse(`${value}:00+06:00`);
    // Round-trip to reject rolled dates (e.g. February 30) and ambiguous time zones.
    if (!Number.isFinite(date) || date <= 0 || new Date(date + DHAKA).toISOString().slice(0, 16) !== value)
      throw new Error("Invalid REPORTING_START_BD: expected YYYY-MM-DDTHH:mm in Bangladesh time");
    if (date <= now) launchAt = date;
  }
  const calendarStart = days ? Math.floor((now + DHAKA) / DAY) * DAY - DHAKA - (days - 1) * DAY : 0;
  const start = Math.max(calendarStart, launchAt);
  const prior = calendarStart - days * DAY;
  // Never compare a full period to a partial pre-launch baseline.
  const comparable = days > 0 && prior >= launchAt;
  return { start, prevStart: comparable ? prior : start, launchAt, comparable };
}
