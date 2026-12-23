import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";
import { computePromo } from "../lib/pricing";

export interface ModifierSnapshot {
  optionId: string;
  groupName: string;
  name: string;
  priceDeltaPoisha: number;
}

export interface CartItemEnriched {
  id: string;
  menuItemId: string;
  name: string;
  imageUrl: string | null;
  unitPricePoisha: number;
  qty: number;
  note: string | null;
  modifiers: ModifierSnapshot[];
  lineTotalPoisha: number;
}

interface CartRow {
  id: string;
  user_id: string;
  restaurant_id: string | null;
  promo_id: string | null;
}

interface CartItemRow {
  id: string;
  menu_item_id: string;
  restaurant_id: string;
  qty: number;
  note: string | null;
  modifiers_json: string | null;
  unit_price_poisha: number;
  name: string;
  image_url: string | null;
}

export interface PromoRow {
  id: string;
  code: string;
  type: "percent" | "flat" | "free_delivery";
  value: number;
  max_discount_poisha: number | null;
  min_order_poisha: number;
  starts_at: number | null;
  ends_at: number | null;
  usage_limit: number | null;
  used_count: number;
  is_active: number;
  restaurant_id: string | null;
  campaign_name: string | null;
  max_per_customer: number | null;
}

/** Count of times this user has already redeemed a promo. */
export async function countUserRedemptions(db: D1Database, promoId: string, userId: string): Promise<number> {
  const row = await db
    .prepare("SELECT COUNT(*) AS n FROM promo_redemptions WHERE promo_id = ? AND user_id = ?")
    .bind(promoId, userId)
    .first<{ n: number }>();
  return row?.n ?? 0;
}

/** Full promo eligibility for a cart/order: validity window, restaurant ownership, per-customer limit. */
export async function validatePromoEligibility(
  db: D1Database,
  promo: PromoRow,
  userId: string,
  cartRestaurantIds: string[],
): Promise<string | null> {
  if (!isPromoCurrentlyValid(promo)) return "invalid_promo";
  // Restaurant-scoped promos apply only when that business is in the cart
  // (multi-vendor carts: discount base is that vendor's subtotal only).
  if (promo.restaurant_id != null && !cartRestaurantIds.includes(promo.restaurant_id)) {
    return "promo_wrong_restaurant";
  }
  if (promo.max_per_customer != null) {
    const used = await countUserRedemptions(db, promo.id, userId);
    if (used >= promo.max_per_customer) return "promo_limit_reached_for_you";
  }
  return null;
}

export async function ensureCart(db: D1Database, userId: string): Promise<CartRow> {
  const now = Date.now();
  await db
    .prepare(
      "INSERT INTO carts (id, user_id, restaurant_id, created_at, updated_at) VALUES (?, ?, NULL, ?, ?) ON CONFLICT(user_id) DO NOTHING",
    )
    .bind(randomId(), userId, now, now)
    .run();
  return (await db.prepare("SELECT * FROM carts WHERE user_id = ?").bind(userId).first<CartRow>())!;
}

export function parseModifiers(json: string | null): ModifierSnapshot[] {
  if (!json) return [];
  try {
    const parsed = JSON.parse(json);
    return Array.isArray(parsed) ? (parsed as ModifierSnapshot[]) : [];
  } catch {
    return [];
  }
}

export interface CartBusiness {
  restaurantId: string;
  name: string;
  deliveryMode: string;
  businessType: string;
  /** Admin opt-in for membership item discounts (Test 25). */
  memberDiscountEnabled: boolean;
  logoImageId: string | null;
  imageUrl: string | null;
  addressText: string | null;
  lat: number | null;
  lng: number | null;
  items: CartItemEnriched[];
  subtotalPoisha: number;
}

export interface CartState {
  cart: CartRow | null;
  items: CartItemEnriched[];
  businesses: CartBusiness[];
  subtotalPoisha: number;
  itemCount: number;
  restaurant: { id: string; name: string; delivery_mode: string; logo_image_id?: string | null; image_url?: string | null } | null;
  promo: PromoRow | null;
}

/** Keeps carts.restaurant_id meaningful for legacy single-business clients:
 * the sole business id, or NULL when the cart spans multiple businesses. */
