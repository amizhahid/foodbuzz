import { Hono, type Context } from "hono";
import { cors } from "hono/cors";
import type { Env, UserRow } from "./env";
import { isDevOtpAllowed } from "./env";
import { generateOtpCode, randomId, randomToken, sha256Hex, timingSafeEqual } from "./lib/crypto";
import { signAccessToken } from "./lib/jwt";
import { isEmailConfigured, sendOtpEmail } from "./lib/email";
import { normalizeEmail, isOtpCode, isValidPhone } from "./lib/validate";
import { requireUser } from "./lib/auth";
import { issueSession, publicUser } from "./lib/session";
import cartApp from "./routes/cart";
import ordersApp, { paymentsApp } from "./routes/orders";
import addressesApp from "./routes/addresses";
import partnerApp, { pixabaySearchHandler, pixabaySelectHandler } from "./routes/partner";
import adminApp from "./routes/admin";
import riderApp, { publicTrackApp } from "./routes/rider";
import chatApp from "./routes/chat";
import loyaltyApp from "./routes/loyalty";
import socialApp from "./routes/social";
import passwordAuthApp from "./routes/passwordAuth";
import devicesApp from "./routes/devices";
import homeApp from "./routes/home";
import profileApp, { usersApp } from "./routes/profile";
import discoveryApp, { cuisinesByRestaurant, discoveryCacheMaxAgeSeconds, offersByRestaurant, recordBrowse, slimRestaurant, type DiscoveryRestaurantRow } from "./routes/discovery";
import categoriesApp from "./routes/categories";
import groceryApp from "./routes/grocery";
import walletApp from "./routes/wallet";
import notices from "./routes/notices";
import supportApp from "./routes/support";
import remoteConfigApp from "./routes/remoteConfig";
import { updateProfileDetails } from "./services/profile";
import { runMaintenanceCron } from "./lib/cron";
import { remindRiders } from "./routes/riderSettlement";
import { processRestaurantEscalations } from "./lib/orderRouting";
import { resolveFreshStart } from "./lib/freshStart";

export { OrderTracker } from "./lib/tracking";

const app = new Hono<{ Bindings: Env }>();

const ALLOWED_ORIGINS = new Set([
  "https://foodbuzz-web-dashboard.pages.dev",
  "https://foodbuzz-web.pages.dev",
  "https://foodbuzz.pages.dev",
  "http://localhost:5173",
  "http://127.0.0.1:5173",
  "http://localhost:3000",
]);

app.use(
  "*",
  cors({
    origin: (origin) => {
      if (!origin) return "";
      if (ALLOWED_ORIGINS.has(origin)) return origin;
      // Cloudflare Pages preview deployments: <branch>.<project>.pages.dev
      if (/^https:\/\/[a-z0-9-]+\.(foodbuzz|foodbuzz-web|foodbuzz-web-dashboard)\.pages\.dev$/.test(origin)) {
        return origin;
      }
      return "";
    },
  }),
);

app.use("*", async (c,next) => {
  c.env = await resolveFreshStart(c.env);
  if (c.env.freshState === "maintenance" && !["/health","/v1/health","/v1/admin/fresh-start",
      "/v1/auth/login/password","/v1/auth/refresh","/v1/auth/logout"].includes(c.req.path) &&
      !(c.req.path === "/v1/me" && c.req.method === "GET"))
    return c.json({error:"maintenance"},503);
  await next();
});

