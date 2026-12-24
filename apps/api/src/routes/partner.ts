import { Hono, type Context } from "hono";
import { partnerWallet } from "./partnerWallet";
import { reportWindow } from "../lib/reportWindow";
import type { Env, UserRow } from "../env";
import { requireUser } from "../lib/auth";
import { randomId, randomToken, sha256Hex } from "../lib/crypto";
import { canTransition, eventStatement } from "../lib/orderStatus";
import { serializeOrder, serializeOrders, recomputeParentStatus, recomputeParentTotals, restockOrderStock, singlePrepaidRefundStatements } from "./orders";
import { createNextOffer } from "../lib/assignment";
import { responseStatements } from "../lib/orderRouting";
import { creditEntryStatement, debitAmountForOrder, ensureWalletAccount } from "../lib/wallet";
import {
  clampPixabaySearch,
  mapPixabayHit,
  parseImageDimensions,
  type PixabayResultImage,
} from "../lib/pixabay";
import { pixabayCandidateUrls } from "../lib/images";
import { pushInBackground, sendPushToUser } from "../lib/push";
import { deliveryOtpFailure, verifyDeliveryOtp } from "../lib/deliveryOtp";
import { purgePublicCaches } from "../lib/cache";
import { busyBoostMinutes, busyRemainingMinutes, effectiveEtaMinutes, isBusy, parseBusyModeBody, prepTimeWithBusyBoost } from "../lib/busy";
import {
  activeSubscriptionId,
  deliveredEventKeyForOrder,
  deliveredEventStatement,
  earnSourceKeyForOrder,
  loyaltyEarnStatement,
  loyaltyPointsForDelivery,
  repairDeliveredSideEffects,
} from "../lib/loyalty";
import {
  IMAGE_TYPES,
  MAX_IMAGE_BYTES,
  decodeImageBlob,
  serializeBranding,
  storeImageBytes,
  updateRestaurantBranding,
} from "../services/profile";

interface RestaurantRow {
  id: string;
  owner_user_id: string | null;
  name: string;
  slug: string;
  description: string | null;
  image_url: string | null;
  address_text: string | null;
  delivery_mode: string;
  business_type?: string | null;
  commission_percent: number;
  is_open: number;
  is_active: number;
  rating_avg: number;
  rating_count: number;
  min_order_poisha: number;
  opens_at?: string | null;
  closes_at?: string | null;
  eta_minutes?: number | null;
  busy_until?: number | null;
  busy_boost_minutes?: number | null;
  logo_image_id?: string | null;
  cover_image_id?: string | null;
  gallery_image_ids?: string | null;
}

function originOf(c: Context<{ Bindings: Env }>): string {
  return new URL(c.req.url).origin;
}

const serializeRestaurant = (r: RestaurantRow, origin: string, now: number = Date.now()) => ({
  id: r.id,
  name: r.name,
  slug: r.slug,
  description: r.description,
  imageUrl: r.image_url,
  ...serializeBranding(r, origin),
  addressText: r.address_text,
  deliveryMode: r.delivery_mode,
  businessType: (r as { business_type?: string | null }).business_type === "grocery" ? "grocery" : "restaurant",
  commissionPercent: r.commission_percent,
  isOpen: r.is_open === 1,
  isActive: r.is_active === 1,
  ratingAvg: r.rating_avg,
  ratingCount: r.rating_count,
  minOrderPoisha: r.min_order_poisha,
  opensAt: r.opens_at ?? null,
  closesAt: r.closes_at ?? null,
  // Busy mode: etaMinutes is the customer-facing value (includes the rush
  // boost while busy); baseEtaMinutes is the stored eta_minutes untouched.
  etaMinutes: effectiveEtaMinutes(r, now),
  baseEtaMinutes: r.eta_minutes ?? null,
  isBusy: isBusy(r, now),
  busyUntil: isBusy(r, now) ? (r.busy_until ?? null) : null,
  busyBoostMinutes: busyBoostMinutes(r, now),
  busyRemainingMinutes: busyRemainingMinutes(r, now),
});

interface MenuItemRow {
  id: string;
  category_id: string | null;
  name: string;
  description: string | null;
  price_poisha: number;
  compare_at_poisha: number | null;
  image_url: string | null;
  is_veg: number;
  is_available: number;
  stock_status: string;
  unit?: string | null;
  stock_quantity?: number | null;
  is_hidden: number;
  prep_time_min: number | null;
  ingredients: string | null;
  dietary_info: string | null;
  is_featured: number;
  global_category_id?: string | null;
}

interface ModifierOptionIn { name: string; priceDeltaPoisha: number }
interface ModifierGroupIn { name: string; minSelect: number; maxSelect: number; options: ModifierOptionIn[] }

/** Validates a modifiers payload; returns normalized groups or an error code. */
function parseModifiersInput(raw: unknown): { groups: ModifierGroupIn[] } | { error: string } {
  if (raw === undefined || raw === null) return { groups: [] };
  if (!Array.isArray(raw) || raw.length > 10) return { error: "invalid_modifiers" };
  const groups: ModifierGroupIn[] = [];
  for (const g of raw as Array<Record<string, unknown>>) {
    const name = typeof g.name === "string" ? g.name.trim().slice(0, 60) : "";
    const minSelect = g.minSelect;
    const maxSelect = g.maxSelect;
    if (!name || typeof minSelect !== "number" || !Number.isInteger(minSelect) || minSelect < 0 || minSelect > 10) {
      return { error: "invalid_modifier_group" };
    }
    if (typeof maxSelect !== "number" || !Number.isInteger(maxSelect) || maxSelect < minSelect || maxSelect > 20) {
      return { error: "invalid_modifier_group" };
    }
    if (!Array.isArray(g.options) || g.options.length === 0 || g.options.length > 20) {
      return { error: "invalid_modifier_options" };
    }
    const options: ModifierOptionIn[] = [];
    for (const o of g.options as Array<Record<string, unknown>>) {
      const oname = typeof o.name === "string" ? o.name.trim().slice(0, 80) : "";
      const delta = o.priceDeltaPoisha;
      if (!oname || typeof delta !== "number" || !Number.isInteger(delta) || delta < -1000000 || delta > 10000000) {
        return { error: "invalid_modifier_options" };
      }
      options.push({ name: oname, priceDeltaPoisha: delta });
    }
    groups.push({ name, minSelect, maxSelect, options });
  }
  return { groups };
}

async function insertModifiers(db: D1Database, itemId: string, groups: ModifierGroupIn[]) {
  const stmts: D1PreparedStatement[] = [];
  groups.forEach((g, gi) => {
    const gid = randomId();
    stmts.push(
      db.prepare("INSERT INTO modifier_groups (id, menu_item_id, name, min_select, max_select, sort_order) VALUES (?, ?, ?, ?, ?, ?)")
        .bind(gid, itemId, g.name, g.minSelect, g.maxSelect, gi + 1),
    );
    g.options.forEach((o, oi) => {
      stmts.push(
        db.prepare("INSERT INTO modifier_options (id, group_id, name, price_delta_poisha, is_available) VALUES (?, ?, ?, ?, 1)")
          .bind(randomId(), gid, o.name, o.priceDeltaPoisha),
      );
      void oi;
    });
  });
  if (stmts.length) await db.batch(stmts);
}

async function loadItemModifiers(db: D1Database, itemIds: string[]) {
  const byItem = new Map<string, Array<Record<string, unknown>>>();
  if (!itemIds.length) return byItem;
  const placeholders = itemIds.map(() => "?").join(",");
  interface ModRow {
    group_id: string; menu_item_id: string; group_name: string; min_select: number; max_select: number;
    option_id: string | null; option_name: string | null; price_delta_poisha: number | null;
  }
  const rows = await db.prepare(
    `SELECT g.id AS group_id, g.menu_item_id, g.name AS group_name, g.min_select, g.max_select,
            o.id AS option_id, o.name AS option_name, o.price_delta_poisha
     FROM modifier_groups g
     LEFT JOIN modifier_options o ON o.group_id = g.id AND o.is_available = 1
     WHERE g.menu_item_id IN (${placeholders})
     ORDER BY g.sort_order, o.id`,
  ).bind(...itemIds).all<ModRow>();
  const grouped = new Map<string, Map<string, Record<string, unknown>>>();
  for (const row of rows.results ?? []) {
    let groups = grouped.get(row.menu_item_id);
    if (!groups) { groups = new Map(); grouped.set(row.menu_item_id, groups); }
    let group = groups.get(row.group_id);
    if (!group) {
      group = {
        id: row.group_id, name: row.group_name, minSelect: row.min_select, maxSelect: row.max_select,
        options: [] as Array<Record<string, unknown>>,
      };
      groups.set(row.group_id, group);
    }
    if (row.option_id) {
      (group.options as Array<Record<string, unknown>>).push({
        id: row.option_id, name: row.option_name ?? "", priceDeltaPoisha: row.price_delta_poisha ?? 0,
      });
    }
  }
  for (const [itemId, groups] of grouped) byItem.set(itemId, [...groups.values()]);
  return byItem;
}

function deriveStockStatus(qty: number): string {
  // Stored statuses are constrained to in_stock/out_of_stock by the schema
  // CHECK; "low stock" (qty 1..10) is derived at presentation from quantity.
  if (qty <= 0) return "out_of_stock";
  return "in_stock";
}

function serializeMenuItem(row: MenuItemRow, modifiers: Array<Record<string, unknown>> = []) {
  return {
    id: row.id,
    category_id: row.category_id,
    name: row.name,
    description: row.description,
    price_poisha: row.price_poisha,
    compare_at_poisha: row.compare_at_poisha ?? null,
    image_url: row.image_url,
    is_veg: row.is_veg === 1,
    is_available: row.is_available === 1,
    stock_status: row.stock_status ?? "in_stock",
    is_hidden: row.is_hidden === 1,
    prep_time_min: row.prep_time_min ?? null,
    ingredients: row.ingredients ?? null,
    dietary_info: row.dietary_info ?? null,
    is_featured: row.is_featured === 1,
    global_category_id: row.global_category_id ?? null,
    unit: row.unit ?? null,
    stockQuantity: row.stock_quantity ?? null,
    modifiers,
  };
}

