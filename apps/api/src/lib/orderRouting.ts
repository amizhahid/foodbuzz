import type { Env } from "../env";
import { randomId } from "./crypto";
import { pushInBackground, sendPushToAdmins, sendPushToUser } from "./push";

export type RoutingStrategy = "restaurant_first" | "rider_first" | "parallel";
export interface OrderRoutingConfig {
  enabled: boolean;
  assignmentPaused: boolean;
  offerTimeoutSec: number | null;
  offerDistanceKm: number | null;
  offerRetries: number | null;
  version: number;
  strategy: RoutingStrategy;
  restaurantResponseTimeoutSec: number;
  reminderAfterSec: number;
  adminAlertAfterSec: number;
  interventionAfterSec: number;
  autoEscalation: boolean;
  autoCancelUnresponsiveOrders: false;
}
export const DEFAULT_ORDER_ROUTING: OrderRoutingConfig = {
  enabled: true, assignmentPaused: false, version: 0,
  offerTimeoutSec:null, offerDistanceKm:null, offerRetries:null,
  strategy: "parallel", restaurantResponseTimeoutSec: 180, reminderAfterSec: 120,
  adminAlertAfterSec: 300, interventionAfterSec: 420, autoEscalation: true,
  autoCancelUnresponsiveOrders: false,
};
const envName = (env: Env) => ["local","staging","production"].includes((env.ENVIRONMENT ?? "local").trim()) ? (env.ENVIRONMENT ?? "local").trim() : "local";
const bounded = (v: unknown, min: number, max: number, fallback: number) =>
  typeof v === "number" && Number.isFinite(v) ? Math.max(min, Math.min(max, Math.round(v))) : fallback;

export async function getOrderRoutingConfig(db: D1Database, env: Env): Promise<OrderRoutingConfig> {
  try {
    const row = await db.prepare("SELECT * FROM order_routing_settings WHERE environment = ?").bind(envName(env)).first<Record<string, unknown>>();
    if (!row) return { ...DEFAULT_ORDER_ROUTING };
    return {
      enabled: row.enabled !== 0, assignmentPaused: row.assignment_paused === 1, version: Number(row.updated_at),
      offerTimeoutSec:row.offer_timeout_sec==null?null:Number(row.offer_timeout_sec),
      offerDistanceKm:row.offer_distance_km==null?null:Number(row.offer_distance_km),
      offerRetries:row.offer_retries==null?null:Number(row.offer_retries),
      strategy: ["restaurant_first","rider_first","parallel"].includes(String(row.strategy)) ? row.strategy as RoutingStrategy : "parallel",
      restaurantResponseTimeoutSec: bounded(row.restaurant_response_timeout_sec,30,1800,180),
      reminderAfterSec: bounded(row.reminder_after_sec,30,1800,120),
      adminAlertAfterSec: bounded(row.admin_alert_after_sec,60,3600,300),
      interventionAfterSec: bounded(row.intervention_after_sec,60,7200,420),
      autoEscalation: row.auto_escalation === 1,
      autoCancelUnresponsiveOrders: false,
    };
  } catch { return { ...DEFAULT_ORDER_ROUTING }; }
}

