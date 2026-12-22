import type { Env } from "../env";
import { awaitingRestaurant, getOrderRoutingConfig } from "./orderRouting";
import { randomId } from "./crypto";
import { haversineKm } from "./pricing";
import { eventStatement } from "./orderStatus";
import { pushInBackground, sendPushToAdmins, sendPushToUser } from "./push";

/**
 * Hybrid automatic rider assignment engine.
 *
 * One active offer per order at a time (partial unique index). Offers are
 * created when a restaurant accepts a platform order, ranked by pickup
 * distance → workload → GPS freshness, and advance on decline/expiry with
 * a bounded retry policy. Acceptance is conditional-update based, so
 * concurrent accepts cannot double-assign. Expiry is lazy (no cron on
 * Workers free): every touchpoint expires stale offers before acting.
 * Manual admin assignment (assign-rider, auto-dispatch) remains available
 * and always wins over a pending offer (which it cancels).
 */

export interface AssignmentConfig {
  enabled: boolean;
  timeoutSec: number;
  maxDistanceKm: number;
  maxRetries: number;
}

export const ASSIGNMENT_DEFAULTS: AssignmentConfig = {
  enabled: true,
  timeoutSec: 30,
  maxDistanceKm: 25,
  maxRetries: 3,
};

export const GPS_FRESH_MS = 120_000;

/** Structured assignment logs (Workers logs; no metrics infra on free tier). */
function alog(event: string, fields: Record<string, unknown>): void {
  try {
    console.log(JSON.stringify({ event, ...fields }));
  } catch {
    console.log(event);
  }
}

function envName(env: Env): string {
  const raw = (env.ENVIRONMENT ?? "local").trim();
  return ["staging", "production", "local"].includes(raw) ? raw : "local";
}

function clampInt(v: unknown, min: number, max: number, fallback: number): number {
  return typeof v === "number" && Number.isFinite(v) ? Math.min(max, Math.max(min, Math.round(v))) : fallback;
}
function clampNum(v: unknown, min: number, max: number, fallback: number): number {
  return typeof v === "number" && Number.isFinite(v) ? Math.min(max, Math.max(min, v)) : fallback;
}

async function publishedAssignment(db: D1Database, env: Env): Promise<AssignmentConfig> {
  try {
    const row = await db
      .prepare(
        "SELECT v.config_json FROM remote_config_current cur JOIN remote_config_versions v ON v.environment = cur.environment AND v.version = cur.version WHERE cur.environment = ?",
      )
      .bind(envName(env))
      .first<{ config_json: string }>();
    if (!row) return { ...ASSIGNMENT_DEFAULTS };
    const cfg = JSON.parse(row.config_json) as Record<string, unknown>;
    const a = (cfg.assignment ?? {}) as Record<string, unknown>;
    return {
      enabled: a.enabled !== false,
      timeoutSec: clampInt(a.timeoutSec, 10, 300, ASSIGNMENT_DEFAULTS.timeoutSec),
      maxDistanceKm: clampNum(a.maxDistanceKm, 1, 100, ASSIGNMENT_DEFAULTS.maxDistanceKm),
      maxRetries: clampInt(a.maxRetries, 0, 10, ASSIGNMENT_DEFAULTS.maxRetries),
    };
  } catch {
    return { ...ASSIGNMENT_DEFAULTS };
  }
}

export async function getAssignmentConfig(db: D1Database, env: Env): Promise<AssignmentConfig> {
  const [policy,settings] = await Promise.all([publishedAssignment(db,env),getOrderRoutingConfig(db,env)]);
  return {
    enabled:policy.enabled && !settings.assignmentPaused,
    timeoutSec:settings.offerTimeoutSec??policy.timeoutSec,
    maxRetries:settings.offerRetries??policy.maxRetries,
    maxDistanceKm:settings.offerDistanceKm??policy.maxDistanceKm,
  };
}

