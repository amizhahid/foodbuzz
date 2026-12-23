import type { Env, UserRow } from "../env";
import { randomId } from "../lib/crypto";
import { compressImageForStorage, type ImagesBindingLike } from "../lib/images";
import { isValidPhone } from "../lib/validate";
import { publicUser } from "../lib/session";

/**
 * ONE unified profile-management service for every role.
 *
 * Customer / restaurant / rider / admin all share this module: role-based
 * capabilities (`ROLE_PROFILE_CONFIG`) decide which fields are visible,
 * which images may be uploaded, which settings exist and which backend
 * operations are authorized. Ownership is always derived from the
 * authenticated actor here (backend-enforced) — never from client input.
 * Adding a role or feature = one config entry + (if needed) one section
 * in the shared Android settings component, not a new system.
 */

export type ProfileRole = "customer" | "restaurant" | "rider" | "admin";

export interface RoleProfileConfig {
  role: ProfileRole;
  canEditPhoto: boolean;
  canChangePassword: boolean;
  canEditNotifications: boolean;
  /** none: no branding. own: only own restaurant. any: authorized admin. */
  brandingAccess: "none" | "own" | "any";
  canManageVerification: boolean;
}

export const ROLE_PROFILE_CONFIG: Record<ProfileRole, RoleProfileConfig> = {
  customer: {
    role: "customer",
    canEditPhoto: true,
    canChangePassword: true,
    canEditNotifications: true,
    brandingAccess: "none",
    canManageVerification: false,
  },
  restaurant: {
    role: "restaurant",
    canEditPhoto: true,
    canChangePassword: true,
    canEditNotifications: true,
    brandingAccess: "own",
    canManageVerification: false,
  },
  rider: {
    role: "rider",
    canEditPhoto: true,
    canChangePassword: true,
    canEditNotifications: true,
    brandingAccess: "none",
    canManageVerification: false,
  },
  admin: {
    role: "admin",
    canEditPhoto: true,
    canChangePassword: true,
    canEditNotifications: true,
    brandingAccess: "any",
    canManageVerification: true,
  },
};

export function configForRole(role: string): RoleProfileConfig {
  return ROLE_PROFILE_CONFIG[role as ProfileRole] ?? ROLE_PROFILE_CONFIG.customer;
}

// ── Shared image infrastructure (menu photos, branding, avatars) ─────────────

export const IMAGE_TYPES = ["image/jpeg", "image/png", "image/webp"];
export const MAX_IMAGE_BYTES = 1024 * 1024;
export const MAX_GALLERY_IMAGES = 12;

export interface ImageSourceAttribution {
  pixabayId: number;
  pageUrl: string;
  contributor: string;
}

/** Stores uploaded image bytes in the shared image store; returns the image id.
 *  Only the WebP derivative is persisted; processing failures abort the upload. */
export async function storeImageBytes(
  db: D1Database,
  bytes: Uint8Array,
  mimeType: string,
  source?: ImageSourceAttribution,
  images?: ImagesBindingLike | null,
): Promise<string> {
  const stored = await compressImageForStorage(images ?? null, bytes, mimeType);
  const id = randomId();
  await db
    .prepare(
      "INSERT INTO menu_images (id, mime_type, data, created_at, pixabay_id, pixabay_page_url, pixabay_contributor) VALUES (?, ?, ?, ?, ?, ?, ?)",
    )
    .bind(
      id, stored.mimeType, stored.bytes, Date.now(),
      source?.pixabayId ?? null,
      source?.pageUrl ?? null,
      source?.contributor ?? null,
    )
    .run();
  return id;
}

export function imagePublicUrl(origin: string, id: string | null | undefined): string | null {
  return id ? `${origin}/v1/partner/images/${id}` : null;
}

/** D1 BLOBs can surface as ArrayBuffer / typed array / number[] depending on driver. */
export function decodeImageBlob(raw: unknown): Uint8Array {
  if (raw instanceof ArrayBuffer) return new Uint8Array(raw);
  if (ArrayBuffer.isView(raw)) {
    return new Uint8Array(raw.buffer.slice(raw.byteOffset, raw.byteOffset + raw.byteLength));
  }
  if (Array.isArray(raw)) return Uint8Array.from(raw as number[]);
  return new Uint8Array(raw as ArrayBuffer);
}

export function parseGalleryIds(raw: unknown): string[] {
  if (typeof raw !== "string" || !raw.trim()) return [];
  try {
    const parsed = JSON.parse(raw) as unknown;
    if (!Array.isArray(parsed)) return [];
    return parsed.filter((v): v is string => typeof v === "string").slice(0, MAX_GALLERY_IMAGES);
  } catch {
    return [];
  }
}

