import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";

const app = new Hono<{ Bindings: Env }>();
const categories = new Set([
  "refund", "not_delivered", "missing_items", "wrong_items", "damaged_food",
  "payment", "restaurant", "rider", "other",
]);
const statuses = new Set([
  "submitted", "under_review", "waiting_customer", "approved", "rejected", "resolved", "closed",
]);
const priorities = new Set(["low","normal","high","urgent"]);
const ticketFields = `t.id,t.ticket_code,t.user_id,t.order_id,t.parent_order_id,t.category,t.subject,t.description,
  t.requested_refund_poisha,t.status,t.priority,t.assigned_admin_id,t.refund_status,t.refund_amount_poisha,
  t.refund_reference,t.rejection_reason,t.updated_at,t.created_at,u.email,u.display_name,
  coalesce(p.order_code,o.order_code) AS order_code,coalesce(p.status,o.status) AS order_status,
  coalesce(p.tender_type,p.payment_method,o.tender_type,o.payment_method) AS payment_method,
  coalesce(p.payment_status,o.payment_status) AS payment_status,coalesce(p.total_poisha,o.total_poisha) AS total_poisha`;
const ticketJoin = `FROM support_tickets t JOIN users u ON u.id=t.user_id LEFT JOIN orders o ON o.id=t.order_id
  LEFT JOIN parent_orders p ON p.id=coalesce(t.parent_order_id,o.parent_order_id)`;

app.get("/mine", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rows = await c.env.DB.prepare(
    "SELECT id, ticket_code, COALESCE(parent_order_id,order_id) AS order_id, category, subject, description, requested_refund_poisha, status, refund_status, refund_reference, refund_amount_poisha, rejection_reason, created_at, updated_at FROM support_tickets WHERE user_id = ? ORDER BY created_at DESC LIMIT 100",
  ).bind(user.id).all();
  return c.json({ tickets: rows.results ?? [] });
});

app.post("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({})) as Record<string, unknown>;
  const category = typeof body.category === "string" ? body.category : "";
  const subject = typeof body.subject === "string" ? body.subject.trim().slice(0, 120) : "";
  const description = typeof body.description === "string" ? body.description.trim().slice(0, 4000) : "";
  const orderId = typeof body.orderId === "string" ? body.orderId.trim().slice(0, 80) || null : null;
  const amount = body.requestedRefundPoisha == null ? null : Number(body.requestedRefundPoisha);
  const key = typeof body.idempotencyKey === "string" ? body.idempotencyKey.trim().slice(0, 100) || null : null;
  if (!categories.has(category) || subject.length < 3 || description.length < 5) {
    return c.json({ error: "valid_category_subject_description_required" }, 400);
  }
  if (amount !== null && (!Number.isSafeInteger(amount) || amount < 1 || amount > 100000000)) {
    return c.json({ error: "invalid_refund_amount" }, 400);
  }
  let isParent = false;
  if (orderId) {
    const owned = await c.env.DB.prepare(`SELECT 0 AS parent FROM orders WHERE id=? AND user_id=?
      UNION ALL SELECT 1 AS parent FROM parent_orders WHERE id=? AND user_id=?`)
      .bind(orderId, user.id, orderId, user.id).first<{parent:number}>();
    if (!owned) return c.json({ error: "order_not_found" }, 404);
    isParent = owned.parent === 1;
  }
  const now = Date.now();
  const id = randomId();
  const ticketCode = "FB-" + now.toString(36).toUpperCase() + "-" + id.slice(-5).toUpperCase();
  const [created] = await c.env.DB.batch([
    c.env.DB.prepare(`INSERT INTO support_tickets
      (id,ticket_code,user_id,order_id,parent_order_id,category,subject,description,requested_refund_poisha,status,refund_status,idempotency_key,created_at,updated_at)
      VALUES (?,?,?,?,?,?,?,?,?,'submitted',?,?,?,?)
      ON CONFLICT(user_id,idempotency_key) WHERE idempotency_key IS NOT NULL DO NOTHING`)
      .bind(id,ticketCode,user.id,isParent ? null : orderId,isParent ? orderId : null,category,subject,description,amount,amount === null ? "not_requested" : "requested",key,now,now),
    c.env.DB.prepare(`INSERT INTO support_messages (id,ticket_id,sender_user_id,sender_role,body,internal,created_at)
      SELECT ?,id,user_id,'customer',description,0,created_at FROM support_tickets WHERE id=?`).bind(randomId(),id),
  ]);
  if (!created.meta.changes) {
    const existing = await c.env.DB.prepare(
      `SELECT id,ticket_code AS ticketCode,status,refund_status AS refundStatus FROM support_tickets
       WHERE user_id=? AND idempotency_key=? AND category=? AND subject=? AND description=?
       AND COALESCE(parent_order_id,order_id) IS ? AND requested_refund_poisha IS ?`,
    ).bind(user.id,key,category,subject,description,orderId,amount).first();
    if (!existing) return c.json({error:"idempotency_conflict"},409);
    return c.json({ ticket: existing, reused: true });
  }
  return c.json({ ticket: { id, ticketCode, status: "submitted", refundStatus: amount === null ? "not_requested" : "requested" } }, 201);
});