type PushCtx = { executionCtx?: { waitUntil: (p: Promise<unknown>) => void } } | undefined;

interface OfferRow {
  id: string;
  order_id: string | null;
  parent_order_id?: string | null;
  rider_id: string;
  status: string;
  offered_at: number;
  expires_at: number;
  responded_at: number | null;
  created_at: number;
  updated_at: number;
}

interface Candidate {
  id: string;
  user_id: string;
  display_name: string | null;
  distanceKm: number;
  workload: number;
  lastSeenAt: number | null;
}

type TargetKind = "order" | "parent";

interface DeliveryTarget {
  kind: TargetKind;
  id: string;
  anchorOrderId: string;
  orderCode: string;
  status: string;
  deliveryType: string;
  riderId: string | null;
  userId: string;
  firstLat: number | null;
  firstLng: number | null;
  firstName: string;
}

function offerColumn(kind: TargetKind): string {
  return kind === "parent" ? "parent_order_id" : "order_id";
}

async function loadTarget(db: D1Database, id: string): Promise<DeliveryTarget | null> {
  const toParentTarget = async (parent: Record<string, unknown>): Promise<DeliveryTarget> => {
    const first = await db
      .prepare(
        `SELECT o.id AS sub_id, r.name AS r_name, r.lat AS r_lat, r.lng AS r_lng
         FROM orders o JOIN restaurants r ON r.id = o.restaurant_id
         WHERE o.parent_order_id = ?
         ORDER BY CASE WHEN o.status IN ('rejected','cancelled') THEN 1 ELSE 0 END, o.pickup_sequence ASC, o.placed_at ASC LIMIT 1`,
      )
      .bind(parent.id as string)
      .first<{ sub_id: string; r_name: string; r_lat: number | null; r_lng: number | null }>();
    return {
      kind: "parent",
      id: parent.id as string,
      anchorOrderId: first?.sub_id ?? (parent.id as string),
      orderCode: parent.order_code as string,
      status: parent.status as string,
      deliveryType: "platform",
      riderId: (parent.rider_id as string | null) ?? null,
      userId: parent.user_id as string,
      firstLat: first?.r_lat ?? null,
      firstLng: first?.r_lng ?? null,
      firstName: first?.r_name ?? "store",
    };
  };
  const parent = await db
    .prepare("SELECT * FROM parent_orders WHERE id = ?")
    .bind(id)
    .first<Record<string, unknown>>();
  if (parent) return toParentTarget(parent);
  const order = await db
    .prepare(
      "SELECT o.id, o.order_code, o.status, o.delivery_type, o.rider_id, o.user_id, o.parent_order_id, r.lat AS r_lat, r.lng AS r_lng, r.name AS r_name FROM orders o JOIN restaurants r ON r.id = o.restaurant_id WHERE o.id = ?",
    )
    .bind(id)
    .first<Record<string, unknown>>();
  if (!order) return null;
  // A sub-order id must always resolve to its PARENT delivery target
  // (one rider per parent). Without this, callers passing a sub id (admin
  // panels list subs individually) created/accepted offers against the sub,
  // stranding the rider with a sub-only assignment the parent flow rejects.
  const subParentId = order.parent_order_id as string | null;
  if (subParentId) {
    const subParent = await db
      .prepare("SELECT * FROM parent_orders WHERE id = ?")
      .bind(subParentId)
      .first<Record<string, unknown>>();
    if (subParent) return toParentTarget(subParent);
  }
  return {
    kind: "order",
    id: order.id as string,
    anchorOrderId: order.id as string,
    orderCode: order.order_code as string,
    status: order.status as string,
    deliveryType: order.delivery_type as string,
    riderId: (order.rider_id as string | null) ?? null,
    userId: order.user_id as string,
    firstLat: (order.r_lat as number | null) ?? null,
    firstLng: (order.r_lng as number | null) ?? null,
    firstName: order.r_name as string,
  };
}