const MENU_ITEM_SELECT =
  "id, category_id, global_category_id, name, description, price_poisha, compare_at_poisha, image_url, is_veg, is_available, stock_status, is_hidden, prep_time_min, ingredients, dietary_info, is_featured, unit, stock_quantity";

async function ownedRestaurant(
  db: D1Database,
  user: UserRow,
): Promise<RestaurantRow | null> {
  return db
    .prepare("SELECT * FROM restaurants WHERE owner_user_id = ? ORDER BY created_at LIMIT 1")
    .bind(user.id)
    .first<RestaurantRow>();
}

const app = new Hono<{ Bindings: Env }>();
app.route("/wallet",partnerWallet);

async function requirePartner(c: Context<{ Bindings: Env }>) {
  const user = await requireUser(c);
  if (!user) return { user: null, restaurant: null, status: 401 as const };
  const restaurant = await ownedRestaurant(c.env.DB, user);
  if (!restaurant) return { user, restaurant: null, status: 404 as const };
  return { user, restaurant, status: 200 as const };
}

app.get("/restaurant", async (c) => {
  const { user, restaurant, status } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, status);
  return c.json({ restaurant: serializeRestaurant(restaurant, originOf(c)) });
});

app.patch("/restaurant", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  // Business type is assigned at registration or by an admin — partners
  // cannot re-type their own business (would break order/cart separation).
  if (b.businessType !== undefined && b.businessType !== (restaurant.business_type === "grocery" ? "grocery" : "restaurant")) {
    return c.json({ error: "business_type_admin_only" }, 422);
  }
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (typeof b.isOpen === "boolean") { updates.push("is_open = ?"); values.push(b.isOpen ? 1 : 0); }
  if (typeof b.name === "string" && b.name.trim()) { updates.push("name = ?"); values.push(b.name.trim().slice(0, 120)); }
  if (typeof b.description === "string") { updates.push("description = ?"); values.push(b.description.slice(0, 500)); }
  // Address was already sent by the partner settings forms but silently
  // ignored here; accept it (existing column, additive — no behavior change
  // for clients that don't send it).
  if (typeof b.addressText === "string") { updates.push("address_text = ?"); values.push(b.addressText.trim().slice(0, 300)); }
  if (b.imageUrl !== undefined) {
    updates.push("image_url = ?");
    values.push(typeof b.imageUrl === "string" && b.imageUrl.trim() ? b.imageUrl.trim().slice(0, 2000) : null);
  }
  if (typeof b.minOrderPoisha === "number" && Number.isInteger(b.minOrderPoisha) && b.minOrderPoisha >= 0) {
    updates.push("min_order_poisha = ?"); values.push(b.minOrderPoisha);
  }
  if (b.etaMinutes !== undefined) {
    if (b.etaMinutes !== null && !(Number.isInteger(b.etaMinutes) && (b.etaMinutes as number) >= 5 && (b.etaMinutes as number) <= 240)) {
      return c.json({ error: "valid_eta_required" }, 422);
    }
    updates.push("eta_minutes = ?"); values.push(b.etaMinutes as number | null);
  }
  for (const [key, column] of [["opensAt", "opens_at"], ["closesAt", "closes_at"]] as const) {
    if (b[key] !== undefined) {
      const v = b[key];
      if (v !== null && !(typeof v === "string" && /^([01]\d|2[0-3]):[0-5]\d$/.test(v))) {
        return c.json({ error: "valid_opening_hours_required" }, 422);
      }
      updates.push(`${column} = ?`); values.push(v as string | null);
    }
  }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  updates.push("updated_at = ?");
  values.push(Date.now(), restaurant.id);
  await c.env.DB.prepare(`UPDATE restaurants SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  await purgePublicCaches(c);
  const updated = await c.env.DB.prepare("SELECT * FROM restaurants WHERE id = ?").bind(restaurant.id).first<RestaurantRow>();
  return c.json({ restaurant: updated ? serializeRestaurant(updated, originOf(c)) : null });
});

// ── Busy mode (rush-hour +15 min prep boost, timed auto-resume) ───────────
// POST /busy {durationMinutes?: 5..240 (default 60), boostMinutes?: 1..60
// (default 15)} enables busy until now+duration; {enabled:false} clears it.
// DELETE /busy clears it. Expiry needs no write-back: reads compare
// busy_until > now, so the restaurant resumes automatically.
async function applyBusy(c: Context<{ Bindings: Env }>, restaurantId: string, parsed: { clear: true } | { durationMinutes: number; boostMinutes: number }) {
  const now = Date.now();
  if ("clear" in parsed) {
    await c.env.DB.prepare("UPDATE restaurants SET busy_until = NULL, updated_at = ? WHERE id = ?").bind(now, restaurantId).run();
  } else {
    await c.env.DB.prepare("UPDATE restaurants SET busy_until = ?, busy_boost_minutes = ?, updated_at = ? WHERE id = ?")
      .bind(now + parsed.durationMinutes * 60_000, parsed.boostMinutes, now, restaurantId).run();
  }
  await purgePublicCaches(c);
  const updated = await c.env.DB.prepare("SELECT * FROM restaurants WHERE id = ?").bind(restaurantId).first<RestaurantRow>();
  return { restaurant: updated ? serializeRestaurant(updated, originOf(c), now) : null };
}

app.post("/busy", async (c) => {
  const { user, restaurant, status } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const parsed = parseBusyModeBody(body);
  if ("error" in parsed) return c.json({ error: parsed.error }, 422);
  const out = await applyBusy(c, restaurant.id, parsed);
  return c.json({ restaurant: out?.restaurant ?? null, busy: { isBusy: out?.restaurant?.isBusy ?? false, until: out?.restaurant?.busyUntil ?? null, boostMinutes: out?.restaurant?.busyBoostMinutes ?? 0 } });
});

app.delete("/busy", async (c) => {
  const { user, restaurant, status } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, status);
  const out = await applyBusy(c, restaurant.id, { clear: true });
  return c.json({ restaurant: out?.restaurant ?? null, busy: { isBusy: false, until: null, boostMinutes: 0 } });
});

app.patch("/restaurant/branding", async (c) => {
  const { user, restaurant, status } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, status);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const res = await updateRestaurantBranding(c.env.DB, user, restaurant.id, body);
  if (!res.ok) return c.json({ error: res.error }, res.status as 400 | 403 | 404 | 422);
  const updated = await c.env.DB.prepare("SELECT * FROM restaurants WHERE id = ?").bind(restaurant.id).first<RestaurantRow>();
  return c.json({ restaurant: updated ? serializeRestaurant(updated, originOf(c)) : null });
});

app.get("/menu", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const categories = await c.env.DB.prepare(
    "SELECT id, name, image_url, is_hidden, sort_order FROM categories WHERE restaurant_id = ? ORDER BY sort_order, name",
  ).bind(restaurant.id).all();
  const items = await c.env.DB.prepare(
    `SELECT ${MENU_ITEM_SELECT} FROM menu_items WHERE restaurant_id = ? ORDER BY sort_order, name`,
  ).bind(restaurant.id).all<MenuItemRow>();
  const rows = (items.results ?? []) as MenuItemRow[];
  const mods = await loadItemModifiers(c.env.DB, rows.map((r) => r.id));
  const globalCats = await c.env.DB.prepare(
    "SELECT id, name, description, image_url, sort_order FROM global_categories WHERE is_active = 1 ORDER BY sort_order, name",
  ).all<Record<string, unknown>>();
  return c.json({
    categories: (categories.results ?? []).map((cat) => ({
      id: cat.id,
      name: cat.name,
      imageUrl: cat.image_url ?? null,
      isHidden: cat.is_hidden === 1,
      sortOrder: cat.sort_order,
    })),
    globalCategories: (globalCats.results ?? []).map((g) => ({
      id: g.id, name: g.name, description: g.description ?? null, imageUrl: g.image_url ?? null, sortOrder: g.sort_order,
    })),
    items: rows.map((r) => serializeMenuItem(r, mods.get(r.id) ?? [])),
  });
});

app.post("/categories", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const body = await c.req.json().catch(() => ({}));
  const name = typeof (body as Record<string, unknown>).name === "string"
    ? ((body as Record<string, unknown>).name as string).trim().slice(0, 80)
    : "";
  if (!name) return c.json({ error: "category_name_required" }, 400);
  const imageUrl = typeof (body as Record<string, unknown>).imageUrl === "string"
    ? ((body as Record<string, unknown>).imageUrl as string).trim().slice(0, 2000) || null
    : null;
  const id = randomId();
  await c.env.DB.prepare("INSERT INTO categories (id, restaurant_id, name, image_url, is_hidden, sort_order) VALUES (?, ?, ?, ?, 0, 0)")
    .bind(id, restaurant.id, name, imageUrl)
    .run();
  return c.json({ category: { id, name, imageUrl, isHidden: false } }, 201);
});

app.patch("/categories/:id", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (typeof body.name === "string") {
    const name = body.name.trim().slice(0, 80);
    if (!name) return c.json({ error: "category_name_required" }, 400);
    updates.push("name = ?"); values.push(name);
  }
  if (body.imageUrl !== undefined) {
    updates.push("image_url = ?");
    values.push(typeof body.imageUrl === "string" && body.imageUrl.trim() ? body.imageUrl.trim().slice(0, 2000) : null);
  }
  if (typeof body.isHidden === "boolean") {
    updates.push("is_hidden = ?"); values.push(body.isHidden ? 1 : 0);
  }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  const res = await c.env.DB.prepare(
    `UPDATE categories SET ${updates.join(", ")} WHERE id = ? AND restaurant_id = ?`,
  ).bind(...values, c.req.param("id"), restaurant.id)
    .run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "category_not_found" }, 404);
  return c.json({ ok: true });
});

app.delete("/categories/:id", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const catId = c.req.param("id");
  const owned = await c.env.DB.prepare("SELECT id FROM categories WHERE id = ? AND restaurant_id = ?")
    .bind(catId, restaurant.id)
    .first<{ id: string }>();
  if (!owned) return c.json({ error: "category_not_found" }, 404);
  const count = await c.env.DB.prepare("SELECT COUNT(*) AS n FROM menu_items WHERE category_id = ?")
    .bind(catId)
    .first<{ n: number }>();
  if ((count?.n ?? 0) > 0) return c.json({ error: "category_not_empty" }, 409);
  await c.env.DB.prepare("DELETE FROM categories WHERE id = ?").bind(catId).run();
  return c.json({ ok: true });
});

app.post("/menu-items", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const name = typeof b.name === "string" ? b.name.trim().slice(0, 160) : "";
  const pricePoisha = b.pricePoisha;
  if (!name || typeof pricePoisha !== "number" || !Number.isInteger(pricePoisha) || pricePoisha <= 0) {
    return c.json({ error: "valid_name_and_price_required" }, 400);
  }
  const compareAtPoisha =
    typeof b.compareAtPoisha === "number" && Number.isInteger(b.compareAtPoisha) && b.compareAtPoisha > pricePoisha
      ? b.compareAtPoisha
      : null;
  let globalCategoryId: string | null = null;
  if (typeof b.globalCategoryId === "string" && b.globalCategoryId) {
    const gc = await c.env.DB.prepare("SELECT id, is_active FROM global_categories WHERE id = ?")
      .bind(b.globalCategoryId)
      .first<{ id: string; is_active: number }>();
    if (!gc) return c.json({ error: "global_category_not_found" }, 422);
    if (gc.is_active !== 1) return c.json({ error: "global_category_inactive" }, 422);
    if (typeof b.categoryId === "string" && b.categoryId) {
      return c.json({ error: "ambiguous_category_assignment" }, 422);
    }
    globalCategoryId = gc.id;
  }
  let categoryId: string | null = null;
  if (typeof b.categoryId === "string" && b.categoryId) {
    const cat = await c.env.DB.prepare("SELECT id FROM categories WHERE id = ? AND restaurant_id = ?")
      .bind(b.categoryId, restaurant.id)
      .first<{ id: string }>();
    if (!cat) return c.json({ error: "category_not_found" }, 422);
    categoryId = cat.id;
  }
  const parsedMods = parseModifiersInput(b.modifiers);
  if ("error" in parsedMods) return c.json({ error: parsedMods.error }, 422);
  const unit = typeof b.unit === "string" && b.unit.trim() ? b.unit.trim().slice(0, 24) : null;
  let stockQuantity: number | null = null;
  if (b.stockQuantity !== undefined && b.stockQuantity !== null) {
    if (typeof b.stockQuantity !== "number" || !Number.isFinite(b.stockQuantity) || b.stockQuantity < 0 || b.stockQuantity > 1e9) {
      return c.json({ error: "invalid_stock_quantity" }, 400);
    }
    stockQuantity = b.stockQuantity;
  }
  const stockStatus = stockQuantity != null
    ? deriveStockStatus(stockQuantity)
    : b.stockStatus === "out_of_stock" ? "out_of_stock" : "in_stock";
  const now = Date.now();
  const id = randomId();
  await c.env.DB.prepare(
    `INSERT INTO menu_items (id, restaurant_id, category_id, global_category_id, name, description, price_poisha, compare_at_poisha, image_url, is_veg, is_available, stock_status, is_hidden, prep_time_min, ingredients, dietary_info, is_featured, unit, stock_quantity, sort_order, created_at, updated_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)`,
  )
    .bind(
      id, restaurant.id, categoryId, globalCategoryId, name,
      typeof b.description === "string" ? b.description.slice(0, 500) : null,
      pricePoisha, compareAtPoisha,
      typeof b.imageUrl === "string" && b.imageUrl.trim() ? b.imageUrl.trim().slice(0, 2000) : null,
      b.isVeg === true ? 1 : 0,
      b.isAvailable === false ? 0 : 1,
      stockStatus,
      b.isHidden === true ? 1 : 0,
      typeof b.prepTimeMin === "number" && Number.isInteger(b.prepTimeMin) && b.prepTimeMin > 0 ? b.prepTimeMin : null,
      typeof b.ingredients === "string" && b.ingredients.trim() ? b.ingredients.trim().slice(0, 1000) : null,
      typeof b.dietaryInfo === "string" && b.dietaryInfo.trim() ? b.dietaryInfo.trim().slice(0, 500) : null,
      b.isFeatured === true ? 1 : 0,
      unit, stockQuantity,
      now, now,
    )
    .run();
  await insertModifiers(c.env.DB, id, parsedMods.groups);
  const row = await c.env.DB.prepare(`SELECT ${MENU_ITEM_SELECT} FROM menu_items WHERE id = ?`)
    .bind(id).first<MenuItemRow>();
  return c.json({ item: row ? serializeMenuItem(row, parsedMods.groups as unknown as Array<Record<string, unknown>>) : null }, 201);
});

app.patch("/menu-items/:id", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const itemId = c.req.param("id");
  const owned = await c.env.DB.prepare("SELECT id FROM menu_items WHERE id = ? AND restaurant_id = ?")
    .bind(itemId, restaurant.id)
    .first<{ id: string }>();
  if (!owned) return c.json({ error: "item_not_found" }, 404);

  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (typeof b.name === "string" && b.name.trim()) { updates.push("name = ?"); values.push(b.name.trim().slice(0, 160)); }
  if (typeof b.description === "string") { updates.push("description = ?"); values.push(b.description.slice(0, 500)); }
  if (typeof b.pricePoisha === "number" && Number.isInteger(b.pricePoisha) && b.pricePoisha > 0) {
    updates.push("price_poisha = ?"); values.push(b.pricePoisha);
  }
  if (typeof b.isAvailable === "boolean") { updates.push("is_available = ?"); values.push(b.isAvailable ? 1 : 0); }
  if (typeof b.isVeg === "boolean") { updates.push("is_veg = ?"); values.push(b.isVeg ? 1 : 0); }
  if (typeof b.imageUrl === "string" || b.imageUrl === null) { updates.push("image_url = ?"); values.push(b.imageUrl as string | null); }
  if (b.compareAtPoisha !== undefined) {
    updates.push("compare_at_poisha = ?");
    values.push(
      typeof b.compareAtPoisha === "number" && Number.isInteger(b.compareAtPoisha) && b.compareAtPoisha > 0
        ? (b.compareAtPoisha as number)
        : null,
    );
  }
  if ((b.stockStatus === "in_stock" || b.stockStatus === "out_of_stock") && b.stockQuantity === undefined) { updates.push("stock_status = ?"); values.push(b.stockStatus); }
  if (b.unit !== undefined) {
    updates.push("unit = ?");
    values.push(typeof b.unit === "string" && b.unit.trim() ? b.unit.trim().slice(0, 24) : null);
  }
  if (b.stockQuantity !== undefined) {
    if (b.stockQuantity === null) {
      updates.push("stock_quantity = ?"); values.push(null);
    } else if (typeof b.stockQuantity === "number" && Number.isFinite(b.stockQuantity) && b.stockQuantity >= 0 && b.stockQuantity <= 1e9) {
      updates.push("stock_quantity = ?"); values.push(b.stockQuantity);
      updates.push("stock_status = ?"); values.push(deriveStockStatus(b.stockQuantity));
    } else {
      return c.json({ error: "invalid_stock_quantity" }, 400);
    }
  }
  if (typeof b.isHidden === "boolean") { updates.push("is_hidden = ?"); values.push(b.isHidden ? 1 : 0); }
  if (b.prepTimeMin !== undefined) {
    updates.push("prep_time_min = ?");
    values.push(typeof b.prepTimeMin === "number" && Number.isInteger(b.prepTimeMin) && b.prepTimeMin > 0 ? b.prepTimeMin : null);
  }
  if (b.ingredients !== undefined) { updates.push("ingredients = ?"); values.push(typeof b.ingredients === "string" && b.ingredients.trim() ? b.ingredients.trim().slice(0, 1000) : null); }
  if (b.dietaryInfo !== undefined) { updates.push("dietary_info = ?"); values.push(typeof b.dietaryInfo === "string" && b.dietaryInfo.trim() ? b.dietaryInfo.trim().slice(0, 500) : null); }
  if (typeof b.isFeatured === "boolean") { updates.push("is_featured = ?"); values.push(b.isFeatured ? 1 : 0); }
  if (b.globalCategoryId !== undefined) {
    if (b.categoryId !== undefined) return c.json({ error: "ambiguous_category_assignment" }, 422);
    if (b.globalCategoryId === null) {
      updates.push("global_category_id = ?"); values.push(null);
    } else if (typeof b.globalCategoryId === "string") {
      const gc = await c.env.DB.prepare("SELECT id, is_active FROM global_categories WHERE id = ?")
        .bind(b.globalCategoryId)
        .first<{ id: string; is_active: number }>();
      if (!gc) return c.json({ error: "global_category_not_found" }, 422);
      if (gc.is_active !== 1) return c.json({ error: "global_category_inactive" }, 422);
      updates.push("global_category_id = ?"); values.push(gc.id);
    } else {
      return c.json({ error: "valid_global_category_required" }, 422);
    }
  }
  if (b.categoryId !== undefined) {
    if (b.categoryId === null || b.categoryId === "") {
      updates.push("category_id = ?"); values.push(null);
    } else if (typeof b.categoryId === "string") {
      const cat = await c.env.DB.prepare("SELECT id FROM categories WHERE id = ? AND restaurant_id = ?")
        .bind(b.categoryId, restaurant.id)
        .first<{ id: string }>();
      if (!cat) return c.json({ error: "category_not_found" }, 422);
      updates.push("category_id = ?"); values.push(cat.id);
    }
  }
  const parsedMods = b.modifiers !== undefined ? parseModifiersInput(b.modifiers) : null;
  if (parsedMods && "error" in parsedMods) return c.json({ error: parsedMods.error }, 422);
  if (updates.length === 0 && !parsedMods) return c.json({ error: "nothing_to_update" }, 400);
  if (updates.length) {
    updates.push("updated_at = ?");
    values.push(Date.now(), itemId);
    await c.env.DB.prepare(`UPDATE menu_items SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  }
  if (parsedMods && "groups" in parsedMods) {
    await c.env.DB.batch([
      c.env.DB.prepare("DELETE FROM modifier_options WHERE group_id IN (SELECT id FROM modifier_groups WHERE menu_item_id = ?)")
        .bind(itemId),
      c.env.DB.prepare("DELETE FROM modifier_groups WHERE menu_item_id = ?").bind(itemId),
    ]);
    await insertModifiers(c.env.DB, itemId, parsedMods.groups);
  }
  const row = await c.env.DB.prepare(`SELECT ${MENU_ITEM_SELECT} FROM menu_items WHERE id = ?`)
    .bind(itemId).first<MenuItemRow>();
  const mods = await loadItemModifiers(c.env.DB, [itemId]);
  return c.json({ ok: true, item: row ? serializeMenuItem(row, mods.get(itemId) ?? []) : null });
});

