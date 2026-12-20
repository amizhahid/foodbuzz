import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";
import { WALLET_EFFECT_SQL } from "../lib/wallet";
import { getAssignmentConfig } from "../lib/assignment";

const app = new Hono<{ Bindings: Env; Variables: { actor: string } }>();
app.use("*", async (c, next) => {
  const user = await requireUser(c);
  if (!user) return c.json({error:"unauthorized"},401);
  if (user.role !== "admin") return c.json({error:"admin_only"},403);
  c.set("actor",user.id);
  await next();
});

const terminal = "('delivered','rejected','cancelled')";
const active = `EXISTS(SELECT 1 FROM orders WHERE (user_id=u.id OR rider_id=r.id) AND status NOT IN ${terminal})
  OR EXISTS(SELECT 1 FROM parent_orders WHERE (user_id=u.id OR rider_id=r.id) AND status NOT IN ${terminal})`;
// Evaluate the same blockers in the profile and inside the conditional write.
const blockers = `CASE
  WHEN ${active} THEN 'active_orders'
  WHEN EXISTS(SELECT 1 FROM support_tickets WHERE user_id=u.id AND refund_status IN ('requested','approved','manual_pending'))
    OR EXISTS(SELECT 1 FROM refunds f JOIN orders o ON o.id=f.order_id WHERE o.user_id=u.id AND f.status='pending')
    THEN 'unresolved_refund'
  WHEN EXISTS(SELECT 1 FROM parent_orders WHERE user_id=u.id AND (payment_status IN ('refund_due','pending_verification')
      OR (status='delivered' AND payment_status IN ('cod_due','unpaid'))))
    OR EXISTS(SELECT 1 FROM orders WHERE user_id=u.id AND (payment_status='pending_verification'
      OR (parent_order_id IS NULL AND status='delivered' AND payment_status IN ('cod_due','unpaid'))
      OR (parent_order_id IS NULL AND payment_status='paid' AND status IN ('cancelled','rejected'))))
    OR EXISTS(SELECT 1 FROM payment_claims pc JOIN orders o ON o.id=pc.order_id WHERE o.user_id=u.id AND pc.status='pending')
    OR EXISTS(SELECT 1 FROM rider_payouts WHERE rider_id=r.id AND status NOT IN ('paid','completed','cancelled'))
    THEN 'unsettled_payment'
  WHEN EXISTS(SELECT user_id FROM wallet_ledger WHERE user_id=u.id GROUP BY user_id
    HAVING SUM(${WALLET_EFFECT_SQL})<>0 OR SUM(CASE WHEN kind='reservation' THEN amount_poisha
      WHEN kind IN ('release','debit') THEN -amount_poisha ELSE 0 END)<>0) THEN 'unsettled_wallet'
  WHEN EXISTS(SELECT 1 FROM user_subscriptions WHERE user_id=u.id AND status='active' AND ends_at>unixepoch()*1000)
    THEN 'active_subscription'
  ELSE NULL END`;
const accountJoin = `FROM users u LEFT JOIN riders r ON r.user_id=u.id
  WHERE u.role IN ('customer','rider') AND NOT EXISTS(SELECT 1 FROM restaurants WHERE owner_user_id=u.id)`;
const state = `CASE WHEN u.deleted_at IS NOT NULL THEN 'deleted' WHEN u.is_active=0 THEN 'suspended' ELSE 'active' END`;
const fields = `u.id,CASE WHEN u.deleted_at IS NULL THEN u.display_name END AS display_name,u.role,u.created_at,u.email_verified_at,u.access_version,${state} AS state,
  CASE WHEN u.deleted_at IS NULL THEN u.email END AS email,r.id AS rider_id,r.vehicle_type,r.is_verified,r.is_active AS rider_active,r.is_online,
  (${active}) AS active_orders`;

