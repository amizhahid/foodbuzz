import type { Env } from "../env";

/**
 * Live rider location lives in a Durable Object per order (ephemeral, latest ping only).
 * This keeps GPS writes out of D1 (free-tier write budget) and lets us upgrade to
 * WebSocket push later without changing callers. Customer reads poll it for now.
 */
export interface TrackingLocation {
  lat: number;
  lng: number;
  updatedAt: number;
  clientTs?: number;
  riderId: string | null;
}

export class OrderTracker {
  constructor(
    private readonly ctx: DurableObjectState,
    private readonly env: Env,
  ) {}

  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    if (url.pathname === "/location" && request.method === "POST") {
      const loc = (await request.json()) as TrackingLocation;
      const existing = await this.ctx.storage.get<TrackingLocation>("latest");
      if (
        existing &&
        typeof loc.clientTs === "number" &&
        typeof existing.clientTs === "number" &&
        loc.clientTs < existing.clientTs
      ) {
        // Out-of-order/stale fix (queued retry, second device): keep latest.
        return Response.json({ ok: true, ignored: "stale" });
      }
      await this.ctx.storage.put("latest", loc);
      return Response.json({ ok: true });
    }
    if (url.pathname === "/location" && request.method === "GET") {
      const loc = await this.ctx.storage.get<TrackingLocation>("latest");
      return Response.json(loc ?? { available: false });
    }
    return new Response("not found", { status: 404 });
  }
}

function trackerStub(env: Env, orderId: string): DurableObjectStub {
  const id = env.TRACKING.idFromName(orderId);
  return env.TRACKING.get(id);
}

export async function putOrderLocation(
  env: Env,
  orderId: string,
  loc: TrackingLocation,
): Promise<void> {
  try {
    await trackerStub(env, orderId).fetch("http://tracker/location", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(loc),
    });
  } catch (e) {
    // Tracking is best-effort ephemeral state: a DO failure must never
    // fail the rider's location POST (its D1 availability write already
    // succeeded) or surface as a 500. Log without payload/location data.
    console.error("tracking put failed", e instanceof Error ? e.message : String(e));
  }
}

export async function getOrderLocation(
  env: Env,
  orderId: string,
): Promise<TrackingLocation | null> {
  try {
    const res = await trackerStub(env, orderId).fetch("http://tracker/location");
    if (!res.ok) return null;
    const data = (await res.json()) as TrackingLocation & { available?: boolean };
    if (data.available === false || typeof data.lat !== "number") return null;
    return data;
  } catch (e) {
    // Degrade to "not available" instead of 500 (e.g. if the TRACKING
    // binding/class is ever missing in an environment again).
    console.error("tracking get failed", e instanceof Error ? e.message : String(e));
    return null;
  }
}
