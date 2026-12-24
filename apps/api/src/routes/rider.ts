import { Hono } from "hono";
import { onlineMinutes } from "../lib/riderHours";
import { riderSettlement } from "./riderSettlement";
import { reportWindow } from "../lib/reportWindow";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId, sha256Hex } from "../lib/crypto";
import { canTransition, eventStatement } from "../lib/orderStatus";
import { haversineKm } from "../lib/pricing";
import { acceptOffer, declineOffer, expireAndAdvance, GPS_FRESH_MS, kickPendingAssignmentsForRider, riderWentOffline } from "../lib/assignment";
import { getOrderLocation, putOrderLocation } from "../lib/tracking";
import { isValidLatLng } from "../lib/validate";
import { loadParentOrder, recomputeParentStatus, serializeOrder, serializeParentAsOrder, serializeParentBundle, serializeOrders, type ParentOrderRow } from "./orders";
import { pushInBackground, sendPushToUser } from "../lib/push";
import { deliveryOtpFailure, verifyDeliveryOtp } from "../lib/deliveryOtp";
import {
  deliveredEventKeyForOrder,
  activeSubscriptionId,
  deliveredEventKeyForParent,
  deliveredEventStatement,
  earnSourceKeyForOrder,
  earnSourceKeyForParent,
  loyaltyEarnStatement,
  loyaltyPointsForDelivery,
  repairDeliveredSideEffects,
} from "../lib/loyalty";

interface RiderRow {
  id: string;
  user_id: string;
  vehicle_type: string | null;
  vehicle_number: string | null;
  is_online: number;
  is_verified: number;
  is_active: number;
  current_lat: number | null;
  current_lng: number | null;
  last_seen_at: number | null;
}

const serializeRider = (r: RiderRow) => ({
  id: r.id,
  vehicleType: r.vehicle_type,
  vehicleNumber: r.vehicle_number,
  isOnline: r.is_online === 1,
  isVerified: r.is_verified === 1,
  isActive: r.is_active === 1,
  currentLat: r.current_lat,
  currentLng: r.current_lng,
  lastSeenAt: r.last_seen_at,
});

async function riderForUser(db: D1Database, userId: string): Promise<RiderRow | null> {
  return db.prepare("SELECT * FROM riders WHERE user_id = ?").bind(userId).first<RiderRow>();
}

const app = new Hono<{ Bindings: Env }>();
app.route("/settlement", riderSettlement);

app.post("/register", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const existing = await riderForUser(c.env.DB, user.id);
  if (existing) return c.json({ rider: serializeRider(existing) });
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const vehicleType = typeof b.vehicleType === "string" ? b.vehicleType.slice(0, 40) : null;
  const vehicleNumber = typeof b.vehicleNumber === "string" ? b.vehicleNumber.trim().slice(0, 20) : null;
  const now = Date.now();
  const id = randomId();
  await c.env.DB.batch([
    c.env.DB.prepare(
      "INSERT INTO riders (id, user_id, vehicle_type, vehicle_number, is_online, is_verified, is_active, created_at, updated_at) VALUES (?, ?, ?, ?, 0, 0, 1, ?, ?)",
    ).bind(id, user.id, vehicleType, vehicleNumber, now, now),
    c.env.DB.prepare("UPDATE users SET role = 'rider', updated_at = ? WHERE id = ? AND role = 'customer'")
      .bind(now, user.id),
  ]);
  const rider = await riderForUser(c.env.DB, user.id);
  return c.json({ rider: rider ? serializeRider(rider) : null }, 201);
});

app.get("/me", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  return c.json({ rider: serializeRider(rider) });
});

app.post("/vehicle", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider || !rider.is_active) return c.json({ error: "rider_unavailable" }, 403);
  const body = await c.req.json().catch(() => null);
  const type = typeof body?.vehicleType === "string" ? body.vehicleType.trim() : "";
  const number = typeof body?.vehicleNumber === "string" ? body.vehicleNumber.trim() : "";
  if (!type || type.length > 40 || number.length > 20 || /[\x00-\x1f]/.test(type + number))
    return c.json({ error: "invalid_vehicle" }, 400);
  if (rider.vehicle_type === type && (rider.vehicle_number ?? "") === number)
    return c.json({ rider: serializeRider(rider) });
  // A live assignment or pending offer must never lose its verified driver.
  const result = await c.env.DB.prepare(`UPDATE riders SET vehicle_type=?,vehicle_number=?,is_verified=0,updated_at=?
    WHERE id=? AND user_id=? AND is_active=1 AND is_online=0 AND vehicle_type IS ? AND vehicle_number IS ?
    AND NOT EXISTS(SELECT 1 FROM orders WHERE rider_id=riders.id AND status NOT IN ('delivered','cancelled','rejected'))
    AND NOT EXISTS(SELECT 1 FROM parent_orders WHERE rider_id=riders.id AND status NOT IN ('delivered','cancelled','rejected'))
    AND NOT EXISTS(SELECT 1 FROM rider_assignment_offers WHERE rider_id=riders.id AND status='offered' AND expires_at>?)`)
    .bind(type,number || null,Date.now(),rider.id,user.id,rider.vehicle_type,rider.vehicle_number,Date.now()).run();
  if (!result.meta.changes) return c.json({ error: "vehicle_change_blocked" },409);
  return c.json({ rider: serializeRider({ ...rider, vehicle_type:type, vehicle_number:number || null, is_verified:0, is_online:0 }) });
});