export async function expireStaleOffer(db: D1Database, orderId: string, now = Date.now()): Promise<boolean> {
  const target = await loadTarget(db, orderId);
  if (!target) return false;
  const col = offerColumn(target.kind);
  const res = await db
    .prepare(
      `UPDATE rider_assignment_offers SET status = 'expired', responded_at = ?, updated_at = ? WHERE ${col} = ? AND status = 'offered' AND expires_at <= ?`,
    )
    .bind(now, now, target.id, now)
    .run();
  return (res.meta?.changes ?? 0) > 0;
}

async function rankCandidates(
  db: D1Database,
  target: DeliveryTarget,
  restaurantLat: number | null,
  restaurantLng: number | null,
  cfg: AssignmentConfig,
  excludeRiderIds: Set<string>,
  now: number,
): Promise<Candidate[]> {
  const rows = await db
    .prepare(
      `SELECT rd.id, rd.user_id, rd.current_lat, rd.current_lng, rd.last_seen_at, u.display_name,
        (SELECT COUNT(*) FROM orders o2 WHERE o2.rider_id = rd.id AND o2.status IN ('accepted','preparing','ready','picked_up','on_the_way'))
         + (SELECT COUNT(*) FROM parent_orders p2 WHERE p2.rider_id = rd.id AND p2.status IN ('accepted','preparing','ready','picked_up','on_the_way')) AS workload
       FROM riders rd JOIN users u ON u.id = rd.user_id
       WHERE rd.is_verified = 1 AND rd.is_active = 1 AND rd.is_online = 1 AND u.is_active = 1
         AND NOT EXISTS (SELECT 1 FROM rider_cod_paused WHERE id=rd.id AND
           (SELECT COALESCE(tender_type,payment_method) FROM ${target.kind==="parent"?"parent_orders":"orders"} WHERE id=?)='cod')
         AND rd.current_lat IS NOT NULL AND rd.current_lng IS NOT NULL
         AND rd.last_seen_at IS NOT NULL AND rd.last_seen_at >= ?
         AND NOT EXISTS (SELECT 1 FROM orders o3 WHERE o3.rider_id = rd.id AND o3.status IN ('picked_up','on_the_way'))
         AND NOT EXISTS (SELECT 1 FROM parent_orders p3 WHERE p3.rider_id = rd.id AND p3.status IN ('picked_up','on_the_way'))`,
    )
    .bind(target.id, now - GPS_FRESH_MS)
    .all<{ id: string; user_id: string; display_name: string | null; current_lat: number; current_lng: number; last_seen_at: number | null; workload: number }>();
  const out: Candidate[] = [];
  for (const r of rows.results ?? []) {
    if (excludeRiderIds.has(r.id)) continue;
    const distanceKm =
      restaurantLat != null && restaurantLng != null
        ? haversineKm({ lat: restaurantLat, lng: restaurantLng }, { lat: r.current_lat, lng: r.current_lng })
        : 0;
    if (distanceKm > cfg.maxDistanceKm) continue;
    out.push({ id: r.id, user_id: r.user_id, display_name: r.display_name, distanceKm, workload: r.workload ?? 0, lastSeenAt: r.last_seen_at });
  }
  out.sort((a, b) => a.distanceKm - b.distanceKm || a.workload - b.workload || (b.lastSeenAt ?? 0) - (a.lastSeenAt ?? 0));
  return out;
}

export interface CreateOfferResult {
  status: "offered" | "assigned" | "waiting" | "exhausted" | "disabled" | "not_ready" | "not_platform" | "not_found";
  offer?: OfferRow;
}

