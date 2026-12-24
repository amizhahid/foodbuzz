import { fundingAdmin } from "./funding";
import { reportingState, reportWindow, resetStatistics } from "../lib/reportWindow";
import { activateFresh, fullStatus, openingSummary } from "../lib/freshStart";
import { adminSettlement } from "./riderSettlement";
import { adminPartnerWallet } from "./partnerWallet";
import { onlineMinutes } from "../lib/riderHours";
import { Hono, type Context } from "hono";
import type { Env, UserRow } from "../env";
import { requireUser } from "../lib/auth";
import { canTransition, eventStatement } from "../lib/orderStatus";
import { haversineKm } from "../lib/pricing";
import { serializeOrder, serializeOrders, loadParentOrder, serializeParentAsOrder, recomputeParentStatus, recomputeParentTotals, restockOrderStock, singlePrepaidRefundStatements } from "./orders";
import { cancelActiveOffer, createNextOffer, expireAndAdvance, getAssignmentView } from "../lib/assignment";
import { generateOtpCode, randomId } from "../lib/crypto";
import { pushInBackground, sendPushToUser } from "../lib/push";
import { serializeGlobalCategory, slugifyCategory } from "./categories";
import { purgePublicCaches } from "../lib/cache";
import { getOrderRoutingConfig, saveOrderRoutingConfig } from "../lib/orderRouting";
import { parseCuisineIds } from "./discovery";
import {
  applyManualAdjustment,
  creditEntryStatement,
  debitAmountForOrder,
  debitAmountForParent,
  ensureWalletAccount,
  expireStaleReservations,
  walletBalances,
  WALLET_EFFECT_SQL,
} from "../lib/wallet";
import { walletTxnStatus, type WalletTxnRow } from "./wallet";
import { listStuckOrders } from "../lib/cron";
import operations from "./adminOperations";
import { getAdminSettlements } from "../lib/settlement";
import { CLAIM_SLA_MINUTES, claimAgeMinutes, isClaimSlaOverdue } from "../lib/paymentClaims";
import { recomputeRestaurantRating } from "./social";
import {
  IMAGE_TYPES,
  MAX_IMAGE_BYTES,
  serializeBranding,
  storeImageBytes,
  updateRestaurantBranding,
} from "../services/profile";

type Ctx = Context<{ Bindings: Env }>;

/** Returns {user} or an error status: 401 unauthenticated, 403 non-admin. */
async function requireAdmin(c: Ctx): Promise<{ user: UserRow | null; status: 200 | 401 | 403 }> {
  const user = await requireUser(c);
  if (!user) return { user: null, status: 401 };
  if (user.role !== "admin") return { user: null, status: 403 };
  return { user, status: 200 };
}

const app = new Hono<{ Bindings: Env }>();
app.route("/funding", fundingAdmin);
app.route("/rider-settlement", adminSettlement);
app.route("/partner-wallet", adminPartnerWallet);
app.route("/operations", operations);
app.get("/fresh-start", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (!user || status !== 200) return c.json({error: status === 401 ? "unauthorized" : "admin_only"}, status);
  c.header("Cache-Control","no-store");
  const now = Date.now();
  const state = await reportingState(c.env,now);
  const summary = await openingSummary(c.env.DB,now);
  const full = await fullStatus(c.env,user,summary);
  return c.json({...state,summary,full,now,candidate:c.env.FRESH_START_ID ?? null,
    statisticsAvailable:c.env.freshState !== "maintenance"});
});

app.post("/fresh-start", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (!user || status !== 200) return c.json({error: status === 401 ? "unauthorized" : "admin_only"}, status);
  const body = await c.req.json().catch(() => null);
  const now = Date.now();
  const current = await reportingState(c.env,now);
  if (!["statistics","full"].includes(body?.mode) || body.environment !== current.environment ||
      body.confirm !== (body.mode === "full" ? "FULL FRESH START" : "RESET STATISTICS"))
    return c.json({error:"confirmation_required"},422);
  if (current.scheduled || body.revision !== current.revision || !Number.isSafeInteger(body.now) ||
      body.now > now || now - body.now > 300000) return c.json({error:"reset_changed"},409);
  if (body.mode === "statistics") {
    if (c.env.freshState === "maintenance" || !await resetStatistics(c.env,user.id,current.revision,now))
      return c.json({error:"reset_changed"},409);
  } else {
    const summary = await openingSummary(c.env.DB,now);
    const status = await fullStatus(c.env,user,summary);
    if (!["ready","test"].includes(status) || body.candidate !== c.env.FRESH_START_ID ||
        body.full !== status || Object.keys(summary).some(k => body.summary?.[k] !== summary[k]) ||
        !await activateFresh(c.env,user,now)) return c.json({error:"reset_changed"},409);
  }
  return c.json({launchAt:now,mode:body.mode});
});
app.get("/order-routing", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  return c.json({ config: await getOrderRoutingConfig(c.env.DB,c.env) });
});
app.patch("/order-routing", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = await c.req.json().catch(() => ({})) as Record<string,unknown>;
  if(!body || typeof body!=="object" || !Object.keys(body).length || Object.keys(body).some(k=>![
    "strategy","autoEscalation","autoCancelUnresponsiveOrders","enabled","assignmentPaused","version","offerTimeoutSec","offerDistanceKm","offerRetries",
    "restaurantResponseTimeoutSec","reminderAfterSec","adminAlertAfterSec","interventionAfterSec",
  ].includes(k))) return c.json({error:"invalid_routing_config"},422);
  if (body.strategy !== undefined && (typeof body.strategy!=="string" || !["restaurant_first","rider_first","parallel"].includes(body.strategy))) return c.json({error:"invalid_routing_strategy"},422);
  if (["enabled","assignmentPaused","autoCancelUnresponsiveOrders"].some(k=>body[k]!==undefined && typeof body[k]!=="boolean")) return c.json({error:"invalid_switch"},422);
  if (body.autoCancelUnresponsiveOrders === true) return c.json({error:"automatic_cancellation_disabled"},422);
  if (body.autoEscalation !== undefined && typeof body.autoEscalation !== "boolean") return c.json({error:"invalid_auto_escalation"},422);
  if(!Number.isSafeInteger(body.version)) return c.json({error:"routing_version_required"},422);
  for(const [key,min,max] of [["offerTimeoutSec",10,300],["offerDistanceKm",1,100],["offerRetries",0,10]] as const) {
    const value=body[key];
    if(value!=null && (typeof value!=="number" || !Number.isFinite(value) || (key!=="offerDistanceKm" && !Number.isInteger(value)) || value<min || value>max))
      return c.json({error:"invalid_assignment_limit",field:key},422);
  }
  for (const [field, min, max] of [
    ["restaurantResponseTimeoutSec",30,1800],["reminderAfterSec",30,1800],
    ["adminAlertAfterSec",60,3600],["interventionAfterSec",60,7200],
  ] as const) {
    const value = body[field];
    if (value !== undefined && (typeof value !== "number" || !Number.isInteger(value) || value < min || value > max)) {
      return c.json({error:"invalid_routing_time",field},422);
    }
  }
  try {
    const config = await saveOrderRoutingConfig(c.env.DB,c.env,user.id,body as any);
    return c.json({config});
  } catch (e) {
    if(e instanceof Error && e.message==="routing_changed") return c.json({error:"routing_changed"},409);
    return c.json({error:"invalid_routing_config"},422);
  }
});


// Dashboard dates are calendar dates in Bangladesh (UTC+6), independent of
// the browser's timezone. Compare the same elapsed portion of each period.
app.get("/dashboard", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const days = Number(c.req.query("days") ?? 1);
  if (![1, 7, 30].includes(days)) return c.json({error:"invalid_days"},400);
  const day = 86400000, now = Date.now(), offset = 6 * 3600000;
  const { start, prevStart, launchAt, comparable } = await reportWindow(c.env, days, now);
  const span = days * day, bucket = days === 1 ? 3600000 : day;
  const chartStart = Math.floor((start + offset) / bucket) * bucket - offset;
  const db = c.env.DB;
  const checkouts = `WITH checkouts AS (
    SELECT placed_at,status,user_id,total_poisha,payment_status FROM orders
      WHERE parent_order_id IS NULL AND placed_at BETWEEN ?1 AND ?2
    UNION ALL SELECT placed_at,status,user_id,total_poisha,payment_status FROM parent_orders
      WHERE placed_at BETWEEN ?1 AND ?2
  ), periods AS (
    SELECT *, placed_at >= ?3 AS current_period,
      CAST(((placed_at - ?7) % ?4) / ?5 AS INTEGER) AS bucket,
      CASE WHEN payment_status='paid' THEN total_poisha ELSE 0 END AS paid
    FROM checkouts WHERE placed_at >= ?3 OR placed_at <= ?6
  )`;
  const params = [prevStart,now,start,span,bucket,now-span,chartStart-span];
  const [series,totals,queue,top] = await Promise.all([
    db.prepare(`${checkouts} SELECT current_period AS currentPeriod, bucket,status,count(*) AS orders,
      sum(paid) AS revenue FROM periods GROUP BY current_period,bucket,status ORDER BY bucket`).bind(...params).all(),
    db.prepare(`${checkouts} SELECT current_period AS currentPeriod, count(DISTINCT user_id) AS customers,
      count(*) AS orders, sum(paid) AS revenue FROM periods GROUP BY current_period`).bind(...params).all(),
    db.prepare(`SELECT
      (SELECT count(*) FROM riders r JOIN users u ON u.id=r.user_id WHERE r.is_online=1 AND r.is_active=1 AND r.is_verified=1 AND u.is_active=1 AND u.deleted_at IS NULL) AS online,
      (SELECT count(*) FROM payment_claims WHERE status='pending') AS claims,
      (SELECT count(*) FROM wallet_funding WHERE status='pending') AS funding,
      (SELECT count(*) FROM order_routing_state WHERE intervention_at IS NOT NULL AND resolved_at IS NULL) AS interventions`).first(),
    db.prepare(`SELECT r.name, count(*) AS orders FROM orders o JOIN restaurants r ON r.id=o.restaurant_id
      WHERE o.placed_at BETWEEN ? AND ? AND o.status='delivered' AND r.is_active=1
      GROUP BY r.id ORDER BY orders DESC,r.name LIMIT 5`).bind(start,now).all(),
  ]);
  return c.json({start:chartStart,reportStart:start,launchAt,comparable,now,days,series:series.results,totals:totals.results,queue,top:top.results});
});