export async function saveOrderRoutingConfig(db: D1Database, env: Env, actorId: string, input: Partial<OrderRoutingConfig>) {
  const current = await getOrderRoutingConfig(db, env);
  if (input.version !== undefined && input.version !== current.version) throw new Error("routing_changed");
  const next: OrderRoutingConfig = {
    enabled: input.enabled ?? current.enabled, assignmentPaused: input.assignmentPaused ?? current.assignmentPaused,
    offerTimeoutSec:input.offerTimeoutSec===undefined?current.offerTimeoutSec:input.offerTimeoutSec,
    offerDistanceKm:input.offerDistanceKm===undefined?current.offerDistanceKm:input.offerDistanceKm,
    offerRetries:input.offerRetries===undefined?current.offerRetries:input.offerRetries,
    version: Math.max(Date.now(),current.version+1),
    strategy: input.strategy && ["restaurant_first","rider_first","parallel"].includes(input.strategy) ? input.strategy : current.strategy,
    restaurantResponseTimeoutSec: bounded(input.restaurantResponseTimeoutSec,30,1800,current.restaurantResponseTimeoutSec),
    reminderAfterSec: bounded(input.reminderAfterSec,30,1800,current.reminderAfterSec),
    adminAlertAfterSec: bounded(input.adminAlertAfterSec,60,3600,current.adminAlertAfterSec),
    interventionAfterSec: bounded(input.interventionAfterSec,60,7200,current.interventionAfterSec),
    autoEscalation: input.autoEscalation ?? current.autoEscalation,
    autoCancelUnresponsiveOrders: false,
  };
  if (next.reminderAfterSec >= next.restaurantResponseTimeoutSec || next.adminAlertAfterSec < next.restaurantResponseTimeoutSec || next.interventionAfterSec < next.adminAlertAfterSec) {
    throw new Error("routing_timing_order_invalid");
  }
  const [saved] = await db.batch([
    db.prepare(`INSERT INTO order_routing_settings (environment,strategy,restaurant_response_timeout_sec,reminder_after_sec,admin_alert_after_sec,intervention_after_sec,auto_escalation,auto_cancel_unresponsive,updated_by,updated_at,enabled,assignment_paused,offer_timeout_sec,offer_distance_km,offer_retries)
      VALUES (?,?,?,?,?,?,?,0,?,?,?,?,?,?,?) ON CONFLICT(environment) DO UPDATE SET strategy=excluded.strategy,
      offer_timeout_sec=excluded.offer_timeout_sec,offer_distance_km=excluded.offer_distance_km,offer_retries=excluded.offer_retries,
      restaurant_response_timeout_sec=excluded.restaurant_response_timeout_sec,reminder_after_sec=excluded.reminder_after_sec,
      admin_alert_after_sec=excluded.admin_alert_after_sec,intervention_after_sec=excluded.intervention_after_sec,
      auto_escalation=excluded.auto_escalation,enabled=excluded.enabled,assignment_paused=excluded.assignment_paused,
      updated_by=excluded.updated_by,updated_at=excluded.updated_at WHERE order_routing_settings.updated_at=?`)
      .bind(envName(env),next.strategy,next.restaurantResponseTimeoutSec,next.reminderAfterSec,next.adminAlertAfterSec,
        next.interventionAfterSec,next.autoEscalation?1:0,actorId,next.version,next.enabled?1:0,next.assignmentPaused?1:0,
        next.offerTimeoutSec,next.offerDistanceKm,next.offerRetries,current.version),
    db.prepare(`INSERT INTO audit_logs(id,actor_type,actor_id,action,entity_type,entity_id,metadata_json,created_at)
      SELECT ?,'admin',?,'routing_settings_updated','order_routing',?,?,? WHERE changes()=1`)
      .bind(randomId(),actorId,envName(env),JSON.stringify({before:current,after:next}),next.version),
  ]);
  if(!saved.meta.changes) throw new Error("routing_changed");
  return next;
}

// Append to the checkout batch, after the order rows. No order can commit
// without its policy, and changing settings never retimes an existing window.
export function responseWindowStatements(db: D1Database, targetId: string, cfg: OrderRoutingConfig, now: number) {
  if (!cfg.enabled) return [];
  return [
    db.prepare(`INSERT INTO order_routing_state
      (order_id,parent_order_id,strategy,restaurant_deadline_at,reminder_due_at,admin_alert_due_at,intervention_due_at,created_at,updated_at)
      SELECT id,parent_order_id,?,?,?,?,?,?,? FROM orders WHERE (id=? OR parent_order_id=?)
      ON CONFLICT(order_id) DO NOTHING`)
      .bind(cfg.strategy, now+cfg.restaurantResponseTimeoutSec*1000, now+cfg.reminderAfterSec*1000,
        now+cfg.adminAlertAfterSec*1000, now+cfg.interventionAfterSec*1000, now, now, targetId, targetId),
    db.prepare(`INSERT INTO order_routing_events (id,order_id,event_type,actor_type,note,created_at)
      SELECT 'window:'||order_id,order_id,'restaurant_response_window_started','system',strategy,created_at
      FROM order_routing_state WHERE order_id=? OR parent_order_id=? ON CONFLICT(id) DO NOTHING`)
      .bind(targetId,targetId),
  ];
}

export function responseStatements(db: D1Database, orderId: string, actorId: string, action: "accept" | "reject", now: number) {
  return [
    db.prepare("UPDATE order_routing_state SET resolved_at = COALESCE(resolved_at,?), updated_at = ? WHERE order_id = ?").bind(now,now,orderId),
    db.prepare(`INSERT INTO order_routing_events (id,order_id,event_type,actor_type,actor_id,created_at)
      SELECT ?,order_id,?,'restaurant',?,? FROM order_routing_state WHERE order_id=? ON CONFLICT(id) DO NOTHING`)
      .bind(`response:${orderId}`,action === "accept" ? "restaurant_accepted" : "restaurant_rejected",actorId,now,orderId),
  ];
}