export async function createNextOffer(
  db: D1Database,
  env: Env,
  ctx: PushCtx,
  requestedId: string,
  opts?: { force?: boolean; allowPlaced?: boolean },
): Promise<CreateOfferResult> {
  const cfg = await getAssignmentConfig(db, env);
  const target = await loadTarget(db, requestedId);
  if (!target) return { status: "not_found" };
  // Every offer lookup, insert and notification must address the same
  // delivery, even when the operator selected an individual kitchen.
  const orderId = target.id;
  const order = {
    order_code: target.orderCode,
    r_name: target.firstName,
  };
  if (target.deliveryType !== "platform") return { status: "not_platform" };
  if (target.riderId) {
    await cancelActiveOffer(db, env, ctx, orderId);
    return { status: "assigned" };
  }
  if (["delivered", "cancelled", "rejected"].includes(target.status)) return { status: "not_ready" };
  if (await awaitingRestaurant(db, target.id)) return { status: "not_ready" };
  const col = offerColumn(target.kind);
  if (!opts?.force && !cfg.enabled) return { status: "disabled" };

  const now = Date.now();
  await expireStaleOffer(db, orderId, now);
  const existing = await db
    .prepare(`SELECT * FROM rider_assignment_offers WHERE ${col} = ? AND status = 'offered' LIMIT 1`)
    .bind(orderId)
    .first<OfferRow>();
  if (existing) return { status: "offered", offer: existing };

  const retryRow = await db
    .prepare("SELECT MAX(created_at) AS m FROM order_events WHERE order_id = ? AND note LIKE 'assignment_retry%'")
    .bind(target.anchorOrderId)
    .first<{ m: number | null }>();
  const chainStart = retryRow?.m ?? 0;
  async function recordFailure(type: string, note: string) {
    await db.prepare(`INSERT INTO order_routing_events(id,order_id,event_type,actor_type,note,created_at)
      SELECT ?||order_id,order_id,?,'system',?,? FROM order_routing_state WHERE order_id=? OR parent_order_id=?
      ON CONFLICT(id) DO NOTHING`).bind(`${type}:${chainStart}:`,type,note,now,orderId,orderId).run();
  }
  const countRow = await db
    .prepare(`SELECT COUNT(*) AS n FROM rider_assignment_offers WHERE ${col} = ? AND created_at > ?`)
    .bind(orderId, chainStart)
    .first<{ n: number }>();
  if (!opts?.force && (countRow?.n ?? 0) >= cfg.maxRetries) {
    await recordFailure("assignment_exhausted",`Automatic offer limit reached (${cfg.maxRetries})`);
    pushInBackground(ctx ?? {},
      sendPushToAdmins(db, env, "No rider assigned", `Order ${String(order.order_code)} exhausted automatic offers`, { orderId, type: "assignment_exhausted" }),
    );
    alog("assignment_exhausted", { orderId, offersTried: countRow?.n ?? 0 });
    return { status: "exhausted" };
  }

  const excludedRows = await db
    .prepare(
      `SELECT rider_id FROM rider_assignment_offers WHERE ${col} = ? AND created_at > ? AND status IN ('declined','expired','cancelled')`,
    )
    .bind(orderId, chainStart)
    .all<{ rider_id: string }>();
  const excluded = new Set((excludedRows.results ?? []).map((r) => r.rider_id));
  const candidates = await rankCandidates(
    db,
    target,
    target.firstLat,
    target.firstLng,
    cfg,
    excluded,
    now,
  );
  if (candidates.length === 0) {
    await recordFailure("assignment_waiting",`No eligible online rider within ${cfg.maxDistanceKm} km with a fresh location`);
    pushInBackground(ctx ?? {},
      sendPushToAdmins(db, env, "Waiting for a rider", `Order ${String(order.order_code)} from ${String(order.r_name)} has no eligible rider`, { orderId, type: "assignment_waiting" }),
    );
    alog("assignment_waiting_no_candidate", { orderId, eligibleCount: 0, maxDistanceKm: cfg.maxDistanceKm, freshWindowSec: GPS_FRESH_MS / 1000 });
    return { status: "waiting" };
  }

  const candidate = candidates[0];
  const offerId = randomId();
  const expiresAt = now + cfg.timeoutSec * 1000;
  try {
    await db
      .prepare(
        "INSERT INTO rider_assignment_offers (id, order_id, parent_order_id, rider_id, status, offered_at, expires_at, created_at, updated_at, decision) VALUES (?, ?, ?, ?, 'offered', ?, ?, ?, ?, ?)",
      )
      .bind(
        offerId,
        target.kind === "order" ? orderId : null,
        target.kind === "parent" ? orderId : null,
        candidate.id, now, expiresAt, now, now,
        `Ranked first of ${candidates.length} by distance, workload and GPS freshness; ${target.firstLat == null ? "distance unavailable" : candidate.distanceKm.toFixed(2)+" km"}, ${candidate.workload} active`,
      )
      .run();
  } catch {
    // Lost the race to a concurrent offer creation (partial unique index):
    // return whoever's active offer now exists.
    const raced = await db
      .prepare(`SELECT * FROM rider_assignment_offers WHERE ${col} = ? AND status = 'offered' LIMIT 1`)
      .bind(orderId)
      .first<OfferRow>();
    return raced ? { status: "offered", offer: raced } : { status: "waiting" };
  }
  pushInBackground(ctx ?? {},
    sendPushToUser(
      db,
      env,
      candidate.user_id,
      "New delivery offer",
      `${String(order.order_code)} from ${String(order.r_name)} — accept within ${cfg.timeoutSec}s`,
      { orderId, type: "assignment_offer", offerId },
    ),
  );
  alog("assignment_offer_created", { orderId, offerId, riderId: candidate.id, distanceKm: Math.round(candidate.distanceKm * 100) / 100, workload: candidate.workload });
  const offer = await db.prepare("SELECT * FROM rider_assignment_offers WHERE id = ?").bind(offerId).first<OfferRow>();
  return { status: "offered", offer: offer ?? undefined };
}