export async function syncCartRestaurant(db: D1Database, cartId: string): Promise<void> {
  const rows = await db
    .prepare(
      "SELECT DISTINCT mi.restaurant_id AS rid FROM cart_items ci JOIN menu_items mi ON mi.id = ci.menu_item_id WHERE ci.cart_id = ?",
    )
    .bind(cartId)
    .all<{ rid: string }>();
  const list = rows.results ?? [];
  await db
    .prepare("UPDATE carts SET restaurant_id = ?, updated_at = ? WHERE id = ?")
    .bind(list.length === 1 ? list[0].rid : null, Date.now(), cartId)
    .run();
}

/** Subtotal a promo applies to: its own vendor's subtotal, else the grand subtotal. */
export function promoBaseSubtotal(state: CartState): number {
  if (state.promo?.restaurant_id != null) {
    return state.businesses.find((b) => b.restaurantId === state.promo!.restaurant_id)?.subtotalPoisha ?? 0;
  }
  return state.subtotalPoisha;
}

export async function loadCartState(db: D1Database, userId: string): Promise<CartState> {
  const cart = await db.prepare("SELECT * FROM carts WHERE user_id = ?").bind(userId).first<CartRow>();
  if (!cart) {
    return { cart: null, items: [], businesses: [], subtotalPoisha: 0, itemCount: 0, restaurant: null, promo: null };
  }
  const [rows, restaurant, promo] = await Promise.all([
    db
      .prepare(
        `SELECT ci.id, ci.menu_item_id, mi.restaurant_id, ci.qty, ci.note, ci.modifiers_json, ci.unit_price_poisha,
              mi.name, mi.image_url
       FROM cart_items ci JOIN menu_items mi ON mi.id = ci.menu_item_id
       WHERE ci.cart_id = ? ORDER BY ci.created_at`,
      )
      .bind(cart.id)
      .all<CartItemRow>(),
    cart.restaurant_id
      ? db
          .prepare("SELECT id, name, delivery_mode, logo_image_id, image_url FROM restaurants WHERE id = ?")
          .bind(cart.restaurant_id)
          .first<{ id: string; name: string; delivery_mode: string; logo_image_id: string | null; image_url: string | null }>()
      : Promise.resolve(null),
    cart.promo_id
      ? db.prepare("SELECT * FROM promos WHERE id = ?").bind(cart.promo_id).first<PromoRow>()
      : Promise.resolve(null),
  ]);

  const items: CartItemEnriched[] = (rows.results ?? []).map((r) => ({
    id: r.id,
    menuItemId: r.menu_item_id,
    name: r.name,
    imageUrl: r.image_url,
    unitPricePoisha: r.unit_price_poisha,
    qty: r.qty,
    note: r.note,
    modifiers: parseModifiers(r.modifiers_json),
    lineTotalPoisha: r.unit_price_poisha * r.qty,
  }));

  // Group items by business (first-seen order) for multi-vendor carts.
  const bizIds: string[] = [];
  for (const r of rows.results ?? []) {
    if (!bizIds.includes(r.restaurant_id)) bizIds.push(r.restaurant_id);
  }
  const bizRows = bizIds.length
    ? await db
        .prepare(
          `SELECT id, name, delivery_mode, business_type, logo_image_id, image_url, address_text, lat, lng, member_discount_enabled
           FROM restaurants WHERE id IN (${bizIds.map(() => "?").join(",")})`,
        )
        .bind(...bizIds)
        .all<{ id: string; name: string; delivery_mode: string; business_type: string | null; logo_image_id: string | null; image_url: string | null; address_text: string | null; lat: number | null; lng: number | null; member_discount_enabled: number | null }>()
    : null;
  const bizById = new Map((bizRows?.results ?? []).map((b) => [b.id, b]));
  const businesses: CartBusiness[] = bizIds.map((id) => {
    const meta = bizById.get(id);
    const bizItems = items.filter((i) => (rows.results ?? []).find((r) => r.id === i.id)?.restaurant_id === id);
    return {
      restaurantId: id,
      name: meta?.name ?? "Store",
      deliveryMode: meta?.delivery_mode ?? "both",
      businessType: meta?.business_type === "grocery" ? "grocery" : "restaurant",
      memberDiscountEnabled: meta?.member_discount_enabled === 1,
      logoImageId: meta?.logo_image_id ?? null,
      imageUrl: meta?.image_url ?? null,
      addressText: meta?.address_text ?? null,
      lat: meta?.lat ?? null,
      lng: meta?.lng ?? null,
      items: bizItems,
      subtotalPoisha: bizItems.reduce((sum, i) => sum + i.lineTotalPoisha, 0),
    };
  });

  return {
    cart,
    items,
    businesses,
    subtotalPoisha: items.reduce((s, i) => s + i.lineTotalPoisha, 0),
    itemCount: items.reduce((s, i) => s + i.qty, 0),
    restaurant,
    promo,
  };
}