app.post("/status", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  if (typeof b.online !== "boolean") return c.json({ error: "online_boolean_required" }, 400);
  const hasCoords = b.lat !== undefined && b.lng !== undefined;
  if (hasCoords && !isValidLatLng(b.lat, b.lng)) return c.json({ error: "invalid_coordinates" }, 400);
  const changed = await c.env.DB.prepare(
    `UPDATE riders SET is_online = ?, current_lat = COALESCE(?, current_lat), current_lng = COALESCE(?, current_lng), last_seen_at = ?, updated_at = ? WHERE id = ?
      ${b.online ? "AND is_active=1 AND is_verified=1" : ""}`,
  )
    .bind(
      b.online ? 1 : 0,
      hasCoords ? (b.lat as number) : null,
      hasCoords ? (b.lng as number) : null,
      Date.now(), Date.now(), rider.id,
    )
    .run();
  if (!changed.meta.changes) return c.json({ error: "rider_not_verified" },403);
  if (b.online) {
    // Just became eligible: immediately match dispatch-pending orders
    // that were placed while this rider was offline/stale.
    pushInBackground(c, (async () => {
      try {
        await kickPendingAssignmentsForRider(c.env.DB, c.env, c, rider.id);
      } catch (e) {
        console.error("assignment kick on online failed", rider.id, e);
      }
    })());
  }
  // Going offline cancels the rider's pending offers; chains advance now.
  if (!b.online) {
    await riderWentOffline(c.env.DB, c.env, c, rider.id).catch((e) => {
      console.error("assignment offline advance failed", rider.id, e);
    });
  }
  const updated = await riderForUser(c.env.DB, user.id);
  return c.json({ rider: updated ? serializeRider(updated) : null });
});

// GPS ping: updates the rider row (for dispatch distance) and, during a delivery,
// the order's Durable Object (for customer tracking). App throttles to ~20-30s.
app.post("/location", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  if (!isValidLatLng(b.lat, b.lng)) return c.json({ error: "valid_lat_lng_required" }, 400);
  const now = Date.now();
  const wasStale = rider.last_seen_at == null || rider.last_seen_at < now - GPS_FRESH_MS;
  await c.env.DB.prepare(
    "UPDATE riders SET current_lat = ?, current_lng = ?, last_seen_at = ?, updated_at = ? WHERE id = ?",
  ).bind(b.lat as number, b.lng as number, now, now, rider.id).run();
  // A fresh ping after a stale gap makes this rider eligible again:
  // kick dispatch-pending matching (idempotent per target).
  if (wasStale && rider.is_online === 1) {
    pushInBackground(c, (async () => {
      try {
        await kickPendingAssignmentsForRider(c.env.DB, c.env, c, rider.id);
      } catch (e) {
        console.error("assignment kick on fresh ping failed", rider.id, e);
      }
    })());
  }

  if (typeof b.orderId === "string" && b.orderId) {
    const parentLoc = await loadParentOrder(c.env.DB, b.orderId);
    if (parentLoc && parentLoc.rider_id === rider.id && parentLoc.status === "on_the_way") {
      const clientTsP =
        typeof b.ts === "number" && Number.isFinite(b.ts) && b.ts > 0 ? b.ts : null;
      await putOrderLocation(c.env, parentLoc.id, {
        lat: b.lat as number,
        lng: b.lng as number,
        updatedAt: now,
        ...(clientTsP != null ? { clientTs: clientTsP } : {}),
        riderId: rider.id,
      });
    }
    const order = parentLoc
      ? null
      : await c.env.DB.prepare(
          "SELECT id, status FROM orders WHERE id = ? AND rider_id = ?",
        ).bind(b.orderId, rider.id).first<{ id: string; status: string }>();
    // Live customer tracking streams ONLY while the rider is on the way.
    // Assigned/picked-up riders update their availability row above, but no
    // customer-visible tracking position is published before departure, and
    // nothing is accepted after delivery/cancellation.
    if (order && order.status === "on_the_way") {
      const clientTs =
        typeof b.ts === "number" && Number.isFinite(b.ts) && b.ts > 0 ? b.ts : null;
      await putOrderLocation(c.env, order.id, {
        lat: b.lat as number,
        lng: b.lng as number,
        updatedAt: now,
        ...(clientTs != null ? { clientTs } : {}),
        riderId: rider.id,
      });
    }
  }
  return c.json({ ok: true });
});

app.get("/orders", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const history = c.req.query("history") === "1";
  const rows = await c.env.DB.prepare(
    history
      ? "SELECT id FROM orders WHERE rider_id = ? AND status = 'delivered' ORDER BY placed_at DESC LIMIT 50"
      : "SELECT id FROM orders WHERE rider_id = ? AND status NOT IN ('delivered','cancelled','rejected') ORDER BY placed_at ASC LIMIT 50",
  ).bind(rider.id).all<{ id: string }>();
  const orders = await serializeOrders(c.env.DB, (rows.results ?? []).map((r) => r.id));
  // Parent (multi-vendor) deliveries assigned to this rider appear as single
  // list entries (parentOrderId set) alongside legacy single orders.
  const parentRows = await c.env.DB.prepare(
    history
      ? "SELECT id FROM parent_orders WHERE rider_id = ? AND status = 'delivered' ORDER BY placed_at DESC LIMIT 50"
      : "SELECT id FROM parent_orders WHERE rider_id = ? AND status NOT IN ('delivered','cancelled','rejected') ORDER BY placed_at ASC LIMIT 50",
  ).bind(rider.id).all<{ id: string }>();
  const parents = await Promise.all(
    (parentRows.results ?? []).map(async (r) => {
      const parent = await loadParentOrder(c.env.DB, r.id);
      return parent ? serializeParentAsOrder(c.env.DB, parent) : null;
    }),
  );
  const merged = [...orders, ...parents.filter((p): p is Record<string, unknown> => p != null)]
    .sort((a, b) => (a.placedAt as number) - (b.placedAt as number));
  return c.json({ items: merged });
});

app.get("/parent-orders/:id", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const parent = await loadParentOrder(c.env.DB, c.req.param("id"));
  if (!parent || parent.rider_id !== rider.id) return c.json({ error: "order_not_found" }, 404);
  return c.json(await serializeParentBundle(c.env.DB, parent));
});

app.get("/orders/:id", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const row = await c.env.DB.prepare("SELECT id FROM orders WHERE id = ? AND rider_id = ?")
    .bind(c.req.param("id"), rider.id)
    .first<{ id: string }>();
  if (!row) return c.json({ error: "order_not_found" }, 404);
  return c.json({ order: await serializeOrder(c.env.DB, row.id) });
});