export async function cancelActiveOffer(
  db: D1Database,
  env: Env,
  ctx: PushCtx,
  requestedId: string,
  notifyRider = true,
): Promise<boolean> {
  const now = Date.now();
  const target = await loadTarget(db, requestedId);
  if (!target) return false;
  const orderId = target.id;
  const col = offerColumn(target.kind);
  const active = await db
    .prepare(`SELECT * FROM rider_assignment_offers WHERE ${col} = ? AND status = 'offered' LIMIT 1`)
    .bind(orderId)
    .first<OfferRow & { user_id?: string }>();
  if (!active) return false;
  const res = await db
    .prepare("UPDATE rider_assignment_offers SET status = 'cancelled', responded_at = ?, updated_at = ? WHERE id = ? AND status = 'offered'")
    .bind(now, now, active.id)
    .run();
  if ((res.meta?.changes ?? 0) === 0) return false;
  if (notifyRider) {
    const rider = await db.prepare("SELECT user_id FROM riders WHERE id = ?").bind(active.rider_id).first<{ user_id: string }>();
    if (rider) {
      pushInBackground(ctx ?? {},
        sendPushToUser(db, env, rider.user_id, "Assignment changed", "A delivery offer you were considering has changed", { orderId, type: "assignment_cancelled" }),
      );
    }
  }
  return true;
}

export async function expireAndAdvance(
  db: D1Database,
  env: Env,
  ctx: PushCtx,
  orderId: string,
): Promise<CreateOfferResult | null> {
  const expired = await expireStaleOffer(db, orderId);
  if (!expired) return null;
  return createNextOffer(db, env, ctx, orderId);
}