export function serializeCart(state: CartState) {
  // Preview discount: free_delivery needs the fee (known only at checkout) so it previews as 0 here.
  // Restaurant-scoped promos preview against that vendor's subtotal only.
  const preview = state.promo
    ? computePromo(state.promo, promoBaseSubtotal(state), 0)
    : { applicable: false, itemDiscountPoisha: 0 };
  return {
    restaurant: state.restaurant
      ? {
          ...state.restaurant,
          logoImageId: state.restaurant.logo_image_id ?? null,
          imageUrl: state.restaurant.image_url ?? null,
        }
      : null,
    promo: state.promo
      ? { code: state.promo.code, type: state.promo.type, value: state.promo.value }
      : null,
    items: state.items,
    businesses: state.businesses.map((b) => ({
      id: b.restaurantId,
      name: b.name,
      deliveryMode: b.deliveryMode,
      businessType: b.businessType,
      logoImageId: b.logoImageId,
      imageUrl: b.imageUrl,
      addressText: b.addressText,
      lat: b.lat,
      lng: b.lng,
      items: b.items,
      subtotalPoisha: b.subtotalPoisha,
    })),
    itemCount: state.itemCount,
    subtotalPoisha: state.subtotalPoisha,
    discountPoisha: preview.applicable ? preview.itemDiscountPoisha : 0,
  };
}

export function isPromoCurrentlyValid(promo: PromoRow, now = Date.now()): boolean {
  if (promo.is_active !== 1) return false;
  if (promo.starts_at != null && now < promo.starts_at) return false;
  if (promo.ends_at != null && now > promo.ends_at) return false;
  if (promo.usage_limit != null && promo.used_count >= promo.usage_limit) return false;
  return true;
}

// Filter before limiting, so expired campaigns cannot crowd out valid offers.
// The cart still checks order totals and redemption limits at redemption time.
export async function eligibleCoupons(db: D1Database, restaurantId: string | null, userId: string | null) {
  const now = Date.now();
  const rows = await db.prepare(`SELECT p.* FROM promos p
    WHERE p.restaurant_id IS ? AND p.is_active = 1
      AND (p.starts_at IS NULL OR p.starts_at <= ?)
      AND (p.ends_at IS NULL OR p.ends_at >= ?)
      AND (p.usage_limit IS NULL OR p.used_count < p.usage_limit)
      AND (p.max_per_customer IS NULL OR ? IS NULL OR p.max_per_customer >
        (SELECT COUNT(*) FROM promo_redemptions r WHERE r.promo_id=p.id AND r.user_id=?))
    ORDER BY p.created_at DESC,p.id DESC LIMIT 20`)
    .bind(restaurantId,now,now,userId,userId).all<PromoRow & {description: string | null}>();
  return rows.results ?? [];
}

const app = new Hono<{ Bindings: Env }>();

app.get("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  return c.json(serializeCart(await loadCartState(c.env.DB, user.id)));
});

app.post("/clear", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const cart = await ensureCart(c.env.DB, user.id);
  await c.env.DB.batch([
    c.env.DB.prepare("DELETE FROM cart_items WHERE cart_id = ?").bind(cart.id),
    c.env.DB.prepare("UPDATE carts SET restaurant_id = NULL, promo_id = NULL, updated_at = ? WHERE id = ?")
      .bind(Date.now(), cart.id),
  ]);
  return c.json(serializeCart(await loadCartState(c.env.DB, user.id)));
});

export interface AddCartLine {
  menuItemId: string;
  qty: number;
  note: string | null;
  optionIds: string[];
}

export type AddCartLineResult =
  | { ok: true }
  | { ok: false; status: number; error: string };