// Growth analytics for admin: revenue quality, funnel, customers, business
// and rider leaderboards, promo/membership ROI, demand timing/zones and
// outstanding liabilities. Bangladesh calendar periods like /dashboard;
// previous period included for deltas. All aggregates are bounded by the
// selected period (max 90 days) to stay within D1 free-tier budgets.
app.get("/growth", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const days = Number(c.req.query("days") ?? 30);
  if (![1, 7, 30, 90].includes(days)) return c.json({ error: "invalid_days" }, 400);
  const DAY = 86400000, now = Date.now();
  const { start, prevStart, launchAt, comparable } = await reportWindow(c.env, days, now);
  const db = c.env.DB;
  const num = (v: unknown) => (typeof v === "number" && Number.isFinite(v) ? v : 0);
  const checkoutCte = `WITH checkouts AS (
    SELECT placed_at,status,user_id,total_poisha,payment_status,payment_method,tender_type,promo_id,parent_order_id FROM orders WHERE parent_order_id IS NULL
    UNION ALL SELECT placed_at,status,user_id,total_poisha,payment_status,payment_method,tender_type,promo_id,id FROM parent_orders
  )`;
  type BizAgg = { sales: number; standalone: number; subtotal: number; discounts: number; fees: number; earnings: number; commission: number };
  const bizAggSql = `SELECT IFNULL(SUM(o.total_poisha),0) AS sales, COUNT(*) FILTER (WHERE o.parent_order_id IS NULL) AS standalone,
      IFNULL(SUM(o.subtotal_poisha),0) AS subtotal, IFNULL(SUM(o.discount_poisha),0) AS discounts,
      IFNULL(SUM(o.delivery_fee_poisha),0) AS fees,
      IFNULL(SUM(o.subtotal_poisha-COALESCE(s.commission,ROUND(o.subtotal_poisha*r.commission_percent/100.0))-COALESCE(s.discount,0)+COALESCE(s.delivery,0)),0) AS earnings,
      IFNULL(SUM(COALESCE(s.commission,ROUND(o.subtotal_poisha*r.commission_percent/100.0))),0) AS commission
    FROM orders o JOIN restaurants r ON r.id = o.restaurant_id
    LEFT JOIN partner_sales s ON s.order_id=o.id
    WHERE o.status = 'delivered' AND o.placed_at >= ? AND o.placed_at < ?`;
  const [
    guestFunnel, bizAgg, bizPrevAgg, checkoutAgg, funnelAgg, cartsRow, newCustRow, repeatRow,
    bizRows, bizPrevRows, riderLegacyRows, riderParentRows, offerRows,
    promoRows, promoRevenueRows, memberRow, memberOrderRow, grocerySplit,
    hourRows, zoneRows, liabilityRow, refundDueRow, claimsAgingRows, topCustRows, prepByBiz, parentAgg, parentPrevAgg,
  ] = await Promise.all([
    db.prepare(`SELECT COUNT(*) AS visits, COUNT(*) FILTER(WHERE stage>=2) AS carts,
        COUNT(*) FILTER(WHERE stage>=3) AS checkoutStarts, COUNT(*) FILTER(WHERE stage=4) AS signedIn,
        COUNT(v.checkout) AS placed, COUNT(*) FILTER(WHERE COALESCE(p.status,o.status)='delivered') AS delivered
      FROM guest_visits v LEFT JOIN orders o ON v.multi=0 AND o.id=v.checkout
      LEFT JOIN parent_orders p ON v.multi=1 AND p.id=v.checkout
      WHERE v.started BETWEEN ? AND ?`).bind(start,now).first(),
    db.prepare(bizAggSql).bind(start, now + 1).first<BizAgg>(),
    db.prepare(bizAggSql).bind(prevStart, start).first<BizAgg>(),
    db.prepare(`${checkoutCte} SELECT COUNT(*) AS placed,
        IFNULL(SUM(CASE WHEN status='delivered' THEN 1 ELSE 0 END),0) AS delivered,
        IFNULL(SUM(CASE WHEN payment_status='paid' THEN total_poisha ELSE 0 END),0) AS paidRevenue
      FROM checkouts WHERE placed_at >= ?1 AND placed_at < ?2`).bind(start, now + 1).first<{ placed: number; delivered: number; paidRevenue: number }>(),
    db.prepare(`${checkoutCte} SELECT status, COUNT(*) AS n FROM checkouts WHERE placed_at >= ?1 AND placed_at < ?2 GROUP BY status`).bind(start, now + 1).all<{ status: string; n: number }>(),
    db.prepare(`SELECT COUNT(*) AS views, COUNT(added) AS n, COUNT(ordered) AS converted
      FROM browse_days WHERE day BETWEEN ? AND ? AND viewed BETWEEN ? AND ?`)
      .bind(Math.floor((start+21600000)/86400000), Math.floor((now+21600000)/86400000),start,now)
      .first<{views:number;n:number;converted:number}>(),
    db.prepare("SELECT COUNT(*) AS n FROM users WHERE role='customer' AND deleted_at IS NULL AND created_at >= ? AND created_at < ?").bind(start, now + 1).first<{ n: number }>(),
    db.prepare(`${checkoutCte} SELECT COUNT(*) AS n FROM (SELECT user_id FROM checkouts WHERE status='delivered' AND placed_at >= ?1 AND placed_at < ?2 GROUP BY user_id HAVING COUNT(*) >= 2)`).bind(start, now + 1).first<{ n: number }>(),
    // Restaurant sales leaderboard (delivered, with commission/earnings).
    db.prepare(`SELECT r.id AS id, r.name AS name, IFNULL(r.business_type,'restaurant') AS kind,
        IFNULL(SUM(o.total_poisha),0) AS sales, COUNT(*) AS orders,
        IFNULL(SUM(o.subtotal_poisha),0) AS subtotal,
        IFNULL(SUM(COALESCE(s.commission,ROUND(o.subtotal_poisha*r.commission_percent/100.0))),0) AS commission,
        IFNULL(SUM(o.subtotal_poisha-COALESCE(s.commission,ROUND(o.subtotal_poisha*r.commission_percent/100.0))-COALESCE(s.discount,0)+COALESCE(s.delivery,0)),0) AS earnings,
        r.commission_percent AS commissionPercent, r.rating_avg AS ratingAvg, r.rating_count AS ratingCount
      FROM orders o JOIN restaurants r ON r.id = o.restaurant_id
      LEFT JOIN partner_sales s ON s.order_id=o.id
      WHERE o.status='delivered' AND o.placed_at >= ? AND o.placed_at < ?
      GROUP BY r.id ORDER BY sales DESC LIMIT 10`).bind(start, now + 1).all<Record<string, unknown>>(),
    db.prepare(`SELECT o.restaurant_id AS id, COUNT(*) AS orders, IFNULL(SUM(o.total_poisha),0) AS sales
      FROM orders o WHERE o.status='delivered' AND o.placed_at >= ? AND o.placed_at < ? GROUP BY o.restaurant_id`).bind(prevStart, start).all<{ id: string; orders: number; sales: number }>(),
    // Rider leaderboard: legacy deliveries + multi-store parents (once).
    db.prepare(`SELECT rider_id AS id, COUNT(*) AS deliveries, IFNULL(SUM(delivery_fee_poisha),0) AS fees,
        IFNULL(SUM(CASE WHEN COALESCE(tender_type,payment_method)='cod' THEN total_poisha ELSE 0 END),0) AS cod,
        IFNULL(SUM(CASE WHEN COALESCE(tender_type,payment_method)='cod' THEN 1 ELSE 0 END),0) AS codOrders
      FROM orders WHERE rider_id IS NOT NULL AND status='delivered' AND parent_order_id IS NULL AND placed_at >= ? AND placed_at < ? GROUP BY rider_id`).bind(start, now + 1).all<Record<string, unknown>>(),
    db.prepare(`SELECT rider_id AS id, COUNT(*) AS deliveries, IFNULL(SUM(delivery_fee_poisha),0) AS fees,
        IFNULL(SUM(CASE WHEN COALESCE(tender_type,payment_method)='cod' THEN total_poisha ELSE 0 END),0) AS cod,
        IFNULL(SUM(CASE WHEN COALESCE(tender_type,payment_method)='cod' THEN 1 ELSE 0 END),0) AS codOrders
      FROM parent_orders WHERE rider_id IS NOT NULL AND status='delivered' AND placed_at >= ? AND placed_at < ? GROUP BY rider_id`).bind(start, now + 1).all<Record<string, unknown>>(),
    db.prepare(`SELECT rider_id AS id, status, COUNT(*) AS n FROM rider_assignment_offers WHERE offered_at >= ? AND offered_at < ? GROUP BY rider_id, status`).bind(start, now + 1).all<{ id: string; status: string; n: number }>().catch(() => ({ results: [] as { id: string; status: string; n: number }[] })),
    db.prepare(`SELECT p.id AS id, p.code AS code, p.type AS type, COUNT(*) AS redemptions,
        IFNULL(SUM(pr.discount_poisha),0) AS discountGiven
      FROM promo_redemptions pr JOIN promos p ON p.id = pr.promo_id
      WHERE pr.created_at >= ? AND pr.created_at < ? GROUP BY p.id ORDER BY discountGiven DESC LIMIT 10`).bind(start, now + 1).all<Record<string, unknown>>(),
    db.prepare(`SELECT promo_id AS id, COUNT(*) AS orders, IFNULL(SUM(total_poisha),0) AS revenue
      FROM orders WHERE status='delivered' AND promo_id IS NOT NULL AND placed_at >= ? AND placed_at < ? GROUP BY promo_id`).bind(start, now + 1).all<{ id: string; orders: number; revenue: number }>(),
    db.prepare(`SELECT
        (SELECT COUNT(*) FROM user_subscriptions WHERE status='active' AND ends_at > ?) AS activeNow,
        (SELECT COUNT(*) FROM user_subscriptions WHERE starts_at >= ? AND starts_at < ?) AS newInPeriod,
        (SELECT IFNULL(SUM(discount_poisha),0) FROM membership_benefit_usage WHERE status='applied' AND created_at >= ? AND created_at < ?) AS benefitCost`).bind(now, start, now + 1, start, now + 1).first<{ activeNow: number; newInPeriod: number; benefitCost: number }>().catch(() => ({ activeNow: 0, newInPeriod: 0, benefitCost: 0 })),
    // Delivered checkouts that used a membership benefit in-period (member AOV proxy).
    db.prepare(`${checkoutCte} SELECT COUNT(*) AS orders, IFNULL(SUM(total_poisha),0) AS sales FROM checkouts
      WHERE status='delivered' AND placed_at >= ?1 AND placed_at < ?2
        AND EXISTS (SELECT 1 FROM membership_benefit_usage u WHERE u.parent_order_id = checkouts.parent_order_id AND u.created_at >= ?1 AND u.created_at < ?2)`).bind(start, now + 1).first<{ orders: number; sales: number }>().catch(() => ({ orders: 0, sales: 0 })),
    db.prepare(`SELECT IFNULL(business_type,'restaurant') AS kind, COUNT(*) AS orders, IFNULL(SUM(total_poisha),0) AS sales
      FROM orders WHERE status='delivered' AND placed_at >= ? AND placed_at < ? GROUP BY kind`).bind(start, now + 1).all<{ kind: string; orders: number; sales: number }>(),
    db.prepare(`${checkoutCte} SELECT CAST(strftime('%H', (placed_at + 21600000) / 1000, 'unixepoch') AS INTEGER) AS hour, COUNT(*) AS n
      FROM checkouts WHERE placed_at >= ?1 AND placed_at < ?2 GROUP BY hour ORDER BY hour`).bind(start, now + 1).all<{ hour: number; n: number }>(),
    db.prepare(`SELECT COALESCE(z.name,'Unzoned') AS name, COUNT(*) AS orders, IFNULL(SUM(o.total_poisha),0) AS sales
      FROM orders o LEFT JOIN restaurants r ON r.id = o.restaurant_id LEFT JOIN delivery_zones z ON z.id = r.zone_id
      WHERE o.status='delivered' AND o.placed_at >= ? AND o.placed_at < ? GROUP BY COALESCE(z.name,'Unzoned') ORDER BY sales DESC LIMIT 10`).bind(start, now + 1).all<{ name: string; orders: number; sales: number }>(),
    db.prepare(`SELECT
        (SELECT IFNULL(SUM(${WALLET_EFFECT_SQL}),0) FROM wallet_ledger) AS walletOutstanding,
        (SELECT IFNULL(SUM(points),0) FROM loyalty_ledger) AS pointsOutstanding,
        (SELECT IFNULL(SUM(discount_poisha),0) FROM promo_redemptions WHERE created_at >= ? AND created_at < ?) AS promoCost`).bind(start, now + 1).first<{ walletOutstanding: number; pointsOutstanding: number; promoCost: number }>(),
    db.prepare(`SELECT COUNT(*) AS count,COALESCE(SUM(due),0) AS amount FROM (
      SELECT (SELECT amount_poisha FROM payment_claims WHERE order_id=o.id AND status='verified'
              ORDER BY created_at DESC LIMIT 1) AS due
        FROM orders o WHERE parent_order_id IS NULL AND status IN ('cancelled','rejected')
          AND payment_status='paid' AND COALESCE(tender_type,payment_method) IN ('bkash','nagad')
      UNION ALL
      SELECT MAX(0,(SELECT amount_poisha FROM payment_claims WHERE parent_order_id=p.id AND status='verified'
              ORDER BY created_at DESC LIMIT 1)-p.total_poisha)
        FROM parent_orders p WHERE payment_status='refund_due'
    ) WHERE due>0`).first<{ count: number; amount: number }>(),
    db.prepare(`SELECT CASE WHEN created_at >= ? - 3600000 THEN 'lt1h' WHEN created_at >= ? - 21600000 THEN 'h1_6' WHEN created_at >= ? - 86400000 THEN 'h6_24' ELSE 'over24' END AS bucket, COUNT(*) AS n
      FROM payment_claims WHERE status='pending' GROUP BY bucket`).bind(now, now, now).all<{ bucket: string; n: number }>(),
    db.prepare(`${checkoutCte} SELECT c.user_id AS id, u.email AS email, u.display_name AS name, COUNT(*) AS orders, IFNULL(SUM(c.total_poisha),0) AS sales
      FROM checkouts c JOIN users u ON u.id = c.user_id
      WHERE c.status='delivered' AND c.placed_at >= ?1 AND c.placed_at < ?2 AND u.deleted_at IS NULL
      GROUP BY c.user_id ORDER BY sales DESC LIMIT 10`).bind(start, now + 1).all<Record<string, unknown>>(),
    // Avg prep minutes per business (placed -> ready events).
    db.prepare(`SELECT restaurant_id AS id, AVG(ready_at - placed_at) / 60000.0 AS minutes FROM (
        SELECT o.id, o.restaurant_id,
          MIN(CASE WHEN e.status='placed' THEN e.created_at END) AS placed_at,
          MIN(CASE WHEN e.status='ready' THEN e.created_at END) AS ready_at
        FROM orders o JOIN order_events e ON e.order_id = o.id
        WHERE o.placed_at >= ? AND o.placed_at < ? AND e.status IN ('placed','ready')
        GROUP BY o.id
      ) WHERE placed_at IS NOT NULL AND ready_at IS NOT NULL AND ready_at >= placed_at GROUP BY restaurant_id`).bind(start, now + 1).all<{ id: string; minutes: number }>().catch(() => ({ results: [] as { id: string; minutes: number }[] })),
    // Multi-store parents carry the single delivery fee; suborders carry 0,
    // so add delivered parents' fees to both fees and GMV (customer totals).
    db.prepare("SELECT IFNULL(SUM(delivery_fee_poisha),0) AS fees FROM parent_orders WHERE status='delivered' AND placed_at >= ? AND placed_at < ?").bind(start, now + 1).first<{ fees: number }>(),
    db.prepare("SELECT COUNT(*) AS checkouts, IFNULL(SUM(delivery_fee_poisha),0) AS fees FROM parent_orders WHERE status='delivered' AND placed_at >= ? AND placed_at < ?").bind(prevStart, start).first<{ fees: number; checkouts: number }>(),
  ]);

  const biz = (bizAgg ?? {}) as BizAgg;
  const bizPrev = (bizPrevAgg ?? {}) as BizAgg;
  const bizAdj = { ...biz, sales: num(biz.sales) + num(parentAgg?.fees), fees: num(biz.fees) + num(parentAgg?.fees) };
  const bizPrevAdj = { ...bizPrev, sales: num(bizPrev.sales) + num(parentPrevAgg?.fees), fees: num(bizPrev.fees) + num(parentPrevAgg?.fees) };
  const byStatus: Record<string, number> = {};
  for (const r of funnelAgg.results ?? []) byStatus[r.status] = r.n;
  const placed = num(checkoutAgg?.placed);
  const delivered = num((funnelAgg.results ?? []).find((r) => r.status === "delivered")?.n ?? checkoutAgg?.delivered);

  // Businesses with previous-period sales for mover deltas + prep times.
  const prevByBiz = new Map((bizPrevRows.results ?? []).map((r) => [r.id, r]));
  const prepByBizId = new Map((prepByBiz.results ?? []).map((r) => [r.id, r.minutes]));
  const businesses = (bizRows.results ?? []).map((r) => {
    const prev = prevByBiz.get(String(r.id));
    return {
      id: r.id, name: r.name, kind: r.kind,
      salesPoisha: num(r.sales), orders: num(r.orders), subtotalPoisha: num(r.subtotal),
      commissionPoisha: num(r.commission), earningsPoisha: num(r.earnings),
      commissionPercent: num(r.commissionPercent),
      ratingAvg: num(r.ratingAvg), ratingCount: num(r.ratingCount),
      previousSalesPoisha: prev ? num(prev.sales) : 0,
      avgPrepMinutes: prepByBizId.has(String(r.id)) ? Math.round(num(prepByBizId.get(String(r.id))) * 10) / 10 : null,
    };
  });
  const zeroOrderBusinesses = num((await db.prepare(
    `SELECT COUNT(*) AS n FROM restaurants r WHERE r.is_active=1 AND NOT EXISTS (SELECT 1 FROM orders o WHERE o.restaurant_id=r.id AND o.placed_at >= ? AND o.placed_at < ?)`,
  ).bind(start, now + 1).first<{ n: number }>())?.n);

  // Riders: merge legacy + parent deliveries, then attach offer stats.
  const riderMap = new Map<string, { id: string; deliveries: number; feesPoisha: number; codPoisha: number; codOrders: number }>();
  const addRider = (rows: { results?: Record<string, unknown>[] }, withOffers: boolean) => {
    for (const row of rows.results ?? []) {
      const id = String(row.id);
      const e = riderMap.get(id) ?? { id, deliveries: 0, feesPoisha: 0, codPoisha: 0, codOrders: 0 };
      e.deliveries += num(row.deliveries); e.feesPoisha += num(row.fees);
      e.codPoisha += num(row.cod); e.codOrders += num(row.codOrders);
      riderMap.set(id, e);
    }
    void withOffers;
  };
  addRider(riderLegacyRows, false);
  addRider(riderParentRows, false);
  const offerMap = new Map<string, { accepted: number; declined: number }>();
  for (const r of offerRows.results ?? []) {
    const e = offerMap.get(r.id) ?? { accepted: 0, declined: 0 };
    if (r.status === "accepted") e.accepted += r.n;
    if (r.status === "declined") e.declined += r.n;
    offerMap.set(r.id, e);
  }
  const balances = await db.prepare("SELECT * FROM rider_net")
    .all<{ id: string; name: string | null; collected: number; deposited: number; earned:number; paid:number; balance:number }>();
  const hours = await onlineMinutes(db, start, now);
  const accounts = new Map(balances.results.map(r => [r.id, {
    id: r.id, name: r.name, onlineMinutes: hours.get(r.id) ?? 0,
    codDepositedPoisha: r.deposited, codOutstandingPoisha: Math.max(0,r.balance),
    riderCreditPoisha: Math.max(0,-r.balance), feeCreditsPoisha:r.earned, paidPoisha:r.paid, collectedPoisha:r.collected,
  }]));
  const riders = [...riderMap.values()]
    .filter(e => accounts.has(e.id))
    .map((e) => {
      const offers = offerMap.get(e.id) ?? { accepted: 0, declined: 0 };
      const decided = offers.accepted + offers.declined;
      return {
        ...e, ...accounts.get(e.id),
        offersAccepted: offers.accepted, offersDeclined: offers.declined,
        acceptanceRate: decided ? Math.round((offers.accepted / decided) * 1000) / 10 : null,
      };
    })
    .sort((a, b) => b.feesPoisha - a.feesPoisha)
    .slice(0, 10);
  const inactiveRiders = num((await db.prepare(
    `SELECT COUNT(*) AS n FROM riders rd JOIN users u ON u.id = rd.user_id
     WHERE rd.is_verified=1 AND rd.is_active=1 AND u.is_active=1 AND u.deleted_at IS NULL
       AND (rd.last_seen_at IS NULL OR rd.last_seen_at < ?)`,
  ).bind(now - 7 * DAY).first<{ n: number }>())?.n);

  // Promo ROI: redemptions/discounts joined with attributed delivered revenue.
  const promoRevenue = new Map((promoRevenueRows.results ?? []).map((r) => [r.id, r]));
  const promos = (promoRows.results ?? []).map((r) => {
    const rev = promoRevenue.get(String(r.id));
    return {
      id: r.id, code: r.code, type: r.type,
      redemptions: num(r.redemptions), discountGivenPoisha: num(r.discountGiven),
      orders: rev ? num(rev.orders) : 0, revenuePoisha: rev ? num(rev.revenue) : 0,
    };
  });

  const memberOrders = num(memberOrderRow?.orders);
  const reasonRows = await db.prepare(
      `SELECT reason, COUNT(*) AS n FROM (
         SELECT COALESCE(cancel_reason, 'Unspecified') AS reason FROM orders WHERE parent_order_id IS NULL AND status='cancelled' AND placed_at >= ? AND placed_at < ?
         UNION ALL SELECT COALESCE(cancel_reason, 'Unspecified') FROM parent_orders WHERE status='cancelled' AND placed_at >= ? AND placed_at < ?
       ) GROUP BY reason ORDER BY n DESC LIMIT 10`,
    ).bind(start, now + 1, start, now + 1).all<{ reason: string; n: number }>();
  const cancellationReasons = reasonRows.results.map((r) => ({ reason: r.reason, count: r.n }));
  const claimsAging: Record<string, number> = { lt1h: 0, h1_6: 0, h6_24: 0, over24: 0 };
  for (const r of claimsAgingRows.results ?? []) claimsAging[r.bucket] = r.n;

  return c.json({
    days, start, now, launchAt, comparable,
    revenue: {
      gmvPoisha: num(bizAdj.sales),
      subtotalPoisha: num(biz.subtotal),
      discountsPoisha: num(biz.discounts),
      deliveryFeesPoisha: num(bizAdj.fees),
      commissionPoisha: num(biz.commission),
      partnerEarningsPoisha: num(biz.earnings),
      paidRevenuePoisha: num(checkoutAgg?.paidRevenue),
      previous: {
        gmvPoisha: num(bizPrevAdj.sales), commissionPoisha: num(bizPrev.commission),
        partnerEarningsPoisha: num(bizPrev.earnings), orders: num(bizPrev.standalone) + num(parentPrevAgg?.checkouts),
      },
      deliveredOrders: delivered,
      takeRatePercent: num(biz.subtotal) ? Math.round((num(biz.commission) / num(biz.subtotal)) * 1000) / 10 : 0,
    },
    guestFunnel,
    funnel: {
      cartsCreated: num(cartsRow?.n),
      browseDays: num(cartsRow?.views),
      browseToCartPercent: cartsRow?.views ? Math.round(cartsRow.n*1000/cartsRow.views)/10 : null,
      placed,
      delivered,
      rejected: num(byStatus.rejected),
      cancelled: num(byStatus.cancelled),
      cartToOrderPercent: cartsRow?.n ? Math.round(cartsRow.converted*1000/cartsRow.n)/10 : null,
      deliveredPercent: placed ? Math.round((delivered / placed) * 1000) / 10 : null,
      cancellationReasons,
      byStatus,
    },
    customers: {
      newCustomers: num(newCustRow?.n),
      repeatCustomers: num(repeatRow?.n),
      top: (topCustRows.results ?? []).map((r) => ({
        id: r.id, name: r.name ?? null, email: r.email ?? null,
        orders: num(r.orders), salesPoisha: num(r.sales),
      })),
    },
    businesses,
    zeroOrderBusinesses,
    businessSplit: (grocerySplit.results ?? []).map((r) => ({ kind: r.kind, orders: r.orders, salesPoisha: r.sales })),
    riders,
    codAccounts: [...accounts.values()].filter(r => r.collectedPoisha || r.codDepositedPoisha || r.feeCreditsPoisha),
    inactiveVerifiedRiders: inactiveRiders,
    promos,
    membership: {
      activeNow: num(memberRow?.activeNow),
      newInPeriod: num(memberRow?.newInPeriod),
      benefitCostPoisha: num(memberRow?.benefitCost),
      memberOrdersInPeriod: memberOrders,
      memberAvgOrderPoisha: memberOrders ? Math.round(num(memberOrderRow?.sales) / memberOrders) : null,
    },
    demand: {
      byHour: (hourRows.results ?? []).map((r) => ({ hour: r.hour, orders: r.n })),
      byZone: (zoneRows.results ?? []).map((r) => ({ zone: r.name, orders: r.orders, salesPoisha: r.sales })),
    },
    liabilities: {
      walletOutstandingPoisha: num(liabilityRow?.walletOutstanding),
      pointsOutstanding: num(liabilityRow?.pointsOutstanding),
      pointsValuePoisha: Math.floor(num(liabilityRow?.pointsOutstanding) / 100),
      promoDiscountGivenPoisha: num(liabilityRow?.promoCost),
      refundDueCount: num(refundDueRow?.count),
      refundDuePoisha: num(refundDueRow?.amount),
      pendingClaimsAging: claimsAging,
    },
  });
});

// Cash handovers use the net balance less pending electronic transfers.
app.post("/riders/:id/cod-deposits", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const riderId = c.req.param("id");
  const rider = await c.env.DB.prepare("SELECT id FROM rider_cod_balances WHERE id = ?").bind(riderId).first();
  if (!rider) return c.json({ error: "rider_not_found" }, 404);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const amountPoisha = typeof body?.amountPoisha === "number" ? body.amountPoisha : NaN;
  if (!Number.isInteger(amountPoisha) || amountPoisha <= 0 || amountPoisha > 100000000)
    return c.json({ error: "valid_amount_required" }, 400);
  const receipt = typeof body.receipt === "string" ? body.receipt.trim().toUpperCase() : "";
  if (!/^[A-Z0-9][A-Z0-9/-]{2,63}$/.test(receipt)) return c.json({ error: "valid_receipt_required" }, 400);
  const note = typeof body.note === "string" && body.note.trim() ? body.note.trim().slice(0, 200) : null;
  const id = randomId();
  await c.env.DB.prepare(
    `INSERT INTO rider_cod_deposits (id,rider_id,amount_poisha,receipt,note,recorded_by,created_at)
     SELECT ?,id,?,?,?,?,? FROM rider_net n WHERE id=? AND balance >= ? +
       (SELECT COALESCE(SUM(amount),0) FROM rider_transfers WHERE rider_id=n.id AND status='pending')
     AND NOT EXISTS(SELECT 1 FROM rider_transfers WHERE reference=? AND status!='rejected')
     ON CONFLICT(receipt) DO NOTHING`,
  ).bind(id, amountPoisha, receipt, note, user.id, Date.now(), riderId, amountPoisha,receipt).run();
  const saved = await c.env.DB.prepare("SELECT * FROM rider_cod_deposits WHERE receipt=?").bind(receipt).first();
  if (!saved) return c.json({ error: "exceeds_cod_balance" }, 409);
  if (saved.rider_id !== riderId || saved.amount_poisha !== amountPoisha || saved.recorded_by !== user.id || saved.note !== note)
    return c.json({ error: "receipt_already_used" }, 409);
  return c.json({ id: saved.id, riderId, amountPoisha, receipt, note }, saved.id === id ? 201 : 200);
});

app.get("/riders/:id/cod-deposits", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rows = await c.env.DB.prepare(
    "SELECT id, receipt, amount_poisha AS amountPoisha, note, recorded_by AS recordedBy, created_at AS createdAt FROM rider_cod_deposits WHERE rider_id = ? ORDER BY created_at DESC LIMIT 100",
  ).bind(c.req.param("id")).all();
  return c.json({ items: rows.results });
});

app.get("/map", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({error:status===401?"unauthorized":"admin_only"},status);
  const db=c.env.DB;
  const [stores,riders,deliveries,zones]=await Promise.all([
    db.prepare(`SELECT name,lat,lng,business_type AS kind FROM restaurants WHERE is_active=1 AND lat IS NOT NULL AND lng IS NOT NULL LIMIT 500`).all(),
    db.prepare(`SELECT u.display_name AS name,r.current_lat AS lat,r.current_lng AS lng,r.last_seen_at AS seen
      FROM riders r JOIN users u ON r.user_id=u.id WHERE r.is_online=1 AND r.is_active=1 AND r.is_verified=1 AND u.is_active=1 AND u.deleted_at IS NULL
      AND r.current_lat IS NOT NULL AND r.current_lng IS NOT NULL LIMIT 500`).all(),
    db.prepare(`SELECT order_code AS name,lat,lng FROM orders WHERE parent_order_id IS NULL AND status IN ('picked_up','on_the_way')
      UNION ALL SELECT order_code AS name,lat,lng FROM parent_orders WHERE status IN ('picked_up','on_the_way') LIMIT 500`).all(),
    db.prepare("SELECT name,polygon_json AS polygon FROM delivery_zones WHERE is_active=1").all(),
  ]);
  return c.json({stores:stores.results,riders:riders.results,deliveries:deliveries.results,zones:zones.results});
});

app.get("/stats", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const db = c.env.DB;
  const now = Date.now();
  const { launchAt } = await reportWindow(c.env, 1, now);
  const since = Math.max(launchAt, now - 24 * 60 * 60 * 1000);
  // Parent deliveries count ONCE (not per sub-order), and money sums use
  // parent totals (which include the single delivery fee) for parents
  // instead of summing subs (which carry fee=0). Legacy orders are the
  // parent_order_id IS NULL rows.
  const [ordersTodayL, ordersTodayP, pendingClaims, activeL, activeP, ridersOnline, revenueL, revenueP, codL, codP] = await Promise.all([
    db.prepare("SELECT COUNT(*) AS n FROM orders WHERE placed_at >= ? AND parent_order_id IS NULL").bind(since).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM parent_orders WHERE placed_at >= ?").bind(since).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM payment_claims WHERE status = 'pending'").first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM orders WHERE parent_order_id IS NULL AND status NOT IN ('delivered','cancelled','rejected')").first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM parent_orders WHERE status NOT IN ('delivered','cancelled','rejected')").first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM riders WHERE is_online = 1 AND is_verified = 1").first<{ n: number }>(),
    db.prepare("SELECT IFNULL(SUM(total_poisha),0) AS s FROM orders WHERE parent_order_id IS NULL AND payment_status = 'paid' AND placed_at >= ?").bind(launchAt).first<{ s: number }>(),
    db.prepare("SELECT IFNULL(SUM(total_poisha),0) AS s FROM parent_orders WHERE payment_status IN ('paid','refund_due') AND placed_at >= ?").bind(launchAt).first<{ s: number }>(),
    db.prepare("SELECT IFNULL(SUM(total_poisha),0) AS s FROM orders WHERE parent_order_id IS NULL AND payment_status = 'cod_due'").first<{ s: number }>(),
    db.prepare("SELECT IFNULL(SUM(total_poisha),0) AS s FROM parent_orders WHERE payment_status = 'cod_due'").first<{ s: number }>(),
  ]);
  return c.json({
    launchAt,
    ordersToday: (ordersTodayL?.n ?? 0) + (ordersTodayP?.n ?? 0),
    pendingClaims: pendingClaims?.n ?? 0,
    activeOrders: (activeL?.n ?? 0) + (activeP?.n ?? 0),
    ridersOnline: ridersOnline?.n ?? 0,
    paidRevenuePoisha: (revenueL?.s ?? 0) + (revenueP?.s ?? 0),
    codDuePoisha: (codL?.s ?? 0) + (codP?.s ?? 0),
  });
});