export async function riderWentOffline(
  db: D1Database,
  env: Env,
  ctx: PushCtx,
  riderId: string,
): Promise<string[]> {
  const rows = await db
    .prepare("SELECT order_id, parent_order_id FROM rider_assignment_offers WHERE rider_id = ? AND status = 'offered'")
    .bind(riderId)
    .all<{ order_id: string | null; parent_order_id: string | null }>();
  const advanced: string[] = [];
  for (const r of rows.results ?? []) {
    const targetId = r.parent_order_id ?? r.order_id;
    if (!targetId) continue;
    const cancelled = await cancelActiveOffer(db, env, ctx, targetId, false);
    if (cancelled) {
      alog("assignment_offer_cancelled_rider_offline", { orderId: targetId, riderId });
      await createNextOffer(db, env, ctx, targetId);
      advanced.push(targetId);
    }
  }
  return advanced;
}

export async function acceptOffer(
  db: D1Database,
  env: Env,
  ctx: PushCtx,
  offerId: string,
  riderId: string,
  riderUserId: string,
): Promise<{ ok: true } | { error: string; status: number }> {
  const offer = await db.prepare("SELECT * FROM rider_assignment_offers WHERE id = ?").bind(offerId).first<OfferRow>();
  if (!offer) return { error: "offer_not_found", status: 404 };
  if (offer.rider_id !== riderId) return { error: "not_your_offer", status: 403 };
  const now = Date.now();
  const isParent = !!offer.parent_order_id;
  const targetId = offer.parent_order_id ?? offer.order_id!;
  const acceptRes = await db
    .prepare(
      "UPDATE rider_assignment_offers SET status = 'accepted', responded_at = ?, updated_at = ? WHERE id = ? AND status = 'offered' AND expires_at > ?",
    )
    .bind(now, now, offerId, now)
    .run();
  if ((acceptRes.meta?.changes ?? 0) === 0) {
    const fresh = await db.prepare("SELECT status, expires_at FROM rider_assignment_offers WHERE id = ?").bind(offerId).first<OfferRow>();
    if (fresh && (fresh.status === "expired" || fresh.expires_at <= now)) return { error: "offer_expired", status: 410 };
    return { error: "offer_not_active", status: 409 };
  }
  // Atomic confirm: order must still be dispatchable and unassigned, and
  // this rider must not already be mid-delivery on another order.
  const orderRes = isParent
    ? await db
        .prepare(
          `UPDATE parent_orders SET rider_id = ?, updated_at = ?
           WHERE id = ? AND rider_id IS NULL AND status IN ('placed','accepted','preparing','ready')
             AND EXISTS (SELECT 1 FROM riders WHERE id=? AND is_verified=1 AND is_active=1 AND is_online=1)
             AND NOT EXISTS (SELECT 1 FROM orders o2 WHERE o2.rider_id = ? AND o2.status IN ('picked_up','on_the_way'))
             AND NOT EXISTS (SELECT 1 FROM parent_orders p2 WHERE p2.rider_id = ? AND p2.status IN ('picked_up','on_the_way'))`,
        )
        .bind(riderId, now, targetId, riderId, riderId, riderId)
        .run()
    : await db
        .prepare(
          `UPDATE orders SET rider_id = ?, updated_at = ?
           WHERE id = ? AND rider_id IS NULL AND status IN ('placed','accepted','preparing','ready')
             AND EXISTS (SELECT 1 FROM riders WHERE id=? AND is_verified=1 AND is_active=1 AND is_online=1)
             AND NOT EXISTS (SELECT 1 FROM orders o2 WHERE o2.rider_id = ? AND o2.status IN ('picked_up','on_the_way'))`,
        )
        .bind(riderId, now, targetId, riderId, riderId)
        .run();
  if ((orderRes.meta?.changes ?? 0) === 0) {
    // Lost a race: compensate the offer back to expired, then classify.
    await db
      .prepare("UPDATE rider_assignment_offers SET status = 'expired', updated_at = ? WHERE id = ? AND status = 'accepted'")
      .bind(now, offerId)
      .run();
    const state = isParent
      ? await db
          .prepare("SELECT rider_id, status FROM parent_orders WHERE id = ?")
          .bind(targetId)
          .first<{ rider_id: string | null; status: string }>()
      : await db
          .prepare("SELECT rider_id, status FROM orders WHERE id = ?")
          .bind(targetId)
          .first<{ rider_id: string | null; status: string }>();
    if (state?.rider_id) return { error: "order_already_assigned", status: 409 };
    if (state && !["accepted", "preparing", "ready"].includes(state.status)) {
      return { error: "order_not_ready_for_dispatch", status: 409 };
    }
    return { error: "rider_busy", status: 409 };
  }
  alog("assignment_accepted", { orderId: targetId, offerId, riderId });
  let anchorOrderId = targetId;
  if (isParent) {
    const firstSub = await db
      .prepare("SELECT id FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC, placed_at ASC LIMIT 1")
      .bind(targetId)
      .first<{ id: string }>();
    anchorOrderId = firstSub?.id ?? targetId;
  }
  await db
    .prepare(
      "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) SELECT ?, id, status, 'Rider accepted automatic assignment', 'rider', ?, ? FROM orders WHERE id = ?",
    )
    .bind(randomId(), riderUserId, now, anchorOrderId)
    .run();
  const order = isParent
    ? await db.prepare("SELECT user_id, order_code FROM parent_orders WHERE id = ?").bind(targetId).first<{ user_id: string; order_code: string }>()
    : await db.prepare("SELECT user_id, order_code FROM orders WHERE id = ?").bind(targetId).first<{ user_id: string; order_code: string }>();
  if (order) {
    pushInBackground(ctx ?? {},
      sendPushToUser(db, env, order.user_id, "Rider assigned", `A rider accepted order ${order.order_code}`, { orderId: targetId, type: "rider_assigned" }),
    );
  }
  return { ok: true };
}

