import { Hono } from "hono";
import type { Env, UserRow } from "../env";
import { isDevOtpAllowed } from "../env";
import { requireUser } from "../lib/auth";
import { generateOtpCode, randomId, sha256Hex, timingSafeEqual } from "../lib/crypto";
import {
  isEmailConfigured,
  sendEmailVerificationEmail,
  sendPasswordResetEmail,
  type SendResult,
} from "../lib/email";
import { hashPassword, verifyPassword } from "../lib/password";
import { issueSession } from "../lib/session";
import { isOtpCode, isValidLatLng, isValidPhone, normalizeEmail } from "../lib/validate";

const app = new Hono<{ Bindings: Env }>();

const OTP_TTL_MS = 10 * 60 * 1000;
const MAX_CODES_PER_EMAIL_PURPOSE_PER_HOUR = 10;

function pepper(env: Env): string {
  return env.PASSWORD_PEPPER || env.OTP_PEPPER || env.JWT_SECRET;
}

function codeHash(env: Env, purpose: string, email: string, code: string): Promise<string> {
  return sha256Hex(`${purpose}:${email}:${code}:${pepper(env)}`);
}

async function getUserByEmail(db: D1Database, email: string): Promise<UserRow | null> {
  return db.prepare("SELECT * FROM users WHERE email = ?").bind(email).first<UserRow>();
}

/** Shared "email me a code" flow for reset/verification (mirrors the login OTP rules). */
async function issueEmailCode(
  c: {
    env: Env;
    req: { header: (name: string) => string | undefined };
  },
  email: string,
  purpose: "reset" | "verify",
  send: (code: string) => Promise<SendResult>,
): Promise<{ status: number; body: Record<string, unknown> }> {
  const devOtp = isDevOtpAllowed(c.env);
  if (!devOtp && !isEmailConfigured(c.env)) {
    return { status: 503, body: { error: "email_not_configured" } };
  }
  const now = Date.now();
  const ipHash = await sha256Hex(c.req.header("CF-Connecting-IP") ?? "unknown");

  const recent = await c.env.DB.prepare(
    "SELECT COUNT(*) AS n, MAX(created_at) AS last_at FROM otp_codes WHERE email = ? AND purpose = ? AND created_at > ?",
  )
    .bind(email, purpose, now - 60 * 60 * 1000)
    .first<{ n: number; last_at: number | null }>();
  if (recent?.last_at && now - recent.last_at < 60_000) {
    return { status: 429, body: { error: "please_wait_before_resending" } };
  }
  if ((recent?.n ?? 0) >= MAX_CODES_PER_EMAIL_PURPOSE_PER_HOUR) {
    return { status: 429, body: { error: "too_many_codes_for_email" } };
  }

  const code = generateOtpCode();
  await c.env.DB.prepare(
    "INSERT INTO otp_codes (id, email, code_hash, purpose, expires_at, requested_ip_hash, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
  )
    .bind(randomId(), email, await codeHash(c.env, purpose, email, code), purpose, now + OTP_TTL_MS, ipHash, now)
    .run();

  if (!devOtp) {
    const sent = await send(code);
    if (!sent.ok) {
      console.error(`code email failed (${purpose})`, sent.status, sent.error);
      return { status: 502, body: { error: "could_not_send_email" } };
    }
  }
  return {
    status: 200,
    body: { sent: true, expiresInSec: OTP_TTL_MS / 1000, ...(devOtp ? { devCode: code } : {}) },
  };
}

async function consumeCode(
  c: { env: Env },
  email: string,
  purpose: "reset" | "verify",
  code: string,
): Promise<boolean> {
  const now = Date.now();
  const row = await c.env.DB.prepare(
    "SELECT id, code_hash, attempts, expires_at FROM otp_codes WHERE email = ? AND purpose = ? AND consumed_at IS NULL ORDER BY created_at DESC LIMIT 1",
  )
    .bind(email, purpose)
    .first<{ id: string; code_hash: string; attempts: number; expires_at: number }>();
  if (!row || row.expires_at < now || row.attempts >= 3) return false;
  const candidate = await codeHash(c.env, purpose, email, code);
  if (!timingSafeEqual(candidate, row.code_hash)) {
    await c.env.DB.prepare("UPDATE otp_codes SET attempts = attempts + 1 WHERE id = ?").bind(row.id).run();
    return false;
  }
  await c.env.DB.prepare("UPDATE otp_codes SET consumed_at = ? WHERE id = ?").bind(now, row.id).run();
  return true;
}