app.get("/:ticketId/messages", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const ticketId = c.req.param("ticketId");
  const ticket = await c.env.DB.prepare("SELECT id,user_id FROM support_tickets WHERE id = ?").bind(ticketId).first<{id:string;user_id:string}>();
  if (!ticket || (ticket.user_id !== user.id && user.role !== "admin")) return c.json({ error: "ticket_not_found" }, 404);
  const rows = await c.env.DB.prepare(
    "SELECT id,sender_user_id,sender_role,body,internal,created_at FROM support_messages WHERE ticket_id = ? AND (internal = 0 OR ? = 'admin') ORDER BY created_at ASC LIMIT 300",
  ).bind(ticketId,user.role).all();
  return c.json({ messages: rows.results ?? [] });
});

app.post("/:ticketId/messages", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const ticketId = c.req.param("ticketId");
  const ticket = await c.env.DB.prepare("SELECT id,user_id,status FROM support_tickets WHERE id = ?").bind(ticketId).first<{id:string;user_id:string;status:string}>();
  if (!ticket || (ticket.user_id !== user.id && user.role !== "admin")) return c.json({ error: "ticket_not_found" }, 404);
  if (ticket.status === "closed") return c.json({ error: "ticket_closed" }, 409);
  const body = await c.req.json().catch(() => ({})) as Record<string, unknown>;
  const message = typeof body?.body === "string" ? body.body.trim() : "";
  if (message.length>4000 || (body?.internal!==undefined && typeof body.internal!=="boolean")) return c.json({error:"invalid_message"},400);
  if(body?.internal && user.role!=="admin") return c.json({error:"forbidden"},403);
  const internal=body?.internal===true;
  const key=body?.clientKey??null;
  if(key!==null && (typeof key!=="string" || !/^[a-zA-Z0-9-]{8,100}$/.test(key))) return c.json({error:"invalid_client_key"},400);
  if (message.length < 1) return c.json({ error: "message_required" }, 400);
  const now = Date.now();
  const id = randomId();
  const [sent] = await c.env.DB.batch([
    c.env.DB.prepare(`INSERT INTO support_messages (id,ticket_id,sender_user_id,sender_role,body,internal,created_at,client_key)
      SELECT ?,id,?,?,?,?,?,? FROM support_tickets WHERE id=? AND status<>'closed' ON CONFLICT DO NOTHING`)
      .bind(id,user.id,user.role === "admin" ? "admin" : "customer",message,internal?1:0,now,key,ticketId),
    c.env.DB.prepare(`UPDATE support_tickets SET status = CASE WHEN ?=0 AND status IN ('submitted','waiting_customer','under_review')
      THEN ? ELSE status END, updated_at=max(updated_at+1,?) WHERE id=? AND changes()=1`)
      .bind(internal?1:0,user.role === "admin" ? "under_review" : "submitted",now,ticketId),
  ]);
  if (!sent.meta.changes) {
    const existing=await c.env.DB.prepare(`SELECT id,created_at AS createdAt FROM support_messages
      WHERE ticket_id=? AND sender_user_id=? AND client_key=? AND body=? AND internal=?`)
      .bind(ticketId,user.id,key,message,internal?1:0).first();
    if(existing) return c.json(existing);
    return c.json({ error: "ticket_closed_or_conflict" },409);
  }
  return c.json({ id, createdAt: now }, 201);
});

