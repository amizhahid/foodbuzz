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

const FEATURES = [
  "featured_restaurants",
  "featured_products",
  "promotions",
  "customer_reviews",
  "time_collections",
  "explore_filters",
  "new_homepage",
  "announcements",
] as const;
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
const SECTION_FIELDS = new Set([
  "id", "type", "visible", "title", "description", "limit", "variant", "imageUrl",
  "layout", "see_all", "empty_behavior", "card", "show_more", "icon_style", "order",
]);
const SECTION_LAYOUTS = new Set(["carousel", "grid"]);
const GRID_ALLOWED_TYPES = new Set(["restaurant_carousel", "restaurant_list", "product_carousel", "promo_carousel", "promotion_carousel"]);
const EMPTY_BEHAVIORS = new Set(["hide", "placeholder"]);
const ICON_STYLES = new Set(["tile", "circle", "plain"]);
const CARD_FIELDS = new Set([
  "variant", "density", "image_aspect", "image_height_dp", "radius_dp",
  "show_rating", "show_review_count", "show_delivery_time", "show_min_order", "show_offer",
]);
const CARD_VARIANTS = new Set(["standard", "compact", "wide"]);
const CARD_DENSITIES = new Set(["comfortable", "compact"]);
const IMAGE_ASPECTS = new Set(["standard", "wide", "square", "portrait"]);
const THEME_COLOR_TOKENS = ["primary_color", "secondary_color", "orange_color", "gold_color", "cream_color", "announcement_color", "accent_color"] as const;
const THEME_NUMBER_TOKENS: Record<string, { min: number; max: number; def: number }> = {
  card_radius_dp: { min: 4, max: 32, def: 18 },
  section_spacing_dp: { min: 4, max: 40, def: 12 },
  card_spacing_dp: { min: 4, max: 24, def: 12 },
};
const THEME_DEFAULTS: Record<string, string> = {
  primary_color: "#780020",
  secondary_color: "#390014",
  orange_color: "#FF7100",
  gold_color: "#FFB629",
  cream_color: "#FFF9F2",
  announcement_color: "#780020",
};
const HEX_COLOR = /^#[0-9a-fA-F]{6}$/;
const ANNOUNCEMENT_ICONS = new Set(["bell", "star", "tag", "gift", "clock", "percent"]);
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
    featured_products: true,
    promotions: true,
    customer_reviews: true,
    time_collections: true,
    explore_filters: true,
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
  theme: {
    ...THEME_DEFAULTS,
    card_radius_dp: 18,
    section_spacing_dp: 12,
    card_spacing_dp: 12,
    typography: { section_title_sp: 17, card_title_sp: 15 },
  },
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

  const allowedTop = new Set(["version", "minimum_app_version", "features", "homepage", "theme", "assignment", "deliveryPricing"]);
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

  function normCard(rawCard: unknown, at: string): Record<string, unknown> | null {
    if (rawCard === undefined) return null;
    if (!isRecord(rawCard)) { errors.push(`${at}.card must be an object`); return null; }
    for (const k of Object.keys(rawCard)) if (!CARD_FIELDS.has(k)) errors.push(`${at}.card: unknown field ${k}`);
    const variant = typeof rawCard.variant === "string" && CARD_VARIANTS.has(rawCard.variant) ? rawCard.variant : "standard";
    if (rawCard.variant !== undefined && !CARD_VARIANTS.has(String(rawCard.variant))) errors.push(`${at}.card.variant not supported`);
    const density = typeof rawCard.density === "string" && CARD_DENSITIES.has(rawCard.density) ? rawCard.density : "comfortable";
    if (rawCard.density !== undefined && !CARD_DENSITIES.has(String(rawCard.density))) errors.push(`${at}.card.density not supported`);
    const imageAspect = typeof rawCard.image_aspect === "string" && IMAGE_ASPECTS.has(rawCard.image_aspect) ? rawCard.image_aspect : "standard";
    if (rawCard.image_aspect !== undefined && !IMAGE_ASPECTS.has(String(rawCard.image_aspect))) errors.push(`${at}.card.image_aspect not supported`);
    if (rawCard.image_height_dp !== undefined && (!Number.isInteger(rawCard.image_height_dp) || (rawCard.image_height_dp as number) < 72 || (rawCard.image_height_dp as number) > 240)) errors.push(`${at}.card.image_height_dp must be an integer 72..240`);
    if (rawCard.radius_dp !== undefined && (!Number.isInteger(rawCard.radius_dp) || (rawCard.radius_dp as number) < 4 || (rawCard.radius_dp as number) > 32)) errors.push(`${at}.card.radius_dp must be an integer 4..32`);
    for (const bk of ["show_rating", "show_review_count", "show_delivery_time", "show_min_order", "show_offer"]) {
      if (rawCard[bk] !== undefined && typeof rawCard[bk] !== "boolean") errors.push(`${at}.card.${bk} must be boolean`);
    }
    return {
      variant,
      density,
      image_aspect: imageAspect,
      ...(rawCard.image_height_dp !== undefined ? { image_height_dp: rawCard.image_height_dp } : {}),
      ...(rawCard.radius_dp !== undefined ? { radius_dp: rawCard.radius_dp } : {}),
      // The rating row is ALWAYS shown (product rule): show_rating is accepted
      // for schema compatibility but normalized to true, never honored as false.
      show_rating: true,
      show_review_count: rawCard.show_review_count !== false,
      show_delivery_time: rawCard.show_delivery_time !== false,
      show_min_order: rawCard.show_min_order !== false,
      show_offer: rawCard.show_offer !== false,
    };
  }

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
    const layout = typeof raw.layout === "string" && SECTION_LAYOUTS.has(raw.layout) ? raw.layout : "carousel";
    if (raw.layout !== undefined && !SECTION_LAYOUTS.has(String(raw.layout))) errors.push(`${at}.layout not supported`);
    if (layout === "grid" && typeof type === "string" && !GRID_ALLOWED_TYPES.has(type)) errors.push(`${at}.layout grid not supported for type ${type}`);
    if (raw.see_all !== undefined && typeof raw.see_all !== "boolean") errors.push(`${at}.see_all must be boolean`);
    const emptyBehavior = typeof raw.empty_behavior === "string" && EMPTY_BEHAVIORS.has(raw.empty_behavior) ? raw.empty_behavior : "hide";
    if (raw.empty_behavior !== undefined && !EMPTY_BEHAVIORS.has(String(raw.empty_behavior))) errors.push(`${at}.empty_behavior not supported`);
    if (raw.show_more !== undefined && typeof raw.show_more !== "boolean") errors.push(`${at}.show_more must be boolean`);
    if (raw.icon_style !== undefined && (typeof raw.icon_style !== "string" || !ICON_STYLES.has(raw.icon_style))) errors.push(`${at}.icon_style not supported`);
    let order: string[] | null = null;
    if (raw.order !== undefined) {
      if (!Array.isArray(raw.order) || raw.order.length > 24 || raw.order.some((v) => typeof v !== "string" || !SLUG.test(v))) {
        errors.push(`${at}.order must be up to 24 slug strings`);
      } else if (new Set(raw.order).size !== raw.order.length) {
        errors.push(`${at}.order must not contain duplicates`);
      } else order = raw.order as string[];
    }
    const card = normCard(raw.card, at);
    normSections.push({
      id: typeof id === "string" ? id : "",
      type: typeof type === "string" ? type : "",
      visible: raw.visible !== false,
      layout,
      see_all: raw.see_all !== false,
      empty_behavior: emptyBehavior,
      ...(typeof raw.title === "string" && raw.title ? { title: raw.title } : {}),
      ...(typeof raw.description === "string" && raw.description ? { description: raw.description } : {}),
      ...(raw.limit !== undefined ? { limit: raw.limit } : {}),
      ...(typeof raw.variant === "string" ? { variant: raw.variant } : {}),
      ...(raw.imageUrl ? { imageUrl: raw.imageUrl } : {}),
      ...(card ? { card } : {}),
      ...(raw.show_more !== undefined ? { show_more: raw.show_more === true } : {}),
      ...(typeof raw.icon_style === "string" && ICON_STYLES.has(raw.icon_style) ? { icon_style: raw.icon_style } : {}),
      ...(order ? { order } : {}),
    });
  });

  for (const k of Object.keys(announcement)) {
    if (!["visible", "message", "imageUrl", "textColor", "iconBgColor", "icon", "startAt", "endAt"].includes(k)) errors.push(`announcement: unknown field ${k}`);
  }
  if (announcement.visible !== undefined && typeof announcement.visible !== "boolean") errors.push("announcement.visible must be boolean");
  if (announcement.message !== undefined && (typeof announcement.message !== "string" || announcement.message.length > 200)) errors.push("announcement.message max 200 chars");
  if (announcement.imageUrl !== undefined && !validImageUrl(announcement.imageUrl)) errors.push("announcement.imageUrl invalid");
  // Appearance fields beyond the installed v8 renderer (native icon names,
  // text/icon-background colors) are validated + stored now so a future
  // approved app build can honor them; v8 safely ignores unknown fields.
  if (announcement.textColor !== undefined && (typeof announcement.textColor !== "string" || !HEX_COLOR.test(announcement.textColor))) errors.push("announcement.textColor must be #RRGGBB");
  if (announcement.iconBgColor !== undefined && (typeof announcement.iconBgColor !== "string" || !HEX_COLOR.test(announcement.iconBgColor))) errors.push("announcement.iconBgColor must be #RRGGBB");
  if (announcement.icon !== undefined && (typeof announcement.icon !== "string" || !ANNOUNCEMENT_ICONS.has(announcement.icon))) errors.push("announcement.icon not supported");
  const startAt = announcement.startAt;
  const endAt = announcement.endAt;
  if (startAt !== undefined && startAt !== null && (!Number.isInteger(startAt) || (startAt as number) < 0)) errors.push("announcement.startAt must be epoch ms or null");
  if (endAt !== undefined && endAt !== null && (!Number.isInteger(endAt) || (endAt as number) < 0)) errors.push("announcement.endAt must be epoch ms or null");
  if (typeof startAt === "number" && typeof endAt === "number" && endAt <= startAt) errors.push("announcement.endAt must be after startAt");
  const normAnnouncement: Record<string, unknown> = {
    visible: announcement.visible === true,
    message: typeof announcement.message === "string" ? announcement.message : "",
    imageUrl: validImageUrl(announcement.imageUrl) && announcement.imageUrl ? announcement.imageUrl : null,
  };
  if (typeof announcement.textColor === "string") normAnnouncement.textColor = announcement.textColor;
  if (typeof announcement.iconBgColor === "string") normAnnouncement.iconBgColor = announcement.iconBgColor;
  if (typeof announcement.icon === "string" && ANNOUNCEMENT_ICONS.has(announcement.icon)) normAnnouncement.icon = announcement.icon;
  if (typeof startAt === "number") normAnnouncement.startAt = startAt;
  if (typeof endAt === "number") normAnnouncement.endAt = endAt;

  const theme: Record<string, unknown> = { ...THEME_DEFAULTS };
  for (const [k, spec] of Object.entries(THEME_NUMBER_TOKENS)) theme[k] = spec.def;
  const typography: Record<string, number> = { section_title_sp: 17, card_title_sp: 15 };
  theme.brand_name = "FoodBuzz";
  if (input.theme !== undefined) {
    if (!isRecord(input.theme)) errors.push("theme must be an object");
    else {
      for (const [k, v] of Object.entries(input.theme)) {
        if ((THEME_COLOR_TOKENS as readonly string[]).includes(k)) {
          if (typeof v !== "string" || !HEX_COLOR.test(v)) errors.push(`theme.${k} must be #RRGGBB`);
          else theme[k] = v;
        } else if (k in THEME_NUMBER_TOKENS) {
          const spec = THEME_NUMBER_TOKENS[k];
          if (!Number.isInteger(v) || (v as number) < spec.min || (v as number) > spec.max) errors.push(`theme.${k} must be an integer ${spec.min}..${spec.max}`);
          else theme[k] = v;
        } else if (k === "brand_name") {
          if (typeof v !== "string" || !/^[A-Za-z0-9 .&'-]{1,24}$/.test(v.trim())) errors.push("theme.brand_name must be 1..24 letters/numbers/spaces");
          else theme[k] = v.trim();
        } else if (k === "typography") {
          if (!isRecord(v)) errors.push("theme.typography must be an object");
          else {
            const ranges: Record<string, { min: number; max: number }> = {
              section_title_sp: { min: 12, max: 24 },
              card_title_sp: { min: 12, max: 20 },
            };
            for (const [tk, tv] of Object.entries(v)) {
              const range = ranges[tk];
              if (!range) errors.push(`theme.typography: unknown token ${tk}`);
              else if (!Number.isInteger(tv) || (tv as number) < range.min || (tv as number) > range.max) errors.push(`theme.typography.${tk} must be an integer ${range.min}..${range.max}`);
              else typography[tk] = tv as number;
            }
          }
        } else errors.push(`unknown theme token: ${k}`);
      }
    }
  }
  theme.typography = typography;

  // Hybrid rider assignment settings (server-consumed; validated data only,
  // never executable). Defaults are safe: enabled, 30s acceptance window,
  // 25km max pickup distance, 3 offers per chain.
  const assignment: Record<string, unknown> = { enabled: true, timeoutSec: 30, maxDistanceKm: 25, maxRetries: 3 };
  if (input.assignment !== undefined) {
    if (!isRecord(input.assignment)) errors.push("assignment must be an object");
    else {
      for (const [k, v] of Object.entries(input.assignment)) {
        if (k === "enabled") {
          if (typeof v !== "boolean") errors.push("assignment.enabled must be boolean");
          else assignment.enabled = v;
        } else if (k === "timeoutSec") {
          if (!Number.isInteger(v) || (v as number) < 10 || (v as number) > 300) errors.push("assignment.timeoutSec must be an integer 10..300");
          else assignment.timeoutSec = v;
        } else if (k === "maxDistanceKm") {
          if (typeof v !== "number" || !Number.isFinite(v) || (v as number) < 1 || (v as number) > 100) errors.push("assignment.maxDistanceKm must be a number 1..100");
          else assignment.maxDistanceKm = v;
        } else if (k === "maxRetries") {
          if (!Number.isInteger(v) || (v as number) < 0 || (v as number) > 10) errors.push("assignment.maxRetries must be an integer 0..10");
          else assignment.maxRetries = v;
        } else errors.push(`unknown assignment field: ${k}`);
      }
    }
  }

  // Centralized delivery pricing (server-consumed; draft/publish/rollback
  // inherited). enabled=false keeps legacy zone fees for single-vendor
  // orders; multi-vendor parents always price through this engine.
  const deliveryPricing: Record<string, unknown> = {
    enabled: false,
    baseFeePoisha: 3000,
    perKmPoisha: 1200,
    restaurantPickupFeePoisha: 0,
    groceryPickupFeePoisha: 0,
    mixedPickupFeePoisha: 0,
    minFeePoisha: 3000,
    maxFeePoisha: null,
    multiVendorEnabled: true,
    restaurantMultiPickupEnabled: true,
    groceryMultiPickupEnabled: true,
    mixedOrdersEnabled: true,
  };
  if (input.deliveryPricing !== undefined) {
    if (!isRecord(input.deliveryPricing)) errors.push("deliveryPricing must be an object");
    else {
      for (const [k, v] of Object.entries(input.deliveryPricing)) {
        if (["enabled", "multiVendorEnabled", "restaurantMultiPickupEnabled", "groceryMultiPickupEnabled", "mixedOrdersEnabled"].includes(k)) {
          if (typeof v !== "boolean") errors.push(`deliveryPricing.${k} must be boolean`);
          else deliveryPricing[k] = v;
        } else if (k === "maxFeePoisha") {
          if (v !== null && (!Number.isInteger(v) || (v as number) < 0 || (v as number) > 1000000)) {
            errors.push("deliveryPricing.maxFeePoisha must be null or an integer 0..1000000");
          } else deliveryPricing.maxFeePoisha = v;
        } else if (["baseFeePoisha", "perKmPoisha", "restaurantPickupFeePoisha", "groceryPickupFeePoisha", "mixedPickupFeePoisha", "minFeePoisha"].includes(k)) {
          if (!Number.isInteger(v) || (v as number) < 0 || (v as number) > 1000000) {
            errors.push(`deliveryPricing.${k} must be an integer 0..1000000`);
          } else deliveryPricing[k] = v;
        } else errors.push(`unknown deliveryPricing field: ${k}`);
      }
      const maxF = deliveryPricing.maxFeePoisha as number | null;
      const minF = deliveryPricing.minFeePoisha as number;
      if (maxF != null && maxF < minF) errors.push("deliveryPricing.maxFeePoisha cannot be below minFeePoisha");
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
      assignment,
      deliveryPricing,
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
  const baseEtag = row?.etag ?? etagFor(env, version);
  const config = row ? (JSON.parse(row.config_json) as Record<string, unknown>) : structuredClone(DEFAULT_REMOTE_CONFIG);
  // Server-side announcement schedule (startAt/endAt epoch ms): outside the
  // window the announcement is served hidden, without mutating the stored
  // published config. The installed v8 app needs no schedule support. The
  // ETag gains a suffix while hidden so conditional requests flip correctly
  // at window boundaries instead of serving a stale 304.
  let etag = baseEtag;
  const homepage = config.homepage as Record<string, unknown> | undefined;
  const ann = homepage?.announcement as Record<string, unknown> | undefined;
  if (ann && ann.visible === true) {
    const now = Date.now();
    const startAt = typeof ann.startAt === "number" ? ann.startAt : null;
    const endAt = typeof ann.endAt === "number" ? ann.endAt : null;
    if ((startAt !== null && now < startAt) || (endAt !== null && now >= endAt)) {
      ann.visible = false;
      etag = `${baseEtag.slice(0, -1)}-sched-hidden"`;
    }
  }
  if ((c.req.header("If-None-Match") ?? "").trim() === etag) {
    return new Response(null, { status: 304, headers: { ETag: etag } });
  }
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