function slugify(input: string): string {
  const slug = input
    .toLowerCase()
    .replace(/[^a-z0-9]+/g, "-")
    .replace(/^-+|-+$/g, "")
    .slice(0, 40);
  return slug || "restaurant";
}

// ── Registration (customer / restaurant owner / rider) ──────────────────────

app.post("/register", async (c) => {
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;

  const email = normalizeEmail(b.email);
  const name = typeof b.name === "string" ? b.name.trim().slice(0, 80) : "";
  const password = typeof b.password === "string" ? b.password : "";
  const accountType = typeof b.accountType === "string" ? b.accountType : "customer";
  if (!email) return c.json({ error: "valid_email_required" }, 400);
  if (!name) return c.json({ error: "name_required" }, 400);
  if (password.length < 8 || password.length > 128) {
    return c.json({ error: "password_must_be_at_least_8_characters" }, 400);
  }
  if (!["customer", "restaurant", "rider"].includes(accountType)) {
    return c.json({ error: "invalid_account_type" }, 400);
  }
  const phone = typeof b.phone === "string" && b.phone.trim() ? b.phone.trim() : null;
  if (phone && !isValidPhone(phone)) return c.json({ error: "valid_phone_required" }, 400);

  const existing = await getUserByEmail(c.env.DB, email);
  if (existing) return c.json({ error: "email_already_registered" }, 409);

  // Role-specific payloads
  let restaurantPayload: Record<string, unknown> | null = null;
  let vehicleType: string | null = null;
  let vehicleNumber: string | null = null;
  if (accountType === "restaurant") {
    const r = (b.restaurant ?? {}) as Record<string, unknown>;
    const rName = typeof r.name === "string" && r.name.trim() ? r.name.trim().slice(0, 120) : name;
    const rAddress = typeof r.addressText === "string" ? r.addressText.trim().slice(0, 300) : "";
    // Self-registered businesses are FoodBuzz-managed delivery only. The
    // registration UI no longer offers a choice; enforce "platform" here
    // regardless of any legacy/client-sent value so new accounts can never
    // be created with own-rider/both delivery. (Admin PATCH of existing
    // businesses is untouched.)
    const mode = "platform";
    const businessType = r.businessType === undefined ? "restaurant" : r.businessType;
    if (businessType !== "restaurant" && businessType !== "grocery") {
      return c.json({ error: "invalid_business_type" }, 400);
    }
    const hasCoords = r.lat !== undefined && r.lng !== undefined && r.lat !== null && r.lng !== null;
    if (hasCoords && !isValidLatLng(r.lat, r.lng)) return c.json({ error: "invalid_coordinates" }, 400);
    restaurantPayload = {
      name: rName,
      addressText: rAddress,
      deliveryMode: mode,
      businessType,
      lat: hasCoords ? (r.lat as number) : null,
      lng: hasCoords ? (r.lng as number) : null,
    };
  }
  if (accountType === "rider") {
    const v = (b.vehicle ?? {}) as Record<string, unknown>;
    vehicleType = typeof v.type === "string" && v.type.trim() ? v.type.trim().slice(0, 40) : "Motorbike";
    vehicleNumber = typeof v.number === "string" ? v.number.trim().slice(0, 20) : "";
    if (!vehicleNumber) return c.json({ error: "vehicle_number_required" }, 400);
  }

  const role = accountType === "restaurant" ? "restaurant" : accountType === "rider" ? "rider" : "customer";
  const userId = randomId();
  const now = Date.now();
  const passwordHash = await hashPassword(password, pepper(c.env));

  const statements: D1PreparedStatement[] = [
    c.env.DB.prepare(
      `INSERT INTO users (id, email, display_name, phone, role, password_hash, is_active, created_at, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, 1, ?, ?)`,
    ).bind(userId, email, name, phone, role, passwordHash, now, now),
  ];

  let restaurantId: string | null = null;
  if (restaurantPayload) {
    restaurantId = randomId();
    let slug = slugify(String(restaurantPayload.name));
    for (let attempt = 0; attempt < 5; attempt++) {
      const clash = await c.env.DB.prepare("SELECT id FROM restaurants WHERE slug = ?").bind(slug).first();
      if (!clash) break;
      slug = `${slugify(String(restaurantPayload.name))}-${Math.random().toString(36).slice(2, 8)}`;
    }
    const businessType = restaurantPayload.businessType === "grocery" ? "grocery" : "restaurant";
    statements.push(
      c.env.DB.prepare(
        `INSERT INTO restaurants (id, owner_user_id, name, slug, description, image_url, address_text, lat, lng,
           zone_id, delivery_mode, commission_percent, is_open, is_active, rating_avg, rating_count,
           min_order_poisha, business_type, created_at, updated_at)
          VALUES (?, ?, ?, ?, NULL, NULL, ?, ?, ?, NULL, ?, ?, 0, 1, 0, 0, 0, ?, ?, ?)`,
      ).bind(
        restaurantId,
        userId,
        restaurantPayload.name,
        slug,
        restaurantPayload.addressText || null,
        restaurantPayload.lat,
        restaurantPayload.lng,
        restaurantPayload.deliveryMode,
        businessType === "grocery" ? 10 : 15,
        businessType,
        now,
        now,
      ),
    );
  }

  let riderId: string | null = null;
  if (accountType === "rider") {
    riderId = randomId();
    statements.push(
      c.env.DB.prepare(
        "INSERT INTO riders (id, user_id, vehicle_type, vehicle_number, is_online, is_verified, is_active, created_at, updated_at) VALUES (?, ?, ?, ?, 0, 0, 1, ?, ?)",
      ).bind(riderId, userId, vehicleType, vehicleNumber, now, now),
    );
  }

  await c.env.DB.batch(statements);
  const user = await getUserByEmail(c.env.DB, email);
  if (!user) return c.json({ error: "registration_failed" }, 500);
  const session = await issueSession(c.env.DB, c.env, user);
  return c.json({ ...session, accountType, restaurantId, riderId }, 201);
});