// ── Settlements & COD reconciliation (read-only, admin-only) ───────────────
// Per-delivery-model settlement (platform vs restaurant; parent_orders are
// always platform and counted once) plus per-rider COD responsibility.
// ?days=30 (1..365) or ?days=all (null window); default 30.
app.get("/settlements", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rawDays = c.req.query("days");
  let days: number | null = 30;
  if (rawDays !== undefined && rawDays !== "") {
    if (rawDays === "all") {
      days = null;
    } else if (/^\d+$/.test(rawDays) && Number(rawDays) >= 1 && Number(rawDays) <= 365) {
      days = Number(rawDays);
    } else {
      return c.json({ error: "invalid_days" }, 400);
    }
  }
  return c.json(await getAdminSettlements(c.env.DB, days, Date.now()));
});

// ── Stuck orders (same detection the cron monitor runs every 5 minutes) ───

app.get("/stuck-orders", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const checkedAt = Date.now();
  const items = await listStuckOrders(c.env.DB, checkedAt);
  return c.json({ items, count: items.length, checkedAt });
});

// ── Manual bKash/Nagad verification queue ──────────────────────────────────

app.get("/payment-claims", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const claimStatus = c.req.query("status") ?? "pending";
  const claimsNow = Date.now();
  const rows = await c.env.DB.prepare(
    `SELECT pc.id, pc.order_id, pc.parent_order_id, pc.method, pc.trx_id, pc.sender_number, pc.amount_poisha, pc.status, pc.created_at,
            o.order_code, o.total_poisha, o.status AS order_status, o.payment_status,
            po.total_poisha AS parent_total_poisha, po.payment_status AS parent_payment_status,
            r.name AS restaurant_name, u.email AS customer_email,
            EXISTS (SELECT 1 FROM payment_claims dup WHERE dup.method = pc.method AND dup.trx_id = pc.trx_id AND dup.id != pc.id) AS duplicate_trx
     FROM payment_claims pc
     JOIN orders o ON o.id = pc.order_id
     LEFT JOIN parent_orders po ON po.id = pc.parent_order_id
     JOIN restaurants r ON r.id = o.restaurant_id
     JOIN users u ON u.id = o.user_id
     WHERE pc.status = ?
     ORDER BY pc.created_at ASC LIMIT 100`,
  ).bind(claimStatus).all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    orderId: r.order_id,
    parentOrderId: r.parent_order_id ?? null,
    parentTotalPoisha: r.parent_total_poisha ?? null,
    parentPaymentStatus: r.parent_payment_status ?? null,
    orderCode: r.order_code,
    method: r.method,
    trxId: r.trx_id,
    senderNumber: r.sender_number,
    amountPoisha: r.amount_poisha,
    status: r.status,
    createdAt: r.created_at,
    orderTotalPoisha: r.total_poisha,
    orderStatus: r.order_status,
    paymentStatus: r.payment_status,
    restaurantName: r.restaurant_name,
    customerEmail: r.customer_email,
    // Claim-SLA + duplicate surfacing: age of this claim, whether it has
    // breached the pending-verification SLA, and whether the same
    // (method, TrxID) exists on any other claim (defense in depth behind
    // the DB unique constraint; blocked attempts are audit-logged).
    ageMinutes: claimAgeMinutes(r.created_at, claimsNow),
    slaOverdue: isClaimSlaOverdue(r.status, r.created_at, claimsNow),
    duplicateTrx: r.duplicate_trx === 1 || r.duplicate_trx === true,
  }));
  return c.json({ items, slaMinutes: CLAIM_SLA_MINUTES });
});

app.post("/payment-claims/:id/verify", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const claimId = c.req.param("id");
  const claim = await c.env.DB.prepare("SELECT * FROM payment_claims WHERE id = ?").bind(claimId).first<Record<string, unknown>>();
  if (!claim || claim.status !== "pending") return c.json({ error: "claim_not_pending" }, 409);
  const verifyParentId = (claim as { parent_order_id?: string | null }).parent_order_id;
  let parentOverpaid = false;
  if (verifyParentId) {
    const parentNow = await loadParentOrder(c.env.DB, verifyParentId);
    if (!parentNow) return c.json({ error: "parent_not_found" }, 404);
    const claimAmount = Number(claim.amount_poisha ?? 0);
    if (claimAmount < parentNow.total_poisha) {
      // Underpayment must never mark the parent paid. (Overpayment — total
      // dropped after the customer sent money — verifies but flags
      // refund_due below for manual send-back.)
      return c.json({ error: "claim_amount_mismatch", expectedPoisha: parentNow.total_poisha, claimAmountPoisha: claimAmount }, 409);
    }
    parentOverpaid = claimAmount > parentNow.total_poisha;
  }
  const now = Date.now();
  await c.env.DB.batch([
    c.env.DB.prepare("UPDATE payment_claims SET status = 'verified', verified_by = ?, verified_at = ? WHERE id = ?")
      .bind(user.id, now, claimId),
    c.env.DB.prepare("UPDATE orders SET payment_status = 'paid', updated_at = ? WHERE id = ?")
      .bind(now, String(claim.order_id)),
    eventStatement(c.env.DB, String(claim.order_id), "payment_verified", `${String(claim.method).toUpperCase()} payment verified (TrxID ${String(claim.trx_id)})`, "admin", user.id, now),
  ]);
  if (verifyParentId) {
    await c.env.DB.batch([
      c.env.DB.prepare("UPDATE parent_orders SET payment_status = ?, updated_at = ? WHERE id = ?").bind(parentOverpaid ? "refund_due" : "paid", now, verifyParentId),
      c.env.DB.prepare("UPDATE orders SET payment_status = 'paid', updated_at = ? WHERE parent_order_id = ?").bind(now, verifyParentId),
    ]);
    if (parentOverpaid) {
      await eventStatement(c.env.DB, String(claim.order_id), "refund_due", `Verified amount exceeds adjusted parent total — refund due (manual send-back)`, "admin", user.id, now).run();
    }
  }
  const verifiedOrder = await c.env.DB.prepare("SELECT user_id FROM orders WHERE id = ?")
    .bind(String(claim.order_id))
    .first<{ user_id: string }>();
  if (verifiedOrder) {
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, verifiedOrder.user_id, "Payment verified", "Your payment is confirmed — the restaurant can now start your order.", { orderId: String(claim.order_id), type: "payment_verified" }),
    );
  }
  return c.json({ ok: true, order: await serializeOrder(c.env.DB, String(claim.order_id)) });
});

app.post("/payment-claims/:id/reject", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const claimId = c.req.param("id");
  const claim = await c.env.DB.prepare("SELECT * FROM payment_claims WHERE id = ?").bind(claimId).first<Record<string, unknown>>();
  if (!claim || claim.status !== "pending") return c.json({ error: "claim_not_pending" }, 409);
  const body = await c.req.json().catch(() => ({}));
  const reason = typeof (body as Record<string, unknown>).reason === "string"
    ? ((body as Record<string, unknown>).reason as string).slice(0, 200)
    : "Payment could not be verified";
  const now = Date.now();
  await c.env.DB.batch([
    c.env.DB.prepare("UPDATE payment_claims SET status = 'rejected', reject_reason = ?, verified_by = ?, verified_at = ? WHERE id = ?")
      .bind(reason, user.id, now, claimId),
    c.env.DB.prepare("UPDATE orders SET payment_status = 'unpaid', updated_at = ? WHERE id = ?")
      .bind(now, String(claim.order_id)),
    eventStatement(c.env.DB, String(claim.order_id), "payment_rejected", reason, "admin", user.id, now),
  ]);
  const rejectParentId = (claim as { parent_order_id?: string | null }).parent_order_id;
  if (rejectParentId) {
    await c.env.DB.batch([
      c.env.DB.prepare("UPDATE parent_orders SET payment_status = 'unpaid', updated_at = ? WHERE id = ?").bind(now, rejectParentId),
      c.env.DB.prepare("UPDATE orders SET payment_status = 'unpaid', updated_at = ? WHERE parent_order_id = ?").bind(now, rejectParentId),
    ]);
  }
  const rejectedOrder = await c.env.DB.prepare("SELECT user_id FROM orders WHERE id = ?")
    .bind(String(claim.order_id))
    .first<{ user_id: string }>();
  if (rejectedOrder) {
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, rejectedOrder.user_id, "Payment needs attention", reason, { orderId: String(claim.order_id), type: "payment_rejected" }),
    );
  }
  return c.json({ ok: true, order: await serializeOrder(c.env.DB, String(claim.order_id)) });
});

// ── Orders + dispatch ───────────────────────────────────────────────────────

app.post("/orders/:id/routing/remind", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({error:status===401?"unauthorized":"admin_only"},status);
  const id=c.req.param("id");
  const row=await c.env.DB.prepare(`SELECT o.order_code,r.owner_user_id FROM orders o JOIN restaurants r ON r.id=o.restaurant_id
    JOIN order_routing_state s ON s.order_id=o.id LEFT JOIN parent_orders p ON p.id=s.parent_order_id
    WHERE o.id=? AND o.status='placed' AND s.resolved_at IS NULL
    AND (p.id IS NULL OR p.status NOT IN ('cancelled','delivered','rejected'))`).bind(id).first<{order_code:string;owner_user_id:string|null}>();
  if(!row) return c.json({error:"order_not_found"},404);
  if(!row.owner_user_id) return c.json({error:"restaurant_owner_unavailable"},409);
  const now=Date.now();
  const sent=await c.env.DB.prepare(`INSERT INTO order_routing_events (id,order_id,event_type,actor_type,actor_id,note,created_at)
    SELECT ?,?,'manual_restaurant_reminder','admin',?,'Admin requested a reminder',?
    WHERE NOT EXISTS(SELECT 1 FROM order_routing_events WHERE order_id=? AND event_type='manual_restaurant_reminder' AND created_at>?)`)
    .bind(randomId(),id,user.id,now,id,now-60000).run();
  if(!sent.meta.changes) return c.json({error:"reminder_already_requested"},409);
  pushInBackground(c,sendPushToUser(c.env.DB,c.env,row.owner_user_id,"Order response requested",`Please respond to FoodBuzz order ${row.order_code}`,{orderId:id,type:"order_manual_reminder"}));
  return c.json({ok:true});
});
app.post("/orders/:id/routing/resolve", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({error:status===401?"unauthorized":"admin_only"},status);
  const id=c.req.param("id"), body=await c.req.json().catch(()=>({})) as Record<string,unknown>;
  const note=typeof body?.note==="string"?body.note.trim():"";
  if(note.length<3||note.length>300) return c.json({error:"resolution_note_required"},400);
  const now=Date.now();
  const [result] = await c.env.DB.batch([
    c.env.DB.prepare(`UPDATE order_routing_state SET resolved_at=?,updated_at=?
      WHERE order_id=? AND resolved_at IS NULL AND intervention_at IS NOT NULL`).bind(now,now,id),
    c.env.DB.prepare(`INSERT INTO order_routing_events (id,order_id,event_type,actor_type,actor_id,note,created_at)
      SELECT ?,?,?,'admin',?,?,? WHERE changes()=1`).bind(randomId(),id,"admin_intervention_resolved",user.id,note,now),
  ]);
  if (!result.meta.changes) return c.json({error:"no_pending_intervention"},409);
  return c.json({ok:true,changed:true});
});

app.get("/orders", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const statusFilter = c.req.query("status");
  const typeFilter = c.req.query("deliveryType");
  const clauses: string[] = [];
  const binds: Array<string | number> = [];
  if (statusFilter) { clauses.push("status = ?"); binds.push(statusFilter); }
  if (typeFilter) { clauses.push("delivery_type = ?"); binds.push(typeFilter); }
  const search = c.req.query("q")?.trim();
  const payment = c.req.query("payment");
  const page = Number(c.req.query("page") ?? 0);
  const limit = Number(c.req.query("limit") ?? 100);
  if (!Number.isInteger(page) || page < 0 || page > 10000 || !Number.isInteger(limit) || limit < 1 || limit > 100 || (search?.length ?? 0)>100)
    return c.json({error:"invalid_filter"},400);
  if (search) {
    clauses.push(`(order_code LIKE ? OR customer_name LIKE ? OR customer_phone LIKE ? OR restaurant_id IN (SELECT id FROM restaurants WHERE name LIKE ?))`);
    binds.push(...Array(4).fill(`%${search}%`));
  }
  if (payment) { clauses.push("COALESCE(tender_type,payment_method) = ?"); binds.push(payment); }
  const where = clauses.length ? `WHERE ${clauses.join(" AND ")}` : "";
  const rows = await c.env.DB.prepare(`SELECT id FROM orders ${where} ORDER BY placed_at DESC,id DESC LIMIT ? OFFSET ?`)
    .bind(...binds,limit+1,page*limit)
    .all<{ id: string }>();
  const ids=(rows.results ?? []).slice(0,limit).map((r) => r.id);
  const orders = await serializeOrders(c.env.DB, ids);
  const routingRows = ids.length ? await c.env.DB.prepare(`SELECT order_id,restaurant_deadline_at,reminder_sent_at,admin_alert_sent_at,intervention_at,resolved_at FROM order_routing_state WHERE order_id IN (${ids.map(()=>"?").join(",")})`).bind(...ids).all<Record<string,unknown>>() : {results:[]};
  const routingById=new Map((routingRows.results??[]).map(r=>[String(r.order_id),r]));
  return c.json({ more: rows.results.length > limit, items: orders.map((o:any)=>({...o,routing: routingById.has(String(o.id)) ? routingById.get(String(o.id)) : null})) });
});

interface RiderCandidate {
  id: string;
  user_id: string;
  current_lat: number | null;
  current_lng: number | null;
  last_seen_at: number | null;
}

/** Resolve a sub-order id to its parent delivery id (parent/legacy ids pass through). */
async function resolveDeliveryTargetId(db: D1Database, id: string): Promise<string> {
  const parent = await loadParentOrder(db, id);
  if (parent) return id;
  const sub = await db
    .prepare("SELECT parent_order_id FROM orders WHERE id = ?")
    .bind(id)
    .first<{ parent_order_id: string | null }>();
  return sub?.parent_order_id ?? id;
}

async function assignRiderToOrder(
  db: D1Database,
  orderId: string,
  riderId: string,
  adminId: string,
  note: string,
  expectedRider: string | null = null,
) {
  const now = Date.now();
  const resolvedId = await resolveDeliveryTargetId(db, orderId);
  const parent = await loadParentOrder(db, resolvedId);
  const [result] = await db.batch([
    db.prepare(`UPDATE ${parent?"parent_orders":"orders"} SET rider_id=?,updated_at=?
      WHERE id=? AND rider_id IS ? AND status IN ('accepted','preparing','ready')
      AND EXISTS(SELECT 1 FROM riders r JOIN users u ON u.id=r.user_id
        WHERE r.id=? AND r.is_verified=1 AND r.is_active=1 AND u.is_active=1)`)
      .bind(riderId,now,resolvedId,expectedRider,riderId),
    db.prepare(`INSERT INTO order_events(id,order_id,status,note,actor_type,actor_id,created_at)
      SELECT ?,id,'rider_assigned',?,'admin',?,? FROM orders WHERE ${parent?"parent_order_id":"id"}=?
      AND changes()=1 ORDER BY pickup_sequence,id LIMIT 1`).bind(randomId(),note,adminId,now,resolvedId),
  ]);
  return result.meta.changes===1;
}

app.post("/orders/:id/auto-dispatch", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const orderId = await resolveDeliveryTargetId(c.env.DB, c.req.param("id"));
  const parentDispatch = await loadParentOrder(c.env.DB, orderId);
  if (parentDispatch) {
    if (!["accepted", "preparing", "ready"].includes(parentDispatch.status)) {
      return c.json({ error: "order_not_ready_for_dispatch", status: parentDispatch.status }, 409);
    }
    if (parentDispatch.rider_id) return c.json({ error: "rider_already_assigned" }, 409);
    const firstStop = await c.env.DB.prepare(
      `SELECT r.lat AS r_lat, r.lng AS r_lng FROM orders o JOIN restaurants r ON r.id = o.restaurant_id
       WHERE o.parent_order_id = ? ORDER BY o.pickup_sequence ASC, o.placed_at ASC LIMIT 1`,
    ).bind(parentDispatch.id).first<{ r_lat: number | null; r_lng: number | null }>();
    const pCandidates = await c.env.DB.prepare(
      `SELECT rd.id, rd.user_id, rd.current_lat, rd.current_lng, rd.last_seen_at
       FROM riders rd
       WHERE rd.is_verified = 1 AND rd.is_active = 1 AND rd.is_online = 1
         AND NOT EXISTS (SELECT 1 FROM rider_cod_paused WHERE id=rd.id AND ?='cod')
         AND NOT EXISTS (SELECT 1 FROM orders o2 WHERE o2.rider_id = rd.id AND o2.status IN ('picked_up','on_the_way'))
         AND NOT EXISTS (SELECT 1 FROM parent_orders p2 WHERE p2.rider_id = rd.id AND p2.status IN ('picked_up','on_the_way'))`,
    ).bind(parentDispatch.tender_type ?? parentDispatch.payment_method).all<RiderCandidate>();
    const pList = pCandidates.results ?? [];
    if (pList.length === 0) return c.json({ error: "no_rider_available" }, 409);
    let pChosen = pList[0];
    let pDistance: number | null = null;
    const prLat = firstStop?.r_lat ?? null;
    const prLng = firstStop?.r_lng ?? null;
    if (prLat != null && prLng != null) {
      let best: number | null = null;
      for (const rider of pList) {
        if (rider.current_lat == null || rider.current_lng == null) continue;
        const d = haversineKm({ lat: prLat, lng: prLng }, { lat: rider.current_lat, lng: rider.current_lng });
        if (best == null || d < best) { best = d; pChosen = rider; pDistance = d; }
      }
    }
    if (!await assignRiderToOrder(c.env.DB, parentDispatch.id, pChosen.id, user.id, "Rider auto-assigned (nearest available)"))
      return c.json({error:"assignment_changed"},409);
    await cancelActiveOffer(c.env.DB, c.env, c, parentDispatch.id);
    const updatedParent = await loadParentOrder(c.env.DB, parentDispatch.id);
    return c.json({
      order: updatedParent ? await serializeParentAsOrder(c.env.DB, updatedParent) : null,
      rider: { id: pChosen.id, userId: pChosen.user_id, distanceKm: pDistance != null ? Math.round(pDistance * 100) / 100 : null },
    });
  }
  const order = await c.env.DB.prepare(
    "SELECT o.*, r.lat AS r_lat, r.lng AS r_lng FROM orders o JOIN restaurants r ON r.id = o.restaurant_id WHERE o.id = ?",
  ).bind(orderId).first<Record<string, unknown>>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.delivery_type !== "platform") return c.json({ error: "restaurant_delivery_order" }, 409);
  if (!["accepted", "preparing", "ready"].includes(String(order.status))) {
    return c.json({ error: "order_not_ready_for_dispatch", status: order.status }, 409);
  }
  if (order.rider_id) return c.json({ error: "rider_already_assigned" }, 409);

  // Free riders: verified, active, online, and not already on a picked-up delivery.
  const candidates = await c.env.DB.prepare(
    `SELECT rd.id, rd.user_id, rd.current_lat, rd.current_lng, rd.last_seen_at
     FROM riders rd
     WHERE rd.is_verified = 1 AND rd.is_active = 1 AND rd.is_online = 1
       AND NOT EXISTS (SELECT 1 FROM rider_cod_paused WHERE id=rd.id AND ?='cod')
       AND NOT EXISTS (
         SELECT 1 FROM orders o2
         WHERE o2.rider_id = rd.id AND o2.status IN ('picked_up','on_the_way')
       )
       AND NOT EXISTS (
         SELECT 1 FROM parent_orders p2
         WHERE p2.rider_id = rd.id AND p2.status IN ('picked_up','on_the_way')
       )`,
  ).bind(order.tender_type ?? order.payment_method).all<RiderCandidate>();
  const list = candidates.results ?? [];
  if (list.length === 0) return c.json({ error: "no_rider_available" }, 409);

  const rLat = order.r_lat as number | null;
  const rLng = order.r_lng as number | null;
  let chosen = list[0];
  let chosenDistance: number | null = null;
  if (rLat != null && rLng != null) {
    let best: number | null = null;
    for (const rider of list) {
      if (rider.current_lat == null || rider.current_lng == null) continue;
      const d = haversineKm({ lat: rLat, lng: rLng }, { lat: rider.current_lat, lng: rider.current_lng });
      if (best == null || d < best) { best = d; chosen = rider; chosenDistance = d; }
    }
  }

  if (!await assignRiderToOrder(c.env.DB, orderId, chosen.id, user.id, "Rider auto-assigned (nearest available)"))
    return c.json({error:"assignment_changed"},409);
  await cancelActiveOffer(c.env.DB, c.env, c, orderId);
  return c.json({
    order: await serializeOrder(c.env.DB, orderId),
    rider: { id: chosen.id, userId: chosen.user_id, distanceKm: chosenDistance != null ? Math.round(chosenDistance * 100) / 100 : null },
  });
});