app.get("/earnings", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const { launchAt, start } = await reportWindow(c.env, 1, Date.now());
  const earnings = `SELECT COUNT(*) AS delivered_count,
      IFNULL(SUM(delivery_fee_poisha),0) AS fee_total,
      IFNULL(SUM(CASE WHEN COALESCE(tender_type,payment_method)='cod' THEN total_poisha ELSE 0 END),0) AS cod_collected,
      COUNT(*) FILTER(WHERE placed_at >= ?1) AS today_count,
      IFNULL(SUM(total_poisha) FILTER(WHERE placed_at >= ?1 AND COALESCE(tender_type,payment_method)='cod'),0) AS today_cod`;
  type Earnings = { delivered_count:number; fee_total:number; cod_collected:number; today_count:number; today_cod:number };
  const [row, parentRowAgg] = await Promise.all([
    c.env.DB.prepare(
      `${earnings} FROM orders WHERE rider_id = ?2 AND status = 'delivered' AND parent_order_id IS NULL AND placed_at >= ?3`,
    ).bind(start,rider.id,launchAt).first<Earnings>(),
    // Multi-vendor parents: the single rider earns the one parent delivery
    // fee (stored on parent_orders); subs carry delivery_fee 0 / no rider.
    c.env.DB.prepare(
      `${earnings} FROM parent_orders WHERE rider_id = ?2 AND status = 'delivered' AND placed_at >= ?3`,
    ).bind(start,rider.id,launchAt).first<Earnings>(),
  ]);
  return c.json({
    launchAt,
    todayDelivered: (row?.today_count ?? 0) + (parentRowAgg?.today_count ?? 0),
    todayCodPoisha: (row?.today_cod ?? 0) + (parentRowAgg?.today_cod ?? 0),
    deliveredCount: (row?.delivered_count ?? 0) + (parentRowAgg?.delivered_count ?? 0),
    deliveryFeePoisha: (row?.fee_total ?? 0) + (parentRowAgg?.fee_total ?? 0),
    codCollectedPoisha: (row?.cod_collected ?? 0) + (parentRowAgg?.cod_collected ?? 0),
  });
});