/** A fully validated cart line ready to write (see resolveAddLine). */
export interface ResolvedAddLine {
  cartId: string;
  menuItemId: string;
  qty: number;
  note: string | null;
  modifiersJson: string;
  unitPrice: number;
  /** Existing cart row to merge into, when the identical line exists. */
  existingId: string | null;
  mergedQty: number;
}

/**
 * Validates one cart line against CURRENT product/vendor/modifier rows
 * and resolves the exact write (insert vs merge) without mutating
 * anything. Shared by POST /items and reorder so no caller can bypass
 * availability, stock, or quantity rules.
 */
export type ResolveAddLineResult =
  | { ok: true; resolved: ResolvedAddLine }
  | { ok: false; status: number; error: string };

export interface KnownProductRow {
  id: string; restaurant_id: string; name: string; price_poisha: number;
  is_available: number; stock_status: string; is_hidden: number; stock_quantity: number | null;
  required_groups: number;
}
export const CART_PRODUCT_SELECT = `SELECT id, restaurant_id, name, price_poisha, is_available,
  stock_status, is_hidden, stock_quantity, (SELECT COUNT(*) FROM modifier_groups g
    WHERE g.menu_item_id=menu_items.id AND g.min_select>0) AS required_groups FROM menu_items`;
export interface KnownVendorRow { id: string; name: string; is_open: number; is_active: number }
export interface KnownOptionRow {
  option_id: string; name: string; price_delta_poisha: number;
  group_id: string; group_name: string; min_select: number; max_select: number;
}

/**
 * Freshly-read rows from the same request, letting batch callers (reorder)
 * skip re-querying product/vendor/modifier/cart state they just resolved
 * for planning. Values come from the authoritative tables moments earlier
 * in the same request, so validation outcomes are identical; omitted
 * fields fall back to per-line DB reads (the POST /items path).
 */
export interface KnownAddContext {
  cartId?: string;
  productsById?: Map<string, KnownProductRow>;
  vendorsById?: Map<string, KnownVendorRow>;
  /** Current available options keyed by menu_item_id. */
  optionsByMenuItemId?: Map<string, KnownOptionRow[]>;
  /** Existing cart rows keyed by `${menuItemId}|${modifiersJson}|${note ?? ""}`. */
  existingByMergeKey?: Map<string, { id: string; qty: number }>;
}

