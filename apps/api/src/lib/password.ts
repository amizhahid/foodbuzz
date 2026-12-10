import { base64UrlDecode, base64UrlEncode, timingSafeEqual } from "./crypto";

/**
 * Password hashing: PBKDF2-HMAC-SHA256 (WebCrypto native) with a server pepper
 * (HMAC pre-hash). 50k iterations benchmarks ~6ms native — inside the Workers
 * Free 10ms CPU budget; raise the stored iteration count on the Paid plan.
 * Format: pbkdf2-sha256$<iterations>$<salt b64url>$<derived key b64url>
 */

const ITERATIONS = 50_000;
const SALT_BYTES = 16;
const KEY_BYTES = 32;

async function pepperedMaterial(password: string, pepper: string): Promise<Uint8Array> {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(pepper),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(password));
  return new Uint8Array(sig);
}

async function derive(
  password: string,
  pepper: string,
  salt: Uint8Array,
  iterations: number,
): Promise<Uint8Array> {
  const material = await pepperedMaterial(password, pepper);
  const key = await crypto.subtle.importKey("raw", material as BufferSource, "PBKDF2", false, [
    "deriveBits",
  ]);
  const bits = await crypto.subtle.deriveBits(
    { name: "PBKDF2", salt: salt as BufferSource, iterations, hash: "SHA-256" },
    key,
    KEY_BYTES * 8,
  );
  return new Uint8Array(bits);
}

export async function hashPassword(password: string, pepper: string): Promise<string> {
  const salt = crypto.getRandomValues(new Uint8Array(SALT_BYTES));
  const derived = await derive(password, pepper, salt, ITERATIONS);
  return `pbkdf2-sha256$${ITERATIONS}$${base64UrlEncode(salt)}$${base64UrlEncode(derived)}`;
}

export async function verifyPassword(
  password: string,
  pepper: string,
  stored: string,
): Promise<boolean> {
  const parts = stored.split("$");
  if (parts.length !== 4 || parts[0] !== "pbkdf2-sha256") return false;
  const iterations = Number.parseInt(parts[1], 10);
  if (!Number.isInteger(iterations) || iterations < 1 || iterations > 2_000_000) return false;
  try {
    const salt = base64UrlDecode(parts[2]);
    const derived = await derive(password, pepper, salt, iterations);
    return timingSafeEqual(base64UrlEncode(derived), parts[3]);
  } catch {
    return false;
  }
}
