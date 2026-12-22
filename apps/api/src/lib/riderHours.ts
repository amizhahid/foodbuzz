export async function onlineMinutes(db: D1Database, start: number, end: number, riderId?: string) {
  const rows = await db.prepare(`
    WITH shifts AS (
      SELECT rider_id, is_online, created_at,
        LEAD(created_at,1,?) OVER (PARTITION BY rider_id ORDER BY created_at,rowid) AS until_ms
      FROM rider_online_events e WHERE created_at < ?
        ${riderId ? "AND rider_id=?" : ""}
        AND (created_at >= ? OR rowid = (
          SELECT rowid FROM rider_online_events WHERE rider_id=e.rider_id AND created_at < ?
          ORDER BY created_at DESC,rowid DESC LIMIT 1))
    )
    SELECT rider_id, ROUND(SUM(until_ms - MAX(created_at,?))/60000.0) AS minutes
    FROM shifts WHERE is_online=1 GROUP BY rider_id
  `).bind(end, end, ...(riderId ? [riderId] : []), start, start, start)
    .all<{ rider_id: string; minutes: number }>();
  return new Map(rows.results.map(r => [r.rider_id, r.minutes]));
}