// Delete a menu item (and its modifiers + any cart copies of it).
app.delete("/menu-items/:id", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const itemId = c.req.param("id");
  const owned = await c.env.DB.prepare("SELECT id FROM menu_items WHERE id = ? AND restaurant_id = ?")
    .bind(itemId, restaurant.id)
    .first<{ id: string }>();
  if (!owned) return c.json({ error: "item_not_found" }, 404);
  // Items referenced by past orders keep their order history: archive
  // (hide + unavailable) instead of hard-deleting past the FK constraint.
  const ordered = await c.env.DB.prepare("SELECT COUNT(*) AS n FROM order_items WHERE menu_item_id = ?")
    .bind(itemId)
    .first<{ n: number }>();
  if ((ordered?.n ?? 0) > 0) {
    await c.env.DB.batch([
      c.env.DB.prepare("DELETE FROM cart_items WHERE menu_item_id = ?").bind(itemId),
      c.env.DB.prepare("UPDATE menu_items SET is_hidden = 1, is_available = 0, updated_at = ? WHERE id = ?")
        .bind(Date.now(), itemId),
    ]);
    return c.json({ ok: true, archived: true });
  }
  await c.env.DB.batch([
    c.env.DB.prepare("DELETE FROM modifier_options WHERE group_id IN (SELECT id FROM modifier_groups WHERE menu_item_id = ?)")
      .bind(itemId),
    c.env.DB.prepare("DELETE FROM modifier_groups WHERE menu_item_id = ?").bind(itemId),
    c.env.DB.prepare("DELETE FROM cart_items WHERE menu_item_id = ?").bind(itemId),
    c.env.DB.prepare("DELETE FROM menu_items WHERE id = ?").bind(itemId),
  ]);
  return c.json({ ok: true });
});