// Resolving an admin alert is not kitchen acceptance. Enforce the policy
// here for rider-online recovery, retry and placement alike.
export async function awaitingRestaurant(db: D1Database, targetId: string) {
  return !!await db.prepare(`SELECT 1 FROM order_routing_state s JOIN orders o ON o.id=s.order_id
    WHERE (s.order_id=? OR s.parent_order_id=?) AND s.strategy='restaurant_first'
      AND o.status='placed' LIMIT 1`).bind(targetId,targetId).first();
}

export async function processRestaurantEscalations(db: D1Database, env: Env, ctx: {executionCtx?:{waitUntil:(p:Promise<unknown>)=>void}}, now = Date.now()) {
  const cfg = await getOrderRoutingConfig(db,env);
  if (!cfg.enabled || !cfg.autoEscalation) return { reminders:0, alerts:0, interventions:0 };
  const rows = await db.prepare(`SELECT s.order_id,s.reminder_due_at,s.admin_alert_due_at,s.intervention_due_at,s.reminder_sent_at,s.admin_alert_sent_at,s.intervention_at,
      o.order_code,r.owner_user_id,r.name AS restaurant_name
    FROM order_routing_state s JOIN orders o ON o.id=s.order_id JOIN restaurants r ON r.id=o.restaurant_id
    LEFT JOIN parent_orders p ON p.id=s.parent_order_id
    WHERE s.resolved_at IS NULL AND o.status='placed'
      AND (p.id IS NULL OR p.status NOT IN ('cancelled','rejected','delivered'))
      AND ((s.reminder_sent_at IS NULL AND r.owner_user_id IS NOT NULL AND s.reminder_due_at<=?)
        OR (s.admin_alert_sent_at IS NULL AND s.admin_alert_due_at<=?)
        OR (s.intervention_at IS NULL AND s.intervention_due_at<=?))
    ORDER BY s.restaurant_deadline_at LIMIT 10`).bind(now,now,now).all<Record<string,unknown>>();
  let reminders=0,alerts=0,interventions=0;
  for (const row of rows.results ?? []) {
    const id=String(row.order_id);
    if (now>=Number(row.reminder_due_at) && row.reminder_sent_at==null && row.owner_user_id) {
      const claim=await db.prepare("UPDATE order_routing_state SET reminder_sent_at=?,updated_at=? WHERE order_id=? AND reminder_sent_at IS NULL AND resolved_at IS NULL").bind(now,now,id).run();
      if ((claim.meta?.changes??0)>0) { reminders++; pushInBackground(ctx,sendPushToUser(db,env,String(row.owner_user_id),"Order awaiting response",`Please respond to FoodBuzz order ${row.order_code}`,{orderId:id,type:"order_reminder"})); }
    }
    if (now>=Number(row.admin_alert_due_at) && row.admin_alert_sent_at==null) {
      const claim=await db.prepare("UPDATE order_routing_state SET admin_alert_sent_at=?,updated_at=? WHERE order_id=? AND admin_alert_sent_at IS NULL AND resolved_at IS NULL").bind(now,now,id).run();
      if ((claim.meta?.changes??0)>0) { alerts++; pushInBackground(ctx,sendPushToAdmins(db,env,"Restaurant response overdue",`Order ${row.order_code} at ${row.restaurant_name} has not been accepted.`,{orderId:id,type:"restaurant_overdue"})); }
    }
    if (now>=Number(row.intervention_due_at) && row.intervention_at==null) {
      const [claim] = await db.batch([
        db.prepare("UPDATE order_routing_state SET intervention_at=?,updated_at=? WHERE order_id=? AND intervention_at IS NULL AND resolved_at IS NULL").bind(now,now,id),
        db.prepare(`INSERT INTO order_routing_events (id,order_id,event_type,actor_type,note,created_at)
          SELECT ?,?,'admin_intervention_required','system',?,? WHERE changes()=1`)
          .bind(randomId(),id,"Restaurant has not responded; admin decision required.",now),
      ]);
      if (claim.meta.changes) interventions++;
    }
  }
  return {reminders,alerts,interventions};
}