app.post("/orders/:id/assign-rider", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = await c.req.json().catch(() => ({}));
  const riderId = typeof (body as Record<string, unknown>).riderId === "string" ? (body as Record<string, unknown>).riderId as string : "";
  if (!riderId) return c.json({ error: "rider_id_required" }, 400);
  const parentAssign = await loadParentOrder(c.env.DB, await resolveDeliveryTargetId(c.env.DB, c.req.param("id")));
  if (parentAssign) {
    if ("expectedRiderId" in body && body.expectedRiderId !== parentAssign.rider_id)
      return c.json({error:"assignment_changed"},409);
    if (!["accepted", "preparing", "ready"].includes(parentAssign.status)) {
      return c.json({ error: "order_not_ready_for_dispatch", status: parentAssign.status }, 409);
    }
    const parentRider = await c.env.DB.prepare(
      "SELECT rd.id, rd.user_id, rd.is_verified, rd.is_active, u.display_name AS display_name FROM riders rd JOIN users u ON u.id = rd.user_id WHERE rd.id = ?",
    ).bind(riderId).first<{ id: string; user_id: string; is_verified: number; is_active: number; display_name: string | null }>();
    if (!parentRider || parentRider.is_active !== 1) return c.json({ error: "rider_not_found" }, 404);
    if (parentRider.is_verified !== 1) return c.json({ error: "rider_not_verified" }, 422);
    const pForce = (body as Record<string, unknown>).force === true;
    const pReason = typeof (body as Record<string, unknown>).reason === "string"
      ? ((body as Record<string, unknown>).reason as string).trim().slice(0, 200) : "";
    if (parentAssign.rider_id === riderId) {
      const current = await loadParentOrder(c.env.DB, parentAssign.id);
      return c.json({ order: current ? await serializeParentAsOrder(c.env.DB, current) : null });
    }
    let pNote = "Rider assigned by admin";
    let pPreviousUserId: string | null = null;
    if (parentAssign.rider_id) {
      if (!pForce) return c.json({ error: "rider_already_assigned" }, 409);
      const prev = await c.env.DB.prepare(
        "SELECT u.display_name AS display_name, u.id AS user_id FROM riders rd JOIN users u ON u.id = rd.user_id WHERE rd.id = ?",
      ).bind(parentAssign.rider_id).first<{ display_name: string | null; user_id: string }>();
      pPreviousUserId = prev?.user_id ?? null;
      pNote = `Rider reassigned by admin: ${prev?.display_name ?? parentAssign.rider_id} -> ${parentRider.display_name ?? riderId}${pReason ? ` (${pReason})` : ""}`;
    }
    if (!await assignRiderToOrder(c.env.DB, parentAssign.id, riderId, user.id, pNote,parentAssign.rider_id??null))
      return c.json({error:"assignment_changed"},409);
    await cancelActiveOffer(c.env.DB, c.env, c, parentAssign.id);
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, parentRider.user_id, "Delivery assigned", "An admin assigned a delivery order to you", { orderId: parentAssign.id, type: "delivery_assigned" }),
    );
    if (pPreviousUserId) {
      pushInBackground(
        c,
        sendPushToUser(c.env.DB, c.env, pPreviousUserId, "Assignment changed", "An admin reassigned this delivery to another rider", { orderId: parentAssign.id, type: "rider_reassigned" }),
      );
    }
    const updatedParentAssign = await loadParentOrder(c.env.DB, parentAssign.id);
    return c.json({ order: updatedParentAssign ? await serializeParentAsOrder(c.env.DB, updatedParentAssign) : null });
  }
  const order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ?").bind(c.req.param("id")).first<Record<string, unknown>>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.delivery_type !== "platform") return c.json({ error: "restaurant_delivery_order" }, 409);
  if (!["accepted", "preparing", "ready"].includes(String(order.status))) {
    return c.json({ error: "order_not_ready_for_dispatch", status: order.status }, 409);
  }
  const rider = await c.env.DB.prepare(
    "SELECT rd.id, rd.user_id, rd.is_verified, rd.is_active, u.display_name AS display_name FROM riders rd JOIN users u ON u.id = rd.user_id WHERE rd.id = ?",
  )
    .bind(riderId)
    .first<{ id: string; user_id: string; is_verified: number; is_active: number; display_name: string | null }>();
  if (!rider || rider.is_active !== 1) return c.json({ error: "rider_not_found" }, 404);
  if (rider.is_verified !== 1) return c.json({ error: "rider_not_verified" }, 422);
  const force = (body as Record<string, unknown>).force === true;
  const reason = typeof (body as Record<string, unknown>).reason === "string"
    ? ((body as Record<string, unknown>).reason as string).trim().slice(0, 200)
    : "";
  const previousRiderId = (order as { rider_id: string | null }).rider_id;
  if ("expectedRiderId" in body && body.expectedRiderId !== previousRiderId)
    return c.json({error:"assignment_changed"},409);
  // Idempotent re-assign of the same rider: no duplicate event or push.
  if (previousRiderId === riderId) return c.json({ order: await serializeOrder(c.env.DB, c.req.param("id")) });
  let previousRiderUserId: string | null = null;
  let note = "Rider assigned by admin";
  if (previousRiderId && previousRiderId !== riderId) {
    if (!force) return c.json({ error: "rider_already_assigned" }, 409);
    const prev = await c.env.DB.prepare(
      "SELECT u.display_name AS display_name, u.id AS user_id FROM riders rd JOIN users u ON u.id = rd.user_id WHERE rd.id = ?",
    ).bind(previousRiderId).first<{ display_name: string | null; user_id: string }>();
    previousRiderUserId = prev?.user_id ?? null;
    note = `Rider reassigned by admin: ${prev?.display_name ?? previousRiderId} -> ${rider.display_name ?? riderId}${reason ? ` (${reason})` : ""}`;
  }
  if (!await assignRiderToOrder(c.env.DB, c.req.param("id"), riderId, user.id, note,previousRiderId))
    return c.json({error:"assignment_changed"},409);
  await cancelActiveOffer(c.env.DB, c.env, c, c.req.param("id"));
  pushInBackground(
    c,
    sendPushToUser(c.env.DB, c.env, rider.user_id, "Delivery assigned", "An admin assigned a delivery order to you", { orderId: c.req.param("id"), type: "delivery_assigned" }),
  );
  if (previousRiderUserId) {
    pushInBackground(
      c,
      sendPushToUser(c.env.DB, c.env, previousRiderUserId, "Assignment changed", "An admin reassigned this delivery to another rider", { orderId: c.req.param("id"), type: "rider_reassigned" }),
    );
  }
  return c.json({ order: await serializeOrder(c.env.DB, c.req.param("id")) });
});

// Admin cancel (any non-terminal order) — refunds for paid orders stay manual (bKash send-back) in Phase 2.
// Parent-aware: cancelling a parent cancels all active subs (+restock, claims
// rejected, active offer cancelled); cancelling one sub recomputes the parent.
app.post("/orders/:id/delivery-otp/reset", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const id = c.req.param("id");
  const otp = generateOtpCode();
  const now = Date.now();
  const parent = await loadParentOrder(c.env.DB, id);
  if (parent) {
    await c.env.DB.prepare(
      "UPDATE parent_orders SET delivery_otp = ?, delivery_otp_attempts = 0, updated_at = ? WHERE id = ?",
    ).bind(otp, now, id).run();
    return c.json({ deliveryOtp: otp });
  }
  const updated = await c.env.DB.prepare(
    "UPDATE orders SET delivery_otp = ?, delivery_otp_attempts = 0, updated_at = ? WHERE id = ?",
  ).bind(otp, now, id).run();
  if ((updated.meta?.changes ?? 0) === 0) return c.json({ error: "order_not_found" }, 404);
  return c.json({ deliveryOtp: otp });
});

app.post("/orders/:id/cancel", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const targetId = c.req.param("id");
  const now = Date.now();
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const reason = typeof body.reason === "string" && body.reason.trim() ? body.reason.trim().slice(0, 200) : "Cancelled by admin";

  const parent = await loadParentOrder(c.env.DB, targetId);
  if (parent) {
    if (["delivered", "cancelled"].includes(parent.status)) {
      return c.json({ error: "order_cannot_be_cancelled", status: parent.status }, 409);
    }
    const subs = await c.env.DB.prepare(
      "SELECT id, status FROM orders WHERE parent_order_id = ?",
    ).bind(parent.id).all<{ id: string; status: string }>();
    const transitionable = (subs.results ?? []).filter((r) => canTransition(r.status, "cancelled"));
    const blocked = (subs.results ?? []).filter((r) => !canTransition(r.status, "cancelled") && r.status !== "rejected" && r.status !== "cancelled");
    if (blocked.length > 0) {
      return c.json({ error: "order_cannot_be_cancelled", detail: "A sub-order is already picked up/on the way", status: parent.status }, 409);
    }
    const stmts: D1PreparedStatement[] = [
      c.env.DB.prepare("UPDATE parent_orders SET status = 'cancelled', cancel_reason = ?, updated_at = ? WHERE id = ?").bind(reason, now, parent.id),
      c.env.DB.prepare(
        "UPDATE payment_claims SET status = 'rejected', reject_reason = 'cancelled_by_admin' WHERE parent_order_id = ? AND status = 'pending'",
      ).bind(parent.id),
    ];
    // Unpaid/pending parents reset to unpaid; PAID money stays marked paid
    // (manual send-back) — refund-complete clears a refund_due flag only.
    // Wallet-paid parents instead reverse in full to the wallet (below).
    if ((parent.tender_type ?? parent.payment_method) === "wallet" && parent.payment_status === "paid") {
      const debitAmt = await debitAmountForParent(c.env.DB, parent.id);
      if (debitAmt > 0) {
        await ensureWalletAccount(c.env.DB, parent.user_id);
        stmts.push(creditEntryStatement(c.env.DB, parent.user_id, {
          kind: "reversal", amountPoisha: debitAmt,
          sourceKey: `wallet-reversal:parent:${parent.id}:admin-cancel`, parentOrderId: parent.id,
        }));
      }
      stmts.push(c.env.DB.prepare("UPDATE parent_orders SET payment_status = 'refunded', updated_at = ? WHERE id = ?").bind(now, parent.id));
      for (const sub of transitionable) {
        stmts.push(c.env.DB.prepare("UPDATE orders SET payment_status = 'refunded', updated_at = ? WHERE id = ?").bind(now, sub.id));
      }
    }
    if (!["paid", "refund_due"].includes(parent.payment_status)) {
      stmts.push(c.env.DB.prepare("UPDATE parent_orders SET payment_status = 'unpaid', updated_at = ? WHERE id = ?").bind(now, parent.id));
    }
    for (const sub of transitionable) {
      stmts.push(
        c.env.DB.prepare("UPDATE orders SET status = 'cancelled', updated_at = ? WHERE id = ?").bind(now, sub.id),
        eventStatement(c.env.DB, sub.id, "cancelled", reason, "admin", user.id, now),
      );
      if (!["paid", "refund_due"].includes(parent.payment_status)) {
        stmts.push(c.env.DB.prepare("UPDATE orders SET payment_status = 'unpaid', updated_at = ? WHERE id = ?").bind(now, sub.id));
      }
    }
    // A cancelled parent returns the coupon slot it consumed at checkout.
    if (parent.promo_id) {
      const used = await c.env.DB.prepare(
        "SELECT 1 AS x FROM promo_redemptions WHERE promo_id = ? AND order_id IN (SELECT id FROM orders WHERE parent_order_id = ?)",
      ).bind(parent.promo_id, parent.id).first();
      if (used) {
        stmts.push(
          c.env.DB.prepare("DELETE FROM promo_redemptions WHERE promo_id = ? AND order_id IN (SELECT id FROM orders WHERE parent_order_id = ?)").bind(parent.promo_id, parent.id),
          c.env.DB.prepare("UPDATE promos SET used_count = MAX(used_count - 1, 0) WHERE id = ?").bind(parent.promo_id),
        );
      }
    }
    await c.env.DB.batch(stmts);
    for (const sub of transitionable) {
      await restockOrderStock(c.env.DB, sub.id).catch(() => undefined);
    }
    await cancelActiveOffer(c.env.DB, c.env, c, parent.id).catch(() => undefined);
    pushInBackground(c, sendPushToUser(c.env.DB, c.env, parent.user_id, `Order ${parent.order_code} cancelled`, reason, { orderId: parent.id, type: "order_cancelled" }));
    const updated = await loadParentOrder(c.env.DB, parent.id);
    return c.json({ order: updated ? await serializeParentAsOrder(c.env.DB, updated) : null });
  }

  const order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ?").bind(targetId).first<Record<string, unknown>>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (!canTransition(String(order.status), "cancelled")) return c.json({ error: "order_cannot_be_cancelled" }, 409);
  const parentOrderId = (order.parent_order_id as string | null) ?? null;
  const cancelStmts: D1PreparedStatement[] = [
    c.env.DB.prepare("UPDATE orders SET status = 'cancelled', cancel_reason = ?, updated_at = ? WHERE id = ?").bind(reason, now, targetId),
    eventStatement(c.env.DB, targetId, "cancelled", reason, "admin", user.id, now),
  ];
  // A cancelled legacy order returns the coupon slot it consumed.
  if (order.promo_id) {
    const used = await c.env.DB.prepare("SELECT 1 AS x FROM promo_redemptions WHERE promo_id = ? AND order_id = ?")
      .bind(order.promo_id, targetId).first();
    if (used) {
      cancelStmts.push(
        c.env.DB.prepare("DELETE FROM promo_redemptions WHERE promo_id = ? AND order_id = ?").bind(order.promo_id, targetId),
        c.env.DB.prepare("UPDATE promos SET used_count = MAX(used_count - 1, 0) WHERE id = ?").bind(order.promo_id),
      );
    }
  }
  if (!parentOrderId) {
    const flag = await singlePrepaidRefundStatements(c.env.DB, {
      id: targetId,
      payment_method: String(order.payment_method),
      tender_type: (order.tender_type as string | null) ?? null,
      payment_status: String(order.payment_status),
      status: String(order.status),
    }, now);
    cancelStmts.push(...flag.statements);
  }
  if (!parentOrderId && (order.tender_type ?? order.payment_method) === "wallet" && order.payment_status === "paid") {
    const debitAmt = await debitAmountForOrder(c.env.DB, targetId);
    if (debitAmt > 0) {
      await ensureWalletAccount(c.env.DB, String(order.user_id));
      cancelStmts.push(creditEntryStatement(c.env.DB, String(order.user_id), {
        kind: "reversal", amountPoisha: debitAmt,
        sourceKey: `wallet-reversal:order:${targetId}`, orderId: targetId,
      }));
      cancelStmts.push(
        c.env.DB.prepare("UPDATE orders SET payment_status = 'refunded', updated_at = ? WHERE id = ?").bind(now, targetId),
      );
    }
  }
  await c.env.DB.batch(cancelStmts);
  await restockOrderStock(c.env.DB, targetId).catch(() => undefined);
  if (parentOrderId) {
    await recomputeParentStatus(c.env.DB, parentOrderId).catch(() => undefined);
    await recomputeParentTotals(c.env.DB, parentOrderId).catch(() => undefined);
    await cancelActiveOffer(c.env.DB, c.env, c, parentOrderId).catch(() => undefined);
    pushInBackground(c, sendPushToUser(c.env.DB, c.env, String(order.user_id), `Order ${String(order.order_code)} update`, reason, { orderId: parentOrderId, type: "order_status", status: "cancelled" }));
  }
  return c.json({ order: await serializeOrder(c.env.DB, targetId) });
});

// Refund completion for a prepaid parent flagged refund_due (a vendor
// rejection after verified payment dropped the total below the amount paid).
// The delta is credited to the customer's FoodBuzz Wallet (refunds row +
// wallet ledger entry, exactly once per parent) instead of an off-platform
// send-back — see lib/wallet.ts.
app.post("/orders/:id/refund-complete", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const parent = await loadParentOrder(c.env.DB, await resolveDeliveryTargetId(c.env.DB, c.req.param("id")));
  if (!parent) {
    // Single prepaid order: same lifecycle as parents — a verified
    // bkash/nagad payment on an order that will not be fulfilled is
    // flagged refund_due at reject/cancel time and credited here.
    const order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ?")
      .bind(c.req.param("id")).first<Record<string, unknown>>();
    if (!order) return c.json({ error: "order_not_found" }, 404);
    if (order.parent_order_id) {
      return c.json({ error: "not_parent_order", detail: "Complete the refund on the parent order" }, 409);
    }
    // Derived obligation (singles cannot store 'refund_due' — see
    // singlePrepaidRefundStatements): prepaid tender + still 'paid' +
    // terminal rejected/cancelled. CAS below (paid→refunded) is the
    // exactly-once guard against concurrent completions.
    const tenderS = (order.tender_type as string | null) ?? String(order.payment_method);
    if (
      tenderS === "cod" || tenderS === "wallet" ||
      order.payment_status !== "paid" ||
      !["rejected", "cancelled"].includes(String(order.status))
    ) {
      return c.json({ error: "payment_not_refund_due", paymentStatus: order.payment_status }, 409);
    }
    const bodyS = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
    const noteS = typeof bodyS.note === "string" && bodyS.note.trim() ? bodyS.note.trim().slice(0, 200) : "Refund credited to FoodBuzz Wallet";
    const nowS = Date.now();
    const claimS = await c.env.DB.prepare(
      "SELECT id, amount_poisha FROM payment_claims WHERE order_id = ? AND status = 'verified' ORDER BY created_at DESC LIMIT 1",
    ).bind(order.id).first<{ id: string; amount_poisha: number }>();
    const deltaS = claimS?.amount_poisha ?? 0;
    const resS = await c.env.DB.prepare(
      "UPDATE orders SET payment_status = 'refunded', updated_at = ? WHERE id = ? AND payment_status = 'paid'",
    ).bind(nowS, order.id).run();
    if ((resS.meta?.changes ?? 0) === 0) {
      return c.json({ error: "payment_not_refund_due" }, 409);
    }
    const stmtsS: D1PreparedStatement[] = [];
    let walletCreditedS = 0;
    if (deltaS > 0) {
      await ensureWalletAccount(c.env.DB, String(order.user_id));
      const refundIdS = randomId();
      stmtsS.push(c.env.DB.prepare(
        "INSERT INTO refunds (id, order_id, payment_claim_id, method, amount_poisha, trx_id, status, processed_by, created_at) VALUES (?, ?, ?, 'wallet', ?, NULL, 'completed', ?, ?)",
      ).bind(refundIdS, order.id, claimS?.id ?? null, deltaS, user.id, nowS));
      stmtsS.push(creditEntryStatement(c.env.DB, String(order.user_id), {
        kind: "refund_credit", amountPoisha: deltaS,
        sourceKey: `refund:order:${order.id}`, orderId: String(order.id), refundId: refundIdS,
      }));
      walletCreditedS = deltaS;
    }
    stmtsS.push(eventStatement(c.env.DB, String(order.id), String(order.status), `Refund credited to FoodBuzz Wallet: ${noteS}${deltaS > 0 ? ` (credited ${deltaS} poisha)` : ""}`, "admin", user.id, nowS));
    await c.env.DB.batch(stmtsS);
    pushInBackground(c, sendPushToUser(c.env.DB, c.env, String(order.user_id), "Refund credited", "Your prepaid refund has been credited to your FoodBuzz Wallet", { orderId: String(order.id), type: "refund_completed" }));
    return c.json({ order: await serializeOrder(c.env.DB, String(order.id)), refundDeltaPoisha: deltaS, walletCreditedPoisha: walletCreditedS });
  }
  if (parent.payment_status !== "refund_due") {
    return c.json({ error: "payment_not_refund_due", paymentStatus: parent.payment_status }, 409);
  }
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const note = typeof body.note === "string" && body.note.trim() ? body.note.trim().slice(0, 200) : "Refund credited to FoodBuzz Wallet";
  const now = Date.now();
  const claim = await c.env.DB.prepare(
    "SELECT id, amount_poisha FROM payment_claims WHERE parent_order_id = ? AND status = 'verified' ORDER BY created_at DESC LIMIT 1",
  ).bind(parent.id).first<{ id: string; amount_poisha: number }>();
  const delta = claim ? claim.amount_poisha - parent.total_poisha : 0;
  const res = await c.env.DB.prepare(
    "UPDATE parent_orders SET payment_status = 'paid', updated_at = ? WHERE id = ? AND payment_status = 'refund_due'",
  ).bind(now, parent.id).run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "payment_not_refund_due" }, 409);
  const anchor = await c.env.DB.prepare(
    "SELECT id FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC, placed_at ASC LIMIT 1",
  ).bind(parent.id).first<{ id: string }>();
  let walletCredited = 0;
  if (anchor) {
    const stmts: D1PreparedStatement[] = [];
    if (delta > 0) {
      await ensureWalletAccount(c.env.DB, parent.user_id);
      const refundId = randomId();
      stmts.push(c.env.DB.prepare(
        "INSERT INTO refunds (id, order_id, payment_claim_id, method, amount_poisha, trx_id, status, processed_by, created_at) VALUES (?, ?, ?, 'wallet', ?, NULL, 'completed', ?, ?)",
      ).bind(refundId, anchor.id, claim?.id ?? null, delta, user.id, now));
      stmts.push(creditEntryStatement(c.env.DB, parent.user_id, {
        kind: "refund_credit", amountPoisha: delta,
        sourceKey: `refund:parent:${parent.id}`,
        orderId: anchor.id, parentOrderId: parent.id, refundId,
      }));
      walletCredited = delta;
    }
    stmts.push(eventStatement(c.env.DB, anchor.id, parent.status, `Refund credited to FoodBuzz Wallet: ${note}${delta > 0 ? ` (credited ${delta} poisha)` : ""}`, "admin", user.id, now));
    await c.env.DB.batch(stmts);
  }
  pushInBackground(c, sendPushToUser(c.env.DB, c.env, parent.user_id, "Refund completed", "The overpaid amount for your multi-store order has been returned", { orderId: parent.id, type: "refund_completed" }));
  const updated = await loadParentOrder(c.env.DB, parent.id);
  return c.json({ order: updated ? await serializeParentAsOrder(c.env.DB, updated) : null, refundDeltaPoisha: delta, walletCreditedPoisha: walletCredited });
});

