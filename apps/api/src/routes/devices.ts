import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";

const app = new Hono<{ Bindings: Env }>();

app.get("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rows = await c.env.DB.prepare(
    "SELECT id, token, platform, last_seen_at FROM devices WHERE user_id = ? ORDER BY last_seen_at DESC",
  )
    .bind(user.id)
    .all<{ id: string; token: string; platform: string; last_seen_at: number }>();
  return c.json({
    items: (rows.results ?? []).map((d) => ({
      id: d.id,
      token: d.token,
      platform: d.platform,
      lastSeenAt: d.last_seen_at,
    })),
  });
});

app.post("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const token = typeof b.token === "string" ? b.token.trim() : "";
  if (token.length < 20 || token.length > 4096) return c.json({ error: "valid_push_token_required" }, 400);
  const platform = typeof b.platform === "string" && b.platform ? b.platform.slice(0, 20) : "android";
  const now = Date.now();
  await c.env.DB.prepare(
    `INSERT INTO devices (id, user_id, token, platform, last_seen_at, created_at)
     VALUES (?, ?, ?, ?, ?, ?)
     ON CONFLICT(token) DO UPDATE SET user_id = excluded.user_id, platform = excluded.platform, last_seen_at = excluded.last_seen_at`,
  )
    .bind(randomId(), user.id, token, platform, now, now)
    .run();
  return c.json({ ok: true }, 201);
});

app.delete("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const token = typeof (body as Record<string, unknown>).token === "string"
    ? ((body as Record<string, unknown>).token as string).trim()
    : "";
  if (token) {
    await c.env.DB.prepare("DELETE FROM devices WHERE user_id = ? AND token = ?").bind(user.id, token).run();
  }
  return c.json({ ok: true });
});

export default app;