app.get("/admin/tickets", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (user.role !== "admin") return c.json({ error: "forbidden" }, 403);
  const {status="",priority="",q="",page,refunds="0"}=c.req.query();
  if((status&&!statuses.has(status))||(priority&&!priorities.has(priority))||q.length>100||
    !/^\d{1,5}$/.test(page??"0")||!["0","1"].includes(refunds)) return c.json({error:"invalid_filter"},400);
  const size=page===undefined?200:20;
  const rows=await c.env.DB.prepare(`SELECT ${ticketFields} ${ticketJoin}
    WHERE (?='' OR t.status=?) AND (?='' OR t.priority=?) AND (?='0' OR t.requested_refund_poisha IS NOT NULL)
    AND (?='' OR t.id=? OR t.user_id=? OR t.order_id=? OR p.id=? OR t.ticket_code LIKE ? OR u.email LIKE ?
      OR u.display_name LIKE ? OR u.phone LIKE ? OR o.order_code LIKE ? OR p.order_code LIKE ? OR o.customer_phone LIKE ? OR p.customer_phone LIKE ?)
    ORDER BY t.updated_at DESC,t.id LIMIT ? OFFSET ?`)
    .bind(status,status,priority,priority,refunds,q,q,q,q,q,...Array(8).fill(`%${q}%`),size+1,Number(page??0)*size).all();
  const stats=await c.env.DB.prepare(`SELECT count(*) AS total,count(*) FILTER(WHERE status='submitted') AS open,
    count(*) FILTER(WHERE status IN ('under_review','waiting_customer')) AS pending,
    count(*) FILTER(WHERE status IN ('resolved','closed')) AS resolved,
    count(*) FILTER(WHERE priority='urgent' AND status NOT IN ('resolved','closed')) AS urgent,
    count(*) FILTER(WHERE refund_status IN ('requested','approved','manual_pending')) AS refunds FROM support_tickets`).first();
  return c.json({ tickets:rows.results.slice(0,size),more:rows.results.length>size,stats });
});

app.get("/admin/tickets/:ticketId",async c=>{
  const user=await requireUser(c);
  if(!user || user.role!=="admin") return c.json({error:"admin_only"},user?403:401);
  const id=c.req.param("ticketId"),db=c.env.DB,page=c.req.query("page")??"0";
  if(!/^\d{1,5}$/.test(page)) return c.json({error:"invalid_page"},400);
  const ticket=await db.prepare(`SELECT ${ticketFields} ${ticketJoin} WHERE t.id=?`).bind(id).first();
  if(!ticket) return c.json({error:"ticket_not_found"},404);
  const staff=await db.prepare(`SELECT id,coalesce(display_name,email) AS name FROM users WHERE role='admin' AND is_active=1 ORDER BY name`).all();
  const messages=await db.prepare(`SELECT id,body,sender_role,internal,created_at FROM support_messages WHERE ticket_id=?
    ORDER BY created_at DESC,id DESC LIMIT 31 OFFSET ?`).bind(id,Number(page)*30).all();
  const audit=await db.prepare(`SELECT a.action,a.detail,a.created_at,coalesce(u.display_name,u.id) AS actor FROM support_audit a
    JOIN users u ON u.id=a.admin_user_id WHERE ticket_id=? ORDER BY a.created_at DESC LIMIT 100`).bind(id).all();
  const items=await db.prepare(`SELECT oi.name,oi.qty,oi.unit_price_poisha FROM order_items oi JOIN orders o ON o.id=oi.order_id
    WHERE o.id=? OR o.parent_order_id=?`).bind(ticket.order_id,ticket.parent_order_id).all();
  return c.json({ticket,staff:staff.results,messages:messages.results.slice(0,30).reverse(),more:messages.results.length>30,
    audit:audit.results,items:items.results});
});