// Rider reports: period aggregates for the earnings/reports tab. Periods are
// Bangladesh calendar days; days=0 means all time. Multi-store parents count
// once (fee lives on parent_orders, subs carry 0 and no rider).
app.get("/reports", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const daysRaw = Math.floor(Number(c.req.query("days") ?? 30));
  const days = [0, 1, 7, 30, 90].includes(daysRaw) ? daysRaw : 30;
  const now = Date.now();
  const { start, prevStart, launchAt, comparable } = await reportWindow(c.env, days, now);
  const end = now + 1;
  type Agg = { delivered_count: number; fee_total: number; cod_collected: number; cod_orders: number };
  const aggregate = async (from: number, to: number): Promise<Agg> => {
    const range = (col: string) =>
      from > 0 ? `AND ${col} >= ? AND ${col} < ?` : "";
    const binds = (base: unknown[]) => (from > 0 ? [...base, from, to] : base);
    const [row, parentRow] = await Promise.all([
      c.env.DB.prepare(
        `SELECT COUNT(*) AS delivered_count, IFNULL(SUM(delivery_fee_poisha),0) AS fee_total,
                IFNULL(SUM(CASE WHEN COALESCE(tender_type, payment_method) = 'cod' THEN total_poisha ELSE 0 END),0) AS cod_collected,
                IFNULL(SUM(CASE WHEN COALESCE(tender_type, payment_method) = 'cod' THEN 1 ELSE 0 END),0) AS cod_orders
         FROM orders WHERE rider_id = ? AND status = 'delivered' AND parent_order_id IS NULL ${range("placed_at")}`,
      ).bind(...binds([rider.id])).first<Agg>(),
      c.env.DB.prepare(
        `SELECT COUNT(*) AS delivered_count, IFNULL(SUM(delivery_fee_poisha),0) AS fee_total,
                IFNULL(SUM(CASE WHEN COALESCE(tender_type, payment_method) = 'cod' THEN total_poisha ELSE 0 END),0) AS cod_collected,
                IFNULL(SUM(CASE WHEN COALESCE(tender_type, payment_method) = 'cod' THEN 1 ELSE 0 END),0) AS cod_orders
         FROM parent_orders WHERE rider_id = ? AND status = 'delivered' ${range("placed_at")}`,
      ).bind(...binds([rider.id])).first<Agg>(),
    ]);
    return {
      delivered_count: (row?.delivered_count ?? 0) + (parentRow?.delivered_count ?? 0),
      fee_total: (row?.fee_total ?? 0) + (parentRow?.fee_total ?? 0),
      cod_collected: (row?.cod_collected ?? 0) + (parentRow?.cod_collected ?? 0),
      cod_orders: (row?.cod_orders ?? 0) + (parentRow?.cod_orders ?? 0),
    };
  };
  const [current, previous, dailyRows, offerRows, deliveryTimeRow] = await Promise.all([
    aggregate(start, end),
    days === 0 ? Promise.resolve<Agg>({ delivered_count: 0, fee_total: 0, cod_collected: 0, cod_orders: 0 }) : aggregate(prevStart, start),
    days === 0
      ? Promise.resolve<{ results?: { day: string; deliveries: number; fees: number; cod: number }[] }>({ results: [] })
      : c.env.DB.prepare(
          `SELECT day, SUM(deliveries) AS deliveries, SUM(fees) AS fees, SUM(cod) AS cod FROM (
             SELECT strftime('%Y-%m-%d', (placed_at + 21600000) / 1000, 'unixepoch') AS day,
                    1 AS deliveries, delivery_fee_poisha AS fees,
                    CASE WHEN COALESCE(tender_type, payment_method) = 'cod' THEN total_poisha ELSE 0 END AS cod
             FROM orders WHERE rider_id = ? AND status = 'delivered' AND parent_order_id IS NULL AND placed_at >= ? AND placed_at < ?
             UNION ALL
             SELECT strftime('%Y-%m-%d', (placed_at + 21600000) / 1000, 'unixepoch') AS day,
                    1 AS deliveries, delivery_fee_poisha AS fees,
                    CASE WHEN COALESCE(tender_type, payment_method) = 'cod' THEN total_poisha ELSE 0 END AS cod
             FROM parent_orders WHERE rider_id = ? AND status = 'delivered' AND placed_at >= ? AND placed_at < ?
           ) GROUP BY day ORDER BY day ASC`,
        ).bind(rider.id, start, end, rider.id, start, end).all<{ day: string; deliveries: number; fees: number; cod: number }>(),
    c.env.DB.prepare(
      `SELECT status, COUNT(*) AS n FROM rider_assignment_offers
       WHERE rider_id = ? AND offered_at >= ? AND offered_at < ? GROUP BY status`,
    ).bind(rider.id, start, end).all<{ status: string; n: number }>().catch(() => ({ results: [] as { status: string; n: number }[] })),
    // Average handled time on legacy orders: picked_up event -> delivered event.
    c.env.DB.prepare(
      `SELECT AVG(delivered_at - picked_at) / 60000.0 AS minutes FROM (
         SELECT o.id,
           MIN(CASE WHEN e.status = 'picked_up' THEN e.created_at END) AS picked_at,
           MIN(CASE WHEN e.status = 'delivered' THEN e.created_at END) AS delivered_at
         FROM orders o JOIN order_events e ON e.order_id = o.id
         WHERE o.rider_id = ? AND o.status = 'delivered' AND o.parent_order_id IS NULL
           AND o.placed_at >= ? AND o.placed_at < ? AND e.status IN ('picked_up', 'delivered')
         GROUP BY o.id
       ) WHERE picked_at IS NOT NULL AND delivered_at IS NOT NULL AND delivered_at >= picked_at`,
    ).bind(rider.id, start, end).first<{ minutes: number | null }>().catch(() => null),
  ]);
  const offerCounts: Record<string, number> = {};
  for (const r of offerRows.results ?? []) offerCounts[r.status] = r.n;
  const accepted = offerCounts.accepted ?? 0;
  const decided = accepted + (offerCounts.declined ?? 0);
  const num = (v: unknown) => (typeof v === "number" && Number.isFinite(v) ? v : 0);
  const balance = await c.env.DB.prepare(`SELECT balance,deposited,
    (SELECT COALESCE(SUM(amount_poisha),0) FROM rider_cod_deposits WHERE rider_id=? AND created_at>=? AND created_at<?) AS period
    FROM rider_net WHERE id=?`).bind(rider.id,start,end,rider.id)
    .first<{ balance:number; deposited:number; period:number }>();
  if (!balance) return c.json({ error: "rider_not_found" }, 404);
  return c.json({
    days,
    start, launchAt, comparable,
    deliveredCount: current.delivered_count,
    deliveryFeePoisha: current.fee_total,
    codCollectedPoisha: current.cod_collected,
    codOrders: current.cod_orders,
    avgFeePerDeliveryPoisha: current.delivered_count ? Math.round(current.fee_total / current.delivered_count) : 0,
    previous: {
      deliveredCount: previous.delivered_count,
      deliveryFeePoisha: previous.fee_total,
      codCollectedPoisha: previous.cod_collected,
    },
    daily: (dailyRows.results ?? []).map((d) => ({
      day: d.day,
      deliveries: d.deliveries,
      feesPoisha: d.fees,
      codPoisha: d.cod,
    })),
    offers: {
      accepted,
      declined: offerCounts.declined ?? 0,
      expired: offerCounts.expired ?? 0,
      cancelled: offerCounts.cancelled ?? 0,
      acceptanceRate: decided ? Math.round((accepted / decided) * 1000) / 10 : null,
    },
    avgDeliveryMinutes: deliveryTimeRow?.minutes != null ? Math.round(num(deliveryTimeRow.minutes) * 10) / 10 : null,
    codDepositedPoisha: balance.period,
    codDepositedAllTimePoisha: balance.deposited,
    codOutstandingPoisha: Math.max(0,balance.balance),
    riderCreditPoisha: Math.max(0,-balance.balance),
    onlineMinutes: (await onlineMinutes(c.env.DB, start, now, rider.id)).get(rider.id) ?? 0,
  });
});

app.get("/cod-deposits", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const rows = await c.env.DB.prepare(
    "SELECT id, receipt, amount_poisha AS amountPoisha, note, created_at AS createdAt FROM rider_cod_deposits WHERE rider_id = ? ORDER BY created_at DESC LIMIT 50",
  ).bind(rider.id).all();
  return c.json({ items: rows.results });
});

const ACTION_TO_STATUS: Record<string, string> = {
  // Shared preparation processing: the ASSIGNED rider may confirm and
  // advance preparation alongside the restaurant (server enforces the
  // assignment match before this map is consulted).
  accept: "accepted",
  preparing: "preparing",
  ready: "ready",
  pickup: "picked_up",
  "on-the-way": "on_the_way",
  deliver: "delivered",
};