// ── Password login ──────────────────────────────────────────────────────────

async function recordAttempt(db: D1Database, email: string, ipHash: string, success: boolean) {
  await db
    .prepare("INSERT INTO password_login_attempts (id, email, ip_hash, success, created_at) VALUES (?, ?, ?, ?, ?)")
    .bind(randomId(), email, ipHash, success ? 1 : 0, Date.now())
    .run();
}

app.post("/login/password", async (c) => {
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const email = normalizeEmail(b.email);
  const password = typeof b.password === "string" ? b.password : "";
  const rawEmail = typeof b.email === "string" ? b.email.trim() : "";
  if (!email && rawEmail) return c.json({ error: "valid_email_required" }, 400);
  if (!email || !password) return c.json({ error: "email_and_password_required" }, 400);

  const now = Date.now();
  const ipHash = await sha256Hex(c.req.header("CF-Connecting-IP") ?? "unknown");
  const recentFails = await c.env.DB.prepare(
    "SELECT COUNT(*) AS n FROM password_login_attempts WHERE email = ? AND success = 0 AND created_at > ?",
  )
    .bind(email, now - 60 * 60 * 1000)
    .first<{ n: number }>();
  const ipFails = await c.env.DB.prepare(
    "SELECT COUNT(*) AS n FROM password_login_attempts WHERE ip_hash = ? AND success = 0 AND created_at > ?",
  )
    .bind(ipHash, now - 60 * 60 * 1000)
    .first<{ n: number }>();
  if ((recentFails?.n ?? 0) >= 10 || (ipFails?.n ?? 0) >= 30) {
    return c.json({ error: "too_many_login_attempts" }, 429);
  }

  const user = await getUserByEmail(c.env.DB, email);
  if (!user || user.is_active !== 1 || !user.password_hash) {
    await recordAttempt(c.env.DB, email, ipHash, false);
    return c.json({ error: "invalid_credentials" }, 401);
  }
  const ok = await verifyPassword(password, pepper(c.env), user.password_hash);
  if (!ok) {
    await recordAttempt(c.env.DB, email, ipHash, false);
    return c.json({ error: "invalid_credentials" }, 401);
  }
  await recordAttempt(c.env.DB, email, ipHash, true);
  return c.json(await issueSession(c.env.DB, c.env, user));
});