app.patch("/admin/tickets/:ticketId", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (user.role !== "admin") return c.json({ error: "forbidden" }, 403);
  const ticketId = c.req.param("ticketId");
  const body = await c.req.json().catch(() => ({})) as Record<string, unknown>;
  if(!body || typeof body!=="object" || Object.keys(body).some(k=>!["status","priority","assignedAdminId","version",
    "refundStatus","refundAmountPoisha","rejectionReason","creditWallet"].includes(k))) return c.json({error:"invalid_update"},400);
  const status = typeof body.status === "string" ? body.status : "";
  const refundStatus = typeof body.refundStatus === "string" ? body.refundStatus : null;
  const reason=typeof body.rejectionReason==="string"?body.rejectionReason.trim():"";
  if (!statuses.has(status)) return c.json({ error: "invalid_status" }, 400);
  if (refundStatus !== null && !["approved","rejected","manual_pending","completed"].includes(refundStatus)) return c.json({ error: "invalid_refund_status" }, 400);
  const db=c.env.DB;
  const ticket = await db.prepare(`SELECT t.*,coalesce(t.parent_order_id,o.parent_order_id,t.order_id) AS target,
    coalesce(t.order_id,(SELECT id FROM orders WHERE parent_order_id=t.parent_order_id AND status='delivered' ORDER BY id LIMIT 1)) AS anchor
    FROM support_tickets t LEFT JOIN orders o ON t.order_id=o.id WHERE t.id=?`).bind(ticketId).first();
  if (!ticket) return c.json({ error: "ticket_not_found" }, 404);
  if(body.version!==ticket.updated_at) return c.json({error:"ticket_changed"},409);
  const priority=body.priority??ticket.priority;
  const assigned="assignedAdminId" in body?body.assignedAdminId:ticket.assigned_admin_id;
  if(typeof priority!=="string"||!priorities.has(priority)|| (assigned!==null && (typeof assigned!=="string" ||
    !await db.prepare("SELECT id FROM users WHERE id=? AND role='admin' AND is_active=1").bind(assigned).first())))
    return c.json({error:"invalid_priority_or_assignee"},400);
  const settle=refundStatus==="completed",approve=refundStatus==="approved",reject=refundStatus==="rejected";
  if(("refundStatus" in body&&!refundStatus)||(!approve&&"refundAmountPoisha" in body)||settle!==(body.creditWallet===true))
    return c.json({error:"invalid_refund_action"},400);
  if(reject&&(reason.length<3||reason.length>500)) return c.json({error:"rejection_reason_required"},400);
  const previous=String(ticket.refund_status);
  if(refundStatus && !(previous==="requested"&&(approve||reject) ||
    previous==="approved"&&(settle||reject) ||
    previous==="manual_pending"&&reject)) return c.json({error:"invalid_refund_transition"},409);
  const amount=approve?body.refundAmountPoisha:ticket.refund_amount_poisha;
  if((approve||settle) && (typeof amount!=="number"||!Number.isSafeInteger(amount)||amount<1||amount>Number(ticket.requested_refund_poisha)))
    return c.json({error:"invalid_refund_amount"},400);
  const now=Math.max(Date.now(),Number(ticket.updated_at)+1),reference=settle?randomId():null;
  // A single reservation per canonical payment. Cancellation/overpayment
  // obligations remain exclusively with the existing order refund workflow.
  const financialGuard=` AND EXISTS(SELECT 1 FROM orders o LEFT JOIN parent_orders p ON p.id=o.parent_order_id
      WHERE o.id=? AND o.user_id=support_tickets.user_id AND o.status='delivered'
      AND coalesce(p.status,o.status)='delivered' AND coalesce(p.payment_status,o.payment_status)='paid'
      AND coalesce(p.total_poisha,o.total_poisha)>=? AND (support_tickets.order_id IS NULL OR o.total_poisha>=?))
    AND NOT EXISTS(SELECT 1 FROM support_tickets other LEFT JOIN orders x ON x.id=other.order_id
      WHERE other.id<>support_tickets.id AND coalesce(other.parent_order_id,x.parent_order_id,other.order_id)=?
      AND other.refund_status IN ('approved','manual_pending','completed'))
    AND NOT EXISTS(SELECT 1 FROM refunds f JOIN orders x ON x.id=f.order_id
      WHERE coalesce(x.parent_order_id,x.id)=? AND f.status<>'rejected')
    AND NOT EXISTS(SELECT 1 FROM wallet_ledger w LEFT JOIN orders x ON x.id=w.order_id
      WHERE coalesce(w.parent_order_id,x.parent_order_id,w.order_id)=? AND w.kind='refund_credit')`;
  const auditId=randomId();
  const writes=[
    db.prepare(`UPDATE support_tickets SET status=?,priority=?,assigned_admin_id=?,refund_status=coalesce(?,refund_status),
      refund_amount_poisha=?,refund_reference=coalesce(?,refund_reference),rejection_reason=coalesce(?,rejection_reason),
      updated_at=? WHERE id=? AND updated_at=? ${approve||settle?financialGuard:""}`)
      .bind(status,priority,assigned,refundStatus,amount,reference,reject?reason:null,now,ticketId,body.version,
        ...((approve||settle)?[ticket.anchor,amount,amount,ticket.target,ticket.target,ticket.target]:[])),
    db.prepare(`INSERT INTO support_audit (id,ticket_id,admin_user_id,action,detail,created_at)
      SELECT ?,?,?,?,?,? WHERE changes()=1`).bind(auditId,ticketId,user.id,refundStatus?`refund_${refundStatus}`:"ticket_updated",
        JSON.stringify({status,priority,assigned,refundStatus,amount,reference,reason:reject?reason:null}),now),
  ];
  if(settle) writes.push(
    db.prepare(`INSERT INTO refunds(id,order_id,method,amount_poisha,status,processed_by,created_at)
      SELECT ?,?,'wallet',?,'completed',?,? WHERE EXISTS(SELECT 1 FROM support_audit WHERE id=?)`)
      .bind(reference,ticket.anchor,amount,user.id,now,auditId),
    db.prepare(`INSERT INTO wallet_accounts(user_id,created_at,updated_at)
      SELECT ?,?,? WHERE EXISTS(SELECT 1 FROM support_audit WHERE id=?) ON CONFLICT DO NOTHING`).bind(ticket.user_id,now,now,auditId),
    db.prepare(`INSERT INTO wallet_ledger(id,user_id,kind,amount_poisha,source_key,order_id,parent_order_id,refund_id,admin_id,created_at)
      SELECT ?,?,'refund_credit',?,?,?,?,?,?,? WHERE EXISTS(SELECT 1 FROM support_audit WHERE id=?)`)
      .bind(randomId(),ticket.user_id,amount,`support:${ticket.target}`,ticket.anchor,ticket.target===ticket.anchor?null:ticket.target,reference,user.id,now,auditId),
  );
  const [updated]=await db.batch(writes);
  if (!updated.meta.changes) return c.json({error:approve||settle?"payment_ineligible_or_already_refunded":"ticket_changed"},409);
  return c.json({ updated:true,status,refundStatus,version:now,reference });
});

export default app;
