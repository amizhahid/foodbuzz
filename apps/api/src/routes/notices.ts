import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";

const notices = new Hono<{ Bindings: Env }>();

notices.get("/", async c => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rows = await c.env.DB.prepare(`SELECT id,kind,title,body,order_id AS orderId,
    created_at AS createdAt,read_at AS readAt FROM user_notices
    WHERE user_id=? ORDER BY created_at DESC,id DESC LIMIT 50`).bind(user.id).all();
  return c.json({ notices: rows.results });
});

notices.post("/read-all", async c => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const result = await c.env.DB.prepare(
    "UPDATE user_notices SET read_at=? WHERE user_id=? AND read_at IS NULL",
  ).bind(Date.now(), user.id).run();
  return c.json({ ok: true, updated: result.meta.changes ?? 0 });
});

notices.post("/:id/read", async c => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const row = await c.env.DB.prepare(`UPDATE user_notices SET read_at=coalesce(read_at,?)
    WHERE id=? AND user_id=? RETURNING kind,order_id AS orderId,workspace,order_code AS orderCode`)
    .bind(Date.now(),c.req.param("id"),user.id).first();
  return row ? c.json(row) : c.json({ error: "not_found" },404);
});
export default notices;