// Duplicate a menu item (including its modifier groups/options).
app.post("/menu-items/:id/duplicate", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const itemId = c.req.param("id");
  const src = await c.env.DB.prepare("SELECT * FROM menu_items WHERE id = ? AND restaurant_id = ?")
    .bind(itemId, restaurant.id)
    .first<MenuItemRow & { restaurant_id: string }>();
  if (!src) return c.json({ error: "item_not_found" }, 404);
  const now = Date.now();
  const newId = randomId();
  await c.env.DB.prepare(
    `INSERT INTO menu_items (id, restaurant_id, category_id, global_category_id, name, description, price_poisha, compare_at_poisha, image_url, is_veg, is_available, stock_status, is_hidden, prep_time_min, ingredients, dietary_info, is_featured, unit, stock_quantity, sort_order, created_at, updated_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?)`,
  ).bind(
    newId, restaurant.id, src.category_id, src.global_category_id ?? null, `${src.name} (copy)`.slice(0, 160), src.description,
    src.price_poisha, src.compare_at_poisha ?? null, src.image_url, src.is_veg, src.is_available,
    src.stock_status ?? "in_stock", src.is_hidden ?? 0, src.prep_time_min ?? null,
    src.ingredients ?? null, src.dietary_info ?? null, src.is_featured ?? 0, src.unit ?? null, src.stock_quantity ?? null, now, now,
  ).run();
  const mods = await loadItemModifiers(c.env.DB, [itemId]);
  const groups = (mods.get(itemId) ?? []).map((g) => ({
    name: String(g.name),
    minSelect: Number(g.minSelect),
    maxSelect: Number(g.maxSelect),
    options: (g.options as Array<Record<string, unknown>>).map((o) => ({
      name: String(o.name),
      priceDeltaPoisha: Number(o.priceDeltaPoisha),
    })),
  }));
  await insertModifiers(c.env.DB, newId, groups);
  const row = await c.env.DB.prepare(`SELECT ${MENU_ITEM_SELECT} FROM menu_items WHERE id = ?`)
    .bind(newId).first<MenuItemRow>();
  return c.json({ item: row ? serializeMenuItem(row, groups as unknown as Array<Record<string, unknown>>) : null }, 201);
});

app.get("/orders", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const filter = c.req.query("filter") ?? "active";
  const where =
    filter === "all"
      ? "1 = 1"
      : filter === "history"
        ? "status IN ('delivered','cancelled','rejected')"
        : filter === "new"
          ? "status = 'placed'"
          : "status NOT IN ('delivered','cancelled','rejected')";
  const rows = await c.env.DB.prepare(
    `SELECT id FROM orders WHERE restaurant_id = ? AND ${where} ORDER BY placed_at DESC LIMIT 100`,
  ).bind(restaurant.id).all<{ id: string }>();
  const orders = await serializeOrders(c.env.DB, (rows.results ?? []).map((r) => r.id));
  return c.json({ items: orders });
});

const ACTION_TO_STATUS: Record<string, string> = {
  accept: "accepted",
  reject: "rejected",
  preparing: "preparing",
  ready: "ready",
  handover: "picked_up",
  "on-the-way": "on_the_way",
  delivered: "delivered",
};

