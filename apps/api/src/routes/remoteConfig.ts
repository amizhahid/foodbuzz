import { Hono, type Context } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";
import { purgePublicCaches } from "../lib/cache";

/**
 * Remote configuration service (FoodBuzz Next, server-driven UI foundation).
 *
 * Data-only JSON, validated against a strict whitelist schema below.
 * The server never emits executable content; native apps render only
 * component types they already ship, and ignore anything unknown.
 * Configuration is keyed by Worker ENVIRONMENT (staging/production/local),
 * so the two deployments publish independently.
 */

const app = new Hono<{ Bindings: Env }>();

const FEATURES = ["featured_restaurants", "customer_reviews", "time_collections", "new_homepage", "announcements"] as const;
const SECTION_TYPES = new Set([
  "restaurant_carousel",
  "restaurant_list",
  "product_carousel",
  "promo_carousel",
  "promotion_carousel",
  "time_collection",
  "time_banner",
  "announcement_banner",
  "category_shortcuts",
]);
const SECTION_VARIANTS = new Set(["default", "compact", "wide"]);
const SECTION_FIELDS = new Set(["id", "type", "visible", "title", "description", "limit", "variant", "imageUrl"]);
const HEX_COLOR = /^#[0-9a-fA-F]{6}$/;
const SLUG = /^[a-z0-9][a-z0-9_-]{0,63}$/;

function environmentOf(c: Context<{ Bindings: Env }>): string {
  const raw = (c.env.ENVIRONMENT ?? "local").trim();
  return ["staging", "production", "local"].includes(raw) ? raw : "local";
}

function etagFor(env: string, version: number): string {
  return `"rc-${env}-v${version}"`;
}

export const DEFAULT_REMOTE_CONFIG: Record<string, unknown> = {
  version: 1,
  minimum_app_version: 1,
  features: {
    featured_restaurants: true,
    customer_reviews: true,
    time_collections: true,
    new_homepage: true,
    announcements: true,
  },
  homepage: {
    sections: [
      { id: "nearby", type: "restaurant_carousel", visible: true, title: "Restaurants Nearby", limit: 10 },
      { id: "promotions", type: "promotion_carousel", visible: true, title: "Promotions For You", limit: 8 },
      { id: "collections", type: "time_collection", visible: true },
      { id: "featured_restaurants", type: "restaurant_carousel", visible: true, title: "Featured Restaurants", limit: 10 },
      { id: "try_something_new", type: "restaurant_carousel", visible: true, title: "Try Something New", limit: 10 },
      { id: "featured_food", type: "product_carousel", visible: true, title: "Featured Products", limit: 10 },
      { id: "fast_delivery", type: "restaurant_carousel", visible: true, title: "Fast Delivery", limit: 10 },
      { id: "categories", type: "category_shortcuts", visible: true },
    ],
    announcement: { visible: false, message: "", imageUrl: null },
  },
  theme: { announcement_color: "#780020" },
};

function isRecord(v: unknown): v is Record<string, unknown> {
  return typeof v === "object" && v !== null && !Array.isArray(v);
}

function validImageUrl(v: unknown): boolean {
  if (v === null || v === undefined) return true;
  if (typeof v !== "string" || v.length === 0 || v.length > 2000) return false;
  return v.startsWith("https://") || v.startsWith("http://") || v.startsWith("/v1/partner/images/");
}

