export const API_BASE: string = (import.meta.env.VITE_API_BASE_URL ?? "http://localhost:8787").replace(/\/+$/, "");

export interface SessionUser {
  email: string;
  role: string;
}

const ACCESS_KEY = "fb_access";
const REFRESH_KEY = "fb_refresh";
const USER_KEY = "fb_user";
const LOGIN_KEY = "fb_login";

export function getStoredUser(): SessionUser | null {
  try {
    const raw = localStorage.getItem(USER_KEY);
    return raw ? (JSON.parse(raw) as SessionUser) : null;
  } catch {
    return null;
  }
}

function storeSession(accessToken: string, refreshToken: string, user: SessionUser, rotating = false) {
  if (!rotating) localStorage.setItem(LOGIN_KEY, crypto.randomUUID());
  localStorage.setItem(ACCESS_KEY, accessToken);
  localStorage.setItem(REFRESH_KEY, refreshToken);
  localStorage.setItem(USER_KEY, JSON.stringify(user));
}

export function clearSession() {
  localStorage.removeItem(LOGIN_KEY);
  localStorage.removeItem(ACCESS_KEY);
  localStorage.removeItem(REFRESH_KEY);
  localStorage.removeItem(USER_KEY);
}

export async function requestOtp(email: string): Promise<string | null> {
  const json = await rawFetch("/v1/auth/email/otp/request", {
    method: "POST",
    body: JSON.stringify({ email }),
  });
  return typeof json.devCode === "string" ? json.devCode : null;
}

export async function verifyOtp(email: string, code: string): Promise<SessionUser> {
  const json = await rawFetch("/v1/auth/email/otp/verify", {
    method: "POST",
    body: JSON.stringify({ email, code }),
  });
  const user: SessionUser = {
    email: json.user?.email ?? email,
    role: json.user?.role ?? "customer",
  };
  storeSession(json.accessToken as string, json.refreshToken as string, user);
  return user;
}

export async function loginPassword(email: string, password: string): Promise<SessionUser> {
  const json = await rawFetch("/v1/auth/login/password", {
    method: "POST",
    body: JSON.stringify({ email, password }),
  });
  const user: SessionUser = {
    email: json.user?.email ?? email,
    role: json.user?.role ?? "customer",
  };
  storeSession(json.accessToken as string, json.refreshToken as string, user);
  return user;
}

export async function registerAccount(
  payload: Record<string, unknown>,
): Promise<SessionUser> {
  const json = await rawFetch("/v1/auth/register", {
    method: "POST",
    body: JSON.stringify(payload),
  });
  const user: SessionUser = {
    email: json.user?.email ?? (payload.email as string),
    role: json.user?.role ?? "customer",
  };
  storeSession(json.accessToken as string, json.refreshToken as string, user);
  return user;
}

export async function requestPasswordReset(email: string): Promise<string | null> {
  const json = await rawFetch("/v1/auth/password/forgot/request", {
    method: "POST",
    body: JSON.stringify({ email }),
  });
  return typeof json.devCode === "string" ? json.devCode : null;
}

export async function confirmPasswordReset(
  email: string,
  code: string,
  newPassword: string,
): Promise<void> {
  await rawFetch("/v1/auth/password/forgot/confirm", {
    method: "POST",
    body: JSON.stringify({ email, code, newPassword }),
  });
}

export async function logout() {
  const refreshToken = localStorage.getItem(REFRESH_KEY);
  clearSession();
  if (refreshToken) {
    try {
      await rawFetch("/v1/auth/logout", {
        method: "POST",
        body: JSON.stringify({ refreshToken }),
      });
    } catch {
      // already signed out locally
    }
  }
}

// eslint-disable-next-line @typescript-eslint/no-explicit-any
type Json = any;

async function rawFetch(path: string, init: RequestInit): Promise<Json> {
  const res = await fetch(`${API_BASE}${path}`, {
    ...init,
    headers: { "Content-Type": "application/json", ...(init.headers ?? {}) },
  }).catch(() => {
    throw new Error("network_error");
  });
  const json = (await res.json().catch(() => ({}))) as Json;
  if (!res.ok) {
    const code = typeof json.error === "string" ? json.error : `http_${res.status}`;
    const errs = (json as { errors?: unknown }).errors;
    throw new Error(Array.isArray(errs) && errs.length ? `${code}: ${errs.join("; ")}` : code);
  }
  return json;
}

async function rotate(refreshToken: string, login: string | null): Promise<boolean> {
  try {
    const json = await rawFetch("/v1/auth/refresh", {
      method: "POST",
      body: JSON.stringify({ refreshToken }),
    });
    if (login !== localStorage.getItem(LOGIN_KEY) || localStorage.getItem(REFRESH_KEY) !== refreshToken) return false;
    const previous = getStoredUser();
    storeSession(json.accessToken as string, json.refreshToken as string, {
      email: json.user?.email ?? previous?.email ?? "",
      role: json.user?.role ?? previous?.role ?? "customer",
    }, true);
    return true;
  } catch {
    return false;
  }
}

let pendingRotation: { token: string; result: Promise<boolean> } | undefined;