// ── Forgot password (email reset code -> new password) ──────────────────────

app.post("/password/forgot/request", async (c) => {
  const body = await c.req.json().catch(() => ({}));
  const email = normalizeEmail((body as Record<string, unknown>).email);
  if (!email) return c.json({ error: "valid_email_required" }, 400);
  const user = await getUserByEmail(c.env.DB, email);
  if (!user) {
    // Generic success: don't reveal whether the account exists.
    // (Still surfaces email_not_configured when mail isn't set up at all.)
    if (!isDevOtpAllowed(c.env) && !isEmailConfigured(c.env)) {
      return c.json({ error: "email_not_configured" }, 503);
    }
    if (isDevOtpAllowed(c.env)) {
      return c.json({ sent: true, expiresInSec: OTP_TTL_MS / 1000 });
    }
    return c.json({ sent: true, expiresInSec: OTP_TTL_MS / 1000 });
  }
  const result = await issueEmailCode(c, email, "reset", (code) =>
    sendPasswordResetEmail(c.env, email, code),
  );
  return c.json(result.body, result.status as 200 | 429 | 502 | 503);
});

app.post("/password/forgot/confirm", async (c) => {
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const email = normalizeEmail(b.email);
  const code = b.code;
  const newPassword = typeof b.newPassword === "string" ? b.newPassword : "";
  if (!email || !isOtpCode(code)) return c.json({ error: "email_and_6_digit_code_required" }, 400);
  if (newPassword.length < 8 || newPassword.length > 128) {
    return c.json({ error: "password_must_be_at_least_8_characters" }, 400);
  }
  const user = await getUserByEmail(c.env.DB, email);
  if (!user) return c.json({ error: "invalid_or_expired_code" }, 401);
  if (!(await consumeCode(c, email, "reset", code))) {
    return c.json({ error: "invalid_or_expired_code" }, 401);
  }
  const now = Date.now();
  const passwordHash = await hashPassword(newPassword, pepper(c.env));
  // Setting a new password revokes every existing refresh token (force re-login elsewhere).
  await c.env.DB.batch([
    c.env.DB.prepare("UPDATE users SET password_hash = ?, updated_at = ? WHERE id = ?")
      .bind(passwordHash, now, user.id),
    c.env.DB.prepare("UPDATE refresh_tokens SET revoked_at = ? WHERE user_id = ? AND revoked_at IS NULL")
      .bind(now, user.id),
  ]);
  return c.json({ ok: true });
});

// ── Optional email verification (never mandatory) ───────────────────────────

app.post("/email/verification/request", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const result = await issueEmailCode(c, user.email, "verify", (code) =>
    sendEmailVerificationEmail(c.env, user.email, code),
  );
  return c.json(result.body, result.status as 200 | 429 | 502 | 503);
});

app.post("/email/verify", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const code = (body as Record<string, unknown>).code;
  if (!isOtpCode(code)) return c.json({ error: "valid_6_digit_code_required" }, 400);
  if (!(await consumeCode(c, user.email, "verify", code))) {
    return c.json({ error: "invalid_or_expired_code" }, 401);
  }
  await c.env.DB.prepare("UPDATE users SET email_verified_at = ?, updated_at = ? WHERE id = ?")
    .bind(Date.now(), Date.now(), user.id)
    .run();
  return c.json({ ok: true, emailVerified: true });
});

export default app;