export async function resolveAddLine(
  db: D1Database,
  userId: string,
  line: AddCartLine,
  known?: KnownAddContext,
): Promise<ResolveAddLineResult> {
  const { menuItemId, qty, note, optionIds } = line;
  const item: KnownProductRow | null | undefined = known?.productsById
    ? known.productsById.get(menuItemId)
    : await db.prepare(
        `${CART_PRODUCT_SELECT} WHERE id = ?`,
      )
        .bind(menuItemId)
        .first<KnownProductRow>();
  if (!item || item.is_available !== 1 || item.is_hidden === 1) return { ok: false, status: 404, error: "item_unavailable" };
  if (item.stock_status === "out_of_stock") return { ok: false, status: 409, error: "item_out_of_stock" };
  if (item.stock_quantity != null && qty > item.stock_quantity) return { ok: false, status: 409, error: "insufficient_stock" };

  const restaurant: KnownVendorRow | null | undefined = known?.vendorsById
    ? known.vendorsById.get(item.restaurant_id)
    : await db.prepare(
        "SELECT id, name, is_open, is_active FROM restaurants WHERE id = ?",
      )
        .bind(item.restaurant_id)
        .first<KnownVendorRow>();
  if (!restaurant || restaurant.is_active !== 1) return { ok: false, status: 404, error: "restaurant_unavailable" };
  if (restaurant.is_open !== 1) return { ok: false, status: 409, error: "restaurant_closed" };

  // Modifiers: validate against this item's groups, enforce min/max per group.
  const snapshot: ModifierSnapshot[] = [];
  let requiredSelected = 0;
  if (optionIds.length > 0) {
    const uniqueIds = [...new Set(optionIds)];
    let opts: KnownOptionRow[];
    if (known?.optionsByMenuItemId) {
      const wanted = new Set(uniqueIds);
      opts = (known.optionsByMenuItemId.get(menuItemId) ?? []).filter((o) => wanted.has(o.option_id));
    } else {
      const placeholders = uniqueIds.map(() => "?").join(",");
      const optRows = await db.prepare(
        `SELECT o.id AS option_id, o.name AS name, o.price_delta_poisha,
                g.id AS group_id, g.name AS group_name, g.min_select, g.max_select
         FROM modifier_options o JOIN modifier_groups g ON g.id = o.group_id
         WHERE o.id IN (${placeholders}) AND g.menu_item_id = ? AND o.is_available = 1`,
      )
        .bind(...uniqueIds, menuItemId)
        .all<KnownOptionRow>();
      opts = optRows.results ?? [];
    }
    if (opts.length !== uniqueIds.length) return { ok: false, status: 422, error: "invalid_modifier" };

    const byGroup = new Map<string, { count: number; min: number; max: number }>();
    for (const o of opts) {
      const g = byGroup.get(o.group_id) ?? { count: 0, min: o.min_select, max: o.max_select };
      g.count += 1;
      byGroup.set(o.group_id, g);
      snapshot.push({
        optionId: o.option_id,
        groupName: o.group_name,
        name: o.name,
        priceDeltaPoisha: o.price_delta_poisha,
      });
    }
    for (const g of byGroup.values()) {
      if (g.count < g.min || g.count > g.max) return { ok: false, status: 422, error: "invalid_modifier_selection" };
      if (g.min > 0) requiredSelected++;
    }
    snapshot.sort((a, b2) => a.optionId.localeCompare(b2.optionId));
  }
  if (requiredSelected < item.required_groups) {
    return { ok: false, status: 422, error: "invalid_modifier_selection" };
  }

  const cart = known?.cartId ? { id: known.cartId } : await ensureCart(db, userId);
  // Multi-vendor carts are supported: items from many businesses coexist and
  // are grouped at checkout into one parent delivery (see orders.ts).

  const unitPrice = item.price_poisha + snapshot.reduce((sum, m) => sum + m.priceDeltaPoisha, 0);
  const modifiersJson = JSON.stringify(snapshot);

  const existing = known?.existingByMergeKey
    ? known.existingByMergeKey.get(`${menuItemId}|${modifiersJson}|${note ?? ""}`) ?? null
    : await db.prepare(
        "SELECT id, qty FROM cart_items WHERE cart_id = ? AND menu_item_id = ? AND IFNULL(modifiers_json,'[]') = ? AND IFNULL(note,'') = IFNULL(?, '')",
      )
        .bind(cart.id, menuItemId, modifiersJson, note)
        .first<{ id: string; qty: number }>();

  if (existing && existing.qty + qty > 20) return { ok: false, status: 422, error: "qty_limit_exceeded" };
  if (item.stock_quantity != null && (existing?.qty ?? 0) + qty > item.stock_quantity) {
    return { ok: false, status: 409, error: "insufficient_stock" };
  }
  return {
    ok: true,
    resolved: {
      cartId: cart.id,
      menuItemId,
      qty,
      note,
      modifiersJson,
      unitPrice,
      existingId: existing?.id ?? null,
      mergedQty: existing ? existing.qty + qty : qty,
    },
  };
}

/**
 * Writes a resolved line. With `extraStatements`, the cart write and the
 * extras commit in ONE D1 batch (all-or-nothing) — reorder uses this to
 * make each line's cart mutation and its progress marker atomic, so a
 * crash/retry can never double-apply a line (the progress INSERT's
 * primary key aborts the whole batch on conflict).
 */
export async function executeAddLine(
  db: D1Database,
  resolved: ResolvedAddLine,
  opts?: { syncRestaurant?: boolean; extraStatements?: D1PreparedStatement[] },
): Promise<boolean> {
  const extras = opts?.extraStatements ?? [];
  // Resolve the merge identity at write time. The key/progress markers
  // remain in the same D1 transaction as the atomic increment.
  const write = db.prepare(
    `INSERT INTO cart_items (id, cart_id, menu_item_id, qty, note, modifiers_json, unit_price_poisha, created_at)
     VALUES (?, ?, ?, ?, ?, ?, ?, ?)
     ON CONFLICT(cart_id, menu_item_id, IFNULL(modifiers_json,'[]'), IFNULL(note,''))
     DO UPDATE SET qty=cart_items.qty+excluded.qty, unit_price_poisha=excluded.unit_price_poisha
     WHERE cart_items.qty+excluded.qty <= MIN(20, COALESCE(
       (SELECT stock_quantity FROM menu_items WHERE id=excluded.menu_item_id),20))`,
  ).bind(randomId(), resolved.cartId, resolved.menuItemId, resolved.qty, resolved.note, resolved.modifiersJson, resolved.unitPrice, Date.now());
  const result = extras.length ? (await db.batch([write, ...extras]))[0] : await write.run();
  if (!result?.meta?.changes) return false;
  if (opts?.syncRestaurant !== false) await syncCartRestaurant(db, resolved.cartId);
  return true;
}