app.post("/orders/:id/transition", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const orderId = c.req.param("id");
  const order = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ? AND restaurant_id = ?")
    .bind(orderId, restaurant.id)
    .first<Record<string, unknown>>();
  if (!order) return c.json({ error: "order_not_found" }, 404);

  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const action = typeof b.action === "string" ? b.action : "";
  const now = Date.now();

  // Assigning the restaurant's OWN rider doesn't change status — it enables handover + tracking link.
  if (action === "assign-rider") {
    if (order.delivery_type !== "restaurant") return c.json({ error: "platform_delivery_order" }, 409);
    const riderName = typeof b.riderName === "string" ? b.riderName.trim().slice(0, 80) : "";
    const riderPhone = typeof b.riderPhone === "string" ? b.riderPhone.trim().slice(0, 20) : "";
    if (!riderName || !riderPhone) return c.json({ error: "rider_name_and_phone_required" }, 400);
    await c.env.DB.batch([
      c.env.DB.prepare("UPDATE orders SET restaurant_rider_name = ?, restaurant_rider_phone = ?, updated_at = ? WHERE id = ?")
        .bind(riderName, riderPhone, now, orderId),
      eventStatement(c.env.DB, orderId, String(order.status), `Restaurant rider assigned: ${riderName}`, "restaurant", user.id, now),
    ]);
    return c.json({ order: await serializeOrder(c.env.DB, orderId) });
  }

  const toStatus = ACTION_TO_STATUS[action];
  if (!toStatus) return c.json({ error: "invalid_action" }, 400);

  // Prepaid (bKash/Nagad) orders must be verified paid before the kitchen accepts.
  if (action === "accept" && order.payment_method !== "cod" && order.payment_status !== "paid") {
    return c.json({ error: "payment_not_verified" }, 409);
  }
  // Platform-delivery orders move only through the assigned rider after
  // "ready": partners must not forge pickup/delivery progression via
  // direct API calls. Restaurant-delivery orders keep the full partner
  // lifecycle (own rider handover → on-the-way → delivered) below.
  // See docs/partner-delivery-authorization.md.
  if (
    (action === "handover" || action === "on-the-way" || action === "delivered") &&
    order.delivery_type === "platform"
  ) {
    return c.json({ error: "platform_delivery_use_rider_app" }, 409);
  }
  if (action === "handover" && !order.restaurant_rider_name) {
    return c.json({ error: "assign_rider_first" }, 422);
  }
  const fromStatus = String(order.status);
  // Idempotent replay: already at target (duplicate tap/retry/concurrent
  // twin) — return current state without a second event or push.
  if (fromStatus === toStatus) {
    if (toStatus === "delivered" && !order.parent_order_id) {
      // Repair earn/COD side effects possibly lost to a crash after the
      // status claim committed (AI1 H4); idempotent, best-effort here.
      await repairDeliveredSideEffects(c.env.DB, "order", {
        id: orderId,
        user_id: String(order.user_id ?? ""),
        total_poisha: Number(order.total_poisha ?? 0),
        status: fromStatus,
        payment_method: String(order.payment_method ?? ""),
        tender_type: (order.tender_type as string | null) ?? null,
        payment_status: String(order.payment_status ?? ""),
        delivered_at: (order.delivered_at as number | null) ?? null,
        loyalty_points_earned: (order.loyalty_points_earned as number | null) ?? null,
        delivered_actor_type: (order.delivered_actor_type as string | null) ?? null,
        delivered_actor_id: (order.delivered_actor_id as string | null) ?? null,
      }, now).catch(() => undefined);
    }
    return c.json({ order: await serializeOrder(c.env.DB, orderId) });
  }
  // Shared preparation (Phase 4): if the assigned rider already advanced
  // the order to preparing, restaurant acceptance is an acknowledgment
  // no-op — never regress to accepted and never duplicate the event.
  // The prepaid gate above has already been enforced for `accept`.
  if (action === "accept" && fromStatus === "preparing") {
    return c.json({ order: await serializeOrder(c.env.DB, orderId) });
  }
  if (!canTransition(fromStatus, toStatus)) {
    return c.json({ error: "invalid_status_transition", from: fromStatus, to: toStatus }, 409);
  }
  if (action === "delivered") {
    const otpFail = deliveryOtpFailure(await verifyDeliveryOtp(
      c.env.DB,
      order.parent_order_id ? "parent_orders" : "orders",
      order.parent_order_id ? String(order.parent_order_id) : orderId,
      b.deliveryOtp ?? b.otp,
    ));
    if (otpFail) return c.json(otpFail.body, otpFail.status);
  }
  // Persist the delivery-time points snapshot with the delivered claim. A
  // later repair must not recalculate with a subscription changed since then.
  const deliveryPoints = action === "delivered" && !order.parent_order_id
    ? await loyaltyPointsForDelivery(c.env.DB, {
        userId: String(order.user_id),
        totalPoisha: Number(order.total_poisha ?? 0),
        now,
      })
    : null;
  // Atomic claim: conditional update on the validated from-status, so a
  // simultaneous rider/partner transition cannot be overwritten by a stale
  // one. Delivery intent and its exact points snapshot commit with the claim.
  const claimStatement = action === "delivered"
    ? c.env.DB.prepare(
        `UPDATE orders SET status = ?, updated_at = ?, delivered_at = ?, loyalty_points_earned = ?,
           delivered_actor_type = 'restaurant', delivered_actor_id = ? WHERE id = ? AND status = ?`,
      ).bind(toStatus, now, now, deliveryPoints, user.id, orderId, fromStatus)
    : c.env.DB.prepare("UPDATE orders SET status = ?, updated_at = ? WHERE id = ? AND status = ?")
        .bind(toStatus, now, orderId, fromStatus);
  const claim = await claimStatement.run();
  if ((claim.meta?.changes ?? 0) === 0) {
    const fresh = await c.env.DB.prepare("SELECT * FROM orders WHERE id = ?")
      .bind(orderId).first<Record<string, unknown>>();
    if (fresh?.status === toStatus) {
      if (toStatus === "delivered" && !fresh.parent_order_id) {
        await repairDeliveredSideEffects(c.env.DB, "order", {
          id: orderId,
          user_id: String(fresh.user_id ?? ""),
          total_poisha: Number(fresh.total_poisha ?? 0),
          status: String(fresh.status),
          payment_method: String(fresh.payment_method ?? ""),
          tender_type: (fresh.tender_type as string | null) ?? null,
          payment_status: String(fresh.payment_status ?? ""),
          delivered_at: (fresh.delivered_at as number | null) ?? null,
          loyalty_points_earned: (fresh.loyalty_points_earned as number | null) ?? null,
          delivered_actor_type: (fresh.delivered_actor_type as string | null) ?? null,
          delivered_actor_id: (fresh.delivered_actor_id as string | null) ?? null,
        }, now).catch(() => undefined);
      }
      return c.json({ order: await serializeOrder(c.env.DB, orderId) });
    }
    return c.json({ error: "invalid_status_transition", from: fresh?.status ?? fromStatus, to: toStatus }, 409);
  }

  const notes: Record<string, string | null> = {
    accept: "Restaurant accepted the order",
    reject: typeof b.reason === "string" ? b.reason.slice(0, 200) : "Rejected by restaurant",
    preparing: "Preparing your food",
    ready: "Ready for pickup",
    handover: `Handed to restaurant rider ${String(order.restaurant_rider_name ?? "")}`.trim(),
    "on-the-way": "On the way",
    delivered: "Delivered",
  };

  const statements: D1PreparedStatement[] = [
    action === "delivered" && !order.parent_order_id
      ? deliveredEventStatement(c.env.DB, {
          eventKey: deliveredEventKeyForOrder(orderId),
          orderId,
          actorType: "restaurant",
          actorId: user.id,
          now,
        })
      : eventStatement(c.env.DB, orderId, toStatus, notes[action] ?? null, "restaurant", user.id, now),
  ];
  if (action === "accept" && typeof b.prepTimeMin === "number") {
    // Busy mode: the rush-hour boost is applied server-side, so every
    // client (dashboard, Android partner app) gets it without changes.
    // Idempotent accept replays return above and never re-apply it.
    statements.push(
      c.env.DB.prepare("UPDATE orders SET prep_time_min = ? WHERE id = ?").bind(prepTimeWithBusyBoost(b.prepTimeMin, restaurant, now), orderId),
    );
  }
  // COD cash is collected by the restaurant's own rider at the door:
  // settle in the same batch as the delivered transition so status and
  // payment can never diverge (mirrors the rider deliver path; platform
  // orders cannot reach this action any more — see guard above).
  if (action === "delivered" && ((order.tender_type as string | null) ?? order.payment_method) === "cod" && order.payment_status === "cod_due") {
    statements.push(
      c.env.DB.prepare("UPDATE orders SET payment_status = 'paid', updated_at = ? WHERE id = ?").bind(now, orderId),
    );
  }
  // Loyalty: exactly-once earn on restaurant-delivered orders (multiplier applied).
  // Parent subs earn via the parent rider delivery, never per sub-order here.
  if (action === "delivered" && !order.parent_order_id && deliveryPoints != null) {
    const earnStmt = loyaltyEarnStatement(c.env.DB, {
      userId: String(order.user_id),
      points: deliveryPoints,
      sourceKey: earnSourceKeyForOrder(orderId),
      orderId,
      subscriptionId: await activeSubscriptionId(c.env.DB, String(order.user_id), now),
      now,
    });
    if (earnStmt) statements.push(earnStmt);
  }
  if (action === "reject" && !order.parent_order_id) {
    // Prepaid single: verified payment on an order that will not be
    // fulfilled becomes a wallet refund obligation (flagged atomically
    // with the rejection; credited at admin refund-complete).
    const flag = await singlePrepaidRefundStatements(c.env.DB, {
      id: orderId,
      payment_method: String(order.payment_method),
      tender_type: (order.tender_type as string | null) ?? null,
      payment_status: String(order.payment_status),
      status: String(order.status),
    }, now);
    statements.push(...flag.statements);
  }
  if (action === "reject" && (order.tender_type ?? order.payment_method) === "wallet" && !order.parent_order_id) {
    // Single-order wallet reversal (parent subs settle via the
    // recomputeParentTotals wallet hook in orders.ts).
    const debitAmt = await debitAmountForOrder(c.env.DB, orderId);
    if (debitAmt > 0) {
      await ensureWalletAccount(c.env.DB, String(order.user_id));
      statements.push(creditEntryStatement(c.env.DB, String(order.user_id), {
        kind: "reversal", amountPoisha: debitAmt,
        sourceKey: `wallet-reversal:order:${orderId}`, orderId,
      }));
      statements.push(
        c.env.DB.prepare("UPDATE orders SET payment_status = 'refunded', updated_at = ? WHERE id = ?").bind(now, orderId),
      );
    }
  }
  if (action === "accept" || action === "reject") {
    statements.push(...responseStatements(c.env.DB, orderId, user.id, action, now));
  }
  await c.env.DB.batch(statements);
  if (action === "reject") {
    // Rejected orders return reserved stock to the shelves.
    await restockOrderStock(c.env.DB, orderId).catch(() => undefined);
  }
  if (order.parent_order_id) {
    await recomputeParentStatus(c.env.DB, String(order.parent_order_id)).catch(() => undefined);
    if (action === "reject") {
      await recomputeParentTotals(c.env.DB, String(order.parent_order_id)).catch(() => undefined);
    }
  }
  pushInBackground(
    c,
    sendPushToUser(
      c.env.DB,
      c.env,
      String(order.user_id),
      `Order ${String(order.order_code)} update`,
      notes[action] ?? toStatus,
      // Parent subs: deep-link the customer to the PARENT bundle, not the sub.
      { orderId: order.parent_order_id ? String(order.parent_order_id) : orderId, type: "order_status", status: toStatus },
    ),
  );
  // Hybrid assignment: accepting a platform order kicks the offer chain.
  // Best-effort — assignment problems never fail the restaurant's accept.
  if ((order.parent_order_id || order.delivery_type === "platform") &&
      (action === "accept" || action === "preparing" || action === "ready" || (action === "reject" && order.parent_order_id))) {
    pushInBackground(
      c,
      (async () => {
        try {
          if (order.parent_order_id) {
            // Parent delivery: offer once every vendor sub-order is accepted+.
            await recomputeParentStatus(c.env.DB, String(order.parent_order_id));
            await createNextOffer(c.env.DB, c.env, c, String(order.parent_order_id));
          } else if (action === "accept") {
            await createNextOffer(c.env.DB, c.env, c, orderId);
          }
        } catch (e) {
          console.error("assignment kickoff failed", orderId, e);
        }
      })(),
    );
  }
  return c.json({ order: await serializeOrder(c.env.DB, orderId) });
});

