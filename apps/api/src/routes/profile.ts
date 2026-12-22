import { Hono, type Context } from "hono";
import type { Env, UserRow } from "../env";
import { requireUser } from "../lib/auth";
import { hashPassword, verifyPassword } from "../lib/password";
import {
  IMAGE_TYPES,
  MAX_IMAGE_BYTES,
  buildProfile,
  decodeImageBlob,
  deleteAvatar,
  saveAvatar,
  updateProfileDetails,
  updateSettings,
} from "../services/profile";

/**
 * Unified profile routes (shared by customer / restaurant / rider / admin):
 *   GET   /v1/profile           -> user + capabilities + settings + role extras
 *   PATCH /v1/profile           -> display name / phone (shared validation)
 *   POST  /v1/profile/photo     -> avatar upload (own account only)
 *   PATCH /v1/profile/settings  -> notification preferences
 *   POST  /v1/profile/password  -> change password (current verified)
 *   GET   /v1/users/:id/avatar  -> public avatar bytes (usersApp)
 * Restaurant branding lives with the partner/admin routers but is enforced
 * by the same service (`updateRestaurantBranding`).
 */

type Ctx = Context<{ Bindings: Env }>;

function pepper(env: Env): string {
  return env.PASSWORD_PEPPER || env.OTP_PEPPER || env.JWT_SECRET;
}

function originOf(c: Ctx): string {
  return new URL(c.req.url).origin;
}

async function freshUser(c: Ctx, userId: string): Promise<UserRow | null> {
  return c.env.DB.prepare("SELECT * FROM users WHERE id = ?").bind(userId).first<UserRow>();
}

const app = new Hono<{ Bindings: Env }>();

app.get("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  return c.json(await buildProfile(c.env.DB, originOf(c), user));
});

app.patch("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const res = await updateProfileDetails(c.env.DB, user, body);
  if (!res.ok) return c.json({ error: res.error }, res.status as 400 | 422);
  const updated = await freshUser(c, user.id);
  if (!updated) return c.json({ error: "user_not_found" }, 404);
  return c.json(await buildProfile(c.env.DB, originOf(c), updated));
});

app.post("/photo", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const form = await c.req.formData().catch(() => null);
  const rawFile = form?.get("image");
  if (!rawFile || typeof rawFile === "string") return c.json({ error: "image_file_required" }, 400);
  const file = rawFile as File;
  if (!IMAGE_TYPES.includes(file.type)) return c.json({ error: "valid_image_required" }, 422);
  if (file.size === 0 || file.size > MAX_IMAGE_BYTES) return c.json({ error: "image_too_large" }, 422);
  const bytes = new Uint8Array(await file.arrayBuffer());
  const path = await saveAvatar(c.env.DB, user.id, bytes, file.type, c.env.IMAGES);
  return c.json({ avatarUrl: `${originOf(c)}${path}` }, 201);
});

app.delete("/photo", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  await deleteAvatar(c.env.DB, user.id);
  return c.json({ ok: true });
});

app.patch("/settings", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const res = await updateSettings(c.env.DB, user, body);
  if (!res.ok) return c.json({ error: res.error }, res.status as 400 | 422);
  return c.json({ settings: res.settings });
});

app.post("/password", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!user.password_hash) return c.json({ error: "password_not_set" }, 422);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const current = typeof body.currentPassword === "string" ? body.currentPassword : "";
  const next = typeof body.newPassword === "string" ? body.newPassword : "";
  if (next.length < 8 || next.length > 128) {
    return c.json({ error: "password_must_be_at_least_8_characters" }, 400);
  }
  const ok = await verifyPassword(current, pepper(c.env), user.password_hash);
  if (!ok) return c.json({ error: "invalid_current_password" }, 401);
  const hash = await hashPassword(next, pepper(c.env));
  await c.env.DB.prepare("UPDATE users SET password_hash = ?, updated_at = ? WHERE id = ?")
    .bind(hash, Date.now(), user.id)
    .run();
  return c.json({ ok: true });
});

export default app;

// ── Public avatar bytes (mounted at /v1/users) ───────────────────────────────

export const usersApp = new Hono<{ Bindings: Env }>();

usersApp.get("/:id/avatar", async (c) => {
  const row = await c.env.DB.prepare("SELECT mime_type, data FROM user_avatars WHERE user_id = ?")
    .bind(c.req.param("id"))
    .first<{ mime_type: string; data: unknown }>();
  if (!row) return c.json({ error: "image_not_found" }, 404);
  const bytes = decodeImageBlob(row.data);
  return new Response(bytes, {
    headers: {
      "Content-Type": row.mime_type,
      "Cache-Control": "public, max-age=86400",
    },
  });
});