function isUniqueConflict(e: unknown): boolean {
  const msg = e instanceof Error ? e.message : String(e);
  return msg.includes("UNIQUE constraint failed");
}

/**
 * Shared cart-add path used by POST /items and POST /orders/:id/reorder:
 * resolve (authoritative validation) + atomic UPSERT.
 *
 * With an idempotency key (plain POST /items), the cart write and the
 * key record commit in ONE D1 batch, so a retry after a lost response
 * (server applied, client never saw it) replays as a no-op success
 * returning the current cart instead of double-applying the quantity.
 * A unique-conflict on the key's primary key aborts the whole batch;
 * the loop's next iteration detects the recorded key and replays.
 */
export async function addLineToCart(
  db: D1Database,
  userId: string,
  line: AddCartLine,
  opts?: { syncRestaurant?: boolean; idempotencyKey?: string | null },
): Promise<AddCartLineResult> {
  const idemKey = opts?.idempotencyKey || null;
  const keyApplied = async (): Promise<boolean> => {
    if (!idemKey) return false;
    const row = await db.prepare(
      "SELECT idempotency_key FROM cart_add_requests WHERE user_id = ? AND idempotency_key = ?",
    ).bind(userId, idemKey).first<{ idempotency_key: string }>();
    return !!row;
  };
  for (let attempt = 0; attempt < 2; attempt++) {
    if (await keyApplied()) return { ok: true };
    const resolved = await resolveAddLine(db, userId, line);
    if (!resolved.ok) {
      // A simultaneous retry may have committed the last unit since the
      // first key lookup, making a new add fail the stock or quantity guard.
      if (await keyApplied()) return { ok: true };
      return { ok: false, status: resolved.status, error: resolved.error };
    }
    const extras = idemKey
      ? [db.prepare(
          "INSERT INTO cart_add_requests (user_id, idempotency_key, menu_item_id, qty, created_at) SELECT ?, ?, ?, ?, ? WHERE changes()=1",
        ).bind(userId, idemKey, line.menuItemId, line.qty, Date.now())]
      : undefined;
    try {
      const applied = await executeAddLine(db, resolved.resolved, { syncRestaurant: opts?.syncRestaurant, extraStatements: extras });
      if (!applied) {
        if (await keyApplied()) return { ok: true };
        return { ok: false, status: 422, error: "qty_limit_exceeded" };
      }
      return { ok: true };
    } catch (e) {
      if (attempt === 0 && isUniqueConflict(e)) continue;
      throw e;
    }
  }
  if (await keyApplied()) return { ok: true };
  return { ok: false, status: 409, error: "cart_update_conflict" };
}

// Read-only guest preview. The guest cart lives on the device; neither this
// snapshot nor its price is accepted by the authenticated add/checkout routes.
app.post("/guest-item", async (c) => {
  const b = await c.req.json().catch(() => null);
  if (typeof b?.menuItemId !== "string" || !b.menuItemId || b.menuItemId.length > 128 ||
      !Number.isInteger(b.qty) || b.qty < 1 || b.qty > 20 || !Array.isArray(b.optionIds) ||
      b.optionIds.length > 50 || b.optionIds.some((id: unknown) => typeof id !== "string" || id.length > 128)) {
    return c.json({ error: "menu_item_and_valid_qty_required" }, 400);
  }
  const result = await resolveAddLine(c.env.DB, "", {
    menuItemId: b.menuItemId, qty: b.qty, optionIds: b.optionIds, note: null,
  }, { cartId: "preview", existingByMergeKey: new Map() });
  if (!result.ok) return c.json({ error: result.error }, result.status as 404 | 409 | 422);
  const row = await c.env.DB.prepare(`SELECT m.name,m.image_url AS imageUrl,r.id AS restaurantId,
    r.name AS restaurantName,r.business_type AS businessType,r.delivery_mode AS deliveryMode
    FROM menu_items m JOIN restaurants r ON r.id=m.restaurant_id
    WHERE m.id=? AND m.is_hidden=0 AND r.is_active=1`).bind(b.menuItemId).first();
  if (!row) return c.json({ error: "item_unavailable" }, 404);
  return c.json({ ...row, menuItemId: b.menuItemId, unitPricePoisha: result.resolved.unitPrice,
    modifiers: parseModifiers(result.resolved.modifiersJson) });
});