/** Strict whitelist validation. Returns normalized config or an error list. */
export function validateRemoteConfig(input: unknown):
  | { ok: true; config: Record<string, unknown> }
  | { ok: false; errors: string[] } {
  const errors: string[] = [];
  if (!isRecord(input)) return { ok: false, errors: ["config must be an object"] };

  const allowedTop = new Set(["version", "minimum_app_version", "features", "homepage", "theme"]);
  for (const k of Object.keys(input)) if (!allowedTop.has(k)) errors.push(`unknown top-level key: ${k}`);

  const minApp = input.minimum_app_version;
  if (minApp !== undefined && (!Number.isInteger(minApp) || (minApp as number) < 1 || (minApp as number) > 100000)) {
    errors.push("minimum_app_version must be a positive integer");
  }

  const features: Record<string, boolean> = {};
  for (const f of FEATURES) features[f] = true;
  if (input.features !== undefined) {
    if (!isRecord(input.features)) errors.push("features must be an object");
    else {
      for (const [k, v] of Object.entries(input.features)) {
        if (!(FEATURES as readonly string[]).includes(k)) errors.push(`unknown feature: ${k}`);
        else if (typeof v !== "boolean") errors.push(`feature ${k} must be boolean`);
        else features[k] = v;
      }
    }
  }

  let sections: unknown[] = [];
  let announcement: Record<string, unknown> = { visible: false, message: "", imageUrl: null };
  if (input.homepage !== undefined) {
    if (!isRecord(input.homepage)) errors.push("homepage must be an object");
    else {
      for (const k of Object.keys(input.homepage)) {
        if (!["sections", "announcement"].includes(k)) errors.push(`unknown homepage key: ${k}`);
      }
      if (!Array.isArray(input.homepage.sections)) errors.push("homepage.sections must be an array");
      else sections = input.homepage.sections;
      if (input.homepage.announcement !== undefined) {
        if (!isRecord(input.homepage.announcement)) errors.push("homepage.announcement must be an object");
        else announcement = input.homepage.announcement;
      }
    }
  }
  if (sections.length > 24) errors.push("homepage.sections limited to 24 entries");

  const seenIds = new Set<string>();
  const normSections: Record<string, unknown>[] = [];
  sections.forEach((raw, i) => {
    const at = `sections[${i}]`;
    if (!isRecord(raw)) { errors.push(`${at} must be an object`); return; }
    for (const k of Object.keys(raw)) if (!SECTION_FIELDS.has(k)) errors.push(`${at}: unknown field ${k}`);
    const id = raw.id;
    const type = raw.type;
    if (typeof id !== "string" || !SLUG.test(id)) errors.push(`${at}.id must be a slug`);
    else if (seenIds.has(id)) errors.push(`${at}.id duplicate: ${id}`);
    else seenIds.add(id);
    if (typeof type !== "string" || !SECTION_TYPES.has(type)) errors.push(`${at}.type not supported: ${String(type)}`);
    if (raw.visible !== undefined && typeof raw.visible !== "boolean") errors.push(`${at}.visible must be boolean`);
    if (raw.title !== undefined && (typeof raw.title !== "string" || raw.title.length > 80)) errors.push(`${at}.title max 80 chars`);
    if (raw.description !== undefined && (typeof raw.description !== "string" || raw.description.length > 200)) errors.push(`${at}.description max 200 chars`);
    if (raw.limit !== undefined && (!Number.isInteger(raw.limit) || (raw.limit as number) < 1 || (raw.limit as number) > 50)) errors.push(`${at}.limit must be an integer 1..50`);
    if (raw.variant !== undefined && (typeof raw.variant !== "string" || !SECTION_VARIANTS.has(raw.variant))) errors.push(`${at}.variant not supported`);
    if (raw.imageUrl !== undefined && !validImageUrl(raw.imageUrl)) errors.push(`${at}.imageUrl invalid`);
    normSections.push({
      id: typeof id === "string" ? id : "",
      type: typeof type === "string" ? type : "",
      visible: raw.visible !== false,
      ...(typeof raw.title === "string" && raw.title ? { title: raw.title } : {}),
      ...(typeof raw.description === "string" && raw.description ? { description: raw.description } : {}),
      ...(raw.limit !== undefined ? { limit: raw.limit } : {}),
      ...(typeof raw.variant === "string" ? { variant: raw.variant } : {}),
      ...(raw.imageUrl ? { imageUrl: raw.imageUrl } : {}),
    });
  });

  for (const k of Object.keys(announcement)) {
    if (!["visible", "message", "imageUrl"].includes(k)) errors.push(`announcement: unknown field ${k}`);
  }
  if (announcement.visible !== undefined && typeof announcement.visible !== "boolean") errors.push("announcement.visible must be boolean");
  if (announcement.message !== undefined && (typeof announcement.message !== "string" || announcement.message.length > 200)) errors.push("announcement.message max 200 chars");
  if (announcement.imageUrl !== undefined && !validImageUrl(announcement.imageUrl)) errors.push("announcement.imageUrl invalid");
  const normAnnouncement = {
    visible: announcement.visible === true,
    message: typeof announcement.message === "string" ? announcement.message : "",
    imageUrl: validImageUrl(announcement.imageUrl) && announcement.imageUrl ? announcement.imageUrl : null,
  };

  const theme: Record<string, string> = { announcement_color: "#780020" };
  if (input.theme !== undefined) {
    if (!isRecord(input.theme)) errors.push("theme must be an object");
    else {
      for (const [k, v] of Object.entries(input.theme)) {
        if (!["announcement_color", "accent_color"].includes(k)) errors.push(`unknown theme token: ${k}`);
        else if (typeof v !== "string" || !HEX_COLOR.test(v)) errors.push(`theme.${k} must be #RRGGBB`);
        else theme[k] = v;
      }
    }
  }

  if (errors.length > 0) return { ok: false, errors };
  return {
    ok: true,
    config: {
      version: 1,
      minimum_app_version: Number.isInteger(minApp) ? (minApp as number) : 1,
      features,
      homepage: { sections: normSections, announcement: normAnnouncement },
      theme,
    },
  };
}