// Partner reports: delivered-order aggregates for the dashboard/reports tabs.
// Earnings = partner share of subtotal after commission (rounded per order).
// Periods are Bangladesh calendar days (today + previous N-1 days); the
// previous period is the same length immediately before, for deltas.
// Response is additive — older clients read the original fields.
app.get("/reports", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const daysRaw = Math.floor(Number(c.req.query("days") ?? 30));
  const days = Number.isFinite(daysRaw) ? Math.min(90, Math.max(1, daysRaw)) : 30;
  const now = Date.now();
  const { start, prevStart, launchAt, comparable } = await reportWindow(c.env, days, now);
  const commission = restaurant.commission_percent ?? 0;
  const aggSql = `SELECT COUNT(*) AS orders_count, IFNULL(SUM(total_poisha), 0) AS sales,
              IFNULL(SUM(subtotal_poisha-COALESCE(s.commission,ROUND(subtotal_poisha*?/100.0))-COALESCE(s.discount,0)+COALESCE(s.delivery,0)),0) AS earnings,
              IFNULL(SUM(subtotal_poisha), 0) AS subtotal,
              IFNULL(SUM(discount_poisha), 0) AS discounts,
              IFNULL(SUM(delivery_fee_poisha), 0) AS fees,
              IFNULL(SUM(COALESCE(s.commission,ROUND(subtotal_poisha * ? / 100.0))), 0) AS commission_poisha
       FROM orders o LEFT JOIN partner_sales s ON s.order_id=o.id WHERE o.restaurant_id = ? AND status = 'delivered' AND placed_at >= ? AND placed_at < ?`;
  type Agg = { orders_count: number; sales: number; earnings: number; subtotal: number; discounts: number; fees: number; commission_poisha: number };
  const [agg, prevAgg, dailyRows, topRows, productCount, funnelRows, payRows, prepRow, catRows] = await Promise.all([
    c.env.DB.prepare(aggSql).bind(commission, commission, restaurant.id, start, now + 1).first<Agg>(),
    c.env.DB.prepare(aggSql).bind(commission, commission, restaurant.id, prevStart, start).first<Agg>(),
    c.env.DB.prepare(
      `SELECT strftime('%Y-%m-%d', (placed_at + 21600000) / 1000, 'unixepoch') AS day,
              IFNULL(SUM(total_poisha), 0) AS sales, COUNT(*) AS orders,
              IFNULL(SUM(subtotal_poisha-COALESCE(s.commission,ROUND(subtotal_poisha*?/100.0))-COALESCE(s.discount,0)+COALESCE(s.delivery,0)),0) AS earnings
       FROM orders o LEFT JOIN partner_sales s ON s.order_id=o.id WHERE o.restaurant_id = ? AND status = 'delivered' AND placed_at >= ? AND placed_at < ?
       GROUP BY day ORDER BY day ASC`,
    ).bind(commission, restaurant.id, start, now + 1).all<{ day: string; sales: number; orders: number; earnings: number }>(),
    c.env.DB.prepare(
      `SELECT oi.name AS name, SUM(oi.qty) AS qty_sold, mi.unit AS unit,
              IFNULL(SUM(oi.qty * oi.unit_price_poisha), 0) AS revenue
       FROM order_items oi
       JOIN orders o ON o.id = oi.order_id
       LEFT JOIN menu_items mi ON mi.id = oi.menu_item_id
       WHERE o.restaurant_id = ? AND o.status = 'delivered' AND o.placed_at >= ? AND o.placed_at < ?
       GROUP BY oi.name, mi.unit ORDER BY qty_sold DESC LIMIT 5`,
    ).bind(restaurant.id, start, now + 1).all<{ name: string; qty_sold: number; unit: string | null; revenue: number }>(),
    c.env.DB.prepare(
      "SELECT COUNT(*) AS n FROM menu_items WHERE restaurant_id = ? AND IFNULL(is_hidden, 0) = 0",
    ).bind(restaurant.id).first<{ n: number }>(),
    c.env.DB.prepare(
      `SELECT status, COUNT(*) AS n FROM orders
       WHERE restaurant_id = ? AND placed_at >= ? AND placed_at < ? GROUP BY status`,
    ).bind(restaurant.id, start, now + 1).all<{ status: string; n: number }>(),
    c.env.DB.prepare(
      `SELECT CASE WHEN COALESCE(tender_type, payment_method) = 'cod' THEN 'cod'
                    WHEN COALESCE(tender_type, payment_method) = 'wallet' THEN 'wallet'
                    ELSE 'prepaid' END AS tender,
              COUNT(*) AS orders, IFNULL(SUM(total_poisha), 0) AS sales
       FROM orders WHERE restaurant_id = ? AND status = 'delivered' AND placed_at >= ? AND placed_at < ?
       GROUP BY tender`,
    ).bind(restaurant.id, start, now + 1).all<{ tender: string; orders: number; sales: number }>(),
    // Average preparation time: placed event -> ready event, per sub-order.
    c.env.DB.prepare(
      `SELECT AVG(ready_at - placed_at) / 60000.0 AS minutes FROM (
         SELECT o.id,
           MIN(CASE WHEN e.status = 'placed' THEN e.created_at END) AS placed_at,
           MIN(CASE WHEN e.status = 'ready' THEN e.created_at END) AS ready_at
         FROM orders o JOIN order_events e ON e.order_id = o.id
         WHERE o.restaurant_id = ? AND o.placed_at >= ? AND o.placed_at < ?
           AND e.status IN ('placed', 'ready')
         GROUP BY o.id
       ) WHERE placed_at IS NOT NULL AND ready_at IS NOT NULL AND ready_at >= placed_at`,
    ).bind(restaurant.id, start, now + 1).first<{ minutes: number | null }>().catch(() => null),
    c.env.DB.prepare(
      `SELECT COALESCE(cat.name, 'Uncategorized') AS name, SUM(oi.qty) AS qty_sold,
              IFNULL(SUM(oi.qty * oi.unit_price_poisha), 0) AS revenue
       FROM order_items oi
       JOIN orders o ON o.id = oi.order_id
       LEFT JOIN menu_items mi ON mi.id = oi.menu_item_id
       LEFT JOIN categories cat ON cat.id = mi.category_id
       WHERE o.restaurant_id = ? AND o.status = 'delivered' AND o.placed_at >= ? AND o.placed_at < ?
       GROUP BY COALESCE(cat.name, 'Uncategorized') ORDER BY revenue DESC LIMIT 5`,
    ).bind(restaurant.id, start, now + 1).all<{ name: string; qty_sold: number; revenue: number }>(),
  ]);
  const a = agg ?? ({} as Agg);
  const p = prevAgg ?? ({} as Agg);
  const num = (v: unknown) => (typeof v === "number" && Number.isFinite(v) ? v : 0);
  const funnel: Record<string, number> = {};
  for (const row of funnelRows.results ?? []) funnel[row.status] = row.n;
  const totalPlaced = Object.values(funnel).reduce((s, n) => s + n, 0);
  const completed = num(a.orders_count);
  return c.json({
    days,
    start, launchAt, comparable,
    totalSalesPoisha: num(a.sales),
    completedOrders: completed,
    earningsPoisha: num(a.earnings),
    commissionPercent: commission,
    commissionPoisha: num(a.commission_poisha),
    subtotalPoisha: num(a.subtotal),
    discountPoisha: num(a.discounts),
    deliveryFeePoisha: num(a.fees),
    avgOrderValuePoisha: completed ? Math.round(num(a.sales) / completed) : 0,
    previous: {
      totalSalesPoisha: num(p.sales),
      completedOrders: num(p.orders_count),
      earningsPoisha: num(p.earnings),
    },
    funnel: {
      total: totalPlaced,
      delivered: num(funnel.delivered),
      rejected: num(funnel.rejected),
      cancelled: num(funnel.cancelled),
      inProgress: totalPlaced - num(funnel.delivered) - num(funnel.rejected) - num(funnel.cancelled),
      byStatus: funnel,
    },
    paymentSplit: (payRows.results ?? []).map((r) => ({ tender: r.tender, orders: r.orders, salesPoisha: r.sales })),
    avgPrepMinutes: prepRow?.minutes != null ? Math.round(num(prepRow.minutes) * 10) / 10 : null,
    totalProducts: productCount?.n ?? 0,
    daily: (dailyRows.results ?? []).map((d) => ({ day: d.day, salesPoisha: d.sales, orders: d.orders, earningsPoisha: d.earnings })),
    topProducts: (topRows.results ?? []).map((t) => ({ name: t.name, qtySold: t.qty_sold, unit: t.unit ?? null, revenuePoisha: t.revenue })),
    topCategories: (catRows.results ?? []).map((t) => ({ name: t.name, qtySold: t.qty_sold, revenuePoisha: t.revenue })),
  });
});

// Browser tracking link for the restaurant's own rider (no app install needed).
app.post("/orders/:id/tracking-link", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const orderId = c.req.param("id");
  const order = await c.env.DB.prepare("SELECT delivery_type FROM orders WHERE id = ? AND restaurant_id = ?")
    .bind(orderId, restaurant.id)
    .first<{ delivery_type: string }>();
  if (!order) return c.json({ error: "order_not_found" }, 404);
  if (order.delivery_type !== "restaurant") return c.json({ error: "platform_delivery_uses_rider_app" }, 409);
  const token = randomToken(24);
  await c.env.DB.prepare("UPDATE orders SET tracking_token_hash = ? WHERE id = ?")
    .bind(await sha256Hex(token), orderId)
    .run();
  return c.json({ token, path: `/track.html?token=${token}&mode=rider` });
});


// ── Menu images (uploaded bytes in D1, served publicly by id) ────────────────


app.post("/images", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const form = await c.req.formData().catch(() => null);
  const rawFile = form?.get("image");
  if (!rawFile || typeof rawFile === "string") return c.json({ error: "image_file_required" }, 400);
  const file = rawFile as File;
  if (!IMAGE_TYPES.includes(file.type)) return c.json({ error: "valid_image_required" }, 422);
  if (file.size === 0 || file.size > MAX_IMAGE_BYTES) return c.json({ error: "image_too_large" }, 422);
  const bytes = new Uint8Array(await file.arrayBuffer());
  const id = await storeImageBytes(c.env.DB, bytes, file.type, undefined, c.env.IMAGES);
  return c.json({ id, url: `/v1/partner/images/${id}` }, 201);
});

// ── Pixabay image search + import (partners only; key stays server-side) ──
// Search results are cached 24h in the Worker Cache API. Selecting an image
// re-validates it against Pixabay by id, downloads server-side, validates
// type/size/dimensions, and stores the bytes in the shared menu_images
// store (permanent FoodBuzz URL) with attribution — never a Pixabay CDN URL.

async function fetchWithTimeout(url: string, ms: number, headers?: Record<string, string>): Promise<Response> {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), ms);
  try {
    return await fetch(url, { signal: ctrl.signal, headers });
  } finally {
    clearTimeout(timer);
  }
}

const PIXABAY_UA = { "User-Agent": "FoodBuzz-Next/0.23 (partner image search)" };
const PIXABAY_NOT_CONFIGURED = {
  error: "image_search_not_configured",
  message: "Image search isn't set up yet — upload a photo instead.",
} as const;