app.get("/accounts",async c=>{
  const {kind,filter="",q="",page="0"}=c.req.query();
  if (!["rider","customer"].includes(kind) || !["","active","deleted","suspended"].includes(filter)
    || q.length>100 || !/^\d{1,5}$/.test(page)) return c.json({error:"invalid_filter"},400);
  const rows=await c.env.DB.prepare(`SELECT ${fields} ${accountJoin}
    AND ${kind==="rider"?"r.id IS NOT NULL":"u.role='customer' AND r.id IS NULL"}
    AND (?='' OR ${state}=?) AND (?='' OR u.id=? OR (u.deleted_at IS NULL AND
      (u.display_name LIKE ? OR u.email LIKE ? OR u.phone LIKE ? OR r.vehicle_number LIKE ?)))
    ORDER BY u.created_at DESC,u.id LIMIT 21 OFFSET ?`)
    .bind(filter,filter,q,q,...Array(4).fill(`%${q}%`),Number(page)*20).all();
  return c.json({items:rows.results.slice(0,20),more:rows.results.length>20});
});

app.get("/accounts/:id",async c=>{
  const id=c.req.param("id"),page=c.req.query("page")??"0";
  if(!/^\d{1,5}$/.test(page)) return c.json({error:"invalid_page"},400);
  const account=await c.env.DB.prepare(`SELECT ${fields},${blockers} AS blocker,
    CASE WHEN u.deleted_at IS NULL THEN u.phone END AS phone,
    CASE WHEN u.deleted_at IS NULL THEN r.vehicle_number END AS vehicle_number
    ${accountJoin} AND u.id=?`).bind(id).first();
  if(!account) return c.json({error:"account_not_found"},404);
  const rows=await c.env.DB.prepare(`SELECT id,order_code,status,total_poisha,payment_status,placed_at FROM orders
    WHERE parent_order_id IS NULL AND (user_id=? OR rider_id=?)
    UNION ALL SELECT id,order_code,status,total_poisha,payment_status,placed_at FROM parent_orders
    WHERE user_id=? OR rider_id=? ORDER BY placed_at DESC LIMIT 21 OFFSET ?`)
    .bind(id,account.rider_id,id,account.rider_id,Number(page)*20).all();
  return c.json({account,items:rows.results.slice(0,20),more:rows.results.length>20});
});

app.patch("/accounts/:id",async c=>{
  const id=c.req.param("id"),db=c.env.DB;
  const body=await c.req.json().catch(()=>null);
  const action=body?.action,reason=typeof body?.reason==="string"?body.reason.trim():"";
  if (!["suspend","reactivate","delete"].includes(action) || !Number.isSafeInteger(body.version)
    || reason.length<3 || reason.length>500) return c.json({error:"action_version_reason_required"},400);
  const now=Date.now(),audit=randomId(),enable=action==="reactivate",remove=action==="delete";
  const guard=remove?`(${blockers}) IS NULL`:enable?"u.is_active=0":`u.is_active=1 AND NOT (${active})`;
  const [changed]=await db.batch([
    db.prepare(`UPDATE users SET is_active=?,deleted_at=?,updated_at=?,access_version=access_version+1
      WHERE id IN (SELECT u.id ${accountJoin} AND u.id=? AND u.deleted_at IS NULL AND u.access_version=? AND ${guard})`)
      .bind(enable?1:0,remove?now:null,now,id,body.version),
    db.prepare(`INSERT INTO audit_logs(id,actor_type,actor_id,action,entity_type,entity_id,metadata_json,created_at)
      SELECT ?,'admin',?,?,'account',?,?,? WHERE changes()=1`)
      .bind(audit,c.get("actor"),action,id,JSON.stringify({reason,version:body.version}),now),
    db.prepare(`UPDATE riders SET is_active=?,is_online=0,updated_at=? WHERE user_id=?
      AND EXISTS(SELECT 1 FROM audit_logs WHERE id=?)`).bind(enable?1:0,now,id,audit),
    db.prepare(`UPDATE rider_assignment_offers SET status='cancelled',responded_at=?,updated_at=?
      WHERE rider_id IN (SELECT id FROM riders WHERE user_id=?) AND status='offered'
      AND EXISTS(SELECT 1 FROM audit_logs WHERE id=?)`).bind(now,now,id,audit),
    db.prepare(`UPDATE refresh_tokens SET revoked_at=? WHERE user_id=? AND revoked_at IS NULL
      AND EXISTS(SELECT 1 FROM audit_logs WHERE id=?)`).bind(now,id,audit),
    db.prepare(`DELETE FROM devices WHERE user_id=? AND EXISTS(SELECT 1 FROM audit_logs WHERE id=?)`).bind(id,audit),
  ]);
  if(!changed.meta.changes) {
    const row=await db.prepare(`SELECT ${blockers} AS blocker ${accountJoin} AND u.id=?`).bind(id).first();
    return c.json({error:row?.blocker??"account_changed_or_protected"},409);
  }
  return c.json({ok:true});
});

