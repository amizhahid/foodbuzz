import type { Context } from "hono";
import type { Env, UserRow } from "../env";
import { verifyAccessToken, type AccessTokenClaims } from "./jwt";

type AuthContext = Pick<Context<{ Bindings: Env }>, "req" | "env">;
export async function getClaims(c: AuthContext): Promise<AccessTokenClaims | null> {
  const auth = c.req.header("Authorization") ?? "";
  if (!auth.startsWith("Bearer ")) return null;
  return verifyAccessToken(c.env.JWT_SECRET, auth.slice(7).trim());
}

/** Returns the active user row for the Bearer token, or null (caller responds 401). */
export async function requireUser(c: AuthContext): Promise<UserRow | null> {
  const claims = await getClaims(c);
  if (!claims) return null;
  const user = await c.env.DB.prepare("SELECT * FROM users WHERE id = ?")
    .bind(claims.sub)
    .first<UserRow>();
  if (!user || user.is_active !== 1 || (claims.version ?? 0) !== (user.access_version ?? 0)) return null;
  return user;
}