export interface BrandingFields {
  logoImageId: string | null;
  logoUrl: string | null;
  coverImageId: string | null;
  coverUrl: string | null;
  galleryImageIds: string[];
  galleryUrls: string[];
}

/** Serializes a restaurant row's branding references to public URLs. */
export function serializeBranding(
  r: { logo_image_id?: string | null; cover_image_id?: string | null; gallery_image_ids?: string | null },
  origin: string,
): BrandingFields {
  const gallery = parseGalleryIds(r.gallery_image_ids);
  return {
    logoImageId: r.logo_image_id ?? null,
    logoUrl: imagePublicUrl(origin, r.logo_image_id),
    coverImageId: r.cover_image_id ?? null,
    coverUrl: imagePublicUrl(origin, r.cover_image_id),
    galleryImageIds: gallery,
    galleryUrls: gallery.map((id) => `${origin}/v1/partner/images/${id}`),
  };
}

// ── Profile details (shared validation for /v1/me and /v1/profile) ───────────

export type ServiceResult = { ok: true } | { ok: false; error: string; status: number };

export async function updateProfileDetails(
  db: D1Database,
  user: UserRow,
  patch: Record<string, unknown>,
): Promise<ServiceResult> {
  const updates: string[] = [];
  const values: Array<string | number | null> = [];
  if ("displayName" in patch) {
    if (typeof patch.displayName !== "string" && patch.displayName !== null) {
      return { ok: false, error: "valid_name_required", status: 400 };
    }
    updates.push("display_name = ?");
    const name = typeof patch.displayName === "string" ? patch.displayName.trim().slice(0, 80) : "";
    values.push(name === "" ? null : name);
  }
  if ("phone" in patch) {
    if (patch.phone !== null && !isValidPhone(patch.phone)) {
      return { ok: false, error: "valid_phone_required", status: 400 };
    }
    updates.push("phone = ?");
    values.push(patch.phone === null ? null : (patch.phone as string));
  }
  if (updates.length === 0) return { ok: false, error: "nothing_to_update", status: 400 };
  updates.push("updated_at = ?");
  values.push(Date.now(), user.id);
  await db.prepare(`UPDATE users SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  return { ok: true };
}

// ── Per-user settings (notification preferences, all roles) ──────────────────

export interface ProfileSettings {
  notificationsEnabled: boolean;
  offersEnabled: boolean;
}

export function parseSettings(raw: unknown): ProfileSettings {
  let parsed: Record<string, unknown> = {};
  if (typeof raw === "string" && raw.trim()) {
    try {
      parsed = JSON.parse(raw) as Record<string, unknown>;
    } catch {
      parsed = {};
    }
  }
  return {
    notificationsEnabled: parsed.notificationsEnabled !== false,
    // Offers are on by default; only an explicit opt-out disables them.
    offersEnabled: parsed.offersEnabled !== false,
  };
}

export async function updateSettings(
  db: D1Database,
  user: UserRow,
  patch: Record<string, unknown>,
): Promise<{ ok: true; settings: ProfileSettings } | { ok: false; error: string; status: number }> {
  const current = parseSettings(user.settings_json);
  const next: ProfileSettings = { ...current };
  for (const key of ["notificationsEnabled", "offersEnabled"] as const) {
    if (key in patch) {
      if (typeof patch[key] !== "boolean") return { ok: false, error: "valid_settings_required", status: 422 };
      next[key] = patch[key] as boolean;
    }
  }
  await db
    .prepare("UPDATE users SET settings_json = ?, updated_at = ? WHERE id = ?")
    .bind(JSON.stringify(next), Date.now(), user.id)
    .run();
  return { ok: true, settings: next };
}

// ── Avatars (per-user; never shared with restaurant branding records) ────────

export function avatarPath(userId: string): string {
  return `/v1/users/${userId}/avatar`;
}

export async function deleteAvatar(db: D1Database, userId: string): Promise<void> {
  await db.prepare("DELETE FROM user_avatars WHERE user_id = ?").bind(userId).run();
  await db.prepare("UPDATE users SET avatar_url = NULL, updated_at = ? WHERE id = ?").bind(Date.now(), userId).run();
}

export function avatarPublicUrl(origin: string, user: UserRow): string | null {
  const stored = user.avatar_url;
  if (!stored) return null;
  return stored.startsWith("http") ? stored : `${origin}${stored}`;
}

export async function saveAvatar(
  db: D1Database,
  userId: string,
  bytes: Uint8Array,
  mimeType: string,
  images?: ImagesBindingLike | null,
): Promise<string> {
  const stored = await compressImageForStorage(images ?? null, bytes, mimeType);
  await db
    .prepare(
      "INSERT INTO user_avatars (user_id, mime_type, data, updated_at) VALUES (?, ?, ?, ?) " +
        "ON CONFLICT(user_id) DO UPDATE SET mime_type = excluded.mime_type, data = excluded.data, updated_at = excluded.updated_at",
    )
    .bind(userId, stored.mimeType, stored.bytes, Date.now())
    .run();
  const path = avatarPath(userId);
  await db.prepare("UPDATE users SET avatar_url = ?, updated_at = ? WHERE id = ?").bind(path, Date.now(), userId).run();
  return path;
}

// ── Restaurant branding (owner-only for partners; authorized admins any) ─────

async function imageExists(db: D1Database, id: string): Promise<boolean> {
  const row = await db.prepare("SELECT id FROM menu_images WHERE id = ?").bind(id).first();
  return row != null;
}

export async function updateRestaurantBranding(
  db: D1Database,
  actor: UserRow,
  restaurantId: string,
  patch: Record<string, unknown>,
): Promise<ServiceResult> {
  const cfg = configForRole(actor.role);
  if (cfg.brandingAccess === "none") return { ok: false, error: "branding_not_allowed", status: 403 };
  const restaurant = await db
    .prepare("SELECT id, owner_user_id FROM restaurants WHERE id = ?")
    .bind(restaurantId)
    .first<{ id: string; owner_user_id: string | null }>();
  if (!restaurant) return { ok: false, error: "restaurant_not_found", status: 404 };
  // Owners may only touch their own restaurant's branding (404: don't leak others).
  if (cfg.brandingAccess === "own" && restaurant.owner_user_id !== actor.id) {
    return { ok: false, error: "restaurant_not_found", status: 404 };
  }

  const updates: string[] = [];
  const values: Array<string | number> = [];
  if ("logoImageId" in patch) {
    const v = patch.logoImageId;
    if (v !== null && (typeof v !== "string" || !(await imageExists(db, v)))) {
      return { ok: false, error: "valid_image_required", status: 422 };
    }
    updates.push("logo_image_id = ?");
    values.push(v as string);
  }
  if ("coverImageId" in patch) {
    const v = patch.coverImageId;
    if (v !== null && (typeof v !== "string" || !(await imageExists(db, v)))) {
      return { ok: false, error: "valid_image_required", status: 422 };
    }
    updates.push("cover_image_id = ?");
    values.push(v as string);
  }
  if ("galleryImageIds" in patch) {
    const v = patch.galleryImageIds;
    if (!Array.isArray(v) || v.length > MAX_GALLERY_IMAGES || !v.every((x) => typeof x === "string")) {
      return { ok: false, error: "valid_gallery_required", status: 422 };
    }
    for (const id of v as string[]) {
      if (!(await imageExists(db, id))) return { ok: false, error: "valid_image_required", status: 422 };
    }
    updates.push("gallery_image_ids = ?");
    values.push(JSON.stringify(v));
  }
  if (updates.length === 0) return { ok: false, error: "nothing_to_update", status: 400 };
  updates.push("updated_at = ?");
  values.push(Date.now(), restaurantId);
  await db.prepare(`UPDATE restaurants SET ${updates.join(", ")} WHERE id = ?`).bind(...values).run();
  return { ok: true };
}

// ── Unified profile payload (single source for every workspace) ─────────────

export async function buildProfile(
  db: D1Database,
  origin: string,
  user: UserRow,
): Promise<Record<string, unknown>> {
  const capabilities = configForRole(user.role);

  let restaurant: Record<string, unknown> | null = null;
  if (capabilities.brandingAccess !== "none") {
    const row = await db
      .prepare("SELECT * FROM restaurants WHERE owner_user_id = ? ORDER BY created_at LIMIT 1")
      .bind(user.id)
      .first<Record<string, unknown>>();
    if (row) {
      restaurant = {
        id: row.id,
        name: row.name,
        ...serializeBranding(
          {
            logo_image_id: (row.logo_image_id as string | null) ?? null,
            cover_image_id: (row.cover_image_id as string | null) ?? null,
            gallery_image_ids: (row.gallery_image_ids as string | null) ?? null,
          },
          origin,
        ),
        imageUrl: (row.image_url as string | null) ?? null,
      };
    }
  }

  let rider: Record<string, unknown> | null = null;
  if (user.role === "rider") {
    const row = await db
      .prepare("SELECT vehicle_type, vehicle_number, is_verified, is_online FROM riders WHERE user_id = ?")
      .bind(user.id)
      .first<Record<string, unknown>>();
    if (row) {
      rider = {
        vehicleType: row.vehicle_type ?? null,
        vehicleNumber: row.vehicle_number ?? null,
        isVerified: row.is_verified === 1,
        isOnline: row.is_online === 1,
      };
    }
  }

  return {
    user: { ...publicUser(user), avatarUrl: avatarPublicUrl(origin, user) },
    capabilities,
    settings: parseSettings(user.settings_json),
    restaurant,
    rider,
  };
}