app.route("/v1/cart", cartApp);
app.route("/v1/orders", ordersApp);
app.route("/v1/addresses", addressesApp);
app.route("/v1/payments", paymentsApp);
app.route("/v1/partner", partnerApp);
// Pixabay search/select alias at the spec example path (same handlers,
// same partner authorization): GET /v1/images/search, POST /v1/images/from-pixabay.
const imagesApp = new Hono<{ Bindings: Env }>();
imagesApp.get("/search", pixabaySearchHandler);
imagesApp.post("/from-pixabay", pixabaySelectHandler);
app.route("/v1/images", imagesApp);
app.route("/v1/admin", adminApp);
app.route("/v1/rider", riderApp);
app.route("/v1/chat", chatApp);
app.route("/v1/loyalty", loyaltyApp);
app.route("/v1/public/track", publicTrackApp);
app.route("/v1", socialApp);
app.route("/v1/devices", devicesApp);
app.route("/v1/auth", passwordAuthApp);
app.route("/v1/home", homeApp);
app.route("/v1/profile", profileApp);
app.route("/v1/users", usersApp);
app.route("/v1/discovery", discoveryApp);
app.route("/v1/categories", categoriesApp);
app.route("/v1/grocery", groceryApp);
app.route("/v1/wallet", walletApp);
app.route("/v1/notices", notices);
app.route("/v1/support", supportApp);
app.route("/v1", remoteConfigApp);

const nowMs = () => Date.now();
const OTP_TTL_MS = 10 * 60 * 1000;
const OTP_MAX_PER_EMAIL_PER_HOUR = 10;
const REFRESH_TTL_MS = 30 * 24 * 60 * 60 * 1000;
const ACCESS_TTL_SEC = 15 * 60;

function pepper(env: Env): string {
  return env.OTP_PEPPER || env.JWT_SECRET;
}

// publicUser is imported from lib/session (single source of truth).

app.get("/", (c) => c.json({ service: "foodbuzz-api", status: "ok", version: "0.1.0" }));
app.get("/health", (c) => c.json({ status: "ok", env: c.env.ENVIRONMENT ?? "local", ts: nowMs() }));
app.get("/v1/health", (c) => c.json({ status: "ok", ts: nowMs() }));

// ── Email OTP auth ──────────────────────────────────────────────────────────

app.post("/v1/auth/email/otp/request", async (c) => {
  const body = await c.req.json().catch(() => ({}));
  const email = normalizeEmail((body as Record<string, unknown>).email);
  if (!email) return c.json({ error: "valid_email_required" }, 400);

  const devOtp = isDevOtpAllowed(c.env);
  if (!devOtp && !isEmailConfigured(c.env)) {
    return c.json({ error: "email_not_configured" }, 503);
  }

  const now = nowMs();
  const ipHash = await sha256Hex(c.req.header("CF-Connecting-IP") ?? "unknown");

  const recentForEmail = await c.env.DB.prepare(
    "SELECT COUNT(*) AS n, MAX(created_at) AS last_at FROM otp_codes WHERE email = ? AND created_at > ?",
  )
    .bind(email, now - 60 * 60 * 1000)
    .first<{ n: number; last_at: number | null }>();

  if (recentForEmail?.last_at && now - recentForEmail.last_at < 60_000) {
    return c.json({ error: "please_wait_before_resending" }, 429);
  }
  if ((recentForEmail?.n ?? 0) >= OTP_MAX_PER_EMAIL_PER_HOUR) {
    return c.json({ error: "too_many_codes_for_email" }, 429);
  }

  const recentForIp = await c.env.DB.prepare(
    "SELECT COUNT(*) AS n FROM otp_codes WHERE requested_ip_hash = ? AND created_at > ?",
  )
    .bind(ipHash, now - 60 * 60 * 1000)
    .first<{ n: number }>();
  if ((recentForIp?.n ?? 0) >= 20) return c.json({ error: "too_many_codes_from_network" }, 429);

  const code = generateOtpCode();
  const codeHash = await sha256Hex(`${email}:${code}:${pepper(c.env)}`);
  await c.env.DB.prepare(
    "INSERT INTO otp_codes (id, email, code_hash, expires_at, requested_ip_hash, created_at) VALUES (?, ?, ?, ?, ?, ?)",
  )
    .bind(randomId(), email, codeHash, now + OTP_TTL_MS, ipHash, now)
    .run();

  if (!devOtp) {
    const sent = await sendOtpEmail(c.env, email, code);
    if (!sent.ok) {
      console.error("OTP email failed", sent.status, sent.error);
      return c.json({ error: "could_not_send_email" }, 502);
    }
  }

  return c.json({ sent: true, expiresInSec: OTP_TTL_MS / 1000, ...(devOtp ? { devCode: code } : {}) });
});