export async function pixabaySearchHandler(c: Context<{ Bindings: Env }>) {
  const { user, restaurant, status } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, status);
  const apiKey = c.env.PIXABAY_API_KEY;
  if (!apiKey) return c.json(PIXABAY_NOT_CONFIGURED, 503);
  const parsed = clampPixabaySearch(
    c.req.query("q"),
    c.req.query("page"),
    c.req.query("per_page") ?? c.req.query("perPage"),
  );
  if (!parsed.ok) return c.json({ error: parsed.error }, 400);
  const { q, page, perPage } = parsed;

  const cache = (globalThis as any).caches?.default as Cache | undefined;
  const cacheKey = new Request(
    `https://pixabay-cache.internal/search?q=${encodeURIComponent(q)}&page=${page}&per_page=${perPage}`,
  );
  try {
    const hit = cache ? await cache.match(cacheKey) : undefined;
    if (hit) return hit;
  } catch {
    // Cache unavailable (some local runtimes) — fall through to upstream.
  }

  const params = new URLSearchParams({
    key: apiKey,
    q,
    image_type: "photo",
    safesearch: "true",
    category: "food",
    page: String(page),
    per_page: String(perPage),
  });
  let upstream: Response;
  try {
    upstream = await fetchWithTimeout(`https://pixabay.com/api/?${params.toString()}`, 15_000, PIXABAY_UA);
  } catch {
    return c.json({ error: "pixabay_unavailable" }, 502);
  }
  if (upstream.status === 429) {
    const retryAfter = upstream.headers.get("Retry-After");
    return c.json(
      { error: "pixabay_rate_limited", retryAfterSeconds: retryAfter ? Number(retryAfter) || null : null },
      429,
    );
  }
  if (upstream.status !== 200) return c.json({ error: "pixabay_unavailable" }, 502);
  const json = (await upstream.json().catch(() => ({}))) as { hits?: unknown[]; totalHits?: unknown };
  const hits: unknown[] = Array.isArray(json.hits) ? json.hits : [];
  const results = hits
    .map(mapPixabayHit)
    .filter((v): v is PixabayResultImage => !!v);
  const payload = {
    query: q,
    page,
    perPage,
    totalHits: typeof json.totalHits === "number" ? json.totalHits : results.length,
    results,
  };
  const response = c.json(payload, 200, { "Cache-Control": "public, max-age=86400" });
  try {
    if (cache) await cache.put(cacheKey, response.clone());
  } catch {
    // Best-effort 24h cache; never fail the search on cache errors.
  }
  return response;
}

export async function pixabaySelectHandler(c: Context<{ Bindings: Env }>) {
  const { user, restaurant, status } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, status);
  const apiKey = c.env.PIXABAY_API_KEY;
  if (!apiKey) return c.json(PIXABAY_NOT_CONFIGURED, 503);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const pixabayId = body.pixabayId;
  if (typeof pixabayId !== "number" || !Number.isInteger(pixabayId) || pixabayId <= 0) {
    return c.json({ error: "valid_pixabay_id_required" }, 400);
  }
  // Idempotent import: the same Pixabay photo is stored once and shared.
  const existing = await c.env.DB.prepare(
    "SELECT id, pixabay_page_url, pixabay_contributor FROM menu_images WHERE pixabay_id = ? ORDER BY created_at ASC LIMIT 1",
  ).bind(pixabayId).first<{ id: string; pixabay_page_url: string | null; pixabay_contributor: string | null }>();
  if (existing) {
    return c.json(
      {
        id: existing.id,
        url: `/v1/partner/images/${existing.id}`,
        pixabayId,
        sourcePage: existing.pixabay_page_url,
        contributor: existing.pixabay_contributor,
        deduplicated: true,
      },
      200,
    );
  }
  const params = new URLSearchParams({ key: apiKey, id: String(pixabayId) });
  let upstream: Response;
  try {
    upstream = await fetchWithTimeout(`https://pixabay.com/api/?${params.toString()}`, 15_000, PIXABAY_UA);
  } catch {
    return c.json({ error: "pixabay_unavailable" }, 502);
  }
  if (upstream.status === 429) {
    const retryAfter = upstream.headers.get("Retry-After");
    return c.json(
      { error: "pixabay_rate_limited", retryAfterSeconds: retryAfter ? Number(retryAfter) || null : null },
      429,
    );
  }
  // Pixabay rejects unknown ids with 400 — that's a not-found, not an outage.
  if (upstream.status === 400) return c.json({ error: "pixabay_image_not_found" }, 404);
  if (upstream.status !== 200) return c.json({ error: "pixabay_unavailable" }, 502);
  const json = (await upstream.json().catch(() => ({}))) as { hits?: Array<Record<string, unknown>> };
  const hit = Array.isArray(json.hits) ? json.hits[0] : undefined;
  if (!hit) return c.json({ error: "pixabay_image_not_found" }, 404);

  // Smallest suitable variant first: the ~640px webformat download is
  // stored (compressed further by the Images binding when present); the
  // large original is never persisted unless the small variant is unusable.
  const candidates = pixabayCandidateUrls(hit);
  let sawOversize = false;
  for (const url of candidates) {
    let res: Response;
    try {
      res = await fetchWithTimeout(url, 20_000, PIXABAY_UA);
    } catch {
      continue;
    }
    if (!res.ok) continue;
    const mime = (res.headers.get("Content-Type") ?? "").split(";")[0].trim().toLowerCase();
    if (!IMAGE_TYPES.includes(mime)) continue;
    const bytes = new Uint8Array(await res.arrayBuffer().catch(() => new ArrayBuffer(0)));
    if (bytes.length === 0) continue;
    if (bytes.length > MAX_IMAGE_BYTES) { sawOversize = true; continue; }
    const dims = parseImageDimensions(bytes, mime);
    if (!dims || dims.width < 50 || dims.height < 50) continue;
    const id = await storeImageBytes(c.env.DB, bytes, mime, {
      pixabayId,
      pageUrl: typeof hit.pageURL === "string" ? hit.pageURL : "",
      contributor: typeof hit.user === "string" ? hit.user : "",
    }, c.env.IMAGES);
    return c.json(
      {
        id,
        url: `/v1/partner/images/${id}`,
        pixabayId,
        sourcePage: typeof hit.pageURL === "string" ? hit.pageURL : null,
        contributor: typeof hit.user === "string" ? hit.user : null,
      },
      201,
    );
  }
  return c.json({ error: sawOversize ? "image_too_large" : "pixabay_image_unusable" }, 422);
}

app.get("/images/search", pixabaySearchHandler);
app.post("/images/from-pixabay", pixabaySelectHandler);

// Public read (menu photos are customer-facing). Ids are unguessable UUIDs.
app.get("/images/:id", async (c) => {
  const row = await c.env.DB.prepare("SELECT mime_type, data FROM menu_images WHERE id = ?")
    .bind(c.req.param("id"))
    .first<{ mime_type: string; data: ArrayBuffer }>();
  if (!row) return c.json({ error: "image_not_found" }, 404);
  const bytes = decodeImageBlob(row.data);
  return new Response(bytes, {
    headers: {
      "Content-Type": row.mime_type,
      "Cache-Control": "public, max-age=86400, immutable",
    },
  });
});

// ── Customer reviews (read + reply; partners can never edit/delete them) ────

app.get("/reviews", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const db = c.env.DB;
  const rows = await db
    .prepare(
      `SELECT rv.id, rv.rating, rv.comment, rv.created_at, rv.owner_reply, rv.owner_reply_at, rv.order_id, u.display_name
       FROM reviews rv JOIN users u ON u.id = rv.user_id
       WHERE rv.restaurant_id = ? AND IFNULL(rv.is_hidden, 0) = 0
       ORDER BY rv.created_at DESC LIMIT 30`,
    )
    .bind(restaurant.id)
    .all<Record<string, unknown>>();
  const distRows = await db
    .prepare("SELECT rating, COUNT(*) AS n FROM reviews WHERE restaurant_id = ? AND is_hidden = 0 GROUP BY rating")
    .bind(restaurant.id)
    .all<{ rating: number; n: number }>();
  const distribution: Record<string, number> = { "5": 0, "4": 0, "3": 0, "2": 0, "1": 0 };
  for (const r of distRows.results ?? []) distribution[String(r.rating)] = r.n;
  const fresh = await db
    .prepare("SELECT rating_avg, rating_count FROM restaurants WHERE id = ?")
    .bind(restaurant.id)
    .first<{ rating_avg: number; rating_count: number }>();
  return c.json({
    restaurantId: restaurant.id,
    ratingAvg: fresh?.rating_avg ?? 0,
    ratingCount: fresh?.rating_count ?? 0,
    distribution,
    items: (rows.results ?? []).map((r) => ({
      id: r.id,
      rating: r.rating,
      comment: r.comment ?? null,
      customerName: r.display_name ?? "Customer",
      createdAt: r.created_at,
      orderId: r.order_id ?? null,
      ownerReply: r.owner_reply ?? null,
      ownerReplyAt: r.owner_reply_at ?? null,
    })),
  });
});

app.patch("/reviews/:id/reply", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const reply = typeof body.reply === "string" ? body.reply.trim().slice(0, 500) : null;
  const res = await c.env.DB.prepare(
    "UPDATE reviews SET owner_reply = ?, owner_reply_at = ? WHERE id = ? AND restaurant_id = ?",
  )
    .bind(reply === "" ? null : reply, reply ? Date.now() : null, c.req.param("id"), restaurant.id)
    .run();
  if ((res.meta?.changes ?? 0) === 0) return c.json({ error: "review_not_found" }, 404);
  return c.json({ ok: true });
});

// ── Restaurant coupons (ownership derived from the authenticated user) ───────

interface PartnerCouponRow {
  id: string;
  code: string;
  campaign_name: string | null;
  description: string | null;
  type: string;
  value: number;
  max_discount_poisha: number | null;
  min_order_poisha: number;
  starts_at: number | null;
  ends_at: number | null;
  usage_limit: number | null;
  max_per_customer: number | null;
  used_count: number;
  is_active: number;
  created_at: number;
  discount_given_poisha: number | null;
  orders_generated: number | null;
}

function couponStatus(r: PartnerCouponRow, now: number): string {
  if (r.is_active !== 1) return "paused";
  if (r.starts_at != null && now < r.starts_at) return "scheduled";
  if (r.ends_at != null && now > r.ends_at) return "expired";
  return "active";
}

function serializePartnerCoupon(r: PartnerCouponRow) {
  const now = Date.now();
  return {
    id: r.id,
    code: r.code,
    campaignName: r.campaign_name ?? null,
    description: r.description ?? null,
    type: r.type,
    value: r.value,
    maxDiscountPoisha: r.max_discount_poisha ?? null,
    minOrderPoisha: r.min_order_poisha ?? 0,
    startsAt: r.starts_at ?? null,
    endsAt: r.ends_at ?? null,
    usageLimit: r.usage_limit ?? null,
    maxPerCustomer: r.max_per_customer ?? null,
    usedCount: r.used_count ?? 0,
    remainingUses: r.usage_limit == null ? null : Math.max(0, r.usage_limit - (r.used_count ?? 0)),
    discountGivenPoisha: r.discount_given_poisha ?? 0,
    ordersGenerated: r.orders_generated ?? 0,
    isActive: r.is_active === 1,
    status: couponStatus(r, now),
    createdAt: r.created_at,
  };
}

