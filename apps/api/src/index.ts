import { Hono, type Context } from "hono";
import { cors } from "hono/cors";
import type { Env, UserRow } from "./env";
import { isDevOtpAllowed } from "./env";
import { generateOtpCode, randomId, randomToken, sha256Hex, timingSafeEqual } from "./lib/crypto";
import { signAccessToken, verifyAccessToken, type AccessTokenClaims } from "./lib/jwt";
import { isEmailConfigured, sendOtpEmail } from "./lib/email";
import { normalizeEmail, isOtpCode } from "./lib/validate";

const app = new Hono<{ Bindings: Env }>();

app.use("*", cors({ origin: ["https://foodbuzz.pages.dev", "http://localhost:5173", "http://localhost:3000"] }));

const nowMs = () => Date.now();
const OTP_TTL_MS = 10 * 60 * 1000;
const REFRESH_TTL_MS = 30 * 24 * 60 * 60 * 1000;
const ACCESS_TTL_SEC = 15 * 60;

function pepper(env: Env): string {
  return env.OTP_PEPPER || env.JWT_SECRET;
}

function publicUser(user: UserRow) {
  return { id: user.id, email: user.email, displayName: user.display_name, phone: user.phone, role: user.role };
}

async function getClaims(c: { req: { header: (n: string) => string | undefined }; env: Env }): Promise<AccessTokenClaims | null> {
  const auth = c.req.header("Authorization") ?? "";
  if (!auth.startsWith("Bearer ")) return null;
  return verifyAccessToken(c.env.JWT_SECRET, auth.slice(7).trim());
}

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
  if ((recentForEmail?.n ?? 0) >= 5) return c.json({ error: "too_many_codes_for_email" }, 429);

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
    "SELECT id, code_hash, attempts, expires_at FROM otp_codes WHERE email = ? AND consumed_at IS NULL ORDER BY created_at DESC LIMIT 1",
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

  const refreshToken = randomToken(32);
  await c.env.DB.prepare(
    "INSERT INTO refresh_tokens (id, user_id, token_hash, expires_at, created_at) VALUES (?, ?, ?, ?, ?)",
  )
    .bind(randomId(), user.id, await sha256Hex(refreshToken), now + REFRESH_TTL_MS, now)
    .run();

  const accessToken = await signAccessToken(
    c.env.JWT_SECRET,
    { sub: user.id, email: user.email, role: user.role },
    ACCESS_TTL_SEC,
  );

  return c.json({
    accessToken,
    refreshToken,
    tokenType: "Bearer",
    expiresIn: ACCESS_TTL_SEC,
    user: publicUser(user),
  });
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

  // Rotate: revoke old token, issue a fresh pair.
  await c.env.DB.prepare("UPDATE refresh_tokens SET revoked_at = ? WHERE id = ?").bind(now, row.id).run();
  const refreshToken = randomToken(32);
  await c.env.DB.prepare(
    "INSERT INTO refresh_tokens (id, user_id, token_hash, expires_at, created_at) VALUES (?, ?, ?, ?, ?)",
  )
    .bind(randomId(), user.id, await sha256Hex(refreshToken), now + REFRESH_TTL_MS, now)
    .run();

  const accessToken = await signAccessToken(
    c.env.JWT_SECRET,
    { sub: user.id, email: user.email, role: user.role },
    ACCESS_TTL_SEC,
  );
  return c.json({ accessToken, refreshToken, tokenType: "Bearer", expiresIn: ACCESS_TTL_SEC, user: publicUser(user) });
});

app.post("/v1/auth/logout", async (c) => {
  const body = await c.req.json().catch(() => ({}));
  const raw = (body as Record<string, unknown>).refreshToken;
  if (typeof raw === "string" && raw) {
    await c.env.DB.prepare("UPDATE refresh_tokens SET revoked_at = ? WHERE token_hash = ?")
      .bind(nowMs(), await sha256Hex(raw))
      .run();
  }
  return c.json({ ok: true });
});

app.get("/v1/me", async (c) => {
  const claims = await getClaims(c);
  if (!claims) return c.json({ error: "unauthorized" }, 401);
  const user = await c.env.DB.prepare("SELECT * FROM users WHERE id = ?").bind(claims.sub).first<UserRow>();
  if (!user) return c.json({ error: "unauthorized" }, 401);
  return c.json({ user: publicUser(user) });
});

// ── Public browse (edge-cached; guest-friendly, saves Worker requests) ─────

async function edgeCached(c: Context<{ Bindings: Env }>, produce: () => Promise<Response>): Promise<Response> {
  const cache = (caches as unknown as { default?: Cache }).default;
  const cacheKey = new Request(c.req.url, { method: "GET" });
  if (cache) {
    const hit = await cache.match(cacheKey).catch(() => undefined);
    if (hit) return hit;
  }
  const res = await produce();
  if (cache && res.status === 200) {
    const clone = res.clone();
    clone.headers.set("Cache-Control", "public, max-age=60");
    await cache.put(cacheKey, clone).catch(() => undefined);
  }
  return res;
}

app.get("/v1/restaurants", async (c) => {
  return edgeCached(c, async () => {
    const q = (c.req.query("q") ?? "").trim();
    const mode = c.req.query("deliveryMode");
    const rows = q
      ? await c.env.DB.prepare(
          "SELECT id, name, slug, description, image_url, delivery_mode, rating_avg, rating_count, min_order_poisha FROM restaurants WHERE is_active = 1 AND (name LIKE ? OR description LIKE ?) ORDER BY rating_avg DESC LIMIT 50",
        )
          .bind(`%${q}%`, `%${q}%`)
          .all()
      : await c.env.DB.prepare(
          "SELECT id, name, slug, description, image_url, delivery_mode, rating_avg, rating_count, min_order_poisha FROM restaurants WHERE is_active = 1 ORDER BY rating_avg DESC LIMIT 50",
        ).all();
    let items = rows.results as unknown[];
    if (mode === "platform" || mode === "restaurant" || mode === "both") {
      items = (items as Array<{ delivery_mode: string }>).filter(
        (r) => r.delivery_mode === mode || r.delivery_mode === "both",
      );
    }
    return c.json({ items });
  });
});

app.get("/v1/restaurants/:id/menu", async (c) => {
  return edgeCached(c, async () => {
    const id = c.req.param("id");
    const restaurant = await c.env.DB.prepare(
      "SELECT id, name, slug, description, image_url, address_text, delivery_mode, rating_avg, rating_count, min_order_poisha FROM restaurants WHERE id = ? AND is_active = 1",
    )
      .bind(id)
      .first();
    if (!restaurant) return c.json({ error: "restaurant_not_found" }, 404);

    const categories = await c.env.DB.prepare(
      "SELECT id, name, sort_order FROM categories WHERE restaurant_id = ? ORDER BY sort_order, name",
    )
      .bind(id)
      .all();
    const menuItems = await c.env.DB.prepare(
      "SELECT id, category_id, name, description, price_poisha, image_url, is_veg, is_available FROM menu_items WHERE restaurant_id = ? ORDER BY sort_order, name",
    )
      .bind(id)
      .all();

    return c.json({ restaurant, categories: categories.results, items: menuItems.results });
  });
});

app.notFound((c) => c.json({ error: "not_found" }, 404));
app.onError((err, c) => {
  console.error(err);
  return c.json({ error: "internal_error" }, 500);
});

export default app;