app.post("/v1/auth/email/otp/verify", async (c) => {
  const body = await c.req.json().catch(() => ({}));
  const email = normalizeEmail((body as Record<string, unknown>).email);
  const code = (body as Record<string, unknown>).code;
  if (!email || !isOtpCode(code)) return c.json({ error: "email_and_6_digit_code_required" }, 400);

  const now = nowMs();
  const otp = await c.env.DB.prepare(
    "SELECT id, code_hash, attempts, expires_at FROM otp_codes WHERE email = ? AND purpose = 'login' AND consumed_at IS NULL ORDER BY created_at DESC LIMIT 1",
  )
    .bind(email)
    .first<{ id: string; code_hash: string; attempts: number; expires_at: number }>();

  if (!otp || otp.expires_at < now || otp.attempts >= 3) {
    return c.json({ error: "invalid_or_expired_code" }, 401);
  }

  const candidate = await sha256Hex(`${email}:${code}:${pepper(c.env)}`);
  if (!timingSafeEqual(candidate, otp.code_hash)) {
    await c.env.DB.prepare("UPDATE otp_codes SET attempts = attempts + 1 WHERE id = ?").bind(otp.id).run();
    return c.json({ error: "invalid_or_expired_code" }, 401);
  }

  await c.env.DB.prepare("UPDATE otp_codes SET consumed_at = ? WHERE id = ?").bind(now, otp.id).run();

  const displayNameRaw = (body as Record<string, unknown>).displayName;
  const displayName = typeof displayNameRaw === "string" ? displayNameRaw.slice(0, 80) : null;

  await c.env.DB.prepare(
    `INSERT INTO users (id, email, display_name, role, is_active, created_at, updated_at)
     VALUES (?, ?, ?, 'customer', 1, ?, ?)
     ON CONFLICT(email) DO UPDATE SET updated_at = excluded.updated_at,
       display_name = COALESCE(excluded.display_name, users.display_name)`,
  )
    .bind(randomId(), email, displayName, now, now)
    .run();

  const user = await c.env.DB.prepare("SELECT * FROM users WHERE email = ?").bind(email).first<UserRow>();
  if (!user || user.is_active !== 1) return c.json({ error: "account_disabled" }, 403);

  return c.json(await issueSession(c.env.DB, c.env, user));
});

app.post("/v1/auth/refresh", async (c) => {
  const body = await c.req.json().catch(() => ({}));
  const raw = (body as Record<string, unknown>).refreshToken;
  if (typeof raw !== "string" || !raw) return c.json({ error: "refresh_token_required" }, 400);

  const now = nowMs();
  const hash = await sha256Hex(raw);
  const row = await c.env.DB.prepare(
    "SELECT id, user_id, expires_at, revoked_at FROM refresh_tokens WHERE token_hash = ?",
  )
    .bind(hash)
    .first<{ id: string; user_id: string; expires_at: number; revoked_at: number | null }>();
  if (!row || row.revoked_at || row.expires_at < now) return c.json({ error: "invalid_refresh_token" }, 401);

  const user = await c.env.DB.prepare("SELECT * FROM users WHERE id = ?").bind(row.user_id).first<UserRow>();
  if (!user || user.is_active !== 1) return c.json({ error: "account_disabled" }, 403);

  // Only one concurrent refresh may consume the old token. Logout wins if
  // it revoked the token between the lookup and this conditional write.
  const rotation = await c.env.DB.prepare(
    "UPDATE refresh_tokens SET revoked_at = ? WHERE id = ? AND revoked_at IS NULL AND expires_at > ?",
  ).bind(now, row.id, nowMs()).run();
  if (rotation.meta.changes !== 1) return c.json({ error: "invalid_refresh_token" }, 401);
  return c.json(await issueSession(c.env.DB, c.env, user));
});