export async function declineOffer(
  db: D1Database,
  env: Env,
  ctx: PushCtx,
  offerId: string,
  riderId: string,
): Promise<{ ok: true; next: CreateOfferResult } | { error: string; status: number }> {
  const offer = await db.prepare("SELECT * FROM rider_assignment_offers WHERE id = ?").bind(offerId).first<OfferRow>();
  if (!offer) return { error: "offer_not_found", status: 404 };
  if (offer.rider_id !== riderId) return { error: "not_your_offer", status: 403 };
  const targetId = offer.parent_order_id ?? offer.order_id!;
  const now = Date.now();
  const res = await db
    .prepare("UPDATE rider_assignment_offers SET status = 'declined', responded_at = ?, updated_at = ? WHERE id = ? AND status = 'offered' AND expires_at > ?")
    .bind(now, now, offerId, now)
    .run();
  if ((res.meta?.changes ?? 0) === 0) {
    const fresh = await db.prepare("SELECT status, expires_at FROM rider_assignment_offers WHERE id = ?").bind(offerId).first<OfferRow>();
    if (fresh && fresh.expires_at <= now && fresh.status === "offered") {
      await expireStaleOffer(db, targetId, now);
      const next = await createNextOffer(db, env, ctx, targetId);
      return { ok: true, next };
    }
    return { error: "offer_not_active", status: 409 };
  }
  alog("assignment_declined", { orderId: targetId, offerId, riderId });
  const next = await createNextOffer(db, env, ctx, targetId);
  return { ok: true, next };
}