// ── Wallet admin (lookup + audited manual adjustments) ─────────────────────
// Adjustments are ledger entries with mandatory reason + idempotency key;
// balances are derived from the ledger, never edited directly.
app.get("/wallet/:userId", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const userId = c.req.param("userId");
  const target = await c.env.DB.prepare("SELECT id, email, display_name, role FROM users WHERE id = ? AND deleted_at IS NULL")
    .bind(userId).first<{ id: string; email: string; display_name: string | null; role: string }>();
  if (!target) return c.json({ error: "user_not_found" }, 404);
  await expireStaleReservations(c.env.DB, userId);
  const balances = await walletBalances(c.env.DB, userId);
  const limit = Math.min(100, Math.max(1, Number(c.req.query("limit") ?? 50) || 50));
  const offset = Math.max(0, Number(c.req.query("offset") ?? 0) || 0);
  const [rows, totalRow] = await Promise.all([
    c.env.DB.prepare(
      `SELECT * FROM (
         SELECT l.id, l.kind, l.amount_poisha, l.source_key, l.order_id, o.order_code,
                l.parent_order_id, l.reservation_id, l.refund_id, l.admin_id, l.reason,
                l.idempotency_key, l.created_at,
                COALESCE(SUM(${WALLET_EFFECT_SQL}) OVER (ORDER BY l.created_at ASC, l.id ASC), 0) AS balance_after_poisha,
                EXISTS (SELECT 1 FROM wallet_ledger d WHERE d.reservation_id = l.id AND d.kind = 'debit') AS has_debit,
                EXISTS (SELECT 1 FROM wallet_ledger r WHERE r.reservation_id = l.id AND r.kind = 'release') AS has_release
         FROM wallet_ledger l LEFT JOIN orders o ON o.id = l.order_id WHERE l.user_id = ?
       ) ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?`,
    ).bind(userId, limit, offset).all<WalletTxnRow>(),
    c.env.DB.prepare("SELECT COUNT(*) AS n FROM wallet_ledger WHERE user_id = ?")
      .bind(userId).first<{ n: number }>(),
  ]);
  return c.json({
    user: target,
    availablePoisha: balances.availablePoisha,
    reservedPoisha: balances.reservedPoisha,
    transactions: (rows.results ?? []).map((r) => ({
      id: r.id, kind: r.kind, amountPoisha: r.amount_poisha, status: walletTxnStatus(r),
      orderId: r.order_id, orderCode: r.order_code, parentOrderId: r.parent_order_id,
      reservationId: r.reservation_id, refundId: r.refund_id, adminId: r.admin_id,
      reason: r.reason, balanceAfterPoisha: r.balance_after_poisha, createdAt: r.created_at,
    })),
    total: totalRow?.n ?? 0,
  });
});

app.post("/wallet/:userId/adjustments", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) {
    return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  }
  const userId = c.req.param("userId");
  const target = await c.env.DB.prepare("SELECT id FROM users WHERE id = ? AND deleted_at IS NULL")
    .bind(userId).first<{ id: string }>();
  if (!target) return c.json({ error: "user_not_found" }, 404);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const result = await applyManualAdjustment(c.env.DB, user.id, userId, {
    amountPoisha: typeof body.amountPoisha === "number" ? body.amountPoisha : Number.NaN,
    reason: typeof body.reason === "string" ? body.reason : "",
    idempotencyKey: typeof body.idempotencyKey === "string" ? body.idempotencyKey : "",
  });
  if (!result.ok) return c.json({ error: result.error }, result.status as 400 | 409);
  const balances = await walletBalances(c.env.DB, userId);
  return c.json({
    entryId: result.entryId,
    replayed: result.replayed,
    availablePoisha: balances.availablePoisha,
    reservedPoisha: balances.reservedPoisha,
  });
});


// ── Customers / users ───────────────────────────────────────────────────────

app.get("/users", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const q = (c.req.query("q") ?? "").trim();
  const rows = q
    ? await c.env.DB.prepare(
        `SELECT id, email, display_name, phone, role, email_verified_at, is_active, created_at
         FROM users WHERE deleted_at IS NULL AND (email LIKE ? OR display_name LIKE ? OR phone LIKE ?)
         ORDER BY created_at DESC LIMIT 100`,
      ).bind(`%${q}%`, `%${q}%`, `%${q}%`).all<Record<string, unknown>>()
    : await c.env.DB.prepare(
        `SELECT id, email, display_name, phone, role, email_verified_at, is_active, created_at
         FROM users WHERE deleted_at IS NULL ORDER BY created_at DESC LIMIT 100`,
      ).all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((u) => ({
    id: u.id,
    email: u.email,
    name: u.display_name ?? null,
    phone: u.phone ?? null,
    role: u.role,
    emailVerified: u.email_verified_at != null,
    isActive: u.is_active === 1,
    createdAt: u.created_at,
  }));
  return c.json({ items });
});

// ── Riders ──────────────────────────────────────────────────────────────────

app.get("/riders", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rows = await c.env.DB.prepare(
    `SELECT rd.id, rd.user_id, rd.vehicle_type, rd.vehicle_number, rd.is_online, rd.is_verified, rd.is_active,
            rd.current_lat, rd.current_lng, rd.last_seen_at, u.email, u.display_name, u.phone, u.avatar_url
     FROM riders rd JOIN users u ON u.id = rd.user_id
     WHERE u.deleted_at IS NULL
     ORDER BY rd.created_at DESC LIMIT 100`,
  ).all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    userId: r.user_id,
    name: r.display_name,
    email: r.email,
    avatarUrl: r.avatar_url ?? null,
    phone: r.phone,
    vehicleType: r.vehicle_type,
    vehicleNumber: r.vehicle_number,
    isOnline: r.is_online === 1,
    isVerified: r.is_verified === 1,
    isActive: r.is_active === 1,
    currentLat: r.current_lat,
    currentLng: r.current_lng,
    lastSeenAt: r.last_seen_at,
  }));
  return c.json({ items });
});

app.patch("/riders/:id", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  if (!b || Object.keys(b).some(k=>!["isVerified","isActive"].includes(k) || typeof b[k]!=="boolean"))
    return c.json({error:"invalid_rider_update"},400);
  const updates: string[] = [];
  const values: Array<number | string> = [];
  if (typeof b.isVerified === "boolean") { updates.push("is_verified = ?"); values.push(b.isVerified ? 1 : 0); }
  if (typeof b.isActive === "boolean") { updates.push("is_active = ?"); values.push(b.isActive ? 1 : 0); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), c.req.param("id"));
  const [result] = await c.env.DB.batch([
    c.env.DB.prepare(`UPDATE riders SET ${updates.join(", ")} WHERE id = ?
      AND user_id IN (SELECT id FROM users WHERE is_active=1 AND deleted_at IS NULL)`).bind(...values),
    c.env.DB.prepare(`INSERT INTO audit_logs(id,actor_type,actor_id,action,entity_type,entity_id,metadata_json,created_at)
      SELECT ?,'admin',?,'rider_updated','rider',?,?,? WHERE changes()=1`)
      .bind(randomId(),user.id,c.req.param("id"),JSON.stringify(b),Date.now()),
  ]);
  if (!result.meta.changes) return c.json({error:"rider_account_unavailable"},409);
  return c.json({ ok: true });
});

// ── Restaurants ─────────────────────────────────────────────────────────────

app.get("/restaurants", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  // Soft-deleted businesses (audit row exists) are excluded by default and
  // available only via ?view=deleted (or ?includeDeleted=1 for audits).
  const view = c.req.query("view");
  const deletedClause = view === "deleted"
    ? "EXISTS (SELECT 1 FROM business_deletion_audit a WHERE a.business_id = r.id)"
    : c.req.query("includeDeleted") === "1"
      ? "1 = 1"
      : "NOT EXISTS (SELECT 1 FROM business_deletion_audit a WHERE a.business_id = r.id)";
  const rows = await c.env.DB.prepare(
    `SELECT r.id, r.name, r.slug, r.delivery_mode, r.business_type, r.commission_percent, r.is_open, r.is_active, r.rating_avg, r.member_discount_enabled,
            r.logo_image_id, r.cover_image_id, r.gallery_image_ids,
            u.email AS owner_email
     FROM restaurants r LEFT JOIN users u ON u.id = r.owner_user_id
     WHERE ${deletedClause}
     ORDER BY r.created_at DESC LIMIT 100`,
  ).all<Record<string, unknown>>();
  const origin = new URL(c.req.url).origin;
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    name: r.name,
    slug: r.slug,
    businessType: (r as { business_type?: string | null }).business_type === "grocery" ? "grocery" : "restaurant",
    deliveryMode: r.delivery_mode,
    commissionPercent: r.commission_percent,
    isOpen: r.is_open === 1,
    isActive: r.is_active === 1,
    memberDiscountEnabled: r.member_discount_enabled === 1,
    ratingAvg: r.rating_avg,
    ownerEmail: r.owner_email ?? null,
    ...serializeBranding(
      {
        logo_image_id: (r.logo_image_id as string | null) ?? null,
        cover_image_id: (r.cover_image_id as string | null) ?? null,
        gallery_image_ids: (r.gallery_image_ids as string | null) ?? null,
      },
      origin,
    ),
  }));
  return c.json({ items });
});

app.patch("/restaurants/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (b.name !== undefined) {
    if (typeof b.name !== "string" || !b.name.trim()) return c.json({ error: "valid_name_required" }, 422);
    updates.push("name = ?"); values.push(b.name.trim().slice(0, 120));
  }
  if (b.description !== undefined) {
    updates.push("description = ?");
    values.push(typeof b.description === "string" ? b.description.slice(0, 500) : null);
  }
  if (b.imageUrl !== undefined) {
    updates.push("image_url = ?");
    values.push(typeof b.imageUrl === "string" && b.imageUrl.trim() ? b.imageUrl.trim().slice(0, 2000) : null);
  }
  if (typeof b.commissionPercent === "number" && b.commissionPercent >= 0 && b.commissionPercent <= 50) {
    updates.push("commission_percent = ?"); values.push(b.commissionPercent);
  }
  if (b.deliveryMode === "platform" || b.deliveryMode === "restaurant" || b.deliveryMode === "both") {
    updates.push("delivery_mode = ?"); values.push(b.deliveryMode);
  }
  if (typeof b.isOpen === "boolean") { updates.push("is_open = ?"); values.push(b.isOpen ? 1 : 0); }
  if (typeof b.isActive === "boolean") { updates.push("is_active = ?"); values.push(b.isActive ? 1 : 0); }
  if (b.ownerEmail !== undefined) {
    const resolved = await resolveUserIdByEmail(c.env.DB, b.ownerEmail);
    if ("error" in resolved) return c.json({ error: resolved.error }, resolved.status);
    updates.push("owner_user_id = ?"); values.push(resolved.id);
  }
  if (b.businessType !== undefined) {
    if (b.businessType !== "restaurant" && b.businessType !== "grocery") {
      return c.json({ error: "invalid_business_type" }, 422);
    }
    const block = await businessTypeChangeBlock(c.env.DB, c.req.param("id"), b.businessType);
    if (block) return c.json({ error: "business_type_change_blocked", ...block }, 409);
    updates.push("business_type = ?"); values.push(b.businessType);
  }
  if (b.etaMinutes !== undefined) {
    if (b.etaMinutes !== null && !(Number.isInteger(b.etaMinutes) && (b.etaMinutes as number) >= 5 && (b.etaMinutes as number) <= 240)) {
      return c.json({ error: "valid_eta_required" }, 422);
    }
    updates.push("eta_minutes = ?"); values.push(b.etaMinutes as number | null);
  }
  for (const [key, column] of [["opensAt", "opens_at"], ["closesAt", "closes_at"]] as const) {
    if (b[key] !== undefined) {
      const v = b[key];
      if (v !== null && !(typeof v === "string" && /^([01]\d|2[0-3]):[0-5]\d$/.test(v))) {
        return c.json({ error: "valid_opening_hours_required" }, 422);
      }
      updates.push(`${column} = ?`); values.push(v as string | null);
    }
  }
  if (typeof b.isActive === "boolean") { updates.push("is_active = ?"); values.push(b.isActive ? 1 : 0); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), c.req.param("id"));
  // Diagnostics (public restaurant fields only - safe for Worker logs):
  console.log(`[admin] PATCH restaurant ${c.req.param("id")} fields=${updates.join(",")}`);
  await c.env.DB.prepare(`UPDATE restaurants SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  await purgePublicCaches(c);
  return c.json({ ok: true });
});

// ── Global categories (one platform registry shared by all restaurants) ──

app.get("/categories", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rows = await c.env.DB.prepare(
    "SELECT * FROM global_categories ORDER BY sort_order, name",
  ).all<Record<string, unknown>>();
  return c.json({ categories: (rows.results ?? []).map(serializeGlobalCategory) });
});

app.post("/categories", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const name = typeof body.name === "string" ? body.name.trim().slice(0, 80) : "";
  if (!name) return c.json({ error: "category_name_required" }, 422);
  const dup = await c.env.DB.prepare("SELECT id FROM global_categories WHERE lower(trim(name)) = lower(trim(?))")
    .bind(name)
    .first();
  if (dup) return c.json({ error: "category_name_exists" }, 409);
  let id = typeof body.id === "string" && body.id.trim() ? body.id.trim().slice(0, 48) : slugifyCategory(name);
  const existing = await c.env.DB.prepare("SELECT id FROM global_categories WHERE id = ?").bind(id).first();
  if (existing) id = `${id}-${randomId().slice(0, 4)}`;
  const now = Date.now();
  await c.env.DB.prepare(
    "INSERT INTO global_categories (id, name, description, image_url, sort_order, is_active, created_at, updated_at) VALUES (?, ?, ?, ?, ?, 1, ?, ?)",
  )
    .bind(
      id, name,
      typeof body.description === "string" ? body.description.slice(0, 300) : null,
      typeof body.imageUrl === "string" && body.imageUrl.trim() ? body.imageUrl.trim().slice(0, 2000) : null,
      typeof body.sortOrder === "number" && Number.isInteger(body.sortOrder) ? body.sortOrder : 0,
      now, now,
    )
    .run();
  await purgePublicCaches(c);
  const row = await c.env.DB.prepare("SELECT * FROM global_categories WHERE id = ?").bind(id).first<Record<string, unknown>>();
  return c.json({ category: row ? serializeGlobalCategory(row) : null }, 201);
});

app.patch("/categories/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (typeof body.name === "string" && body.name.trim()) {
    const wanted = body.name.trim().slice(0, 80);
    const dup = await c.env.DB.prepare("SELECT id FROM global_categories WHERE lower(trim(name)) = lower(trim(?)) AND id != ?")
      .bind(wanted, c.req.param("id"))
      .first();
    if (dup) return c.json({ error: "category_name_exists" }, 409);
    updates.push("name = ?"); values.push(wanted);
  }
  if (body.description !== undefined) { updates.push("description = ?"); values.push(typeof body.description === "string" ? body.description.slice(0, 300) : null); }
  if (body.imageUrl !== undefined) { updates.push("image_url = ?"); values.push(typeof body.imageUrl === "string" && body.imageUrl.trim() ? body.imageUrl.trim().slice(0, 2000) : null); }
  if (typeof body.sortOrder === "number" && Number.isInteger(body.sortOrder)) { updates.push("sort_order = ?"); values.push(body.sortOrder); }
  if (typeof body.isActive === "boolean") { updates.push("is_active = ?"); values.push(body.isActive ? 1 : 0); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), c.req.param("id"));
  const res = await c.env.DB.prepare(`UPDATE global_categories SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "category_not_found" }, 404);
  await purgePublicCaches(c);
  const row = await c.env.DB.prepare("SELECT * FROM global_categories WHERE id = ?").bind(c.req.param("id")).first<Record<string, unknown>>();
  return c.json({ category: row ? serializeGlobalCategory(row) : null });
});

// ── Merchandising placements (platform-wide homepage curation, admin only) ──

const PLACEMENT_SECTIONS = ["popular_restaurants", "featured_products", "try_something_new", "fast_delivery", "late_night", "collection"] as const;

app.get("/merchandising/placements", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const section = c.req.query("section");
  const rows = await c.env.DB.prepare(
    `SELECT p.id, p.section_key, p.restaurant_id, p.menu_item_id, p.collection_id, p.sort_order, p.is_active, p.starts_at, p.ends_at,
            r.name AS restaurant_name, mi.name AS menu_item_name, dc.title AS collection_title, dc.slug AS collection_slug
     FROM home_placements p
     LEFT JOIN restaurants r ON r.id = p.restaurant_id
     LEFT JOIN menu_items mi ON mi.id = p.menu_item_id
     LEFT JOIN discovery_collections dc ON dc.id = p.collection_id
     WHERE (? IS NULL OR p.section_key = ?)
     ORDER BY p.section_key, p.sort_order, p.created_at`,
  )
    .bind(section ?? null, section ?? null)
    .all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    section: r.section_key,
    restaurantId: r.restaurant_id,
    restaurantName: r.restaurant_name ?? null,
    menuItemId: r.menu_item_id,
    menuItemName: r.menu_item_name ?? null,
    collectionId: r.collection_id ?? null,
    collectionTitle: r.collection_title ?? null,
    collectionSlug: r.collection_slug ?? null,
    sortOrder: r.sort_order,
    isActive: r.is_active === 1,
    startsAt: r.starts_at,
    endsAt: r.ends_at,
  }));
  return c.json({ items });
});

app.post("/merchandising/placements", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const section = body.section;
  if (typeof section !== "string" || !(PLACEMENT_SECTIONS as readonly string[]).includes(section)) {
    return c.json({ error: "valid_section_required" }, 422);
  }
  let restaurantId: string | null = typeof body.restaurantId === "string" ? body.restaurantId : null;
  let menuItemId: string | null = typeof body.menuItemId === "string" ? body.menuItemId : null;
  let sectionKey: string = section;
  let collectionId: string | null = null;
  if (section === "late_night") {
    // Legacy section: translate to a pin on the seeded Late-Night collection.
    const coll = await c.env.DB.prepare("SELECT id FROM discovery_collections WHERE slug = 'late-night'").first<{ id: string }>();
    if (!coll) return c.json({ error: "collection_not_found" }, 404);
    sectionKey = "collection";
    collectionId = coll.id;
  }
  if (sectionKey === "collection") {
    if (!collectionId) {
      collectionId = typeof body.collectionId === "string" ? body.collectionId : null;
    }
    if (!collectionId) return c.json({ error: "collection_required" }, 422);
    const coll = await c.env.DB.prepare("SELECT id FROM discovery_collections WHERE id = ?").bind(collectionId).first();
    if (!coll) return c.json({ error: "collection_not_found" }, 404);
    if (menuItemId) {
      const item = await c.env.DB.prepare("SELECT id, restaurant_id FROM menu_items WHERE id = ?")
        .bind(menuItemId)
        .first<{ id: string; restaurant_id: string }>();
      if (!item) return c.json({ error: "menu_item_not_found" }, 404);
      restaurantId = item.restaurant_id;
    } else {
      if (!restaurantId) return c.json({ error: "restaurant_required" }, 422);
      const rest = await c.env.DB.prepare("SELECT id FROM restaurants WHERE id = ?").bind(restaurantId).first();
      if (!rest) return c.json({ error: "restaurant_not_found" }, 404);
    }
  } else if (section === "featured_products") {
    if (!menuItemId) return c.json({ error: "menu_item_required" }, 422);
    const item = await c.env.DB.prepare("SELECT id, restaurant_id FROM menu_items WHERE id = ?")
      .bind(menuItemId)
      .first<{ id: string; restaurant_id: string }>();
    if (!item) return c.json({ error: "menu_item_not_found" }, 404);
    restaurantId = item.restaurant_id;
  } else {
    if (!restaurantId) return c.json({ error: "restaurant_required" }, 422);
    menuItemId = null;
    const rest = await c.env.DB.prepare("SELECT id FROM restaurants WHERE id = ?").bind(restaurantId).first();
    if (!rest) return c.json({ error: "restaurant_not_found" }, 404);
  }
  const sortOrder = typeof body.sortOrder === "number" && Number.isInteger(body.sortOrder) ? body.sortOrder : 0;
  const startsAt = typeof body.startsAt === "number" ? body.startsAt : null;
  const endsAt = typeof body.endsAt === "number" ? body.endsAt : null;
  const id = randomId();
  const now = Date.now();
  await c.env.DB.prepare(
    "INSERT INTO home_placements (id, section_key, restaurant_id, menu_item_id, collection_id, sort_order, is_active, starts_at, ends_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, 1, ?, ?, ?, ?)",
  )
    .bind(id, sectionKey, restaurantId, menuItemId, collectionId, sortOrder, startsAt, endsAt, now, now)
    .run();
  await purgePublicCaches(c);
  return c.json({ id }, 201);
});