app.post("/orders/:id/transition", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const orderId = c.req.param("id");
  const parentRow = await loadParentOrder(c.env.DB, orderId);
  if (parentRow) {
    if (parentRow.rider_id !== rider.id) return c.json({ error: "order_not_found" }, 404);
    const pBody = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
    const pAction = typeof pBody.action === "string" ? pBody.action : "";
    const pNow = Date.now();
    if (pAction === "on-the-way") {
      if (parentRow.status === "on_the_way") {
        return c.json({ order: await serializeParentAsOrder(c.env.DB, parentRow) });
      }
      if (!["ready", "picked_up"].includes(parentRow.status)) {
        return c.json({ error: "invalid_status_transition", from: parentRow.status, to: "on_the_way" }, 409);
      }
      const pending = await c.env.DB.prepare(
        "SELECT id FROM orders WHERE parent_order_id = ? AND status NOT IN ('picked_up','delivered','rejected','cancelled')",
      ).bind(parentRow.id).all<{ id: string }>();
      if ((pending.results ?? []).length > 0) {
        return c.json({ error: "pickups_pending", pendingSubOrderIds: (pending.results ?? []).map((r) => r.id) }, 409);
      }
      const firstSub = await c.env.DB.prepare(
        "SELECT id FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC LIMIT 1",
      ).bind(parentRow.id).first<{ id: string }>();
      const claimP = await c.env.DB.prepare(
        "UPDATE parent_orders SET status = 'on_the_way', updated_at = ? WHERE id = ? AND status IN ('ready', 'picked_up')",
      ).bind(pNow, parentRow.id).run();
      if ((claimP.meta?.changes ?? 0) === 0) {
        const freshP = await loadParentOrder(c.env.DB, parentRow.id);
        if (freshP?.status === "on_the_way") {
          return c.json({ order: await serializeParentAsOrder(c.env.DB, freshP) });
        }
        return c.json({ error: "invalid_status_transition", from: freshP?.status ?? parentRow.status, to: "on_the_way" }, 409);
      }
      const stmtsP: D1PreparedStatement[] = [];
      if (firstSub) {
        stmtsP.push(eventStatement(c.env.DB, firstSub.id, "on_the_way", "Rider started the delivery", "rider", user.id, pNow));
      }
      if (stmtsP.length > 0) await c.env.DB.batch(stmtsP);
      pushInBackground(c, sendPushToUser(c.env.DB, c.env, parentRow.user_id, `Order ${parentRow.order_code} update`, "Rider is on the way", { orderId: parentRow.id, type: "order_status", status: "on_the_way" }));
      const updatedParent = await loadParentOrder(c.env.DB, parentRow.id);
      return c.json({ order: updatedParent ? await serializeParentAsOrder(c.env.DB, updatedParent) : null });
    }
    if (pAction === "deliver") {
      if (parentRow.status === "delivered") {
        // Idempotent replay: repair any earn/COD side effects a crash between
        // the status claim and the delivery batch may have skipped (AI1 H4).
        await repairDeliveredSideEffects(c.env.DB, "parent", parentRow, pNow).catch(() => undefined);
        return c.json({ order: await serializeParentAsOrder(c.env.DB, parentRow) });
      }
      if (parentRow.status !== "on_the_way") {
        return c.json({ error: "invalid_status_transition", from: parentRow.status, to: "delivered" }, 409);
      }
      const parentOtpFail = deliveryOtpFailure(
        await verifyDeliveryOtp(c.env.DB, "parent_orders", parentRow.id, pBody.deliveryOtp ?? pBody.otp),
      );
      if (parentOtpFail) return c.json(parentOtpFail.body, parentOtpFail.status);
      // Persist the delivery-time points snapshot with the delivered claim.
      // A later cron repair must not re-read a subscription after it expires.
      const earnedPointsP = await loyaltyPointsForDelivery(c.env.DB, {
        userId: parentRow.user_id,
        totalPoisha: parentRow.total_poisha,
        now: pNow,
      });
      const claimP = await c.env.DB.prepare(
        `UPDATE parent_orders SET status = 'delivered', updated_at = ?, delivered_at = ?, loyalty_points_earned = ?,
           delivered_actor_type = 'rider', delivered_actor_id = ?
         WHERE id = ? AND status = 'on_the_way'`,
      ).bind(pNow, pNow, earnedPointsP, user.id, parentRow.id).run();
      if ((claimP.meta?.changes ?? 0) === 0) {
        const freshP = await loadParentOrder(c.env.DB, parentRow.id);
        if (freshP?.status === "delivered") {
          await repairDeliveredSideEffects(c.env.DB, "parent", freshP, pNow).catch(() => undefined);
          return c.json({ order: await serializeParentAsOrder(c.env.DB, freshP) });
        }
        return c.json({ error: "invalid_status_transition", from: freshP?.status ?? parentRow.status, to: "delivered" }, 409);
      }
      const stmtsP: D1PreparedStatement[] = [];
      if (parentRow.payment_method === "cod" && parentRow.payment_status === "cod_due") {
        stmtsP.push(c.env.DB.prepare("UPDATE parent_orders SET payment_status = 'paid' WHERE id = ?").bind(parentRow.id));
        stmtsP.push(c.env.DB.prepare("UPDATE orders SET payment_status = 'paid', updated_at = ? WHERE parent_order_id = ? AND payment_status = 'cod_due'").bind(pNow, parentRow.id));
      }
      const activeSubs = await c.env.DB.prepare(
        "SELECT id FROM orders WHERE parent_order_id = ? AND status IN ('picked_up','on_the_way','ready','preparing','accepted')",
      ).bind(parentRow.id).all<{ id: string }>();
      for (const sub of activeSubs.results ?? []) {
        stmtsP.push(c.env.DB.prepare("UPDATE orders SET status = 'delivered', updated_at = ? WHERE id = ?").bind(pNow, sub.id));
      }
      const firstSub = await c.env.DB.prepare(
        "SELECT id FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC LIMIT 1",
      ).bind(parentRow.id).first<{ id: string }>();
      if (firstSub) {
        stmtsP.push(deliveredEventStatement(c.env.DB, {
          eventKey: deliveredEventKeyForParent(parentRow.id),
          orderId: firstSub.id,
          actorType: "rider",
          actorId: user.id,
          now: pNow,
        }));
      }
      const earnStmtP = loyaltyEarnStatement(c.env.DB, {
        userId: parentRow.user_id,
        points: earnedPointsP,
        sourceKey: earnSourceKeyForParent(parentRow.id),
        parentOrderId: parentRow.id,
        subscriptionId: await activeSubscriptionId(c.env.DB, parentRow.user_id, pNow),
        now: pNow,
      });
      if (earnStmtP) stmtsP.push(earnStmtP);
      await c.env.DB.batch(stmtsP);
      pushInBackground(c, sendPushToUser(c.env.DB, c.env, parentRow.user_id, `Order ${parentRow.order_code} update`, "Delivered", { orderId: parentRow.id, type: "order_status", status: "delivered" }));
      const updatedParent = await loadParentOrder(c.env.DB, parentRow.id);
      return c.json({ order: updatedParent ? await serializeParentAsOrder(c.env.DB, updatedParent) : null });
    }
    return c.json({ error: "invalid_action_for_parent", detail: "Confirm pickups per vendor sub-order using its sub-order id" }, 409);
  }
  let order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ? AND rider_id = ?")
    .bind(orderId, rider.id)
    .first<Record<string, unknown>>();
  let parentForSub: ParentOrderRow | null = null;
  if (!order) {
    const sub = await c.env.DB.prepare(
      `SELECT o.* FROM orders o JOIN parent_orders p ON p.id = o.parent_order_id
       WHERE o.id = ? AND p.rider_id = ?`,
    ).bind(orderId, rider.id).first<Record<string, unknown>>();
    if (sub) {
      order = sub;
      parentForSub = await loadParentOrder(c.env.DB, String(sub.parent_order_id));
    }
  }
  if (!order) return c.json({ error: "order_not_found" }, 404);

  const body = await c.req.json().catch(() => ({}));
  const action = typeof (body as Record<string, unknown>).action === "string"
    ? (body as Record<string, unknown>).action as string
    : "";
  const toStatus = ACTION_TO_STATUS[action];
  if (!toStatus) return c.json({ error: "invalid_action" }, 400);
  // Parent sub-orders: only per-vendor PICKUP happens here. Departure and
  // delivery completion are parent-level actions (one rider, one delivery);
  // marking a sub delivered/on_the_way directly would corrupt the parent
  // lifecycle, vendor sales timing, and COD collection.
  if (parentForSub && (action === "deliver" || action === "on-the-way")) {
    return c.json(
      { error: "use_parent_transition", detail: "Depart/deliver via the parent order id; confirm pickups per sub-order id", parentOrderId: parentForSub.id },
      409,
    );
  }
  // Prepaid orders must be verified paid before anyone accepts (mirrors
  // the partner gate; a rider action never marks an order paid).
  if (action === "accept" && order.payment_method !== "cod" && order.payment_status !== "paid") {
    return c.json({ error: "payment_not_verified" }, 409);
  }
  const fromStatus = String(order.status);
  if (fromStatus === toStatus) {
    if (toStatus === "delivered") {
      // Repair earn/COD side effects possibly lost to a crash after the
      // status claim committed (AI1 H4); idempotent, best-effort here.
      await repairDeliveredSideEffects(c.env.DB, "order", {
        id: orderId,
        user_id: String(order.user_id ?? ""),
        total_poisha: Number(order.total_poisha ?? 0),
        status: fromStatus,
        payment_method: String(order.payment_method ?? ""),
        tender_type: (order.tender_type as string | null) ?? null,
        payment_status: String(order.payment_status ?? ""),
        delivered_at: (order.delivered_at as number | null) ?? null,
        loyalty_points_earned: (order.loyalty_points_earned as number | null) ?? null,
        delivered_actor_type: (order.delivered_actor_type as string | null) ?? null,
        delivered_actor_id: (order.delivered_actor_id as string | null) ?? null,
      }, Date.now()).catch(() => undefined);
    }
    return c.json({ order: await serializeOrder(c.env.DB, orderId) });
  }
  // Explicit shared-preparation rule: the ASSIGNED rider (enforced by the
  // rider_id lookup above — unassigned riders never reach here) may start
  // preparation directly from `placed`, without waiting for restaurant
  // acceptance. Pickup still requires `ready`, so this can never skip
  // the readiness gate. Prepaid orders must be verified paid first,
  // mirroring the rider-accept gate above.
  const riderPrepFromPlaced = action === "preparing" && fromStatus === "placed";
  if (riderPrepFromPlaced && order.payment_method !== "cod" && order.payment_status !== "paid") {
    return c.json({ error: "payment_not_verified" }, 409);
  }
  // Rider confirming an order already in shared preparation is an
  // acknowledgment no-op (mirrors partner accept-from-preparing):
  // never regress state, never duplicate the event.
  if (action === "accept" && fromStatus === "preparing") {
    return c.json({ order: await serializeOrder(c.env.DB, orderId) });
  }
  if (!riderPrepFromPlaced && !canTransition(fromStatus, toStatus)) {
    return c.json({ error: "invalid_status_transition", from: fromStatus, to: toStatus }, 409);
  }
  if (action === "deliver") {
    const bodyRecord = body as Record<string, unknown>;
    const otpFail = deliveryOtpFailure(
      await verifyDeliveryOtp(c.env.DB, "orders", orderId, bodyRecord.deliveryOtp ?? bodyRecord.otp),
    );
    if (otpFail) return c.json(otpFail.body, otpFail.status);
  }

  const now = Date.now();
  // Persist the exact points entitlement with the conditional delivered claim.
  // If the later side-effect batch crashes, cron can recover without using a
  // subscription multiplier from a different time.
  const deliveryPoints = action === "deliver"
    ? await loyaltyPointsForDelivery(c.env.DB, {
        userId: String(order.user_id),
        totalPoisha: Number(order.total_poisha ?? 0),
        now,
      })
    : null;
  // Atomic claim on the validated from-status (see partner handler): a
  // simultaneous restaurant transition wins or loses exactly once, and the
  // durable delivery intent is written by the same status-claim statement.
  const claimStatement = action === "deliver"
    ? c.env.DB.prepare(
        `UPDATE orders SET status = ?, updated_at = ?, delivered_at = ?, loyalty_points_earned = ?,
           delivered_actor_type = 'rider', delivered_actor_id = ? WHERE id = ? AND status = ?`,
      ).bind(toStatus, now, now, deliveryPoints, user.id, orderId, fromStatus)
    : c.env.DB.prepare("UPDATE orders SET status = ?, updated_at = ? WHERE id = ? AND status = ?")
        .bind(toStatus, now, orderId, fromStatus);
  const claim = await claimStatement.run();
  if ((claim.meta?.changes ?? 0) === 0) {
    const fresh = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ?")
      .bind(orderId).first<Record<string, unknown>>();
    if (fresh?.status === toStatus) {
      if (toStatus === "delivered") {
        await repairDeliveredSideEffects(c.env.DB, "order", {
          id: orderId,
          user_id: String(fresh.user_id ?? ""),
          total_poisha: Number(fresh.total_poisha ?? 0),
          status: String(fresh.status),
          payment_method: String(fresh.payment_method ?? ""),
          tender_type: (fresh.tender_type as string | null) ?? null,
          payment_status: String(fresh.payment_status ?? ""),
          delivered_at: (fresh.delivered_at as number | null) ?? null,
          loyalty_points_earned: (fresh.loyalty_points_earned as number | null) ?? null,
          delivered_actor_type: (fresh.delivered_actor_type as string | null) ?? null,
          delivered_actor_id: (fresh.delivered_actor_id as string | null) ?? null,
        }, now).catch(() => undefined);
      }
      return c.json({ order: await serializeOrder(c.env.DB, orderId) });
    }
    // Rider-prep race lost to a simultaneous restaurant accept
    // (placed -> accepted): preparation is still valid from accepted,
    // so retry the claim once from the fresh state.
    if (riderPrepFromPlaced && fresh?.status === "accepted") {
      const retry = await c.env.DB.prepare("UPDATE orders SET status = ?, updated_at = ? WHERE id = ? AND status = 'accepted'")
        .bind(toStatus, Date.now(), orderId).run();
      if ((retry.meta?.changes ?? 0) === 0) {
        const fresh2 = await c.env.DB.prepare("SELECT status FROM orders WHERE id = ?")
          .bind(orderId).first<{ status: string }>();
        if (fresh2?.status === toStatus) {
          return c.json({ order: await serializeOrder(c.env.DB, orderId) });
        }
        return c.json({ error: "invalid_status_transition", from: fresh2?.status ?? fresh.status, to: toStatus }, 409);
      }
    } else {
      return c.json({ error: "invalid_status_transition", from: fresh?.status ?? fromStatus, to: toStatus }, 409);
    }
  }
  const notes: Record<string, string> = {
    accept: "Rider confirmed the order",
    preparing: "Rider started preparing",
    ready: "Rider marked the order ready",
    pickup: "Rider picked up the order",
    "on-the-way": "Rider is on the way",
    deliver: "Delivered by rider",
  };
  const statements: D1PreparedStatement[] = [
    action === "deliver"
      ? deliveredEventStatement(c.env.DB, {
          eventKey: deliveredEventKeyForOrder(orderId),
          orderId,
          actorType: "rider",
          actorId: user.id,
          now,
        })
      : eventStatement(c.env.DB, orderId, toStatus, notes[action], "rider", user.id, now),
  ];
  // COD cash changes hands at the door: mark collected (platform reconciliation is Phase 3).
  if (action === "deliver" && ((order.tender_type as string | null) ?? order.payment_method) === "cod" && order.payment_status === "cod_due") {
    statements.push(
      c.env.DB.prepare("UPDATE orders SET payment_status = 'paid', updated_at = ? WHERE id = ?").bind(now, orderId),
    );
  }
  // Exact delivery-time points were persisted by the delivered status claim.
  if (action === "deliver" && deliveryPoints != null) {
    const earnStmt = loyaltyEarnStatement(c.env.DB, {
      userId: String(order.user_id),
      points: deliveryPoints,
      sourceKey: earnSourceKeyForOrder(orderId),
      orderId,
      subscriptionId: await activeSubscriptionId(c.env.DB, String(order.user_id), now),
      now,
    });
    if (earnStmt) statements.push(earnStmt);
  }
  await c.env.DB.batch(statements);
  if (parentForSub) {
    await recomputeParentStatus(c.env.DB, parentForSub.id).catch(() => undefined);
  }
  pushInBackground(
    c,
    sendPushToUser(
      c.env.DB,
      c.env,
      String(order.user_id),
      `Order ${String(order.order_code)} update`,
      notes[action],
      { orderId, type: "order_status", status: toStatus },
    ),
  );
  return c.json({ order: await serializeOrder(c.env.DB, orderId) });
});


