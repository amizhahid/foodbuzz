import type { Env } from "../env";
import { base64UrlEncode } from "./crypto";

/**
 * FCM HTTP v1 push via a Firebase service account (Workers Free friendly:
 * one OAuth token cached in module memory, one HTTPS call per device).
 * Only the external delivery is skipped without FIREBASE_SERVICE_ACCOUNT_JSON —
 * order flows never depend on push succeeding.
 */

interface ServiceAccount {
  project_id: string;
  client_email: string;
  private_key: string;
}

let cachedToken: { token: string; expiresAtMs: number; cacheKey: string } | null = null;

export function pemToDer(pem: string): Uint8Array {
  // Service-account PEMs use five-dash headers. Also tolerate literal "\n"
  // sequences left behind by double-escaped secret values.
  const b64 = pem
    .replace(/-----BEGIN (?:RSA )?PRIVATE KEY-----/g, "")
    .replace(/-----END (?:RSA )?PRIVATE KEY-----/g, "")
    .replace(/\\r\\n|\\n|\\r/g, "")
    .replace(/\s+/g, "");
  const binary = atob(b64);
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

export async function getAccessToken(sa: ServiceAccount): Promise<string> {
  const cacheKey = `${sa.project_id}:${sa.client_email}`;
  const now = Date.now();
  if (cachedToken && cachedToken.cacheKey === cacheKey && cachedToken.expiresAtMs > now + 60_000) {
    return cachedToken.token;
  }
  const encoder = new TextEncoder();
  const header = base64UrlEncode(encoder.encode(JSON.stringify({ alg: "RS256", typ: "JWT" })));
  const payload = base64UrlEncode(
    encoder.encode(
      JSON.stringify({
        iss: sa.client_email,
        scope: "https://www.googleapis.com/auth/firebase.messaging",
        aud: "https://oauth2.googleapis.com/token",
        iat: Math.floor(now / 1000),
        exp: Math.floor(now / 1000) + 3600,
      }),
    ),
  );
  const key = await crypto.subtle.importKey(
    "pkcs8",
    pemToDer(sa.private_key) as BufferSource,
    { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, encoder.encode(`${header}.${payload}`));
  const jwt = `${header}.${payload}.${base64UrlEncode(new Uint8Array(signature))}`;

  const res = await fetch("https://oauth2.googleapis.com/token", {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion: jwt,
    }).toString(),
  });
  if (!res.ok) throw new Error(`oauth token failed: ${res.status}`);
  const json = (await res.json()) as { access_token: string; expires_in?: number };
  cachedToken = {
    token: json.access_token,
    expiresAtMs: now + (json.expires_in ?? 3600) * 1000,
    cacheKey,
  };
  return json.access_token;
}

export interface PushResult {
  sent: number;
  skipped: boolean;
}

export async function sendPushToUser(
  db: D1Database,
  env: Env,
  userId: string,
  title: string,
  body: string,
  data: Record<string, string> = {},
): Promise<PushResult> {
  // The in-app inbox works without Google Play Services or FCM credentials.
  const noticeId = crypto.randomUUID();
  try {
    await db.prepare(`INSERT INTO user_notices(id,user_id,kind,title,body,order_id,workspace,order_code,created_at)
      VALUES (?,?,?,?,?,?,?,?,?)`).bind(noticeId,userId,data.type || "update",title,body,data.orderId || null,
        data.workspace || null,data.orderCode || null,Date.now()).run();
    data = { ...data, noticeId };
  } catch {
    console.warn("Could not save inbox notice");
  }
  if (!env.FIREBASE_SERVICE_ACCOUNT_JSON) return { sent: 0, skipped: true };
  let sa: ServiceAccount;
  try {
    sa = JSON.parse(env.FIREBASE_SERVICE_ACCOUNT_JSON) as ServiceAccount;
    if (!sa.project_id || !sa.client_email || !sa.private_key) {
      console.warn("FCM skipped: service account missing project_id/client_email/private_key");
      return { sent: 0, skipped: true };
    }
  } catch {
    console.warn("FCM skipped: FIREBASE_SERVICE_ACCOUNT_JSON is not valid JSON");
    return { sent: 0, skipped: true };
  }

  const devices = await db
    .prepare(`SELECT d.id, d.token FROM devices d JOIN users u ON u.id=d.user_id
      WHERE d.user_id = ? AND u.is_active=1
      AND coalesce(json_extract(CASE WHEN json_valid(u.settings_json) THEN u.settings_json ELSE '{}' END,'$.notificationsEnabled'),1) != 0`)
    .bind(userId)
    .all<{ id: string; token: string }>();
  const rows = devices.results ?? [];
  if (rows.length === 0) {
    console.warn("FCM skipped: no registered devices for user");
    return { sent: 0, skipped: true };
  }

  let accessToken: string;
  try {
    accessToken = await getAccessToken(sa);
  } catch (e) {
    console.error("FCM access token failed", e);
    return { sent: 0, skipped: true };
  }

  let sent = 0;
  for (const device of rows) {
    try {
      const res = await fetch(
        `https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`,
        {
          method: "POST",
          headers: {
            Authorization: `Bearer ${accessToken}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            message: {
              token: device.token,
              // The Android service localizes updates in foreground and background.
              android: { priority: "high" },
              data: { ...data, title, body },
            },
          }),
        },
      );
      if (res.ok) {
        sent++;
      } else {
        const text = await res.text().catch(() => "");
        if (text.includes("UNREGISTERED") || text.includes("INVALID_ARGUMENT")) {
          await db.prepare("DELETE FROM devices WHERE id = ?").bind(device.id).run();
        } else {
          console.error("FCM send failed", res.status, text.slice(0, 200));
        }
      }
    } catch (e) {
      console.error("FCM send error", e);
    }
  }
  return { sent, skipped: false };
}

export async function sendPushToAdmins(
  db: D1Database,
  env: Env,
  title: string,
  body: string,
  data: Record<string, string> = {},
): Promise<PushResult> {
  const admins = await db.prepare("SELECT id FROM users WHERE role = 'admin' AND is_active = 1").all<{ id: string }>();
  let sent = 0;
  let skipped = !env.FIREBASE_SERVICE_ACCOUNT_JSON;
  for (const admin of admins.results ?? []) {
    const r = await sendPushToUser(db, env, admin.id, title, body, data);
    sent += r.sent;
    skipped = skipped && r.skipped;
  }
  return { sent, skipped };
}

/** Fire-and-forget push after the response is sent (best-effort, never fails the request). */
export function pushInBackground(
  ctx: { executionCtx?: { waitUntil: (promise: Promise<unknown>) => void } },
  promise: Promise<unknown>,
): void {
  const safe = promise.catch(() => undefined);
  try {
    ctx.executionCtx?.waitUntil(safe);
  } catch {
    // No execution context (e.g. unit tests): the promise is already running.
  }
}
