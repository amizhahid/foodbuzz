import { base64UrlDecode, base64UrlEncode, timingSafeEqual } from "./crypto";

/** Minimal HS256 JWT using WebCrypto (fast, no dependencies). */

export interface AccessTokenClaims {
  version?: number;
  sub: string;
  email: string;
  role: string;
  type: "access";
  iat: number;
  exp: number;
}

const encoder = new TextEncoder();

async function hmacKey(secret: string): Promise<CryptoKey> {
  return crypto.subtle.importKey(
    "raw",
    encoder.encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign", "verify"],
  );
}

export async function signAccessToken(
  secret: string,
  claims: Pick<AccessTokenClaims, "sub" | "email" | "role" | "version">,
  ttlSeconds = 15 * 60,
): Promise<string> {
  const now = Math.floor(Date.now() / 1000);
  const header = base64UrlEncode(encoder.encode(JSON.stringify({ alg: "HS256", typ: "JWT" })));
  const payloadObj: AccessTokenClaims = { ...claims, type: "access", iat: now, exp: now + ttlSeconds };
  const payload = base64UrlEncode(encoder.encode(JSON.stringify(payloadObj)));
  const key = await hmacKey(secret);
  const sig = await crypto.subtle.sign("HMAC", key, encoder.encode(`${header}.${payload}`));
  return `${header}.${payload}.${base64UrlEncode(new Uint8Array(sig))}`;
}

export async function verifyAccessToken(
  secret: string,
  token: string,
): Promise<AccessTokenClaims | null> {
  const parts = token.split(".");
  if (parts.length !== 3) return null;
  const [header, payload, signature] = parts;
  const key = await hmacKey(secret);
  const valid = await crypto.subtle.verify(
    "HMAC",
    key,
    base64UrlDecode(signature) as BufferSource,
    encoder.encode(`${header}.${payload}`),
  );
  if (!valid) return null;
  try {
    const claims = JSON.parse(new TextDecoder().decode(base64UrlDecode(payload))) as AccessTokenClaims;
    if (claims.type !== "access") return null;
    if (!claims.exp || claims.exp < Math.floor(Date.now() / 1000)) return null;
    // Re-derive expected signature string for a constant-time compare of formats.
    const expected = base64UrlEncode(
      new Uint8Array(await crypto.subtle.sign("HMAC", key, encoder.encode(`${header}.${payload}`))),
    );
    return timingSafeEqual(expected, signature) ? claims : null;
  } catch {
    return null;
  }
}