type VersionRow = {
  id: string; environment: string; version: number; status: string;
  config_json: string; etag: string; note: string | null;
  created_by: string | null; created_at: number; published_at: number | null;
};

async function currentPublished(c: Context<{ Bindings: Env }>, env: string): Promise<VersionRow | null> {
  const cur = await c.env.DB.prepare("SELECT version FROM remote_config_current WHERE environment = ?")
    .bind(env).first<{ version: number }>();
  if (!cur) return null;
  return c.env.DB.prepare("SELECT * FROM remote_config_versions WHERE environment = ? AND version = ?")
    .bind(env, cur.version).first<VersionRow>();
}

async function audit(c: Context<{ Bindings: Env }>, env: string, version: number | null, action: string, actor: string | null, detail: string | null): Promise<void> {
  await c.env.DB.prepare(
    "INSERT INTO remote_config_audit (id, environment, version, action, actor_id, detail, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
  ).bind(randomId(), env, version, action, actor, detail, Date.now()).run();
}

async function requireAdminUser(c: Context<{ Bindings: Env }>): Promise<{ userId: string | null; status: 200 | 401 | 403 }> {
  const user = await requireUser(c);
  if (!user) return { userId: null, status: 401 };
  if (user.role !== "admin") return { userId: null, status: 403 };
  return { userId: user.id, status: 200 };
}

// ── Public: current published configuration (ETag conditional) ─────────────

app.get("/config", async (c) => {
  const env = environmentOf(c);
  const row = await currentPublished(c, env);
  const version = row?.version ?? 1;
  const etag = row?.etag ?? etagFor(env, version);
  if ((c.req.header("If-None-Match") ?? "").trim() === etag) {
    return new Response(null, { status: 304, headers: { ETag: etag } });
  }
  const config = row ? (JSON.parse(row.config_json) as Record<string, unknown>) : DEFAULT_REMOTE_CONFIG;
  return c.json(
    { environment: env, version, etag, publishedAt: row?.published_at ?? 0, config },
    200,
    { ETag: etag, "Cache-Control": "public, max-age=60, must-revalidate" },
  );
});

// ── Admin: management (current + draft + history + audit) ───────────────────

app.get("/admin/config", async (c) => {
  const { status } = await requireAdminUser(c);
  if (status !== 200) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const env = environmentOf(c);
  const current = await currentPublished(c, env);
  const draft = await c.env.DB.prepare(
    "SELECT * FROM remote_config_versions WHERE environment = ? AND status = 'draft'",
  ).bind(env).first<VersionRow>();
  const history = await c.env.DB.prepare(
    "SELECT id, version, status, etag, note, created_by, created_at, published_at FROM remote_config_versions WHERE environment = ? ORDER BY version DESC LIMIT 50",
  ).bind(env).all<Record<string, unknown>>();
  const auditRows = await c.env.DB.prepare(
    "SELECT id, version, action, actor_id, detail, created_at FROM remote_config_audit WHERE environment = ? ORDER BY created_at DESC LIMIT 20",
  ).bind(env).all<Record<string, unknown>>();
  const parse = (r: VersionRow | null) => r ? {
    version: r.version, etag: r.etag, status: r.status, note: r.note,
    createdBy: r.created_by, createdAt: r.created_at, publishedAt: r.published_at,
    config: JSON.parse(r.config_json),
  } : null;
  return c.json({ environment: env, current: parse(current), draft: parse(draft), history: history.results ?? [], audit: auditRows.results ?? [] });
});