app.post("/v1/auth/logout", async (c) => {
  const body = await c.req.json().catch(() => ({}));
  const raw = (body as Record<string, unknown>).refreshToken;
  const device = (body as Record<string, unknown>).deviceToken;
  if (typeof raw === "string" && raw) {
    const hash = await sha256Hex(raw);
    await c.env.DB.prepare("UPDATE refresh_tokens SET revoked_at = ? WHERE token_hash = ?")
      .bind(nowMs(), hash)
      .run();
    // A device may already have registered to another login. Only detach
    // it from the account that owns this refresh token.
    if (typeof device === "string" && device) {
      await c.env.DB.prepare(`DELETE FROM devices WHERE token=? AND user_id IN
        (SELECT user_id FROM refresh_tokens WHERE token_hash=?)`).bind(device,hash).run();
    }
  }
  return c.json({ ok: true });
});

app.get("/v1/me", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  return c.json({ user: publicUser(user) });
});

app.patch("/v1/me", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const patch: Record<string, unknown> = {};
  if ("displayName" in body) patch.displayName = body.displayName;
  if ("phone" in body) patch.phone = body.phone;
  const res = await updateProfileDetails(c.env.DB, user, patch);
  if (!res.ok) return c.json({ error: res.error }, res.status as 400 | 422);
  const updated = await c.env.DB.prepare("SELECT * FROM users WHERE id = ?").bind(user.id).first<UserRow>();
  return c.json({ user: updated ? publicUser(updated) : null });
});

// ── Public browse (edge-cached; guest-friendly, saves Worker requests) ─────

async function edgeCached(c: Context<{ Bindings: Env }>, produce: () => Promise<Response>, maxAge = 60): Promise<Response> {
  const cache = (caches as unknown as { default?: Cache }).default;
  const cacheKey = new Request(c.req.url, { method: "GET" });
  if (cache) {
    const hit = await cache.match(cacheKey).catch(() => undefined);
    if (hit) return hit;
  }
  const res = await produce();
  if (cache && res.status === 200) {
    // Allow a producer to declare a shorter TTL (e.g. discovery page picks
    // capped by the nearest busy_until, AI1 L1); never exceed the route max.
    let ttl = maxAge;
    const declared = res.headers.get("Cache-Control")?.match(/(?:^|,)\s*max-age=(\d+)/i);
    if (declared) ttl = Math.max(0, Math.min(maxAge, Math.trunc(Number(declared[1]))));
    const clone = res.clone();
    clone.headers.set("Cache-Control", `public, max-age=${ttl}`);
    await cache.put(cacheKey, clone).catch(() => undefined);
  }
  return res;
}

