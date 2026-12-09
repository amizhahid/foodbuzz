export interface Env {
  DB: D1Database;
  JWT_SECRET: string;
  OTP_PEPPER?: string;
  BREVO_API_KEY?: string;
  BREVO_SENDER_EMAIL?: string;
  BREVO_SENDER_NAME?: string;
  ALLOW_DEV_OTP?: string;
  ENVIRONMENT?: string;
}

export interface UserRow {
  id: string;
  email: string;
  display_name: string | null;
  phone: string | null;
  role: string;
  is_active: number;
  created_at: number;
}

export const isDevOtpAllowed = (env: Env): boolean =>
  env.ALLOW_DEV_OTP === "true" && env.ENVIRONMENT !== "production";