app.patch("/merchandising/placements/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (typeof body.isActive === "boolean") { updates.push("is_active = ?"); values.push(body.isActive ? 1 : 0); }
  if (typeof body.sortOrder === "number" && Number.isInteger(body.sortOrder)) { updates.push("sort_order = ?"); values.push(body.sortOrder); }
  if (body.startsAt !== undefined) { updates.push("starts_at = ?"); values.push(typeof body.startsAt === "number" ? body.startsAt : null); }
  if (body.endsAt !== undefined) { updates.push("ends_at = ?"); values.push(typeof body.endsAt === "number" ? body.endsAt : null); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), c.req.param("id"));
  const res = await c.env.DB.prepare(`UPDATE home_placements SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "placement_not_found" }, 404);
  return c.json({ ok: true });
});

app.delete("/merchandising/placements/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const res = await c.env.DB.prepare("DELETE FROM home_placements WHERE id = ?").bind(c.req.param("id")).run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "placement_not_found" }, 404);
  return c.json({ ok: true });
});

/** Item picker source for merchandising: one restaurant's visible menu items. */
app.get("/merchandising/menu-items", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const restaurantId = c.req.query("restaurantId") ?? "";
  const q = (c.req.query("q") ?? "").trim();
  if (!restaurantId) return c.json({ error: "restaurant_required" }, 422);
  const rows = await c.env.DB.prepare(
    `SELECT id, name, price_poisha, is_available, stock_status FROM menu_items
     WHERE restaurant_id = ? AND IFNULL(is_hidden, 0) = 0 AND (? = '' OR name LIKE ?)
     ORDER BY sort_order, name LIMIT 30`,
  )
    .bind(restaurantId, q, `%${q}%`)
    .all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    name: r.name,
    pricePoisha: r.price_poisha,
    isAvailable: r.is_available === 1,
    stockStatus: r.stock_status ?? "in_stock",
  }));
  return c.json({ items });
});


// ── Time-based collections (admin-configured daypart merchandising) ─────────

const HHMM_RE = /^([01]\d|2[0-3]):[0-5]\d$/;

function parseDaysInput(v: unknown): number[] | null {
  if (v === undefined) return [];
  if (!Array.isArray(v)) return null;
  const days = v.filter((x): x is number => Number.isInteger(x) && (x as number) >= 0 && (x as number) <= 6);
  return days.length === v.length ? days : null;
}

function slugify(title: string): string {
  const base = title.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 40);
  return base || "collection";
}

async function serializeCollection(db: D1Database, origin: string, r: Record<string, unknown>) {
  const countRow = await db
    .prepare("SELECT COUNT(*) AS n FROM home_placements WHERE collection_id = ?")
    .bind(r.id)
    .first<{ n: number }>();
  return {
    id: r.id,
    slug: r.slug,
    title: r.title,
    description: r.description ?? null,
    bannerImageId: r.banner_image_id ?? null,
    bannerUrl: r.banner_image_id ? `${origin}/v1/partner/images/${r.banner_image_id}` : null,
    startTime: r.start_time,
    endTime: r.end_time,
    daysOfWeek: JSON.parse((r.days_of_week as string) || "[]"),
    campaignStartsAt: r.campaign_starts_at ?? null,
    campaignEndsAt: r.campaign_ends_at ?? null,
    cuisineIds: parseCuisineIds(r.cuisine_ids),
    displayOrder: r.display_order,
    isActive: r.is_active === 1,
    itemCount: countRow?.n ?? 0,
  };
}

app.get("/merchandising/collections", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rows = await c.env.DB.prepare("SELECT * FROM discovery_collections ORDER BY display_order, created_at").all<Record<string, unknown>>();
  const origin = new URL(c.req.url).origin;
  const items = await Promise.all((rows.results ?? []).map((r) => serializeCollection(c.env.DB, origin, r)));
  return c.json({ items });
});

app.post("/merchandising/collections", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const title = typeof body.title === "string" ? body.title.trim().slice(0, 80) : "";
  const startTime = typeof body.startTime === "string" ? body.startTime : "";
  const endTime = typeof body.endTime === "string" ? body.endTime : "";
  if (!title) return c.json({ error: "title_required" }, 422);
  if (!HHMM_RE.test(startTime) || !HHMM_RE.test(endTime)) return c.json({ error: "valid_time_required" }, 422);
  const days = parseDaysInput(body.daysOfWeek);
  if (days == null) return c.json({ error: "valid_days_required" }, 422);
  const cuisineIds = Array.isArray(body.cuisineIds)
    ? (body.cuisineIds as unknown[]).filter((v): v is string => typeof v === "string")
    : [];
  if (body.cuisineIds !== undefined && cuisineIds.length !== (body.cuisineIds as unknown[]).length) {
    return c.json({ error: "valid_cuisine_ids_required" }, 422);
  }
  for (const cid of cuisineIds) {
    const gc = await c.env.DB.prepare("SELECT id FROM global_categories WHERE id = ?").bind(cid).first();
    if (!gc) return c.json({ error: "global_category_not_found" }, 422);
  }
  const bannerImageId = typeof body.bannerImageId === "string" ? body.bannerImageId : null;
  if (bannerImageId) {
    const img = await c.env.DB.prepare("SELECT id FROM menu_images WHERE id = ?").bind(bannerImageId).first();
    if (!img) return c.json({ error: "valid_image_required" }, 422);
  }
  let slug = slugify(title);
  const existing = await c.env.DB.prepare("SELECT id FROM discovery_collections WHERE slug = ?").bind(slug).first();
  if (existing) slug = `${slug}-${randomId().slice(0, 4)}`;
  const id = randomId();
  const now = Date.now();
  await c.env.DB.prepare(
    `INSERT INTO discovery_collections
       (id, slug, title, description, banner_image_id, start_time, end_time, days_of_week,
        campaign_starts_at, campaign_ends_at, cuisine_ids, display_order, is_active, created_at, updated_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 1, ?, ?)`,
  )
    .bind(
      id, slug, title,
      typeof body.description === "string" ? body.description.slice(0, 300) : null,
      bannerImageId, startTime, endTime, JSON.stringify(days),
      typeof body.campaignStartsAt === "number" ? body.campaignStartsAt : null,
      typeof body.campaignEndsAt === "number" ? body.campaignEndsAt : null,
      JSON.stringify(cuisineIds),
      typeof body.displayOrder === "number" && Number.isInteger(body.displayOrder) ? body.displayOrder : 0,
      now, now,
    )
    .run();
  await purgePublicCaches(c);
  const row = await c.env.DB.prepare("SELECT * FROM discovery_collections WHERE id = ?").bind(id).first<Record<string, unknown>>();
  return c.json({ collection: row ? await serializeCollection(c.env.DB, new URL(c.req.url).origin, row) : null }, 201);
});

app.patch("/merchandising/collections/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (typeof body.title === "string" && body.title.trim()) { updates.push("title = ?"); values.push(body.title.trim().slice(0, 80)); }
  if (body.description !== undefined) { updates.push("description = ?"); values.push(typeof body.description === "string" ? body.description.slice(0, 300) : null); }
  if (body.startTime !== undefined) {
    if (typeof body.startTime !== "string" || !HHMM_RE.test(body.startTime)) return c.json({ error: "valid_time_required" }, 422);
    updates.push("start_time = ?"); values.push(body.startTime);
  }
  if (body.endTime !== undefined) {
    if (typeof body.endTime !== "string" || !HHMM_RE.test(body.endTime)) return c.json({ error: "valid_time_required" }, 422);
    updates.push("end_time = ?"); values.push(body.endTime);
  }
  if (body.daysOfWeek !== undefined) {
    const days = parseDaysInput(body.daysOfWeek);
    if (days == null) return c.json({ error: "valid_days_required" }, 422);
    updates.push("days_of_week = ?"); values.push(JSON.stringify(days));
  }
  if (body.bannerImageId !== undefined) {
    const v = body.bannerImageId;
    if (v !== null && typeof v === "string") {
      const img = await c.env.DB.prepare("SELECT id FROM menu_images WHERE id = ?").bind(v).first();
      if (!img) return c.json({ error: "valid_image_required" }, 422);
    }
    updates.push("banner_image_id = ?"); values.push(v as string | null);
  }
  if (body.cuisineIds !== undefined) {
    if (!Array.isArray(body.cuisineIds) || !(body.cuisineIds as unknown[]).every((v) => typeof v === "string")) {
      return c.json({ error: "valid_cuisine_ids_required" }, 422);
    }
    for (const cid of body.cuisineIds as string[]) {
      const gc = await c.env.DB.prepare("SELECT id FROM global_categories WHERE id = ?").bind(cid).first();
      if (!gc) return c.json({ error: "global_category_not_found" }, 422);
    }
    updates.push("cuisine_ids = ?"); values.push(JSON.stringify(body.cuisineIds));
  }
  if (body.campaignStartsAt !== undefined) { updates.push("campaign_starts_at = ?"); values.push(typeof body.campaignStartsAt === "number" ? body.campaignStartsAt : null); }
  if (body.campaignEndsAt !== undefined) { updates.push("campaign_ends_at = ?"); values.push(typeof body.campaignEndsAt === "number" ? body.campaignEndsAt : null); }
  if (typeof body.displayOrder === "number" && Number.isInteger(body.displayOrder)) { updates.push("display_order = ?"); values.push(body.displayOrder); }
  if (typeof body.isActive === "boolean") { updates.push("is_active = ?"); values.push(body.isActive ? 1 : 0); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), c.req.param("id"));
  const res = await c.env.DB.prepare(`UPDATE discovery_collections SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "collection_not_found" }, 404);
  const row = await c.env.DB.prepare("SELECT * FROM discovery_collections WHERE id = ?").bind(c.req.param("id")).first<Record<string, unknown>>();
  return c.json({ collection: row ? await serializeCollection(c.env.DB, new URL(c.req.url).origin, row) : null });
});

app.delete("/merchandising/collections/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  await c.env.DB.prepare("DELETE FROM home_placements WHERE collection_id = ?").bind(c.req.param("id")).run();
  const res = await c.env.DB.prepare("DELETE FROM discovery_collections WHERE id = ?").bind(c.req.param("id")).run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "collection_not_found" }, 404);
  return c.json({ ok: true });
});

app.get("/merchandising/collections/:id/items", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rows = await c.env.DB.prepare(
    `SELECT p.id, p.restaurant_id, p.menu_item_id, p.sort_order, p.is_active,
            r.name AS restaurant_name, mi.name AS menu_item_name
     FROM home_placements p
     LEFT JOIN restaurants r ON r.id = p.restaurant_id
     LEFT JOIN menu_items mi ON mi.id = p.menu_item_id
     WHERE p.collection_id = ?
     ORDER BY p.sort_order, p.created_at`,
  )
    .bind(c.req.param("id"))
    .all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    restaurantId: r.restaurant_id,
    restaurantName: r.restaurant_name ?? null,
    menuItemId: r.menu_item_id,
    menuItemName: r.menu_item_name ?? null,
    sortOrder: r.sort_order,
    isActive: r.is_active === 1,
  }));
  return c.json({ items });
});

app.post("/merchandising/collections/:id/items", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const collectionId = c.req.param("id");
  const coll = await c.env.DB.prepare("SELECT id FROM discovery_collections WHERE id = ?").bind(collectionId).first();
  if (!coll) return c.json({ error: "collection_not_found" }, 404);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  let restaurantId: string | null = typeof body.restaurantId === "string" ? body.restaurantId : null;
  const menuItemId: string | null = typeof body.menuItemId === "string" ? body.menuItemId : null;
  if ((restaurantId != null) === (menuItemId != null)) {
    return c.json({ error: "exactly_one_target_required" }, 422);
  }
  if (menuItemId) {
    const item = await c.env.DB.prepare("SELECT id, restaurant_id FROM menu_items WHERE id = ?")
      .bind(menuItemId)
      .first<{ id: string; restaurant_id: string }>();
    if (!item) return c.json({ error: "menu_item_not_found" }, 404);
    restaurantId = item.restaurant_id;
  } else {
    const rest = await c.env.DB.prepare("SELECT id FROM restaurants WHERE id = ?").bind(restaurantId).first();
    if (!rest) return c.json({ error: "restaurant_not_found" }, 404);
  }
  const sortOrder = typeof body.sortOrder === "number" && Number.isInteger(body.sortOrder) ? body.sortOrder : 0;
  const id = randomId();
  const now = Date.now();
  await c.env.DB.prepare(
    "INSERT INTO home_placements (id, section_key, restaurant_id, menu_item_id, collection_id, sort_order, is_active, starts_at, ends_at, created_at, updated_at) VALUES (?, 'collection', ?, ?, ?, ?, 1, NULL, NULL, ?, ?)",
  )
    .bind(id, restaurantId, menuItemId, collectionId, sortOrder, now, now)
    .run();
  return c.json({ id }, 201);
});

// ── Review moderation (admin only; aggregates recomputed, audit preserved) ──

app.get("/reviews", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const restaurantId = c.req.query("restaurantId") ?? "";
  const rows = await c.env.DB.prepare(
    `SELECT rv.id, rv.restaurant_id, r.name AS restaurant_name, rv.user_id, u.display_name AS customer_name,
            rv.rating, rv.comment, rv.created_at, rv.order_id, rv.is_hidden, rv.moderation_reason, rv.moderated_at
     FROM reviews rv
     JOIN restaurants r ON r.id = rv.restaurant_id
     JOIN users u ON u.id = rv.user_id
     WHERE (? = '' OR rv.restaurant_id = ?)
     ORDER BY rv.created_at DESC LIMIT 50`,
  )
    .bind(restaurantId, restaurantId)
    .all<Record<string, unknown>>();
  const items = (rows.results ?? []).map((r) => ({
    id: r.id,
    restaurantId: r.restaurant_id,
    restaurantName: r.restaurant_name,
    userId: r.user_id,
    customerName: r.customer_name ?? "Customer",
    rating: r.rating,
    comment: r.comment ?? null,
    createdAt: r.created_at,
    orderId: r.order_id ?? null,
    isHidden: r.is_hidden === 1,
    moderationReason: r.moderation_reason ?? null,
    moderatedAt: r.moderated_at ?? null,
  }));
  return c.json({ items });
});

app.patch("/reviews/:id", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  if (typeof body.isHidden !== "boolean") return c.json({ error: "valid_is_hidden_required" }, 422);
  const reason = typeof body.moderationReason === "string" ? body.moderationReason.trim().slice(0, 300) : "";
  if (body.isHidden && !reason) return c.json({ error: "moderation_reason_required" }, 422);
  const review = await c.env.DB.prepare("SELECT id, restaurant_id FROM reviews WHERE id = ?")
    .bind(c.req.param("id"))
    .first<{ id: string; restaurant_id: string }>();
  if (!review) return c.json({ error: "review_not_found" }, 404);
  await c.env.DB.prepare(
    "UPDATE reviews SET is_hidden = ?, moderation_reason = ?, moderated_by = ?, moderated_at = ? WHERE id = ?",
  )
    .bind(body.isHidden ? 1 : 0, reason || null, user.id, Date.now(), review.id)
    .run();
  await recomputeRestaurantRating(c.env.DB, review.restaurant_id);
  await purgePublicCaches(c);
  return c.json({ ok: true });
});

// ── Business management (restaurant + grocery unified) ──────────────────────

/**
 * Type-change safety: re-typing a business with active orders or live cart
 * items would silently re-label products/checkout snapshots. Block with
 * 409 in that case; completed orders keep their frozen business_type
 * snapshot, so history-only businesses may still be re-typed by an admin.
 */
async function businessTypeChangeBlock(
  db: D1Database,
  businessId: string,
  nextType: string,
): Promise<{ activeOrders: number; cartItems: number } | null> {
  const cur = await db.prepare("SELECT business_type FROM restaurants WHERE id = ?").bind(businessId).first<{ business_type: string | null }>();
  if (!cur) return null;
  const currentType = cur.business_type === "grocery" ? "grocery" : "restaurant";
  if (currentType === nextType) return null;
  const [active, cart] = await Promise.all([
    db.prepare("SELECT COUNT(*) AS n FROM orders WHERE restaurant_id = ? AND status NOT IN ('delivered','cancelled','rejected')").bind(businessId).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM cart_items ci JOIN menu_items mi ON mi.id = ci.menu_item_id WHERE mi.restaurant_id = ?").bind(businessId).first<{ n: number }>(),
  ]);
  const activeOrders = active?.n ?? 0;
  const cartItems = cart?.n ?? 0;
  return activeOrders > 0 || cartItems > 0 ? { activeOrders, cartItems } : null;
}

function serializeBusinessRow(r: Record<string, unknown>, origin: string) {
  const deleted = r.deleted_flag === 1;
  return {
    id: r.id,
    name: r.name,
    slug: r.slug,
    businessType: r.business_type === "grocery" ? "grocery" : "restaurant",
    description: r.description ?? null,
    imageUrl: typeof r.image_url === "string" && r.image_url.startsWith("/") ? `${origin}${r.image_url}` : (r.image_url ?? null),
    logoUrl: r.logo_image_id ? `${origin}/v1/partner/images/${r.logo_image_id}` : null,
    coverUrl: r.cover_image_id ? `${origin}/v1/partner/images/${r.cover_image_id}` : null,
    addressText: r.address_text ?? null,
    deliveryMode: r.delivery_mode,
    isOpen: r.is_open === 1,
    isActive: r.is_active === 1,
    status: deleted ? "deleted" : r.is_active === 1 ? "active" : "suspended",
    commissionPercent: r.commission_percent,
    ratingAvg: r.rating_avg,
    ratingCount: r.rating_count,
    minOrderPoisha: r.min_order_poisha,
    ownerEmail: r.owner_email ?? null,
    ownerName: r.owner_name ?? null,
    productsCount: Number(r.products_count ?? 0),
    ordersCount: Number(r.orders_count ?? 0),
    createdAt: r.created_at,
    updatedAt: r.updated_at,
  };
}

const BUSINESS_LIST_SELECT = `
  SELECT r.*, u.email AS owner_email, u.display_name AS owner_name,
    (SELECT COUNT(*) FROM menu_items mi WHERE mi.restaurant_id = r.id) AS products_count,
    (SELECT COUNT(*) FROM orders o WHERE o.restaurant_id = r.id) AS orders_count,
    EXISTS (SELECT 1 FROM business_deletion_audit a WHERE a.business_id = r.id) AS deleted_flag
  FROM restaurants r LEFT JOIN users u ON u.id = r.owner_user_id`;

app.get("/businesses", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const type = c.req.query("type");
  const statusParam = c.req.query("status");
  const q = (c.req.query("q") ?? "").trim();
  const clauses: string[] = [];
  const binds: Array<string | number> = [];
  // Deleted businesses are excluded from the default list; ?status=deleted
  // is the separate audit view. Suspended = is_active=0 without audit row.
  if (statusParam === "deleted") {
    clauses.push("EXISTS (SELECT 1 FROM business_deletion_audit a WHERE a.business_id = r.id)");
  } else {
    clauses.push("NOT EXISTS (SELECT 1 FROM business_deletion_audit a WHERE a.business_id = r.id)");
    if (statusParam === "active") clauses.push("r.is_active = 1");
    else if (statusParam === "suspended") clauses.push("r.is_active = 0");
  }
  if (type === "restaurant" || type === "grocery") { clauses.push("IFNULL(r.business_type, 'restaurant') = ?"); binds.push(type); }
  if (q) { clauses.push("(r.name LIKE ? OR r.slug LIKE ? OR r.address_text LIKE ?)"); binds.push(`%${q}%`, `%${q}%`, `%${q}%`); }
  const where = clauses.length ? `WHERE ${clauses.join(" AND ")}` : "";
  const rows = await c.env.DB.prepare(`${BUSINESS_LIST_SELECT} ${where} ORDER BY r.created_at DESC LIMIT 100`)
    .bind(...binds)
    .all<Record<string, unknown>>();
  const origin = new URL(c.req.url).origin;
  return c.json({ items: (rows.results ?? []).map((r) => serializeBusinessRow(r, origin)) });
});