app.get("/v1/restaurants", async (c) => {
  const personalized = !!c.req.header("Authorization");
  const caller = personalized ? await requireUser(c) : null;
  const userId = caller?.role === "customer" ? caller.id : null;
  if (userId) await recordBrowse(c.env.DB,userId,Date.now());
  const produce = async () => {
    const q = (c.req.query("q") ?? "").trim();
    const mode = c.req.query("deliveryMode");
    const sort = c.req.query("sort") ?? "recommended";
    const minRating = Number(c.req.query("minRating") ?? "");
    const cuisine = (c.req.query("cuisine") ?? "").trim();
    const openOnly = c.req.query("openOnly") === "1";
    const offersOnly = c.req.query("offersOnly") === "1";
    const freeDelivery = c.req.query("freeDelivery") === "1";
    const maxMinOrder = Number(c.req.query("maxMinOrder") ?? "");
    const limit = Math.min(50, Math.max(1, Number(c.req.query("limit") ?? 50) || 50));
    const offset = Math.max(0, Number(c.req.query("offset") ?? 0) || 0);
    const now = Date.now();

    // Business-type separation (backend-enforced): food surfaces default to
    // restaurants only; ?type=grocery is the explicit grocery-scope opt-in.
    const bizType = c.req.query("type") === "grocery" ? "grocery" : "restaurant";
    const where: string[] = ["r.is_active = 1", "IFNULL(r.business_type, 'restaurant') = ?"];
    const binds: unknown[] = [bizType];
    if (q) {
      // Match businesses by name/description OR by any visible, available
      // menu item (name/description/category) they sell.
      where.push(`(r.name LIKE ? OR r.description LIKE ? OR EXISTS (
        SELECT 1 FROM menu_items mi
        LEFT JOIN global_categories gc ON gc.id = mi.global_category_id
        LEFT JOIN categories cat ON cat.id = mi.category_id
        WHERE mi.restaurant_id = r.id AND IFNULL(mi.is_hidden, 0) = 0 AND mi.is_available = 1
          AND IFNULL(mi.stock_status, 'in_stock') <> 'out_of_stock'
          AND (mi.name LIKE ? OR mi.description LIKE ? OR gc.name LIKE ? OR cat.name LIKE ?)
      ))`);
      binds.push(`%${q}%`, `%${q}%`, `%${q}%`, `%${q}%`, `%${q}%`, `%${q}%`);
    }
    if (mode === "platform" || mode === "restaurant" || mode === "both") {
      where.push("(r.delivery_mode = ? OR r.delivery_mode = 'both')");
      binds.push(mode);
    }
    if (openOnly) where.push("r.is_open = 1");
    if (Number.isFinite(minRating) && minRating > 0) {
      where.push("r.rating_avg >= ?");
      binds.push(minRating);
    }
    if (Number.isFinite(maxMinOrder) && maxMinOrder > 0) {
      where.push("r.min_order_poisha <= ?");
      binds.push(maxMinOrder);
    }
    if (cuisine) {
      const globalHit = await c.env.DB.prepare("SELECT id FROM global_categories WHERE id = ?").bind(cuisine).first();
      if (globalHit) {
        where.push("EXISTS (SELECT 1 FROM menu_items mi WHERE mi.restaurant_id = r.id AND mi.global_category_id = ? AND IFNULL(mi.is_hidden, 0) = 0)");
        binds.push(cuisine);
      } else {
        where.push("EXISTS (SELECT 1 FROM categories cc WHERE cc.restaurant_id = r.id AND cc.name = ?)");
        binds.push(cuisine);
      }
    }
    if (offersOnly || freeDelivery) {
      where.push(
        `EXISTS (SELECT 1 FROM promos p WHERE p.restaurant_id = r.id AND p.is_active = 1
           AND (p.starts_at IS NULL OR p.starts_at <= ?) AND (p.ends_at IS NULL OR p.ends_at > ?)
           AND (p.usage_limit IS NULL OR p.usage_limit>p.used_count)
           AND (? IS NULL OR p.max_per_customer IS NULL OR p.max_per_customer >
             (SELECT COUNT(*) FROM promo_redemptions pr WHERE pr.promo_id=p.id AND pr.user_id=?))` +
          (freeDelivery ? " AND p.type = 'free_delivery'" : "") +
          ")",
      );
      binds.push(now, now, userId, userId);
    }
    const whereSql = where.join(" AND ");
    const orderBy =
      sort === "fastest"
        ? "r.eta_minutes IS NULL, (r.eta_minutes + CASE WHEN r.busy_until IS NOT NULL AND r.busy_until > ? THEN CASE WHEN r.busy_boost_minutes BETWEEN 1 AND 60 THEN r.busy_boost_minutes ELSE 15 END ELSE 0 END) ASC, r.rating_avg DESC"
        : sort === "price_low"
          ? "r.min_order_poisha ASC, r.rating_avg DESC"
          : "r.rating_avg DESC, r.rating_count DESC";

    const totalRow = await c.env.DB.prepare(`SELECT COUNT(*) AS n FROM restaurants r WHERE ${whereSql}`)
      .bind(...binds)
      .first<{ n: number }>();
    const pageBinds = sort === "fastest" ? [...binds, now, limit, offset] : [...binds, limit, offset];
    const rows = await c.env.DB.prepare(
      `SELECT r.id, r.name, r.slug, r.description, r.image_url, r.logo_image_id, r.cover_image_id,
              r.delivery_mode, r.rating_avg, r.rating_count, r.min_order_poisha, r.eta_minutes, r.busy_until, r.busy_boost_minutes, r.opens_at, r.closes_at, r.business_type
       FROM restaurants r WHERE ${whereSql} ORDER BY ${orderBy} LIMIT ? OFFSET ?`,
    )
      .bind(...pageBinds)
      .all<DiscoveryRestaurantRow>();

    const page = rows.results ?? [];
    const ids = page.map((r) => r.id);
    const [offers, cuisines] = await Promise.all([
      offersByRestaurant(c.env.DB, ids, now, userId),
      cuisinesByRestaurant(c.env.DB, ids),
    ]);
    const origin = new URL(c.req.url).origin;
    const items = page.map((r) => ({
      ...slimRestaurant(origin, r, offers.get(r.id) ?? null, cuisines.get(r.id) ?? null, null, now),
      // legacy snake_case fields kept for existing clients
      image_url: r.image_url && r.image_url.startsWith("/") ? `${origin}${r.image_url}` : r.image_url,
      delivery_mode: r.delivery_mode,
      rating_avg: r.rating_avg,
      rating_count: r.rating_count,
      min_order_poisha: r.min_order_poisha,
    }));

    // Food-item results for the same query (additive field; older clients
    // ignore it). Scoped to the requested business type, visible+available
    // items only, best name matches first, paginated via foodLimit/foodOffset.
    let foods: Array<Record<string, unknown>> = [];
    if (q) {
      const foodLimit = Math.min(50, Math.max(1, Number(c.req.query("foodLimit") ?? 20) || 20));
      const foodOffset = Math.max(0, Number(c.req.query("foodOffset") ?? 0) || 0);
      const like = `%${q}%`;
      const foodRows = await c.env.DB.prepare(
        `SELECT mi.id, mi.name, mi.description, mi.price_poisha, mi.image_url, mi.is_veg, mi.stock_status, mi.prep_time_min,
                gc.name AS global_category_name, cat.name AS category_name,
                r.id AS shop_id, r.name AS shop_name, r.image_url AS shop_image_url, r.logo_image_id AS shop_logo_image_id
         FROM menu_items mi
         JOIN restaurants r ON r.id = mi.restaurant_id
         LEFT JOIN global_categories gc ON gc.id = mi.global_category_id
         LEFT JOIN categories cat ON cat.id = mi.category_id
         WHERE r.is_active = 1 AND IFNULL(r.business_type, 'restaurant') = ?
           AND IFNULL(mi.is_hidden, 0) = 0 AND mi.is_available = 1
           AND IFNULL(mi.stock_status, 'in_stock') <> 'out_of_stock'
           AND (mi.name LIKE ? OR mi.description LIKE ? OR gc.name LIKE ? OR cat.name LIKE ?)
         ORDER BY (mi.name LIKE ?) DESC, r.rating_avg DESC, mi.name ASC
         LIMIT ? OFFSET ?`,
      ).bind(bizType, like, like, like, like, like, foodLimit, foodOffset).all<Record<string, unknown>>();
      foods = (foodRows.results ?? []).map((i) => ({
        id: i.id,
        name: i.name,
        description: i.description ?? null,
        pricePoisha: i.price_poisha,
        imageUrl: typeof i.image_url === "string" && i.image_url.startsWith("/") ? `${origin}${i.image_url}` : (i.image_url ?? null),
        isVeg: i.is_veg === 1,
        stockStatus: i.stock_status ?? "in_stock",
        prepTimeMin: i.prep_time_min ?? null,
        categoryName: i.global_category_name ?? i.category_name ?? null,
        shopId: i.shop_id,
        shopName: i.shop_name,
        shopImageUrl: typeof i.shop_image_url === "string" && i.shop_image_url.startsWith("/") ? `${origin}${i.shop_image_url}` : (i.shop_image_url ?? null),
        shopLogoUrl: i.shop_logo_image_id ? `${origin}/v1/partner/images/${i.shop_logo_image_id}` : null,
      }));
    }

    const cuisineRows = await c.env.DB.prepare(
      `SELECT gc.id AS id, gc.name AS name FROM global_categories gc
       WHERE gc.is_active = 1 AND EXISTS (
         SELECT 1 FROM menu_items mi JOIN restaurants r2 ON r2.id = mi.restaurant_id
         WHERE mi.global_category_id = gc.id AND r2.is_active = 1 AND IFNULL(r2.business_type, 'restaurant') = ? AND IFNULL(mi.is_hidden, 0) = 0)
       ORDER BY gc.sort_order, gc.name LIMIT 30`,
    ).bind(bizType).all<{ id: string; name: string }>();
    const cuisinesList = (cuisineRows.results ?? []).map((r) => ({ id: r.id, name: r.name }));

    const cacheMaxAge = discoveryCacheMaxAgeSeconds(page, now, 20);
    return c.json(
      { items, foods, total: totalRow?.n ?? items.length, limit, offset, cuisines: cuisinesList },
      200,
      { "Cache-Control": personalized ? "private, no-store" : `public, max-age=${cacheMaxAge}`, Vary:"Authorization" },
    );
  };
  return personalized ? produce() : edgeCached(c,produce,20);
});

