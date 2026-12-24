export interface Env {
  DB: D1Database;
  JWT_SECRET: string;
  OTP_PEPPER?: string;
  BREVO_API_KEY?: string;
  BREVO_SENDER_EMAIL?: string;
  BREVO_SENDER_NAME?: string;
  ALLOW_DEV_OTP?: string;
  ENVIRONMENT?: string;
  REPORTING_START_BD?: string;
  /** Optional approved candidate. Only isolated test staging can stay live before confirmation. */
  FRESH_DB?: D1Database;
  FRESH_JWT_SECRET?: string;
  FRESH_START_ID?: string;
  FRESH_TEST_DATA?: string;
  freshState?: "prepared" | "maintenance" | "active";
  /** Business wallet numbers shown to customers for manual bKash/Nagad payment. */
  BKASH_BUSINESS_NUMBER?: string;
  NAGAD_BUSINESS_NUMBER?: string;
  /** Durable Objects binding: one OrderTracker per active order (live GPS, ephemeral). */
  TRACKING: DurableObjectNamespace;
  /** Optional Firebase service-account JSON for FCM HTTP v1 push. Push is skipped when unset. */
  FIREBASE_SERVICE_ACCOUNT_JSON?: string;
  /** Optional extra pepper for password hashing (falls back to JWT_SECRET). */
  PASSWORD_PEPPER?: string;
  /** Pixabay API key (server-side only; never exposed to clients). */
  PIXABAY_API_KEY?: string;
  /** Optional Cloudflare Images binding: server-side photo compression when enabled. */
  IMAGES?: import("./lib/images").ImagesBindingLike;
}

export interface UserRow {
  access_version?: number;
  id: string;
  email: string;
  display_name: string | null;
  phone: string | null;
  role: string;
  is_active: number;
  password_hash?: string | null;
  email_verified_at?: number | null;
  avatar_url?: string | null;
  settings_json?: string | null;
  created_at: number;
}

export const isDevOtpAllowed = (env: Env): boolean =>
  env.ALLOW_DEV_OTP === "true" && env.ENVIRONMENT !== "production";