app.post("/guest-visit", async (c) => {
  const b = await c.req.json().catch(() => null);
  if (typeof b?.id !== "string" || !/^[a-f0-9-]{36}$/.test(b.id) || ![1,2,3,4].includes(b.stage))
    return c.json({ error: "invalid_visit" }, 400);
  const db = c.env.DB, now = Date.now();
  if (b.stage === 4) {
    const user = await requireUser(c);
    if (!user || user.role !== "customer") return c.json({ error: "unauthorized" }, 401);
    // Only one pending attribution per account, even across multiple devices.
    await db.batch([
      db.prepare(`UPDATE guest_visits SET customer=NULL WHERE customer=? AND checkout IS NULL
        AND EXISTS (SELECT 1 FROM guest_visits WHERE id=? AND stage=3 AND started>=?)`)
        .bind(user.id,b.id,now-86400000),
      db.prepare(`UPDATE guest_visits SET stage=4,customer=?,signed_in=? WHERE id=? AND stage=3 AND started>=?`)
        .bind(user.id,now,b.id,now-86400000),
    ]);
  } else {
    await db.prepare(`INSERT INTO guest_visits(id,started,stage) VALUES(?,?,?)
      ON CONFLICT(id) DO UPDATE SET stage=excluded.stage WHERE guest_visits.stage<excluded.stage`)
      .bind(b.id,now,b.stage).run();
    if (b.stage === 1 && Math.random() < 0.02) {
      await db.prepare(`DELETE FROM guest_visits WHERE id IN
        (SELECT id FROM guest_visits WHERE started<? ORDER BY started LIMIT 100)`).bind(now-92*86400000).run();
    }
  }
  return c.json({ ok: true });
});

app.post("/items", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const menuItemId = typeof b.menuItemId === "string" ? b.menuItemId : "";
  const qty = b.qty === undefined ? 1 : b.qty;
  const noteRaw = typeof b.note === "string" ? b.note.trim() : null;
  const note = noteRaw && noteRaw !== "null" ? noteRaw.slice(0, 200) : null;
  const optionIds = Array.isArray(b.optionIds) ? b.optionIds.filter((x): x is string => typeof x === "string") : [];
  if (!menuItemId || typeof qty !== "number" || !Number.isInteger(qty) || qty < 1 || qty > 20) {
    return c.json({ error: "menu_item_and_valid_qty_required" }, 400);
  }
  const idemKey = c.req.header("Idempotency-Key")?.trim().slice(0, 200) || null;
  const result = await addLineToCart(c.env.DB, user.id, { menuItemId, qty, note, optionIds }, { idempotencyKey: idemKey });
  if (!result.ok) return c.json({ error: result.error }, result.status as 400 | 404 | 409 | 422);
  return c.json(serializeCart(await loadCartState(c.env.DB, user.id)));
});

