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

async function sendTransactional(
  env: Env,
  to: string,
  subject: string,
  intro: string,
  code: string,
): Promise<SendResult> {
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
        subject,
        textContent:
          `${intro} ${code}.\n\n` +
          `It expires in 10 minutes. If you didn't request this, ignore this email — ` +
          `someone may have mistyped their address.`,
        htmlContent:
          `<p>${intro}</p>` +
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

export function sendOtpEmail(env: Env, to: string, code: string): Promise<SendResult> {
  return sendTransactional(env, to, "Your FoodBuzz login code", "Your FoodBuzz login code is", code);
}

export function sendPasswordResetEmail(env: Env, to: string, code: string): Promise<SendResult> {
  return sendTransactional(
    env,
    to,
    "Reset your FoodBuzz password",
    "Your FoodBuzz password reset code is",
    code,
  );
}

export function sendEmailVerificationEmail(env: Env, to: string, code: string): Promise<SendResult> {
  return sendTransactional(
    env,
    to,
    "Verify your FoodBuzz email",
    "Your FoodBuzz email verification code is",
    code,
  );
}