// ── Hybrid assignment offers ────────────────────────────────────────────────

app.get("/assignment-offers", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const now = Date.now();
  const stale = await c.env.DB.prepare(
    "SELECT order_id, parent_order_id FROM rider_assignment_offers WHERE rider_id = ? AND status = 'offered' AND expires_at <= ?",
  ).bind(rider.id, now).all<{ order_id: string | null; parent_order_id: string | null }>();
  for (const row of stale.results ?? []) {
    const targetId = row.parent_order_id ?? row.order_id;
    if (targetId) await expireAndAdvance(c.env.DB, c.env, c, targetId);
  }
  const rows = await c.env.DB.prepare(
    `SELECT a.id, a.order_id, a.parent_order_id, a.expires_at,
            COALESCE(o.order_code, p.order_code) AS order_code,
            COALESCE(o.total_poisha, p.total_poisha) AS total_poisha,
            COALESCE(o.delivery_fee_poisha, p.delivery_fee_poisha) AS delivery_fee_poisha,
            COALESCE(o.address_text, p.address_text) AS delivery_address,
            COALESCE(o.lat, p.lat) AS cust_lat, COALESCE(o.lng, p.lng) AS cust_lng,
            r.name AS restaurant_name, r.address_text AS pickup_address, r.lat AS r_lat, r.lng AS r_lng
     FROM rider_assignment_offers a
     LEFT JOIN orders o ON o.id = a.order_id
     LEFT JOIN parent_orders p ON p.id = a.parent_order_id
     LEFT JOIN restaurants r ON r.id = COALESCE(o.restaurant_id, (SELECT s.restaurant_id FROM orders s WHERE s.parent_order_id = p.id ORDER BY s.pickup_sequence ASC, s.placed_at ASC LIMIT 1))
     WHERE a.rider_id = ? AND a.status = 'offered' AND a.expires_at > ?
     ORDER BY a.expires_at ASC`,
  ).bind(rider.id, now).all<Record<string, unknown>>();
  const items = [];
  for (const r of rows.results ?? []) {
    const pickupDistanceKm =
      rider.current_lat != null && rider.current_lng != null && r.r_lat != null && r.r_lng != null
        ? Math.round(haversineKm({ lat: r.r_lat as number, lng: r.r_lng as number }, { lat: rider.current_lat, lng: rider.current_lng }) * 100) / 100
        : null;
    const deliveryDistanceKm =
      r.r_lat != null && r.r_lng != null && r.cust_lat != null && r.cust_lng != null
        ? Math.round(haversineKm({ lat: r.r_lat as number, lng: r.r_lng as number }, { lat: r.cust_lat as number, lng: r.cust_lng as number }) * 100) / 100
        : null;
    let pickups: Array<Record<string, unknown>> | null = null;
    if (r.parent_order_id) {
      const subRows = await c.env.DB.prepare(
        `SELECT o.id, o.status, o.pickup_sequence, r2.name AS business_name, r2.address_text AS pickup_address, r2.lat AS r_lat, r2.lng AS r_lng
         FROM orders o JOIN restaurants r2 ON r2.id = o.restaurant_id
         WHERE o.parent_order_id = ? ORDER BY o.pickup_sequence ASC, o.placed_at ASC`,
      ).bind(r.parent_order_id as string).all<Record<string, unknown>>();
      const itemRows = await c.env.DB.prepare(
        `SELECT oi.order_id, oi.name, oi.qty FROM order_items oi
         WHERE oi.order_id IN (SELECT id FROM orders WHERE parent_order_id = ?) ORDER BY oi.rowid`,
      ).bind(r.parent_order_id as string).all<Record<string, unknown>>();
      const itemsBySub = new Map<string, Array<Record<string, unknown>>>();
      for (const ir of itemRows.results ?? []) {
        const arr = itemsBySub.get(String(ir.order_id)) ?? [];
        arr.push({ name: ir.name, qty: ir.qty });
        itemsBySub.set(String(ir.order_id), arr);
      }
      pickups = (subRows.results ?? []).map((sub) => ({
        subOrderId: sub.id,
        businessName: sub.business_name,
        pickupAddress: sub.pickup_address ?? null,
        pickupLat: sub.r_lat ?? null,
        pickupLng: sub.r_lng ?? null,
        status: sub.status,
        pickupSequence: sub.pickup_sequence,
        items: itemsBySub.get(String(sub.id)) ?? [],
      }));
    }
    items.push({
      id: r.id,
      orderId: r.parent_order_id ?? r.order_id,
      parentOrderId: r.parent_order_id ?? null,
      orderCode: r.order_code,
      restaurantName: r.restaurant_name,
      pickupAddress: r.pickup_address ?? null,
      deliveryAddress: r.delivery_address ?? null,
      distanceKm: pickupDistanceKm,
      deliveryDistanceKm,
      estimatedEarningsPoisha: r.delivery_fee_poisha,
      totalPoisha: r.total_poisha,
      expiresAt: r.expires_at,
      pickups,
    });
  }
  return c.json({ items });
});