app.get("/v1/restaurants/:id/menu", async (c) => {
  return edgeCached(c, async () => {
    const id = c.req.param("id");
    const restaurant = await c.env.DB.prepare(
      "SELECT id, name, slug, description, image_url, logo_image_id, cover_image_id, address_text, delivery_mode, rating_avg, rating_count, min_order_poisha, business_type FROM restaurants WHERE id = ? AND is_active = 1",
    )
      .bind(id)
      .first();
    if (!restaurant) return c.json({ error: "restaurant_not_found" }, 404);

    // Independent reads run in parallel (was four sequential D1 rounds on
    // every cache miss); response shape/semantics unchanged.
    const [categories, menuItems, modRows, globalCats] = await Promise.all([
      c.env.DB.prepare(
        "SELECT id, name, sort_order FROM categories WHERE restaurant_id = ? ORDER BY sort_order, name",
      )
        .bind(id)
        .all(),
      c.env.DB.prepare(
        `SELECT mi.id, mi.category_id, mi.global_category_id, gc.name AS global_category_name, mi.name, mi.description, mi.price_poisha,
                mi.compare_at_poisha, mi.image_url, mi.is_veg, mi.is_available, mi.stock_status, mi.is_featured
         FROM menu_items mi LEFT JOIN global_categories gc ON gc.id = mi.global_category_id
         WHERE mi.restaurant_id = ? AND IFNULL(mi.is_hidden, 0) = 0 ORDER BY mi.sort_order, mi.name`,
      )
        .bind(id)
        .all(),
      // Modifier groups/options per item (e.g. extra cheese, size) for the menu UI.
      c.env.DB.prepare(
        `SELECT g.id AS group_id, g.menu_item_id, g.name AS group_name, g.min_select, g.max_select,
                o.id AS option_id, o.name AS option_name, o.price_delta_poisha
         FROM modifier_groups g
         JOIN menu_items mi ON mi.id = g.menu_item_id
         LEFT JOIN modifier_options o ON o.group_id = g.id AND o.is_available = 1
         WHERE mi.restaurant_id = ?
         ORDER BY g.sort_order, o.id`,
      )
        .bind(id)
        .all<{
          group_id: string; menu_item_id: string; group_name: string; min_select: number; max_select: number;
          option_id: string | null; option_name: string | null; price_delta_poisha: number | null;
        }>(),
      c.env.DB.prepare(
        "SELECT id, name, description, image_url, sort_order FROM global_categories WHERE is_active = 1 ORDER BY sort_order, name",
      ).all<Record<string, unknown>>(),
    ]);

    interface ModifierGroupOut {
      id: string; name: string; minSelect: number; maxSelect: number;
      options: Array<{ id: string; name: string; priceDeltaPoisha: number }>;
    }
    const byItem = new Map<string, Map<string, ModifierGroupOut>>();
    for (const row of modRows.results ?? []) {
      let groups = byItem.get(row.menu_item_id);
      if (!groups) { groups = new Map(); byItem.set(row.menu_item_id, groups); }
      let group = groups.get(row.group_id);
      if (!group) {
        group = { id: row.group_id, name: row.group_name, minSelect: row.min_select, maxSelect: row.max_select, options: [] };
        groups.set(row.group_id, group);
      }
      if (row.option_id) {
        group.options.push({ id: row.option_id, name: row.option_name ?? "", priceDeltaPoisha: row.price_delta_poisha ?? 0 });
      }
    }

    const rawItems = (menuItems.results ?? []) as unknown as Array<Record<string, unknown>>;
    const items = rawItems.map((item) => ({
      ...item,
      modifiers: [...(byItem.get(String(item.id))?.values() ?? [])],
    }));

    const menuOrigin = new URL(c.req.url).origin;
    const restaurantOut = {
      ...(restaurant as Record<string, unknown>),
      businessType: ((restaurant as { business_type?: string | null }).business_type === "grocery" ? "grocery" : "restaurant"),
      logoUrl: (restaurant as { logo_image_id?: string | null }).logo_image_id
        ? `${menuOrigin}/v1/partner/images/${(restaurant as { logo_image_id?: string }).logo_image_id}`
        : null,
      coverUrl: (restaurant as { cover_image_id?: string | null }).cover_image_id
        ? `${menuOrigin}/v1/partner/images/${(restaurant as { cover_image_id?: string }).cover_image_id}`
        : null,
    };
    return c.json({
      restaurant: restaurantOut,
      categories: categories.results,
      globalCategories: (globalCats.results ?? []).map((g) => ({
        id: g.id, name: g.name, description: g.description ?? null, imageUrl: g.image_url ?? null, sortOrder: g.sort_order,
      })),
      items,
    });
  }, 20);
});

