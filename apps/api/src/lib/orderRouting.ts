import type { Env } from "../env";
import { randomId } from "./crypto";
import { pushInBackground, sendPushToAdmins, sendPushToUser } from "./push";

export type RoutingStrategy = "restaurant_first" | "rider_first" | "parallel";
export interface OrderRoutingConfig {
  strategy: RoutingStrategy;
  restaurantResponseTimeoutSec: number;
  reminderAfterSec: number;
  adminAlertAfterSec: number;
  interventionAfterSec: number;
  autoEscalation: boolean;
  autoCancelUnresponsiveOrders: false;
}
export const DEFAULT_ORDER_ROUTING: OrderRoutingConfig = {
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
  const next: OrderRoutingConfig = {
    strategy: input.strategy && ["restaurant_first","rider_first","parallel"].includes(input.strategy) ? input.strategy : current.strategy,
    restaurantResponseTimeoutSec: bounded(input.restaurantResponseTimeoutSec,30,1800,current.restaurantResponseTimeoutSec),
    reminderAfterSec: bounded(input.reminderAfterSec,30,1800,current.reminderAfterSec),
    adminAlertAfterSec: bounded(input.adminAlertAfterSec,60,3600,current.adminAlertAfterSec),
    interventionAfterSec: bounded(input.interventionAfterSec,60,7200,current.interventionAfterSec),
    autoEscalation: input.autoEscalation ?? current.autoEscalation,
    autoCancelUnresponsiveOrders: false,
  };
  if (next.reminderAfterSec >= next.restaurantResponseTimeoutSec || next.adminAlertAfterSec < next.reminderAfterSec || next.interventionAfterSec < next.adminAlertAfterSec) {
    throw new Error("routing_timing_order_invalid");
  }
  const now = Date.now();
  await db.prepare(`INSERT INTO order_routing_settings (environment,strategy,restaurant_response_timeout_sec,reminder_after_sec,admin_alert_after_sec,intervention_after_sec,auto_escalation,auto_cancel_unresponsive,updated_by,updated_at)
    VALUES (?,?,?,?,?,?,?,0,?,?) ON CONFLICT(environment) DO UPDATE SET strategy=excluded.strategy,restaurant_response_timeout_sec=excluded.restaurant_response_timeout_sec,reminder_after_sec=excluded.reminder_after_sec,admin_alert_after_sec=excluded.admin_alert_after_sec,intervention_after_sec=excluded.intervention_after_sec,auto_escalation=excluded.auto_escalation,auto_cancel_unresponsive=0,updated_by=excluded.updated_by,updated_at=excluded.updated_at`)
    .bind(envName(env),next.strategy,next.restaurantResponseTimeoutSec,next.reminderAfterSec,next.adminAlertAfterSec,next.interventionAfterSec,next.autoEscalation?1:0,actorId,now).run();
  return next;
}

export async function startRestaurantResponseWindow(db: D1Database, orderId: string, timeoutSec: number, now = Date.now()) {
  await db.prepare(`INSERT INTO order_routing_state (order_id,restaurant_deadline_at,created_at,updated_at) VALUES (?,?,?,?)
    ON CONFLICT(order_id) DO NOTHING`).bind(orderId,now+timeoutSec*1000,now,now).run();
  await db.prepare("INSERT INTO order_routing_events (id,order_id,event_type,actor_type,note,created_at) VALUES (?,?,?,'system',?,?)")
    .bind(randomId(),orderId,"restaurant_response_window_started",`Response due in ${timeoutSec}s`,now).run();
}

export async function markRestaurantAccepted(db: D1Database, orderId: string, actorId: string, now = Date.now()) {
  await db.batch([
    db.prepare("UPDATE order_routing_state SET resolved_at = ?, updated_at = ? WHERE order_id = ? AND resolved_at IS NULL").bind(now,now,orderId),
    db.prepare("INSERT INTO order_routing_events (id,order_id,event_type,actor_type,actor_id,created_at) VALUES (?,?,?,'restaurant',?,?)").bind(randomId(),orderId,"restaurant_accepted",actorId,now),
  ]);
}

export async function processRestaurantEscalations(db: D1Database, env: Env, ctx: {executionCtx?:{waitUntil:(p:Promise<unknown>)=>void}}, now = Date.now()) {
  const cfg = await getOrderRoutingConfig(db,env);
  if (!cfg.autoEscalation) return { reminders:0, alerts:0, interventions:0 };
  const rows = await db.prepare(`SELECT s.order_id,s.restaurant_deadline_at,s.reminder_sent_at,s.admin_alert_sent_at,s.intervention_at,
      o.order_code,r.owner_user_id,r.name AS restaurant_name
    FROM order_routing_state s JOIN orders o ON o.id=s.order_id JOIN restaurants r ON r.id=o.restaurant_id
    WHERE s.resolved_at IS NULL AND o.status='placed' AND o.delivery_type='platform'
    UNION ALL
    SELECT s.order_id,s.restaurant_deadline_at,s.reminder_sent_at,s.admin_alert_sent_at,s.intervention_at,
      p.order_code,r.owner_user_id,r.name AS restaurant_name
    FROM order_routing_state s JOIN parent_orders p ON p.id=s.order_id
    JOIN orders sub ON sub.parent_order_id=p.id JOIN restaurants r ON r.id=sub.restaurant_id
    WHERE s.resolved_at IS NULL AND p.status='placed'
    GROUP BY s.order_id`).all<Record<string,unknown>>();
  let reminders=0,alerts=0,interventions=0;
  for (const row of rows.results ?? []) {
    const id=String(row.order_id), due=Number(row.restaurant_deadline_at), age=now-(due-cfg.restaurantResponseTimeoutSec*1000);
    if (age>=cfg.reminderAfterSec*1000 && row.reminder_sent_at==null && row.owner_user_id) {
      const claim=await db.prepare("UPDATE order_routing_state SET reminder_sent_at=?,updated_at=? WHERE order_id=? AND reminder_sent_at IS NULL AND resolved_at IS NULL").bind(now,now,id).run();
      if ((claim.meta?.changes??0)>0) { reminders++; pushInBackground(ctx,sendPushToUser(db,env,String(row.owner_user_id),"Order awaiting response",`Please respond to FoodBuzz order ${row.order_code}`,{orderId:id,type:"order_reminder"})); }
    }
    if (age>=cfg.adminAlertAfterSec*1000 && row.admin_alert_sent_at==null) {
      const claim=await db.prepare("UPDATE order_routing_state SET admin_alert_sent_at=?,updated_at=? WHERE order_id=? AND admin_alert_sent_at IS NULL AND resolved_at IS NULL").bind(now,now,id).run();
      if ((claim.meta?.changes??0)>0) { alerts++; pushInBackground(ctx,sendPushToAdmins(db,env,"Restaurant response overdue",`Order ${row.order_code} at ${row.restaurant_name} has not been accepted.`,{orderId:id,type:"restaurant_overdue"})); }
    }
    if (age>=cfg.interventionAfterSec*1000 && row.intervention_at==null) {
      const claim=await db.prepare("UPDATE order_routing_state SET intervention_at=?,updated_at=? WHERE order_id=? AND intervention_at IS NULL AND resolved_at IS NULL").bind(now,now,id).run();
      if ((claim.meta?.changes??0)>0) { interventions++; await db.prepare("INSERT INTO order_routing_events (id,order_id,event_type,actor_type,note,created_at) VALUES (?,?,?,'system',?,?)").bind(randomId(),id,"admin_intervention_required","Restaurant has not responded; admin decision required.",now).run(); }
    }
  }
  return {reminders,alerts,interventions};
}