const COUPON_SELECT = `
  SELECT p.id, p.code, p.campaign_name, p.description, p.type, p.value, p.max_discount_poisha,
         p.min_order_poisha, p.starts_at, p.ends_at, p.usage_limit, p.max_per_customer,
         p.used_count, p.is_active, p.created_at,
         (SELECT IFNULL(SUM(discount_poisha), 0) FROM promo_redemptions pr WHERE pr.promo_id = p.id) AS discount_given_poisha,
         (SELECT COUNT(DISTINCT order_id) FROM promo_redemptions pr WHERE pr.promo_id = p.id AND pr.order_id IS NOT NULL) AS orders_generated
  FROM promos p`;

function validateCouponInput(b: Record<string, unknown>, partial: boolean, currentType?: string) {
  const errors: string[] = [];
  let code: string | undefined;
  let type: string | undefined;
  let value: number | undefined;
  if (!partial || b.code !== undefined) {
    code = typeof b.code === "string" ? b.code.trim().toUpperCase() : "";
    if (!/^[A-Z0-9][A-Z0-9_-]{2,19}$/.test(code)) errors.push("valid_coupon_code_required");
  }
  if (!partial || b.type !== undefined) {
    if (b.type === "percent" || b.type === "flat") type = b.type;
    else if (b.type === "free_delivery") errors.push("restaurant_coupons_percent_or_flat_only");
    else errors.push("valid_coupon_type_required");
  }
  if (!partial || b.value !== undefined) {
    value = typeof b.value === "number" && Number.isInteger(b.value) ? b.value : NaN;
    const t = type ?? (typeof b.type === "string" ? b.type : currentType);
    if (t === "percent" && !(value >= 1 && value <= 90)) errors.push("percent_value_1_to_90_required");
    if (t === "flat" && !(value > 0)) errors.push("flat_value_poisha_required");
  }
  return { errors, code, type, value };
}

app.get("/coupons", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const rows = await c.env.DB.prepare(
    `${COUPON_SELECT} WHERE p.restaurant_id = ? ORDER BY p.created_at DESC LIMIT 100`,
  ).bind(restaurant.id).all<PartnerCouponRow>();
  return c.json({ items: (rows.results ?? []).map(serializePartnerCoupon) });
});

app.post("/coupons", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const b = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const { errors, code, type, value } = validateCouponInput(b, false);
  if (errors.length) return c.json({ error: errors[0] }, 400);
  const existing = await c.env.DB.prepare("SELECT id FROM promos WHERE code = ?").bind(code!).first();
  if (existing) return c.json({ error: "coupon_code_exists" }, 409);
  const startsAt = typeof b.startsAt === "number" ? Math.round(b.startsAt) : null;
  const endsAt = typeof b.endsAt === "number" ? Math.round(b.endsAt) : null;
  if (startsAt != null && endsAt != null && endsAt <= startsAt) {
    return c.json({ error: "expiry_must_be_after_start" }, 400);
  }
  const maxDiscountPoisha =
    type === "percent" && typeof b.maxDiscountPoisha === "number" && b.maxDiscountPoisha > 0
      ? Math.round(b.maxDiscountPoisha)
      : null;
  const minOrderPoisha = typeof b.minOrderPoisha === "number" && b.minOrderPoisha >= 0 ? Math.round(b.minOrderPoisha) : 0;
  const usageLimit = typeof b.usageLimit === "number" && b.usageLimit > 0 ? Math.round(b.usageLimit) : null;
  const maxPerCustomer =
    typeof b.maxPerCustomer === "number" && b.maxPerCustomer > 0 ? Math.round(b.maxPerCustomer) : null;
  const campaignName =
    typeof b.campaignName === "string" && b.campaignName.trim() ? b.campaignName.trim().slice(0, 120) : null;
  const description =
    typeof b.description === "string" && b.description.trim() ? b.description.trim().slice(0, 200) : null;
  const isActive = typeof b.isActive === "boolean" ? (b.isActive ? 1 : 0) : 1;
  const now = Date.now();
  const id = randomId();
  await c.env.DB.prepare(
    `INSERT INTO promos (id, code, campaign_name, description, type, value, max_discount_poisha, min_order_poisha,
       starts_at, ends_at, usage_limit, max_per_customer, used_count, is_active, restaurant_id, created_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 0, ?, ?, ?)`,
  ).bind(id, code!, campaignName, description, type!, value!, maxDiscountPoisha, minOrderPoisha,
    startsAt, endsAt, usageLimit, maxPerCustomer, isActive, restaurant.id, now).run();
  const row = await c.env.DB.prepare(`${COUPON_SELECT} WHERE p.id = ?`).bind(id).first<PartnerCouponRow>();
  return c.json({ coupon: row ? serializePartnerCoupon(row) : null }, 201);
});

app.patch("/coupons/:id", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const couponId = c.req.param("id");
  // Ownership-scoped lookup: another restaurant's coupon (or a platform
  // coupon) is indistinguishable from missing — never touchable here.
  const existing = await c.env.DB.prepare(
    "SELECT * FROM promos WHERE id = ? AND restaurant_id = ?",
  ).bind(couponId, restaurant.id).first<PartnerCouponRow>();
  if (!existing) return c.json({ error: "coupon_not_found" }, 404);
  const b = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const { errors } = validateCouponInput(b, true, existing.type);
  if (errors.length && (b.code !== undefined || b.type !== undefined || b.value !== undefined)) {
    return c.json({ error: errors[0] }, 400);
  }
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if (b.code !== undefined) {
    const code = typeof b.code === "string" ? b.code.trim().toUpperCase() : "";
    if (!/^[A-Z0-9][A-Z0-9_-]{2,19}$/.test(code)) return c.json({ error: "valid_coupon_code_required" }, 400);
    const dup = await c.env.DB.prepare("SELECT id FROM promos WHERE code = ? AND id != ?")
      .bind(code, couponId)
      .first();
    if (dup) return c.json({ error: "coupon_code_exists" }, 409);
    updates.push("code = ?"); values.push(code);
  }
  if (b.campaignName !== undefined) {
    updates.push("campaign_name = ?");
    values.push(typeof b.campaignName === "string" && b.campaignName.trim() ? b.campaignName.trim().slice(0, 120) : null);
  }
  if (b.description !== undefined) {
    updates.push("description = ?");
    values.push(typeof b.description === "string" && b.description.trim() ? b.description.trim().slice(0, 200) : null);
  }
  const effectiveType = typeof b.type === "string" ? b.type : existing.type;
  if (b.type === "percent" || b.type === "flat") { updates.push("type = ?"); values.push(b.type); }
  if (b.value !== undefined) {
    const v = typeof b.value === "number" && Number.isInteger(b.value) ? b.value : NaN;
    if (effectiveType === "percent" && !(v >= 1 && v <= 90)) return c.json({ error: "percent_value_1_to_90_required" }, 400);
    if (effectiveType === "flat" && !(v > 0)) return c.json({ error: "flat_value_poisha_required" }, 400);
    updates.push("value = ?"); values.push(v);
  }
  if (b.maxDiscountPoisha !== undefined) {
    updates.push("max_discount_poisha = ?");
    values.push(
      effectiveType === "percent" && typeof b.maxDiscountPoisha === "number" && b.maxDiscountPoisha > 0
        ? Math.round(b.maxDiscountPoisha)
        : null,
    );
  }
  if (typeof b.minOrderPoisha === "number" && b.minOrderPoisha >= 0) { updates.push("min_order_poisha = ?"); values.push(Math.round(b.minOrderPoisha)); }
  if (b.startsAt !== undefined) { updates.push("starts_at = ?"); values.push(typeof b.startsAt === "number" ? Math.round(b.startsAt) : null); }
  if (b.endsAt !== undefined) { updates.push("ends_at = ?"); values.push(typeof b.endsAt === "number" ? Math.round(b.endsAt) : null); }
  if (b.usageLimit !== undefined) { updates.push("usage_limit = ?"); values.push(typeof b.usageLimit === "number" && b.usageLimit > 0 ? Math.round(b.usageLimit) : null); }
  if (b.maxPerCustomer !== undefined) { updates.push("max_per_customer = ?"); values.push(typeof b.maxPerCustomer === "number" && b.maxPerCustomer > 0 ? Math.round(b.maxPerCustomer) : null); }
  if (typeof b.isActive === "boolean") { updates.push("is_active = ?"); values.push(b.isActive ? 1 : 0); }
  if (updates.length === 0) return c.json({ error: "nothing_to_update" }, 400);
  // Final expiry sanity against merged values.
  const mergedStart = b.startsAt !== undefined ? b.startsAt : existing.starts_at;
  const mergedEnd = b.endsAt !== undefined ? b.endsAt : existing.ends_at;
  if (typeof mergedStart === "number" && typeof mergedEnd === "number" && mergedEnd <= mergedStart) {
    return c.json({ error: "expiry_must_be_after_start" }, 400);
  }
  values.push(couponId);
  await c.env.DB.prepare(`UPDATE promos SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  const row = await c.env.DB.prepare(`${COUPON_SELECT} WHERE p.id = ?`).bind(couponId).first<PartnerCouponRow>();
  return c.json({ coupon: row ? serializePartnerCoupon(row) : null });
});

app.delete("/coupons/:id", async (c) => {
  const { user, restaurant } = await requirePartner(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (!restaurant) return c.json({ error: "not_a_partner" }, 404);
  const couponId = c.req.param("id");
  const existing = await c.env.DB.prepare(
    "SELECT id FROM promos WHERE id = ? AND restaurant_id = ?",
  ).bind(couponId, restaurant.id).first<{ id: string }>();
  if (!existing) return c.json({ error: "coupon_not_found" }, 404);
  await c.env.DB.batch([
    c.env.DB.prepare("DELETE FROM promo_redemptions WHERE promo_id = ?").bind(couponId),
    c.env.DB.prepare("DELETE FROM promos WHERE id = ?").bind(couponId),
  ]);
  return c.json({ ok: true });
});

export default app;
