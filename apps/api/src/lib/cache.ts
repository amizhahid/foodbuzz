import type { Context } from "hono";
import type { Env } from "../env";

/**
 * Best-effort invalidation for the public edge-cached reads
 * (/v1/restaurants, /v1/restaurants/:id/menu, /v1/discovery/home,
 * /v1/categories). Called after merchandising mutations (global
 * category create/rename/deactivate, placements, collections) so
 * renames/deactivations propagate immediately instead of waiting
 * for the short max-age TTL. Cache-API deletes are free on Workers
 * Free and scoped to this zone; failures are ignored (TTL backstop).
 */
export async function purgePublicCaches(c: Context<{ Bindings: Env }>): Promise<void> {
  try {
    const cache = (caches as unknown as { default?: Cache }).default;
    if (!cache) return;
    const origin = new URL(c.req.url).origin;
    const urls = [
      `${origin}/v1/categories`,
      `${origin}/v1/discovery/home`,
      `${origin}/v1/restaurants`,
    ];
    const rests = await c.env.DB.prepare("SELECT id FROM restaurants").all<{ id: string }>();
    for (const r of rests.results ?? []) {
      urls.push(`${origin}/v1/restaurants/${r.id}/menu`);
    }
    await Promise.all(urls.map((u) => cache.delete(new Request(u)).catch(() => false)));
  } catch {
    // Cache API unavailable (e.g. some local runtimes): TTL still bounds staleness.
  }
}