app.get("/routing",async c=>{
  const {q="",page="0",filter=""}=c.req.query();
  const filters = new Map([
    ["","1"],["intervention","s.intervention_at IS NOT NULL AND s.resolved_at IS NULL"],
    ["delayed","s.resolved_at IS NULL AND s.restaurant_deadline_at<=unixepoch()*1000 AND o.status='placed'"],
    ["unassigned",`coalesce(p.rider_id,o.rider_id) IS NULL AND coalesce(p.status,o.status) NOT IN ${terminal} AND o.delivery_type='platform'`],
  ]);
  if(!filters.has(filter)||q.length>100||!/^\d{1,5}$/.test(page)) return c.json({error:"invalid_filter"},400);
  const rows=await c.env.DB.prepare(`SELECT o.id,o.order_code,o.status,r.name AS restaurant,s.strategy,
    s.restaurant_deadline_at,s.intervention_at,s.resolved_at,p.order_code AS parent_code,
    coalesce(p.rider_id,o.rider_id) AS rider_id,coalesce(p.status,o.status) AS delivery_status,o.delivery_type
    FROM orders o JOIN restaurants r ON r.id=o.restaurant_id LEFT JOIN order_routing_state s ON s.order_id=o.id
    LEFT JOIN parent_orders p ON p.id=o.parent_order_id WHERE (${filters.get(filter)})
    AND (?='' OR o.id=? OR p.id=? OR o.order_code LIKE ? OR p.order_code LIKE ? OR r.name LIKE ?)
    ORDER BY o.placed_at DESC,o.id LIMIT 21 OFFSET ?`)
    .bind(q,q,q,...Array(3).fill(`%${q}%`),Number(page)*20).all();
  return c.json({items:rows.results.slice(0,20),more:rows.results.length>20,assignment:await getAssignmentConfig(c.env.DB,c.env)});
});

app.get("/routing/:id",async c=>{
  const db=c.env.DB,id=c.req.param("id");
  const order=await db.prepare(`SELECT o.id,o.parent_order_id,o.order_code,o.status,r.name AS restaurant,
    o.delivery_type,coalesce(p.status,o.status) AS delivery_status,u.display_name AS rider,
    coalesce(p.rider_id,o.rider_id) AS rider_id,s.strategy,s.intervention_at,s.resolved_at,s.restaurant_deadline_at
    FROM orders o JOIN restaurants r ON r.id=o.restaurant_id LEFT JOIN parent_orders p ON p.id=o.parent_order_id
    LEFT JOIN riders rd ON rd.id=coalesce(p.rider_id,o.rider_id) LEFT JOIN users u ON u.id=rd.user_id
    LEFT JOIN order_routing_state s ON s.order_id=o.id WHERE o.id=?`).bind(id).first();
  if(!order) return c.json({error:"order_not_found"},404);
  const events=await db.prepare(`SELECT event_type,actor_type,note,created_at FROM order_routing_events WHERE order_id=?
    UNION ALL SELECT 'restaurant_reminder','system','Restaurant reminder requested',reminder_sent_at
      FROM order_routing_state WHERE order_id=? AND reminder_sent_at IS NOT NULL
    UNION ALL SELECT 'admin_alert','system','Restaurant overdue alert requested',admin_alert_sent_at
      FROM order_routing_state WHERE order_id=? AND admin_alert_sent_at IS NOT NULL
    UNION ALL SELECT 'offer_'||status,'system',coalesce(decision,'Rider offer')||' · '||rider_id,offered_at
    FROM rider_assignment_offers WHERE order_id=? OR parent_order_id=?
    UNION ALL SELECT e.status,e.actor_type,e.note,e.created_at FROM order_events e JOIN orders o ON o.id=e.order_id
      WHERE (o.id=? OR o.parent_order_id=?) AND
      (e.note LIKE '%assign%' OR e.note LIKE '%rider%') ORDER BY created_at DESC LIMIT 200`)
    .bind(id,id,id,id,order.parent_order_id,id,order.parent_order_id).all();
  return c.json({order,items:events.results});
});

export default app;