app.post("/assignment-offers/:id/accept", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const offer = await c.env.DB.prepare("SELECT order_id, parent_order_id FROM rider_assignment_offers WHERE id = ?")
    .bind(c.req.param("id")).first<{ order_id: string | null; parent_order_id: string | null }>();
  if (!offer) return c.json({ error: "offer_not_found" }, 404);
  const result = await acceptOffer(c.env.DB, c.env, c, c.req.param("id"), rider.id, user.id);
  if ("error" in result) return c.json({ error: result.error }, result.status as 403 | 404 | 409 | 410);
  return c.json({ ok: true, orderId: offer.parent_order_id ?? offer.order_id });
});

app.post("/assignment-offers/:id/decline", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await riderForUser(c.env.DB, user.id);
  if (!rider) return c.json({ error: "not_registered_as_rider" }, 404);
  const offer = await c.env.DB.prepare("SELECT order_id, parent_order_id FROM rider_assignment_offers WHERE id = ?")
    .bind(c.req.param("id")).first<{ order_id: string | null; parent_order_id: string | null }>();
  if (!offer) return c.json({ error: "offer_not_found" }, 404);
  const result = await declineOffer(c.env.DB, c.env, c, c.req.param("id"), rider.id);
  if ("error" in result) return c.json({ error: result.error }, result.status as 403 | 404 | 409 | 410);
  return c.json({ ok: true, nextStatus: result.next.status });
});

