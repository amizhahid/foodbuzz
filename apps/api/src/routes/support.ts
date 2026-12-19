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

app.get("/mine", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rows = await c.env.DB.prepare(
    "SELECT id, ticket_code, order_id, category, subject, description, requested_refund_poisha, status, refund_status, refund_reference, refund_amount_poisha, created_at, updated_at FROM support_tickets WHERE user_id = ? ORDER BY created_at DESC LIMIT 100",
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
  const orderId = typeof body.orderId === "string" ? body.orderId.trim().slice(0, 80) : null;
  const amount = body.requestedRefundPoisha == null ? null : Number(body.requestedRefundPoisha);
  const key = typeof body.idempotencyKey === "string" ? body.idempotencyKey.slice(0, 100) : null;
  if (!categories.has(category) || subject.length < 3 || description.length < 5) {
    return c.json({ error: "valid_category_subject_description_required" }, 400);
  }
  if (amount !== null && (!Number.isSafeInteger(amount) || amount < 1 || amount > 100000000)) {
    return c.json({ error: "invalid_refund_amount" }, 400);
  }
  if (orderId) {
    const owned = await c.env.DB.prepare("SELECT id FROM orders WHERE id = ? AND user_id = ?")
      .bind(orderId, user.id).first();
    if (!owned) return c.json({ error: "order_not_found" }, 404);
  }
  if (key) {
    const existing = await c.env.DB.prepare(
      "SELECT id, ticket_code FROM support_tickets WHERE user_id = ? AND idempotency_key = ?",
    ).bind(user.id, key).first();
    if (existing) return c.json({ ticket: existing, reused: true });
  }
  const now = Date.now();
  const id = randomId();
  const ticketCode = "FB-" + now.toString(36).toUpperCase() + "-" + id.slice(-5).toUpperCase();
  await c.env.DB.prepare(
    "INSERT INTO support_tickets (id,ticket_code,user_id,order_id,category,subject,description,requested_refund_poisha,status,refund_status,idempotency_key,created_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
  ).bind(id,ticketCode,user.id,orderId,category,subject,description,amount,"submitted",amount === null ? "not_requested" : "requested",key,now,now).run();
  await c.env.DB.prepare(
    "INSERT INTO support_messages (id,ticket_id,sender_user_id,sender_role,body,internal,created_at) VALUES (?,?,?,?,?,0,?)",
  ).bind(randomId(),id,user.id,"customer",description,now).run();
  return c.json({ ticket: { id, ticketCode, status: "submitted", refundStatus: amount === null ? "not_requested" : "requested" } }, 201);
});

app.get("/:ticketId/messages", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const ticketId = c.req.param("ticketId");
  const ticket = await c.env.DB.prepare("SELECT id,user_id FROM support_tickets WHERE id = ?").bind(ticketId).first<{id:string;user_id:string}>();
  if (!ticket || (ticket.user_id !== user.id && user.role !== "admin")) return c.json({ error: "ticket_not_found" }, 404);
  const rows = await c.env.DB.prepare(
    "SELECT id,sender_user_id,sender_role,body,created_at FROM support_messages WHERE ticket_id = ? AND (internal = 0 OR ? = 'admin') ORDER BY created_at ASC LIMIT 300",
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
  const message = typeof body.body === "string" ? body.body.trim().slice(0, 4000) : "";
  if (message.length < 1) return c.json({ error: "message_required" }, 400);
  const now = Date.now();
  const id = randomId();
  await c.env.DB.prepare(
    "INSERT INTO support_messages (id,ticket_id,sender_user_id,sender_role,body,internal,created_at) VALUES (?,?,?,?,?,0,?)",
  ).bind(id,ticketId,user.id,user.role === "admin" ? "admin" : "customer",message,now).run();
  await c.env.DB.prepare("UPDATE support_tickets SET status = ?, updated_at = ? WHERE id = ?")
    .bind(user.role === "admin" ? "under_review" : "submitted",now,ticketId).run();
  return c.json({ id, createdAt: now }, 201);
});

app.get("/admin/tickets", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (user.role !== "admin") return c.json({ error: "forbidden" }, 403);
  const status = c.req.query("status");
  const rows = status && statuses.has(status)
    ? await c.env.DB.prepare("SELECT t.*,u.email FROM support_tickets t JOIN users u ON u.id=t.user_id WHERE t.status=? ORDER BY t.updated_at DESC LIMIT 200").bind(status).all()
    : await c.env.DB.prepare("SELECT t.*,u.email FROM support_tickets t JOIN users u ON u.id=t.user_id ORDER BY t.updated_at DESC LIMIT 200").all();
  return c.json({ tickets: rows.results ?? [] });
});

app.patch("/admin/tickets/:ticketId", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (user.role !== "admin") return c.json({ error: "forbidden" }, 403);
  const ticketId = c.req.param("ticketId");
  const body = await c.req.json().catch(() => ({})) as Record<string, unknown>;
  const status = typeof body.status === "string" ? body.status : "";
  const refundStatus = typeof body.refundStatus === "string" ? body.refundStatus : null;
  const refundAmount = body.refundAmountPoisha == null ? null : Number(body.refundAmountPoisha);
  const reference = typeof body.refundReference === "string" ? body.refundReference.trim().slice(0, 120) : null;
  if (!statuses.has(status)) return c.json({ error: "invalid_status" }, 400);
  if (refundStatus !== null && !["approved","rejected","manual_pending","completed"].includes(refundStatus)) return c.json({ error: "invalid_refund_status" }, 400);
  if (refundAmount !== null && (!Number.isSafeInteger(refundAmount) || refundAmount < 1)) return c.json({ error: "invalid_refund_amount" }, 400);
  const ticket = await c.env.DB.prepare("SELECT id,requested_refund_poisha FROM support_tickets WHERE id=?").bind(ticketId).first<{id:string;requested_refund_poisha:number|null}>();
  if (!ticket) return c.json({ error: "ticket_not_found" }, 404);
  if (refundStatus === "completed" && !reference) return c.json({ error: "refund_reference_required_for_manual_completion" }, 400);
  if (refundAmount !== null && ticket.requested_refund_poisha !== null && refundAmount > ticket.requested_refund_poisha) return c.json({ error: "refund_exceeds_requested_amount" }, 400);
  const now = Date.now();
  await c.env.DB.prepare(
    "UPDATE support_tickets SET status=?, refund_status=COALESCE(?,refund_status), refund_amount_poisha=COALESCE(?,refund_amount_poisha), refund_reference=COALESCE(?,refund_reference), updated_at=? WHERE id=?",
  ).bind(status,refundStatus,refundAmount,reference,now,ticketId).run();
  await c.env.DB.prepare("INSERT INTO support_audit (id,ticket_id,admin_user_id,action,detail,created_at) VALUES (?,?,?,?,?,?)")
    .bind(randomId(),ticketId,user.id,"ticket_updated",JSON.stringify({status,refundStatus,refundAmount,reference}),now).run();
  return c.json({ updated: true, status, refundStatus });
});

export default app;
