import type { Env } from "../env";

/**
 * Transactional email via Brevo free tier (300/day, no card, no domain needed —
 * verify your sender email once at brevo.com). Called over HTTPS from the Worker.
 * Swap this implementation for Resend / Cloudflare Email Sending later without
 * touching callers.
 */

export interface SendResult {
  ok: boolean;
  status?: number;
  error?: string;
}

export const isEmailConfigured = (env: Env): boolean =>
  Boolean(env.BREVO_API_KEY && env.BREVO_SENDER_EMAIL);

export async function sendOtpEmail(env: Env, to: string, code: string): Promise<SendResult> {
  if (!isEmailConfigured(env)) return { ok: false, error: "email_not_configured" };
  try {
    const res = await fetch("https://api.brevo.com/v3/smtp/email", {
      method: "POST",
      headers: {
        "api-key": env.BREVO_API_KEY as string,
        "Content-Type": "application/json",
        Accept: "application/json",
      },
      body: JSON.stringify({
        sender: { email: env.BREVO_SENDER_EMAIL, name: env.BREVO_SENDER_NAME ?? "FoodBuzz" },
        to: [{ email: to }],
        subject: "Your FoodBuzz login code",
        textContent:
          `Your FoodBuzz login code is ${code}.\n\n` +
          `It expires in 10 minutes. If you didn't request this, ignore this email — ` +
          `someone may have mistyped their address.`,
        htmlContent:
          `<p>Your FoodBuzz login code is:</p>` +
          `<p style="font-size:28px;font-weight:700;letter-spacing:4px">${code}</p>` +
          `<p>It expires in 10 minutes. If you didn't request this, ignore this email.</p>`,
      }),
    });
    if (!res.ok) return { ok: false, status: res.status, error: await res.text() };
    return { ok: true, status: res.status };
  } catch (err) {
    return { ok: false, error: err instanceof Error ? err.message : "fetch_failed" };
  }
}