app.patch("/items/:itemId", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const hasNote = Object.prototype.hasOwnProperty.call(b, "note");
  let noteValue: string | null = null;
  if (hasNote) {
    if (b.note === null) noteValue = null;
    else if (typeof b.note === "string") {
      const trimmed = b.note.trim();
      noteValue = trimmed === "" || trimmed === "null" ? null : trimmed.slice(0, 200);
    } else {
      return c.json({ error: "valid_note_required" }, 400);
    }
  }
  const qty = b.qty;
  if (qty !== undefined && (typeof qty !== "number" || !Number.isInteger(qty) || qty < 0 || qty > 20)) {
    return c.json({ error: "valid_qty_required" }, 400);
  }
  if (qty === undefined && !hasNote) {
    return c.json({ error: "valid_qty_required" }, 400);
  }
  const cart = await ensureCart(c.env.DB, user.id);
  const itemId = c.req.param("itemId");
  if (qty === 0) {
    await c.env.DB.prepare("DELETE FROM cart_items WHERE id = ? AND cart_id = ?").bind(itemId, cart.id).run();
  } else {
    const sets: string[] = [];
    const binds: Array<string | number | null> = [];
    if (qty !== undefined) { sets.push("qty = ?"); binds.push(qty); }
    if (hasNote) { sets.push("note = ?"); binds.push(noteValue); }
    try {
      const result = await c.env.DB.prepare(`UPDATE cart_items SET ${sets.join(", ")} WHERE id = ? AND cart_id = ?
        AND ? <= COALESCE((SELECT stock_quantity FROM menu_items WHERE id=cart_items.menu_item_id),20)`)
        .bind(...binds, itemId, cart.id, qty ?? 0).run();
      if (!result.meta.changes) return c.json({ error: "item_unavailable" }, 409);
    } catch (e) {
      if (isUniqueConflict(e)) return c.json({error:"cart_update_conflict"},409);
      throw e;
    }
  }
  // If the last item was removed, detach the restaurant/promo so a fresh cart can start.
  const remaining = await c.env.DB.prepare("SELECT COUNT(*) AS n FROM cart_items WHERE cart_id = ?")
    .bind(cart.id)
    .first<{ n: number }>();
  if ((remaining?.n ?? 0) === 0) {
    await c.env.DB.prepare("UPDATE carts SET restaurant_id = NULL, promo_id = NULL, updated_at = ? WHERE id = ?")
      .bind(Date.now(), cart.id)
      .run();
  } else {
    await syncCartRestaurant(c.env.DB, cart.id);
  }
  return c.json(serializeCart(await loadCartState(c.env.DB, user.id)));
});

app.delete("/items/:itemId", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const cart = await ensureCart(c.env.DB, user.id);
  await c.env.DB.prepare("DELETE FROM cart_items WHERE id = ? AND cart_id = ?")
    .bind(c.req.param("itemId"), cart.id)
    .run();
  const remaining = await c.env.DB.prepare("SELECT COUNT(*) AS n FROM cart_items WHERE cart_id = ?")
    .bind(cart.id)
    .first<{ n: number }>();
  if ((remaining?.n ?? 0) === 0) {
    await c.env.DB.prepare("UPDATE carts SET restaurant_id = NULL, promo_id = NULL, updated_at = ? WHERE id = ?")
      .bind(Date.now(), cart.id)
      .run();
  } else {
    await syncCartRestaurant(c.env.DB, cart.id);
  }
  return c.json(serializeCart(await loadCartState(c.env.DB, user.id)));
});

app.post("/promo", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const code = typeof (body as Record<string, unknown>).code === "string"
    ? ((body as Record<string, unknown>).code as string).trim().toUpperCase()
    : "";
  if (!code) return c.json({ error: "promo_code_required" }, 400);

  const promo = await c.env.DB.prepare("SELECT * FROM promos WHERE code = ?").bind(code).first<PromoRow>();
  if (!promo) return c.json({ error: "invalid_promo" }, 422);

  const state = await loadCartState(c.env.DB, user.id);
  if (!state.cart || state.items.length === 0) return c.json({ error: "cart_empty" }, 422);
  const eligibilityError = await validatePromoEligibility(
    c.env.DB, promo, user.id, state.businesses.map((b) => b.restaurantId),
  );
  if (eligibilityError) return c.json({ error: eligibilityError }, 422);
  const check = computePromo(promo, promoBaseSubtotal(state), 0);
  if (!check.applicable) return c.json({ error: "promo_min_order_not_met", minOrderPoisha: promo.min_order_poisha }, 422);

  await c.env.DB.prepare("UPDATE carts SET promo_id = ?, updated_at = ? WHERE id = ?")
    .bind(promo.id, Date.now(), state.cart.id)
    .run();
  return c.json(serializeCart(await loadCartState(c.env.DB, user.id)));
});

app.delete("/promo", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const cart = await ensureCart(c.env.DB, user.id);
  await c.env.DB.prepare("UPDATE carts SET promo_id = NULL, updated_at = ? WHERE id = ?")
    .bind(Date.now(), cart.id)
    .run();
  return c.json(serializeCart(await loadCartState(c.env.DB, user.id)));
});

export default app;