async function tryRefresh(login: string | null, token: string | null): Promise<boolean> {
  if (!token || localStorage.getItem(LOGIN_KEY) !== login) return false;
  // A parallel request has already rotated this login's credentials.
  if (localStorage.getItem(REFRESH_KEY) !== token) return login !== null;
  if (pendingRotation?.token === token) return pendingRotation.result;
  const pending = { token, result: rotate(token, login) };
  pendingRotation = pending;
  try {
    return await pending.result;
  } finally {
    if (pendingRotation === pending) pendingRotation = undefined;
  }
}

export async function apiFetch<T = Json>(
  path: string,
  options: { method?: string; body?: unknown } = {},
): Promise<T> {
  const login = localStorage.getItem(LOGIN_KEY);
  const refreshToken = localStorage.getItem(REFRESH_KEY);
  const send = () => {
    const accessToken = localStorage.getItem(ACCESS_KEY);
    return fetch(`${API_BASE}${path}`, {
      method: options.method ?? "GET",
      headers: {
        "Content-Type": "application/json",
        ...(accessToken ? { Authorization: `Bearer ${accessToken}` } : {}),
      },
      body: options.body !== undefined ? JSON.stringify(options.body) : undefined,
    });
  };

  let res;
  try {
    res = await send();
  } catch {
    throw new Error("network_error");
  }
  if (res.status === 401 && (await tryRefresh(login, refreshToken)) && login === localStorage.getItem(LOGIN_KEY)) {
    try {
      res = await send();
    } catch {
      throw new Error("network_error");
    }
  }
  const json = (await res.json().catch(() => ({}))) as Json;
  if (localStorage.getItem(LOGIN_KEY) !== login) throw new Error("unauthorized");
  if (!res.ok) {
    throw new Error(typeof json.error === "string" ? json.error : `http_${res.status}`);
  }
  return json as T;
}

export const api = {
  get: <T = Json>(path: string) => apiFetch<T>(path),
  post: <T = Json>(path: string, body?: unknown) =>
    apiFetch<T>(path, { method: "POST", body: body ?? {} }),
  patch: <T = Json>(path: string, body: unknown) => apiFetch<T>(path, { method: "PATCH", body }),
  put: <T = Json>(path: string, body: unknown) => apiFetch<T>(path, { method: "PUT", body }),
  delete: <T = Json>(path: string, body?: unknown) =>
    apiFetch<T>(path, { method: "DELETE", body }),
};

export interface SettlementModelMetrics {
  orderCount: number;
  deliveredCount: number;
  gmvPoisha: number;
  deliveryFeePoisha: number;
  /** Gross bKash/Nagad receipts from verified claims (external cash only). */
  prepaidPaidPoisha: number;
  prepaidRefundedPoisha: number;
  refundDuePoisha: number;
  prepaidNetRetainedPoisha: number;
  /** Internal Wallet ledger activity; not new external receipts. */
  walletPaidPoisha: number;
  walletReversedPoisha: number;
  walletNetRetainedPoisha: number;
  codCollectedPoisha: number;
  codDuePoisha: number;
}

export interface RiderCodReconciliation {
  riderId: string;
  riderName: string | null;
  phone: string | null;
  deliveredCodOrders: number;
  codCollectedPoisha: number;
  activeCodOrders: number;
  codDuePoisha: number;
}

export interface AdminSettlements {
  days: number | null;
  generatedAt: number;
  byDeliveryModel: { platform: SettlementModelMetrics; restaurant: SettlementModelMetrics };
  riderCod: RiderCodReconciliation[];
}

export async function fetchAdminSettlements(days: number | "all" = 30): Promise<AdminSettlements> {
  const q = days === "all" ? "all" : String(days);
  return api.get<AdminSettlements>(`/v1/admin/settlements?days=${encodeURIComponent(q)}`);
}

export function friendlyError(code: string): string {
  const map: Record<string, string> = {
    payment_not_verified: "Waiting for bKash/Nagad payment verification before accepting.",
    invalid_status_transition: "That action isn't available for the order's current status.",
    invalid_delivery_otp: "Incorrect delivery code. Ask the customer to check the code in their order details.",
    delivery_otp_required: "Enter the delivery code shown by the customer.",
    delivery_otp_locked: "Too many incorrect attempts. This code is locked — ask an admin to reset it.",
    assign_rider_first: "Assign your delivery rider first.",
    no_rider_available: "No online verified rider free right now.",
    not_a_partner: "This account is not linked to a restaurant.",
    admin_only: "Admin access only.",
    trx_already_used: "This TrxID was already used — check it and try a different payment.",
    unauthorized: "Session expired — please sign in again.",
    network_error: "Could not reach the server. Check your connection and try again.",
  };
  return map[code] ?? code.replace(/_/g, " ").replace(/^\w/, (c) => c.toUpperCase());
}

export function formatTaka(poisha: number): string {
  const taka = Math.floor(poisha / 100);
  const remainder = Math.abs(poisha % 100);
  return remainder === 0 ? `Tk ${taka}` : `Tk ${taka}.${String(remainder).padStart(2, "0")}`;
}

export function formatTime(epochMs: number): string {
  return new Date(epochMs).toLocaleString("en-GB", {
    day: "2-digit",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
  });
}