export async function getAssignmentView(db: D1Database, requestedId: string) {
  const target = await loadTarget(db, requestedId);
  if (!target) return null;
  const orderId = target.id;
  const col = offerColumn(target.kind);
  const offers = await db
    .prepare(
      `SELECT a.id, a.rider_id, a.status, a.offered_at, a.expires_at, a.responded_at, u.display_name AS rider_name FROM rider_assignment_offers a JOIN riders rd ON rd.id = a.rider_id JOIN users u ON u.id = rd.user_id WHERE a.${col} = ? ORDER BY a.created_at ASC`,
    )
    .bind(orderId)
    .all<Record<string, unknown>>();
  const history = offers.results ?? [];
  const currentOffer = history.find((o) => o.status === "offered") ?? null;
  const dispatchable = ["accepted", "preparing", "ready"].includes(target.status);
  const status = target.riderId ? "assigned" : currentOffer ? "offered" : dispatchable ? "waiting" : "none";

  let assignedRider: { id: string; name: string | null; avatarUrl: string | null } | null = null;
  if (target.riderId) {
    const riderRow = await db
      .prepare(
        "SELECT u.display_name AS rider_name, u.avatar_url AS rider_avatar_url FROM riders rd JOIN users u ON u.id = rd.user_id WHERE rd.id = ?",
      )
      .bind(target.riderId)
      .first<{ rider_name: string | null; rider_avatar_url: string | null }>();
    assignedRider = {
      id: target.riderId,
      name: riderRow?.rider_name ?? null,
      avatarUrl: riderRow?.rider_avatar_url ?? null,
    };
  }

  const base = {
    orderId,
    orderCode: target.orderCode,
    orderStatus: target.status,
    kind: target.kind,
    status,
    assignedRider,
    currentOffer,
    history,
  };
  if (target.kind !== "parent") return base;

  const subs = await db
    .prepare(
      `SELECT o.id, o.status, o.pickup_sequence, r.name AS business_name
       FROM orders o JOIN restaurants r ON r.id = o.restaurant_id
       WHERE o.parent_order_id = ? ORDER BY o.pickup_sequence ASC, o.placed_at ASC`,
    )
    .bind(orderId)
    .all<Record<string, unknown>>();
  return {
    ...base,
    pickups: (subs.results ?? []).map((r) => ({
      subOrderId: r.id,
      businessName: r.business_name,
      status: r.status,
      pickupSequence: r.pickup_sequence,
    })),
  };
}

/**
 * Recovery matching for a rider who just became eligible (went online or
 * refreshed a stale GPS ping): offers dispatch-pending platform targets
 * (placed+ and unassigned, oldest first, bounded batch). Each target goes
 * through the normal createNextOffer gates (eligibility ranking, retry
 * budget, existing-offer idempotency), so this can never double-offer or
 * double-assign — it only re-runs matching that placement missed while
 * the rider was offline/stale.
 */
export async function kickPendingAssignmentsForRider(
  db: D1Database,
  env: Env,
  ctx: PushCtx,
  riderId: string,
): Promise<number> {
  const singles = await db.prepare(
    `SELECT id FROM orders o
     WHERE o.rider_id IS NULL AND o.delivery_type = 'platform' AND o.parent_order_id IS NULL
       AND o.status IN ('placed', 'accepted', 'preparing', 'ready')
       AND NOT EXISTS (SELECT 1 FROM rider_assignment_offers a WHERE a.order_id = o.id AND a.status = 'offered')
     ORDER BY o.placed_at ASC LIMIT 50`,
  ).all<{ id: string }>();
  const parents = await db.prepare(
    `SELECT id FROM parent_orders p
     WHERE p.rider_id IS NULL AND p.status IN ('placed', 'accepted', 'preparing', 'ready')
       AND NOT EXISTS (SELECT 1 FROM rider_assignment_offers a WHERE a.parent_order_id = p.id AND a.status = 'offered')
     ORDER BY p.placed_at ASC LIMIT 50`,
  ).all<{ id: string }>();
  let kicked = 0;
  for (const row of [...(singles.results ?? []), ...(parents.results ?? [])]) {
    const res = await createNextOffer(db, env, ctx, row.id, { allowPlaced: true });
    if (res.status === "offered") kicked++;
  }
  alog("assignment_kick_online", {
    riderId,
    kicked,
    pendingSingles: singles.results?.length ?? 0,
    pendingParents: parents.results?.length ?? 0,
  });
  return kicked;
}