app.get("/businesses/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const id = c.req.param("id");
  const row = await c.env.DB.prepare(`${BUSINESS_LIST_SELECT} WHERE r.id = ?`).bind(id).first<Record<string, unknown>>();
  if (!row) return c.json({ error: "business_not_found" }, 404);
  const db = c.env.DB;
  const [products, referenced, activeOrders, totalOrders, categories] = await Promise.all([
    db.prepare("SELECT COUNT(*) AS n FROM menu_items WHERE restaurant_id = ?").bind(id).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM menu_items mi WHERE mi.restaurant_id = ? AND EXISTS (SELECT 1 FROM order_items oi WHERE oi.menu_item_id = mi.id)").bind(id).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM orders WHERE restaurant_id = ? AND status NOT IN ('delivered','cancelled','rejected')").bind(id).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM orders WHERE restaurant_id = ?").bind(id).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM categories WHERE restaurant_id = ?").bind(id).first<{ n: number }>(),
  ]);
  const origin = new URL(c.req.url).origin;
  return c.json({
    business: serializeBusinessRow(row, origin),
    counts: {
      products: products?.n ?? 0,
      referencedProducts: referenced?.n ?? 0,
      deletableProducts: (products?.n ?? 0) - (referenced?.n ?? 0),
      activeOrders: activeOrders?.n ?? 0,
      totalOrders: totalOrders?.n ?? 0,
      categories: categories?.n ?? 0,
    },
  });
});


async function resolveUserIdByEmail(db: D1Database, email: unknown): Promise<{ id: string } | { error: string; status: 422 | 404 }> {
  if (typeof email !== "string" || !email.trim() || !email.includes("@")) {
    return { error: "valid_owner_email_required", status: 422 };
  }
  const row = await db.prepare("SELECT id FROM users WHERE lower(email) = lower(?)").bind(email.trim()).first<{ id: string }>();
  if (!row) return { error: "user_not_found", status: 404 };
  return { id: row.id };
}

app.patch("/businesses/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (body.ownerEmail !== undefined) {
    const resolved = await resolveUserIdByEmail(c.env.DB, body.ownerEmail);
    if ("error" in resolved) return c.json({ error: resolved.error }, resolved.status);
    updates.push("owner_user_id = ?"); values.push(resolved.id);
  }
  if (body.businessType !== undefined) {
    if (body.businessType !== "restaurant" && body.businessType !== "grocery") {
      return c.json({ error: "invalid_business_type" }, 422);
    }
    const block = await businessTypeChangeBlock(c.env.DB, c.req.param("id"), body.businessType);
    if (block) return c.json({ error: "business_type_change_blocked", ...block }, 409);
    updates.push("business_type = ?"); values.push(body.businessType);
  }
  if (typeof body.isActive === "boolean") { updates.push("is_active = ?"); values.push(body.isActive ? 1 : 0); }
  if (typeof body.isOpen === "boolean") { updates.push("is_open = ?"); values.push(body.isOpen ? 1 : 0); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?"); values.push(Date.now());
  values.push(c.req.param("id"));
  const res = await c.env.DB.prepare(`UPDATE restaurants SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "business_not_found" }, 404);
  return c.json({ ok: true });
});

/**
 * Safe business deletion (admin only, requires exact-name confirmation):
 * soft-deletes the business record (FK/history-safe), deletes unreferenced
 * products, hides order-referenced products (snapshots preserved), removes
 * merchandising placements, deactivates promos, deletes now-empty custom
 * categories, and writes an audit row — all in one atomic batch. Blocked
 * while active (non-terminal) orders exist. Historical orders, items,
 * payments and audit history are never deleted.
 */
app.delete("/businesses/:id", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const id = c.req.param("id");
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const db = c.env.DB;
  const biz = await db.prepare("SELECT id, name, business_type FROM restaurants WHERE id = ?").bind(id).first<{ id: string; name: string; business_type: string | null }>();
  if (!biz) return c.json({ error: "business_not_found" }, 404);
  if (typeof body.confirmName !== "string" || body.confirmName !== biz.name) {
    return c.json({ error: "confirmation_name_mismatch" }, 422);
  }
  const already = await db.prepare("SELECT id FROM business_deletion_audit WHERE business_id = ? LIMIT 1").bind(id).first();
  if (already) return c.json({ error: "already_deleted" }, 409);
  const active = await db.prepare(
    "SELECT COUNT(*) AS n FROM orders WHERE restaurant_id = ? AND status NOT IN ('delivered','cancelled','rejected')",
  ).bind(id).first<{ n: number }>();
  if ((active?.n ?? 0) > 0) {
    return c.json({ error: "active_orders_exist", activeOrders: active?.n ?? 0 }, 409);
  }
  const [prodTotal, prodReferenced, placementsBiz, placementsItems, catsKept] = await Promise.all([
    db.prepare("SELECT COUNT(*) AS n FROM menu_items WHERE restaurant_id = ?").bind(id).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM menu_items mi WHERE mi.restaurant_id = ? AND EXISTS (SELECT 1 FROM order_items oi WHERE oi.menu_item_id = mi.id)").bind(id).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM home_placements WHERE restaurant_id = ?").bind(id).first<{ n: number }>(),
    db.prepare("SELECT COUNT(*) AS n FROM home_placements WHERE menu_item_id IN (SELECT id FROM menu_items WHERE restaurant_id = ?)").bind(id).first<{ n: number }>(),
    db.prepare("SELECT COUNT(DISTINCT category_id) AS n FROM menu_items WHERE restaurant_id = ? AND category_id IS NOT NULL AND EXISTS (SELECT 1 FROM order_items oi WHERE oi.menu_item_id = menu_items.id)").bind(id).first<{ n: number }>(),
  ]);
  const productsTotal = prodTotal?.n ?? 0;
  const productsHidden = prodReferenced?.n ?? 0;
  const productsDeleted = productsTotal - productsHidden;
  const placementsRemoved = (placementsBiz?.n ?? 0) + (placementsItems?.n ?? 0);
  const catsTotalRow = await db.prepare("SELECT COUNT(*) AS n FROM categories WHERE restaurant_id = ?").bind(id).first<{ n: number }>();
  const cartItemsRow = await db.prepare("SELECT COUNT(*) AS n FROM cart_items ci JOIN menu_items mi ON mi.id = ci.menu_item_id WHERE mi.restaurant_id = ?").bind(id).first<{ n: number }>();
  const cartItemsCleared = cartItemsRow?.n ?? 0;
  const categoriesRemoved = Math.max(0, (catsTotalRow?.n ?? 0) - (catsKept?.n ?? 0));
  const now = Date.now();
  const bizType = biz.business_type === "grocery" ? "grocery" : "restaurant";
  await db.batch([
    // Cart rows are ephemeral (not history): clear them first so product
    // deletion cannot trip cart_items' FK to menu_items.
    db.prepare("DELETE FROM cart_items WHERE menu_item_id IN (SELECT id FROM menu_items WHERE restaurant_id = ?)").bind(id),
    db.prepare("DELETE FROM home_placements WHERE restaurant_id = ?").bind(id),
    db.prepare("DELETE FROM home_placements WHERE menu_item_id IN (SELECT id FROM menu_items WHERE restaurant_id = ?)").bind(id),
    db.prepare("DELETE FROM menu_items WHERE restaurant_id = ? AND id NOT IN (SELECT menu_item_id FROM order_items WHERE menu_item_id IS NOT NULL)").bind(id),
    db.prepare("UPDATE menu_items SET is_hidden = 1, is_available = 0, updated_at = ? WHERE restaurant_id = ?").bind(now, id),
    db.prepare("DELETE FROM categories WHERE restaurant_id = ? AND id NOT IN (SELECT category_id FROM menu_items WHERE category_id IS NOT NULL AND restaurant_id = ?)").bind(id, id),
    db.prepare("UPDATE promos SET is_active = 0 WHERE restaurant_id = ?").bind(id),
    db.prepare("UPDATE restaurants SET is_active = 0, is_open = 0, updated_at = ? WHERE id = ?").bind(now, id),
    db.prepare(
      "INSERT INTO business_deletion_audit (id, business_id, business_type, admin_id, products_deleted, products_hidden, placements_removed, categories_removed, outcome, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'deleted', ?)",
    ).bind(randomId(), id, bizType, user.id, productsDeleted, productsHidden, placementsRemoved, categoriesRemoved, now),
  ]);
  await purgePublicCaches(c);
  return c.json({
    ok: true,
    businessId: id,
    businessType: bizType,
    counts: {
      productsDeleted,
      productsHidden,
      placementsRemoved,
      categoriesRemoved,
      cartItemsCleared,
    },
  });
});


// ── Hybrid assignment: admin view + override ────────────────────────────────

app.get("/orders/:id/assignment", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const orderId = c.req.param("id");
  await expireAndAdvance(c.env.DB, c.env, c, orderId);
  const view = await getAssignmentView(c.env.DB, orderId);
  if (!view) return c.json({ error: "order_not_found" }, 404);
  return c.json({ assignment: view });
});

app.get("/riders/available-for-order/:orderId", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const parentAvail = await loadParentOrder(c.env.DB, await resolveDeliveryTargetId(c.env.DB, c.req.param("orderId")));
  let order: Record<string, unknown> | null = null;
  if (parentAvail) {
    const firstStop = await c.env.DB.prepare(
      `SELECT r.lat AS r_lat, r.lng AS r_lng FROM orders o JOIN restaurants r ON r.id = o.restaurant_id
       WHERE o.parent_order_id = ? ORDER BY o.pickup_sequence ASC, o.placed_at ASC LIMIT 1`,
    ).bind(parentAvail.id).first<{ r_lat: number | null; r_lng: number | null }>();
    order = { id: parentAvail.id, delivery_type: "platform", r_lat: firstStop?.r_lat ?? null, r_lng: firstStop?.r_lng ?? null };
  } else {
    order = await c.env.DB.prepare(
      "SELECT o.id, o.delivery_type, r.lat AS r_lat, r.lng AS r_lng FROM orders o JOIN restaurants r ON r.id = o.restaurant_id WHERE o.id = ?",
    ).bind(c.req.param("orderId")).first<Record<string, unknown>>();
  }
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.delivery_type !== "platform") return c.json({ error: "restaurant_delivery_order" }, 409);
  const now = Date.now();
  const rows = await c.env.DB.prepare(
    `SELECT rd.id, rd.user_id, u.display_name, rd.is_online, rd.current_lat, rd.current_lng, rd.last_seen_at,
            (SELECT COUNT(*) FROM orders o2 WHERE o2.rider_id = rd.id AND o2.status IN ('accepted','preparing','ready','picked_up','on_the_way'))
            + (SELECT COUNT(*) FROM parent_orders p2 WHERE p2.rider_id = rd.id AND p2.status IN ('accepted','preparing','ready','picked_up','on_the_way')) AS workload
     FROM riders rd JOIN users u ON u.id = rd.user_id
     WHERE rd.is_verified = 1 AND rd.is_active = 1 AND u.deleted_at IS NULL AND u.is_active = 1
     ORDER BY rd.is_online DESC, rd.last_seen_at DESC`,
  ).all<Record<string, unknown>>();
  const rLat = order.r_lat as number | null;
  const rLng = order.r_lng as number | null;
  const items = (rows.results ?? []).map((r) => {
    const distanceKm =
      rLat != null && rLng != null && r.current_lat != null && r.current_lng != null
        ? Math.round(haversineKm({ lat: rLat, lng: rLng }, { lat: r.current_lat as number, lng: r.current_lng as number }) * 100) / 100
        : null;
    return {
      id: r.id,
      userId: r.user_id,
      name: r.display_name,
      isOnline: r.is_online === 1,
      distanceKm,
      workload: Number(r.workload ?? 0),
      lastSeenAt: r.last_seen_at ?? null,
      hasFreshGps: typeof r.last_seen_at === "number" && now - (r.last_seen_at as number) <= 120_000 && r.current_lat != null,
    };
  });
  items.sort((a, b) => {
    const da = a.distanceKm ?? Number.POSITIVE_INFINITY;
    const dbd = b.distanceKm ?? Number.POSITIVE_INFINITY;
    return da - dbd || a.workload - b.workload;
  });
  return c.json({ items });
});

app.post("/orders/:id/cancel-assignment-offer", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const orderId = await resolveDeliveryTargetId(c.env.DB, c.req.param("id"));
  const parentCancel = await loadParentOrder(c.env.DB, orderId);
  if (parentCancel) {
    const cancelledP = await cancelActiveOffer(c.env.DB, c.env, c, parentCancel.id);
    if (!cancelledP) return c.json({ error: "no_active_offer" }, 409);
    const pbody = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
    const preason = typeof pbody.reason === "string" ? pbody.reason.trim().slice(0, 200) : "";
    const anchorSub = await c.env.DB.prepare(
      "SELECT id FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC LIMIT 1",
    ).bind(parentCancel.id).first<{ id: string }>();
    if (anchorSub) {
      await c.env.DB.prepare(
        "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, ?, ?, 'admin', ?, ?)",
      ).bind(randomId(), anchorSub.id, parentCancel.status, `assignment_offer_cancelled${preason ? `: ${preason}` : ""}`, user.id, Date.now()).run();
    }
    return c.json({ ok: true });
  }
  const order = await c.env.DB.prepare("SELECT id, status FROM orders WHERE id = ?").bind(orderId).first<{ id: string; status: string }>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  const cancelled = await cancelActiveOffer(c.env.DB, c.env, c, orderId);
  if (!cancelled) return c.json({ error: "no_active_offer" }, 409);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const reason = typeof body.reason === "string" ? body.reason.trim().slice(0, 200) : "";
  await c.env.DB.prepare(
    "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, ?, ?, 'admin', ?, ?)",
  ).bind(randomId(), orderId, order.status, `assignment_offer_cancelled${reason ? `: ${reason}` : ""}`, user.id, Date.now()).run();
  return c.json({ ok: true });
});

app.post("/orders/:id/retry-assignment", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const orderId = await resolveDeliveryTargetId(c.env.DB, c.req.param("id"));
  const parentRetry = await loadParentOrder(c.env.DB, orderId);
  if (parentRetry) {
    if (parentRetry.rider_id) return c.json({ error: "rider_already_assigned" }, 409);
    if (!["accepted", "preparing", "ready"].includes(parentRetry.status)) {
      return c.json({ error: "order_not_ready_for_dispatch", status: parentRetry.status }, 409);
    }
    const anchorSub = await c.env.DB.prepare(
      "SELECT id FROM orders WHERE parent_order_id = ? ORDER BY pickup_sequence ASC LIMIT 1",
    ).bind(parentRetry.id).first<{ id: string }>();
    if (anchorSub) {
      await c.env.DB.prepare(
        "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, ?, 'assignment_retry by admin', 'admin', ?, ?)",
      ).bind(randomId(), anchorSub.id, parentRetry.status, user.id, Date.now()).run();
    }
    const result = await createNextOffer(c.env.DB, c.env, c, parentRetry.id, { force: true });
    return c.json({ ok: true, assignmentStatus: result.status, offer: result.offer ?? null });
  }
  const order = await c.env.DB.prepare("SELECT id, status, rider_id FROM orders WHERE id = ?").bind(orderId).first<{ id: string; status: string; rider_id: string | null }>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.rider_id) return c.json({ error: "rider_already_assigned" }, 409);
  if (!["accepted", "preparing", "ready"].includes(order.status)) {
    return c.json({ error: "order_not_ready_for_dispatch", status: order.status }, 409);
  }
  const now = Date.now();
  await c.env.DB.prepare(
    "INSERT INTO order_events (id, order_id, status, note, actor_type, actor_id, created_at) VALUES (?, ?, ?, 'assignment_retry by admin', 'admin', ?, ?)",
  ).bind(randomId(), orderId, order.status, user.id, now).run();
  const result = await createNextOffer(c.env.DB, c.env, c, orderId, { force: true });
  return c.json({ ok: true, assignmentStatus: result.status, offer: result.offer ?? null });
});

// Admin exception: depart a parent delivery before every pickup is
// confirmed. Remaining ready sub-orders are marked picked up by the system
// (audited), so the delivery can proceed with one rider.
app.post("/orders/:id/force-depart", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const parent = await loadParentOrder(c.env.DB, await resolveDeliveryTargetId(c.env.DB, c.req.param("id")));
  if (!parent) return c.json({ error: "not_parent_order" }, 409);
  if (!["ready", "picked_up"].includes(parent.status)) {
    return c.json({ error: "order_not_ready_for_dispatch", status: parent.status }, 409);
  }
  if (!parent.rider_id) return c.json({ error: "rider_not_assigned" }, 409);
  const now = Date.now();
  const subs = await c.env.DB.prepare(
    "SELECT id, status FROM orders WHERE parent_order_id = ? AND status NOT IN ('rejected','cancelled','delivered')",
  ).bind(parent.id).all<{ id: string; status: string }>();
  const stmts: D1PreparedStatement[] = [
    c.env.DB.prepare("UPDATE parent_orders SET status = 'on_the_way', updated_at = ? WHERE id = ?").bind(now, parent.id),
  ];
  for (const sub of subs.results ?? []) {
    if (sub.status !== "picked_up") {
      stmts.push(
        c.env.DB.prepare("UPDATE orders SET status = 'picked_up', updated_at = ? WHERE id = ?").bind(now, sub.id),
        eventStatement(c.env.DB, sub.id, "picked_up", "Pickup force-confirmed by admin (departed without handover)", "admin", user.id, now),
      );
    }
  }
  const firstSub = (subs.results ?? [])[0];
  if (firstSub) {
    stmts.push(eventStatement(c.env.DB, firstSub.id, "on_the_way", "Admin force-departed the delivery", "admin", user.id, now));
  }
  await c.env.DB.batch(stmts);
  pushInBackground(
    c,
    sendPushToUser(c.env.DB, c.env, parent.user_id, `Order ${parent.order_code} update`, "Rider is on the way", { orderId: parent.id, type: "order_status", status: "on_the_way" }),
  );
  const updated = await loadParentOrder(c.env.DB, parent.id);
  return c.json({ order: updated ? await serializeParentAsOrder(c.env.DB, updated) : null });
});

// ── Branding images (admin-authorized; same shared image store) ─────────────

app.post("/images", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const form = await c.req.formData().catch(() => null);
  const rawFile = form?.get("image");
  if (!rawFile || typeof rawFile === "string") return c.json({ error: "image_file_required" }, 400);
  const file = rawFile as File;
  if (!IMAGE_TYPES.includes(file.type)) return c.json({ error: "valid_image_required" }, 422);
  if (file.size === 0 || file.size > MAX_IMAGE_BYTES) return c.json({ error: "image_too_large" }, 422);
  const bytes = new Uint8Array(await file.arrayBuffer());
  const id = await storeImageBytes(c.env.DB, bytes, file.type, undefined, c.env.IMAGES);
  return c.json({ id, url: `/v1/partner/images/${id}` }, 201);
});

app.patch("/restaurants/:id/branding", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const res = await updateRestaurantBranding(c.env.DB, user, c.req.param("id"), body);
  if (!res.ok) return c.json({ error: res.error }, res.status as 400 | 403 | 404 | 422);
  return c.json({ ok: true });
});

// ── Homepage banners (slider) ───────────────────────────────────────────────

const BANNER_TARGET_TYPES = ["none", "category", "restaurant", "promo"] as const;
type BannerTargetType = (typeof BANNER_TARGET_TYPES)[number];

function serializeBanner(r: Record<string, unknown>) {
  return {
    id: r.id,
    title: r.title,
    subtitle: r.subtitle ?? null,
    imageUrl: r.image_url ?? null,
    ctaLabel: r.cta_label ?? null,
    targetType: r.target_type,
    targetValue: r.target_value ?? null,
    sortOrder: r.sort_order ?? 0,
    isActive: r.is_active === 1,
    createdAt: r.created_at,
  };
}

app.get("/banners", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rows = await c.env.DB.prepare(
    "SELECT * FROM home_banners ORDER BY sort_order ASC, created_at DESC LIMIT 100",
  ).all<Record<string, unknown>>();
  return c.json({ items: (rows.results ?? []).map(serializeBanner) });
});

app.post("/banners", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const b = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const title = typeof b.title === "string" ? b.title.trim().slice(0, 120) : "";
  if (!title) return c.json({ error: "banner_title_required" }, 400);
  const subtitle = typeof b.subtitle === "string" && b.subtitle.trim() ? b.subtitle.trim().slice(0, 200) : null;
  const imageUrl = typeof b.imageUrl === "string" && b.imageUrl.trim() ? b.imageUrl.trim().slice(0, 1000) : null;
  const ctaLabel = typeof b.ctaLabel === "string" && b.ctaLabel.trim() ? b.ctaLabel.trim().slice(0, 60) : null;
  const targetType: BannerTargetType = BANNER_TARGET_TYPES.includes(b.targetType as BannerTargetType)
    ? (b.targetType as BannerTargetType)
    : "none";
  const targetValue = typeof b.targetValue === "string" && b.targetValue.trim() ? b.targetValue.trim().slice(0, 200) : null;
  const sortOrder = typeof b.sortOrder === "number" && Number.isInteger(b.sortOrder) ? b.sortOrder : 0;
  const isActive = typeof b.isActive === "boolean" ? (b.isActive ? 1 : 0) : 1;
  const now = Date.now();
  const id = randomId();
  await c.env.DB.prepare(
    `INSERT INTO home_banners (id, title, subtitle, image_url, cta_label, target_type, target_value, sort_order, is_active, created_at, updated_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
  ).bind(id, title, subtitle, imageUrl, ctaLabel, targetType, targetValue, sortOrder, isActive, now, now).run();
  const row = await c.env.DB.prepare("SELECT * FROM home_banners WHERE id = ?").bind(id).first<Record<string, unknown>>();
  return c.json({ banner: row ? serializeBanner(row) : null }, 201);
});