// Public: a restaurant's currently-valid coupons (for its menu page). Platform coupons are excluded.
app.get("/v1/restaurants/:id/coupons", async (c) => {
    const caller = await requireUser(c);
    c.header("Cache-Control", "private, no-store");
    if (caller && caller.role !== "customer") return c.json({ items: [] });
    const id = c.req.param("id");
    const restaurant = await c.env.DB.prepare("SELECT id FROM restaurants WHERE id = ? AND is_active = 1")
      .bind(id)
      .first<{ id: string }>();
    if (!restaurant) return c.json({ error: "restaurant_not_found" }, 404);
    const { eligibleCoupons } = await import("./routes/cart");
    const items = (await eligibleCoupons(c.env.DB, id, caller?.id ?? null))
      .map((rp) => ({
        code: rp.code,
        campaignName: rp.campaign_name ?? null,
        description: rp.description ?? null,
        type: rp.type,
        value: rp.value,
        maxDiscountPoisha: rp.max_discount_poisha,
        minOrderPoisha: rp.min_order_poisha,
        endsAt: rp.ends_at,
      }));
    return c.json({ items });
});

app.notFound((c) => c.json({ error: "not_found" }, 404));
app.onError((err, c) => {
  if (err.message === "image_processing_unavailable") return c.json({error:err.message},503);
  console.error(err);
  return c.json({ error: "internal_error" }, 500);
});

const scheduled = (_event: ScheduledEvent, bindings: Env, ctx: ExecutionContext) => {
  ctx.waitUntil(resolveFreshStart(bindings).then(async env => {
    if (env.freshState === "maintenance") return;
    await Promise.all([
      remindRiders(env, _event.scheduledTime),
      // Staging checks restaurant windows each minute; keep the original
      // five-minute cadence for the more expensive maintenance tasks.
      ...(env.ENVIRONMENT !== "staging" || Math.floor(_event.scheduledTime / 60000) % 5 === 0
        ? [runMaintenanceCron(env.DB).then((result) => console.log(JSON.stringify({ evt: "maintenance_cron", ...result })))]
        : []),
      processRestaurantEscalations(env.DB, env, { executionCtx: ctx }).then((result) => console.log(JSON.stringify({ evt: "restaurant_escalation_cron", ...result }))),
    ]);
  }).catch((error) => console.error("maintenance cron failed", error instanceof Error ? error.message : String(error))));
};

export default { fetch: app.fetch, scheduled };
