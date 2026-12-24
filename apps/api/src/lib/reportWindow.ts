import type { Env } from "../env";
import { randomId } from "./crypto";

const DAY = 86_400_000;
const DHAKA = 21_600_000;

// Covered by admin_entity_history (0038). Events are append-only, including repeated resets.
const latest = `FROM audit_logs WHERE entity_type='report_reset' AND entity_id=?
  ORDER BY created_at DESC LIMIT 1`;

export async function reportingState(env: Env, now: number) {
  const environment = env.ENVIRONMENT || "local";
  const row = await env.DB.prepare(`SELECT id,created_at ${latest}`)
    .bind(environment).first<{id:string;created_at:number}>();
  const value = env.REPORTING_START_BD?.trim();
  let configured = 0;
  if (value) {
    configured = Date.parse(`${value}:00+06:00`);
    if (!Number.isFinite(configured) || configured <= 0 ||
        new Date(configured + DHAKA).toISOString().slice(0,16) !== value)
      throw new Error("Invalid REPORTING_START_BD: expected YYYY-MM-DDTHH:mm in Bangladesh time");
  }
  return {
    environment, revision: row?.id ?? "", scheduled: configured > now ? configured : null,
    launchAt: Math.max(row?.created_at ?? 0, configured <= now ? configured : 0),
  };
}

export async function resetStatistics(env: Env, actor: string, revision: string, now: number) {
  const environment = env.ENVIRONMENT || "local";
  const result = await env.DB.prepare(`INSERT INTO audit_logs
    (id,actor_type,actor_id,action,entity_type,entity_id,metadata_json,created_at)
    SELECT ?,'admin',?,'statistics','report_reset',?,'{}',?
    WHERE COALESCE((SELECT id ${latest}),'')=?
      AND COALESCE((SELECT created_at ${latest}),0) < ?`)
    .bind(randomId(),actor,environment,now,environment,revision,environment,now).run();
  return result.meta.changes === 1;
}

/** Never use the reporting cutoff for ledgers, support or operational queues. */
export async function reportWindow(env: Env, days: number, now: number) {
  const {launchAt} = await reportingState(env, now);
  const calendarStart = days ? Math.floor((now + DHAKA) / DAY) * DAY - DHAKA - (days - 1) * DAY : 0;
  const start = Math.max(calendarStart, launchAt);
  const prior = calendarStart - days * DAY;
  const comparable = days > 0 && prior >= launchAt;
  return { start, prevStart: comparable ? prior : start, launchAt, comparable };
}