export default app;

/** Public restaurant-rider tracking link endpoints (token-authenticated, no account). */
export const publicTrackApp = new Hono<{ Bindings: Env }>();

publicTrackApp.get("/:token/location", async (c) => {
  const tokenHash = await sha256Hex(c.req.param("token"));
  const order = await c.env.DB.prepare(
    "SELECT id, order_code, status, lat, lng FROM orders WHERE tracking_token_hash = ?",
  ).bind(tokenHash).first<{ id: string; order_code: string; status: string; lat: number | null; lng: number | null }>();
  if (!order) return c.json({ error: "invalid_tracking_link" }, 404);
  const loc = await getOrderLocation(c.env, order.id);
  const distanceKm =
    loc && order.lat != null && order.lng != null
      ? Math.round(haversineKm({ lat: order.lat, lng: order.lng }, loc) * 100) / 100
      : null;
  return c.json({
    orderCode: order.order_code,
    status: order.status,
    available: Boolean(loc),
    lat: loc?.lat ?? null,
    lng: loc?.lng ?? null,
    updatedAt: loc?.updatedAt ?? null,
    distanceKm,
  });
});

publicTrackApp.post("/:token/location", async (c) => {
  const tokenHash = await sha256Hex(c.req.param("token"));
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  if (!isValidLatLng(b.lat, b.lng)) return c.json({ error: "valid_lat_lng_required" }, 400);
  const order = await c.env.DB.prepare("SELECT id FROM orders WHERE tracking_token_hash = ?")
    .bind(tokenHash)
    .first<{ id: string }>();
  if (!order) return c.json({ error: "invalid_tracking_link" }, 404);
  await putOrderLocation(c.env, order.id, {
    lat: b.lat as number,
    lng: b.lng as number,
    updatedAt: Date.now(),
    riderId: null,
  });
  return c.json({ ok: true });
});