app.put("/admin/config/draft", async (c) => {
  const { userId, status } = await requireAdminUser(c);
  if (status !== 200 || !userId) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const env = environmentOf(c);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const checked = validateRemoteConfig(body.config ?? body);
  if (!checked.ok) return c.json({ error: "invalid_config", errors: checked.errors }, 422);
  const current = await currentPublished(c, env);
  const nextVersion = (current?.version ?? 0) + 1;
  const config = { ...checked.config, version: nextVersion };
  const note = typeof body.note === "string" ? body.note.slice(0, 200) : null;
  const now = Date.now();
  await c.env.DB.prepare("DELETE FROM remote_config_versions WHERE environment = ? AND status = 'draft'")
    .bind(env).run();
  await c.env.DB.prepare(
    "INSERT INTO remote_config_versions (id, environment, version, status, config_json, etag, note, created_by, created_at, published_at) VALUES (?, ?, ?, 'draft', ?, ?, ?, ?, ?, NULL)",
  ).bind(randomId(), env, nextVersion, JSON.stringify(config), etagFor(env, nextVersion), note, userId, now).run();
  await audit(c, env, nextVersion, "draft_saved", userId, note);
  return c.json({ ok: true, draftVersion: nextVersion, etag: etagFor(env, nextVersion) });
});

app.post("/admin/config/publish", async (c) => {
  const { userId, status } = await requireAdminUser(c);
  if (status !== 200 || !userId) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const env = environmentOf(c);
  const draft = await c.env.DB.prepare(
    "SELECT * FROM remote_config_versions WHERE environment = ? AND status = 'draft'",
  ).bind(env).first<VersionRow>();
  if (!draft) return c.json({ error: "no_draft" }, 409);
  const now = Date.now();
  await c.env.DB.prepare(
    "UPDATE remote_config_versions SET status = 'superseded' WHERE environment = ? AND status = 'published'",
  ).bind(env).run();
  await c.env.DB.prepare("UPDATE remote_config_versions SET status = 'published', published_at = ? WHERE id = ?")
    .bind(now, draft.id).run();
  await c.env.DB.prepare(
    "INSERT INTO remote_config_current (environment, version, updated_at, updated_by) VALUES (?, ?, ?, ?) ON CONFLICT(environment) DO UPDATE SET version = excluded.version, updated_at = excluded.updated_at, updated_by = excluded.updated_by",
  ).bind(env, draft.version, now, userId).run();
  await audit(c, env, draft.version, "published", userId, draft.note);
  await purgePublicCaches(c);
  return c.json({ ok: true, version: draft.version, etag: draft.etag });
});

app.post("/admin/config/rollback", async (c) => {
  const { userId, status } = await requireAdminUser(c);
  if (status !== 200 || !userId) return c.json({ error: status === 401 ? "unauthorized" : "admin_only" }, status);
  const env = environmentOf(c);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const targetVersion = body.version;
  if (typeof targetVersion !== "number" || !Number.isInteger(targetVersion)) {
    return c.json({ error: "valid_version_required" }, 422);
  }
  const target = await c.env.DB.prepare(
    "SELECT * FROM remote_config_versions WHERE environment = ? AND version = ? AND status != 'draft'",
  ).bind(env, targetVersion).first<VersionRow>();
  if (!target) return c.json({ error: "version_not_found" }, 404);
  const current = await currentPublished(c, env);
  const nextVersion = (current?.version ?? 0) + 1;
  const config = { ...(JSON.parse(target.config_json) as Record<string, unknown>), version: nextVersion };
  const now = Date.now();
  await c.env.DB.prepare(
    "UPDATE remote_config_versions SET status = 'superseded' WHERE environment = ? AND status = 'published'",
  ).bind(env).run();
  await c.env.DB.prepare(
    "INSERT INTO remote_config_versions (id, environment, version, status, config_json, etag, note, created_by, created_at, published_at) VALUES (?, ?, ?, 'published', ?, ?, ?, ?, ?, ?)",
  ).bind(randomId(), env, nextVersion, JSON.stringify(config), etagFor(env, nextVersion), `rollback to v${targetVersion}`, userId, now, now).run();
  await c.env.DB.prepare(
    "INSERT INTO remote_config_current (environment, version, updated_at, updated_by) VALUES (?, ?, ?, ?) ON CONFLICT(environment) DO UPDATE SET version = excluded.version, updated_at = excluded.updated_at, updated_by = excluded.updated_by",
  ).bind(env, nextVersion, now, userId).run();
  await audit(c, env, nextVersion, "rollback", userId, `restored v${targetVersion} as v${nextVersion}`);
  await purgePublicCaches(c);
  return c.json({ ok: true, version: nextVersion, etag: etagFor(env, nextVersion), restoredFrom: targetVersion });
});

export default app;
