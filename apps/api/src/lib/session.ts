import type { Env, UserRow } from "../env";
import { randomId, randomToken, sha256Hex } from "./crypto";
import { signAccessToken } from "./jwt";

export const REFRESH_TTL_MS = 30 * 24 * 60 * 60 * 1000;
export const ACCESS_TTL_SEC = 15 * 60;

export function publicUser(user: UserRow) {
  return {
    id: user.id,
    email: user.email,
    displayName: user.display_name,
    phone: user.phone,
    role: user.role,
    emailVerified: user.email_verified_at != null,
    avatarUrl: user.avatar_url ?? null,
  };
}

/** Issues an access JWT (15 min) + rotating refresh token (30 days, hashed at rest). */
export async function issueSession(db: D1Database, env: Env, user: UserRow) {
  const now = Date.now();
  const refreshToken = randomToken(32);
  await db
    .prepare(
      `INSERT INTO refresh_tokens (id,user_id,token_hash,expires_at,created_at)
       SELECT ?,id,?,?,? FROM users WHERE id=? AND is_active=1 AND access_version=?`,
    )
    .bind(randomId(), await sha256Hex(refreshToken), now + REFRESH_TTL_MS, now, user.id, user.access_version ?? 0)
    .run();

  const accessToken = await signAccessToken(
    env.JWT_SECRET,
    { sub: user.id, email: user.email, role: user.role, version: user.access_version ?? 0 },
    ACCESS_TTL_SEC,
  );

  return {
    accessToken,
    refreshToken,
    tokenType: "Bearer",
    expiresIn: ACCESS_TTL_SEC,
    user: publicUser(user),
  };
}