app.patch("/banners/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const b = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (typeof b.title === "string") {
    const title = b.title.trim().slice(0, 120);
    if (!title) return c.json({ error: "banner_title_required" }, 400);
    updates.push("title = ?"); values.push(title);
  }
  if (b.subtitle !== undefined) { updates.push("subtitle = ?"); values.push(typeof b.subtitle === "string" && b.subtitle.trim() ? b.subtitle.trim().slice(0, 200) : null); }
  if (b.imageUrl !== undefined) { updates.push("image_url = ?"); values.push(typeof b.imageUrl === "string" && b.imageUrl.trim() ? b.imageUrl.trim().slice(0, 1000) : null); }
  if (b.ctaLabel !== undefined) { updates.push("cta_label = ?"); values.push(typeof b.ctaLabel === "string" && b.ctaLabel.trim() ? b.ctaLabel.trim().slice(0, 60) : null); }
  if (typeof b.targetType === "string" && BANNER_TARGET_TYPES.includes(b.targetType as BannerTargetType)) {
    updates.push("target_type = ?"); values.push(b.targetType);
  }
  if (b.targetValue !== undefined) { updates.push("target_value = ?"); values.push(typeof b.targetValue === "string" && b.targetValue.trim() ? b.targetValue.trim().slice(0, 200) : null); }
  if (typeof b.sortOrder === "number" && Number.isInteger(b.sortOrder)) { updates.push("sort_order = ?"); values.push(b.sortOrder); }
  if (typeof b.isActive === "boolean") { updates.push("is_active = ?"); values.push(b.isActive ? 1 : 0); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), c.req.param("id"));
  await c.env.DB.prepare(`UPDATE home_banners SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  const row = await c.env.DB.prepare("SELECT * FROM home_banners WHERE id = ?").bind(c.req.param("id")).first<Record<string, unknown>>();
  if (!row) return c.json({ error: "banner_not_found" }, 404);
  return c.json({ banner: serializeBanner(row) });
});

app.delete("/banners/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  await c.env.DB.prepare("DELETE FROM home_banners WHERE id = ?").bind(c.req.param("id")).run();
  return c.json({ ok: true });
});

// ── Coupons (promos) ──────────────────────────────────────────────────────────

const PROMO_TYPES = ["percent", "flat", "free_delivery"] as const;
type PromoType = (typeof PROMO_TYPES)[number];

function serializePromo(r: Record<string, unknown>) {
  return {
    id: r.id,
    code: r.code,
    description: r.description ?? null,
    type: r.type,
    value: r.value,
    maxDiscountPoisha: r.max_discount_poisha ?? null,
    minOrderPoisha: r.min_order_poisha ?? 0,
    startsAt: r.starts_at ?? null,
    endsAt: r.ends_at ?? null,
    usageLimit: r.usage_limit ?? null,
    usedCount: r.used_count ?? 0,
    isActive: r.is_active === 1,
    restaurantId: r.restaurant_id ?? null,
    campaignName: r.campaign_name ?? null,
    maxPerCustomer: r.max_per_customer ?? null,
    createdAt: r.created_at,
  };
}

function validatePromoInput(b: Record<string, unknown>, partial: boolean) {
  const errors: string[] = [];
  let code: string | undefined;
  let type: PromoType | undefined;
  let value: number | undefined;
  if (!partial || b.code !== undefined) {
    code = typeof b.code === "string" ? b.code.trim().toUpperCase() : "";
    if (!/^[A-Z0-9][A-Z0-9_-]{2,19}$/.test(code)) errors.push("valid_coupon_code_required");
  }
  if (!partial || b.type !== undefined) {
    if (typeof b.type === "string" && (PROMO_TYPES as readonly string[]).includes(b.type)) type = b.type as PromoType;
    else errors.push("valid_coupon_type_required");
  }
  if (!partial || b.value !== undefined) {
    value = typeof b.value === "number" && Number.isInteger(b.value) ? b.value : NaN;
    const t = type ?? (typeof b.type === "string" ? (b.type as PromoType) : undefined);
    if (t === "percent" && !(value >= 1 && value <= 90)) errors.push("percent_value_1_to_90_required");
    if (t === "flat" && !(value > 0)) errors.push("flat_value_poisha_required");
    if (t === "free_delivery") value = 0;
  }
  return { errors, code, type, value };
}

app.get("/promos", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rows = await c.env.DB.prepare("SELECT * FROM promos ORDER BY created_at DESC LIMIT 100").all<Record<string, unknown>>();
  return c.json({ items: (rows.results ?? []).map(serializePromo) });
});

app.post("/promos", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const b = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const { errors, code, type, value } = validatePromoInput(b, false);
  if (errors.length) return c.json({ error: errors[0] }, 400);
  const existing = await c.env.DB.prepare("SELECT id FROM promos WHERE code = ?").bind(code!).first();
  if (existing) return c.json({ error: "coupon_code_exists" }, 409);
  const description = typeof b.description === "string" && b.description.trim() ? b.description.trim().slice(0, 200) : null;
  const maxDiscountPoisha = typeof b.maxDiscountPoisha === "number" && b.maxDiscountPoisha > 0 ? Math.round(b.maxDiscountPoisha) : null;
  const minOrderPoisha = typeof b.minOrderPoisha === "number" && b.minOrderPoisha >= 0 ? Math.round(b.minOrderPoisha) : 0;
  const startsAt = typeof b.startsAt === "number" ? Math.round(b.startsAt) : null;
  const endsAt = typeof b.endsAt === "number" ? Math.round(b.endsAt) : null;
  const usageLimit = typeof b.usageLimit === "number" && b.usageLimit > 0 ? Math.round(b.usageLimit) : null;
  const maxPerCustomer = typeof b.maxPerCustomer === "number" && b.maxPerCustomer > 0 ? Math.round(b.maxPerCustomer) : null;
  const isActive = typeof b.isActive === "boolean" ? (b.isActive ? 1 : 0) : 1;
  const now = Date.now();
  const id = randomId();
  await c.env.DB.prepare(
    `INSERT INTO promos (id, code, description, type, value, max_discount_poisha, min_order_poisha, starts_at, ends_at, usage_limit, max_per_customer, used_count, is_active, created_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)`,
  ).bind(id, code!, description, type!, value!, maxDiscountPoisha, minOrderPoisha, startsAt, endsAt, usageLimit, maxPerCustomer, isActive, now).run();
  const row = await c.env.DB.prepare("SELECT * FROM promos WHERE id = ?").bind(id).first<Record<string, unknown>>();
  return c.json({ promo: row ? serializePromo(row) : null }, 201);
});

// ── Promotional broadcast ────────────────────────────────────────────────────
// Sends an in-app notice (+ push where a device is registered) to customers.
// "offers" audience honours the per-user offers opt-in; both audiences honour
// the master notifications switch. Sending is idempotent by request_key.
const broadcastRecipients = (audience: string) => `
  SELECT id FROM users WHERE role='customer' AND is_active=1 AND deleted_at IS NULL
  AND coalesce(json_extract(CASE WHEN json_valid(settings_json) THEN settings_json ELSE '{}' END,'$.notificationsEnabled'),1)!=0
  AND (?='all' OR coalesce(json_extract(CASE WHEN json_valid(settings_json) THEN settings_json ELSE '{}' END,'$.offersEnabled'),1)!=0)
  ORDER BY id LIMIT 5000`;

app.get("/broadcasts/preview", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const audience = c.req.query("audience") === "all" ? "all" : "offers";
  const row = await c.env.DB.prepare(`SELECT COUNT(*) AS n FROM (${broadcastRecipients(audience)})`).bind(audience).first<{ n: number }>();
  return c.json({ audience, recipients: row?.n ?? 0 });
});

app.post("/broadcasts", async (c) => {
  const { user, status } = await requireAdmin(c);
  if (status !== 200 || !user) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const b = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const title = typeof b.title === "string" ? b.title.trim() : "";
  const body = typeof b.body === "string" ? b.body.trim() : "";
  const audience = b.audience === "all" ? "all" : b.audience === "offers" ? "offers" : null;
  const requestKey = typeof b.requestKey === "string" ? b.requestKey : "";
  const promoId = typeof b.promoId === "string" && b.promoId ? b.promoId : null;
  if (title.length < 3 || title.length > 80 || body.length < 1 || body.length > 240 || !audience
    || !/^[a-zA-Z0-9_-]{8,80}$/.test(requestKey))
    return c.json({ error: "invalid_broadcast" }, 400);
  if (promoId) {
    const promo = await c.env.DB.prepare("SELECT id FROM promos WHERE id=? AND is_active=1").bind(promoId).first();
    if (!promo) return c.json({ error: "promo_not_found" }, 404);
  }
  const db = c.env.DB, id = randomId(), now = Date.now();
  const recipients = await db.prepare(broadcastRecipients(audience)).bind(audience).all<{ id: string }>();
  const ids = (recipients.results ?? []).map((r) => r.id);
  await db.prepare(`INSERT INTO promo_broadcasts(id,admin_id,title,body,audience,promo_id,request_key,recipients,created_at)
    VALUES(?,?,?,?,?,?,?,?,?) ON CONFLICT(request_key) DO NOTHING`)
    .bind(id, user.id, title, body, audience, promoId, requestKey, ids.length, now).run();
  const saved = await db.prepare("SELECT id,recipients FROM promo_broadcasts WHERE request_key=?").bind(requestKey).first<{ id: string; recipients: number }>();
  if (!saved) return c.json({ error: "broadcast_failed" }, 409);
  if (saved.id === id && ids.length) {
    const data: Record<string, string> = { type: "promotion", workspace: "customer" };
    if (promoId) data.promoId = promoId;
    pushInBackground(c, (async () => {
      for (const uid of ids) await sendPushToUser(db, c.env, uid, title, body, data).catch(() => undefined);
    })());
  }
  return c.json({ id: saved.id, recipients: saved.recipients, replayed: saved.id !== id }, saved.id === id ? 201 : 200);
});

app.patch("/promos/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const b = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const { errors } = validatePromoInput(b, true);
  // percent/flat range errors only matter when value (or type) is being changed
  const row = await c.env.DB.prepare("SELECT * FROM promos WHERE id = ?").bind(c.req.param("id")).first<Record<string, unknown>>();
  if (!row) return c.json({ error: "coupon_not_found" }, 404);
  const effectiveType = typeof b.type === "string" ? b.type : String(row.type);
  if (b.value !== undefined || b.type !== undefined) {
    if (errors.length) return c.json({ error: errors[0] }, 400);
  } else if (errors.length && b.code !== undefined) {
    return c.json({ error: errors[0] }, 400);
  }
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (b.code !== undefined) {
    const code = typeof b.code === "string" ? b.code.trim().toUpperCase() : "";
    if (!/^[A-Z0-9][A-Z0-9_-]{2,19}$/.test(code)) return c.json({ error: "valid_coupon_code_required" }, 400);
    const dup = await c.env.DB.prepare("SELECT id FROM promos WHERE code = ? AND id != ?").bind(code, c.req.param("id")).first();
    if (dup) return c.json({ error: "coupon_code_exists" }, 409);
    updates.push("code = ?"); values.push(code);
  }
  if (b.description !== undefined) { updates.push("description = ?"); values.push(typeof b.description === "string" && b.description.trim() ? b.description.trim().slice(0, 200) : null); }
  if (typeof b.type === "string" && (PROMO_TYPES as readonly string[]).includes(b.type)) { updates.push("type = ?"); values.push(b.type); }
  if (b.value !== undefined) {
    let v = typeof b.value === "number" && Number.isInteger(b.value) ? b.value : NaN;
    if (effectiveType === "free_delivery") v = 0;
    updates.push("value = ?"); values.push(v);
  } else if (b.type === "free_delivery") {
    updates.push("value = ?"); values.push(0);
  }
  if (b.maxDiscountPoisha !== undefined) { updates.push("max_discount_poisha = ?"); values.push(typeof b.maxDiscountPoisha === "number" && b.maxDiscountPoisha > 0 ? Math.round(b.maxDiscountPoisha) : null); }
  if (typeof b.minOrderPoisha === "number" && b.minOrderPoisha >= 0) { updates.push("min_order_poisha = ?"); values.push(Math.round(b.minOrderPoisha)); }
  if (b.startsAt !== undefined) { updates.push("starts_at = ?"); values.push(typeof b.startsAt === "number" ? Math.round(b.startsAt) : null); }
  if (b.endsAt !== undefined) { updates.push("ends_at = ?"); values.push(typeof b.endsAt === "number" ? Math.round(b.endsAt) : null); }
  if (b.usageLimit !== undefined) { updates.push("usage_limit = ?"); values.push(typeof b.usageLimit === "number" && b.usageLimit > 0 ? Math.round(b.usageLimit) : null); }
  if (b.maxPerCustomer !== undefined) { updates.push("max_per_customer = ?"); values.push(typeof b.maxPerCustomer === "number" && b.maxPerCustomer > 0 ? Math.round(b.maxPerCustomer) : null); }
  if (typeof b.isActive === "boolean") { updates.push("is_active = ?"); values.push(b.isActive ? 1 : 0); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  values.push(c.req.param("id"));
  await c.env.DB.prepare(`UPDATE promos SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  const updated = await c.env.DB.prepare("SELECT * FROM promos WHERE id = ?").bind(c.req.param("id")).first<Record<string, unknown>>();
  return c.json({ promo: updated ? serializePromo(updated) : null });
});

app.delete("/promos/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  await c.env.DB.prepare("DELETE FROM promos WHERE id = ?").bind(c.req.param("id")).run();
  return c.json({ ok: true });
});

function serializeMembershipPlanAdmin(r: Record<string, unknown>) {
  return {
    id: r.id,
    name: r.name,
    pricePoisha: r.price_poisha,
    durationDays: r.duration_days,
    earnMultiplierX100: r.earn_multiplier_x100,
    freeDeliveryWaived: r.free_delivery_waived === 1,
    isActive: r.is_active === 1,
    benefits: {
      restaurantDiscountPct: r.restaurant_discount_pct,
      restaurantDiscountCapPoisha: r.restaurant_discount_cap_poisha,
      restaurantMinOrderPoisha: r.restaurant_min_order_poisha,
      groceryDiscountPct: r.grocery_discount_pct,
      groceryDiscountCapPoisha: r.grocery_discount_cap_poisha,
      deliveryDiscountCount: r.delivery_discount_count,
      deliveryDiscountCapPoisha: r.delivery_discount_cap_poisha,
      monthlyVoucherCount: r.monthly_voucher_count,
      voucherValuePoisha: r.voucher_value_poisha,
      voucherMinOrderPoisha: r.voucher_min_order_poisha,
      birthdayRewardPoints: r.birthday_reward_points,
      prioritySupport: r.priority_support === 1,
      memberDealsEnabled: r.member_deals_enabled === 1,
      earlyAccessEnabled: r.early_access_enabled === 1,
    },
  };
}

// ── Membership plans & benefit usage (Test 25) ──────────────────────────────
// Plan benefit configuration is server-owned: the dashboard edits these
// fields; checkout recomputes every discount from them at order time.

const MEMBERSHIP_PLAN_INT_FIELDS = [
  ["restaurantDiscountPct", "restaurant_discount_pct", 0, 50],
  ["restaurantDiscountCapPoisha", "restaurant_discount_cap_poisha", 0, 10_000_000],
  ["restaurantMinOrderPoisha", "restaurant_min_order_poisha", 0, 10_000_000],
  ["groceryDiscountPct", "grocery_discount_pct", 0, 50],
  ["groceryDiscountCapPoisha", "grocery_discount_cap_poisha", 0, 10_000_000],
  ["deliveryDiscountCount", "delivery_discount_count", 0, 100],
  ["deliveryDiscountCapPoisha", "delivery_discount_cap_poisha", 0, 10_000_000],
  ["monthlyVoucherCount", "monthly_voucher_count", 0, 20],
  ["voucherValuePoisha", "voucher_value_poisha", 0, 10_000_000],
  ["voucherMinOrderPoisha", "voucher_min_order_poisha", 0, 10_000_000],
  ["birthdayRewardPoints", "birthday_reward_points", 0, 10_000_000],
  ["earnMultiplierX100", "earn_multiplier_x100", 100, 1000],
] as const;
const MEMBERSHIP_PLAN_BOOL_FIELDS = [
  ["prioritySupport", "priority_support"],
  ["memberDealsEnabled", "member_deals_enabled"],
  ["earlyAccessEnabled", "early_access_enabled"],
  ["freeDeliveryWaived", "free_delivery_waived"],
  ["isActive", "is_active"],
] as const;

app.get("/subscription-plans", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const rows = await c.env.DB.prepare(
    "SELECT * FROM subscription_plans ORDER BY sort_order ASC, price_poisha ASC",
  ).all<Record<string, unknown>>();
  return c.json({ items: (rows.results ?? []).map(serializeMembershipPlanAdmin) });
});

app.patch("/subscription-plans/:id", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const b = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const updates: string[] = [];
  const values: unknown[] = [];
  for (const [jsonKey, column, min, max] of MEMBERSHIP_PLAN_INT_FIELDS) {
    if (b[jsonKey] === undefined) continue;
    const v = b[jsonKey];
    if (typeof v !== "number" || !Number.isInteger(v) || v < min || v > max) {
      return c.json({ error: `${column}_out_of_range` }, 400);
    }
    updates.push(`${column} = ?`);
    values.push(v);
  }
  for (const [jsonKey, column] of MEMBERSHIP_PLAN_BOOL_FIELDS) {
    if (b[jsonKey] === undefined) continue;
    if (typeof b[jsonKey] !== "boolean") return c.json({ error: `${column}_must_be_boolean` }, 400);
    updates.push(`${column} = ?`);
    values.push(b[jsonKey] ? 1 : 0);
  }
  if (b.pricePoisha !== undefined) {
    const v = b.pricePoisha;
    if (typeof v !== "number" || !Number.isInteger(v) || v < 0 || v > 10_000_000) {
      return c.json({ error: "price_poisha_out_of_range" }, 400);
    }
    updates.push("price_poisha = ?");
    values.push(v);
  }
  if (b.durationDays !== undefined) {
    const v = b.durationDays;
    if (typeof v !== "number" || !Number.isInteger(v) || v < 1 || v > 366) {
      return c.json({ error: "duration_days_out_of_range" }, 400);
    }
    updates.push("duration_days = ?");
    values.push(v);
  }
  if (!updates.length) return c.json({ error: "no_fields_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now());
  values.push(c.req.param("id"));
  const res = await c.env.DB.prepare(
    `UPDATE subscription_plans SET ${updates.join(", ")} WHERE id = ?`,
  ).bind(...values).run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "plan_not_found" }, 404);
  const row = await c.env.DB.prepare("SELECT * FROM subscription_plans WHERE id = ?")
    .bind(c.req.param("id")).first<Record<string, unknown>>();
  return c.json({ plan: row ? serializeMembershipPlanAdmin(row) : null });
});

// Merchant participation opt-in for membership item discounts.
app.patch("/restaurants/:id/member-discount", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const b = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  if (typeof b.enabled !== "boolean") return c.json({ error: "enabled_must_be_boolean" }, 400);
  const res = await c.env.DB.prepare(
    "UPDATE restaurants SET member_discount_enabled = ? WHERE id = ?",
  ).bind(b.enabled ? 1 : 0, c.req.param("id")).run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "restaurant_not_found" }, 404);
  return c.json({ ok: true, memberDiscountEnabled: b.enabled });
});

// Auditable benefit usage report (newest first).
app.get("/membership/usage", async (c) => {
  const { status } = await requireAdmin(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const limitRaw = Number(c.req.query("limit") ?? 100);
  const limit = Number.isInteger(limitRaw) && limitRaw > 0 ? Math.min(limitRaw, 500) : 100;
  const rows = await c.env.DB.prepare(
    `SELECT u.id, u.user_id, usr.email AS user_email, u.subscription_id, u.plan_id,
            u.kind, u.status, u.discount_poisha, u.points, u.parent_order_id,
            u.voucher_id, u.slot, u.period_key, u.created_at
     FROM membership_benefit_usage u
     LEFT JOIN users usr ON usr.id = u.user_id
     ORDER BY u.created_at DESC, u.id DESC LIMIT ?`,
  ).bind(limit).all<Record<string, unknown>>();
  return c.json({ items: rows.results ?? [] });
});

export default app;
