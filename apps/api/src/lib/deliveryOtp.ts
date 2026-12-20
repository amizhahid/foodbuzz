import { timingSafeEqual } from "./crypto";

/**
 * Delivery OTP verification shared by the rider and partner "delivered"
 * transitions. The code is generated at order placement, shown only to the
 * owning customer (order-detail endpoint), and must be entered by the rider
 * at the door. Orders created before migration 0041 have no stored code and
 * are grandfathered (deliverable without one) so in-flight deliveries at
 * deploy time are never stranded.
 */

export const MAX_DELIVERY_OTP_ATTEMPTS = 5;

export type DeliveryOtpResult =
  | { ok: true }
  | { ok: false; error: string; attemptsRemaining?: number };

type OtpRow = { delivery_otp: string | null; delivery_otp_attempts: number | null };

function normalizeOtp(provided: unknown): string | null {
  if (typeof provided === "number" && Number.isInteger(provided) && provided >= 0 && provided <= 999_999) {
    return String(provided).padStart(6, "0");
  }
  if (typeof provided !== "string") return null;
  const digits = provided.replace(/\s+/g, "");
  return digits.length > 0 ? digits : null;
}

export async function verifyDeliveryOtp(
  db: D1Database,
  table: "orders" | "parent_orders",
  id: string,
  provided: unknown,
): Promise<DeliveryOtpResult> {
  const row = await db
    .prepare(`SELECT delivery_otp, delivery_otp_attempts FROM ${table} WHERE id = ?`)
    .bind(id)
    .first<OtpRow>();
  if (!row) return { ok: false, error: "order_not_found" };
  // Grandfathered order (placed before delivery OTPs existed).
  if (!row.delivery_otp) return { ok: true };

  const attempts = row.delivery_otp_attempts ?? 0;
  if (attempts >= MAX_DELIVERY_OTP_ATTEMPTS) {
    return { ok: false, error: "delivery_otp_locked", attemptsRemaining: 0 };
  }
  const code = normalizeOtp(provided);
  if (!code) return { ok: false, error: "delivery_otp_required" };

  if (!timingSafeEqual(code, row.delivery_otp)) {
    await db
      .prepare(`UPDATE ${table} SET delivery_otp_attempts = delivery_otp_attempts + 1 WHERE id = ?`)
      .bind(id)
      .run();
    return {
      ok: false,
      error: "invalid_delivery_otp",
      attemptsRemaining: Math.max(0, MAX_DELIVERY_OTP_ATTEMPTS - attempts - 1),
    };
  }
  if (attempts > 0) {
    await db
      .prepare(`UPDATE ${table} SET delivery_otp_attempts = 0 WHERE id = ?`)
      .bind(id)
      .run();
  }
  return { ok: true };
}

/** Maps a failed verification to an HTTP status + JSON body for route handlers. */
export function deliveryOtpFailure(
  result: DeliveryOtpResult,
): { status: 403 | 404 | 422; body: Record<string, unknown> } | null {
  if (result.ok) return null;
  const body: Record<string, unknown> = { error: result.error };
  if (result.attemptsRemaining !== undefined) body.attemptsRemaining = result.attemptsRemaining;
  const status = result.error === "delivery_otp_locked" ? 403 : result.error === "order_not_found" ? 404 : 422;
  return { status, body };
}
