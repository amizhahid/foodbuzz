/**
 * Pixabay image-search helpers (pure, unit-tested). The API key itself lives
 * only in the PIXABAY_API_KEY Worker secret — never sent to clients.
 */

export interface PixabayResultImage {
  id: number;
  previewUrl: string;
  fullUrl: string;
  sourcePage: string;
  contributor: string;
  width: number;
  height: number;
}

export type PixabaySearchParams =
  | { ok: true; q: string; page: number; perPage: number }
  | { ok: false; error: string };

/** Validate/clamp search inputs: q 2..100 chars, page 1..10, perPage 3..20. */
export function clampPixabaySearch(
  qRaw: unknown,
  pageRaw: unknown,
  perPageRaw: unknown,
): PixabaySearchParams {
  const q = typeof qRaw === "string" ? qRaw.trim().slice(0, 100) : "";
  if (q.length < 2) return { ok: false, error: "valid_search_query_required" };
  const pageNum = Number(pageRaw ?? 1);
  const page = Number.isFinite(pageNum) ? Math.min(10, Math.max(1, Math.floor(pageNum))) : 1;
  const perNum = Number(perPageRaw ?? 12);
  const perPage = Number.isFinite(perNum) ? Math.min(20, Math.max(3, Math.floor(perNum))) : 12;
  return { ok: true, q, page, perPage };
}

/** Map one Pixabay API hit to the trimmed client shape (null when unusable). */
export function mapPixabayHit(hit: unknown): PixabayResultImage | null {
  if (!hit || typeof hit !== "object") return null;
  const h = hit as Record<string, unknown>;
  const id = h.id;
  const previewUrl = typeof h.previewURL === "string" ? h.previewURL : "";
  const large = typeof h.largeImageURL === "string" ? h.largeImageURL : "";
  const web = typeof h.webformatURL === "string" ? h.webformatURL : "";
  const fullUrl = large || web;
  if (typeof id !== "number" || !Number.isInteger(id) || id <= 0) return null;
  if (!previewUrl || !fullUrl) return null;
  return {
    id,
    previewUrl,
    fullUrl,
    sourcePage: typeof h.pageURL === "string" ? h.pageURL : "",
    contributor: typeof h.user === "string" ? h.user : "",
    width: typeof h.imageWidth === "number" ? h.imageWidth : 0,
    height: typeof h.imageHeight === "number" ? h.imageHeight : 0,
  };
}

/** Only ever download from Pixabay-owned image hosts (SSRF guard). */
export function isAllowedPixabayImageUrl(raw: unknown): boolean {
  if (typeof raw !== "string" || !raw) return false;
  try {
    const u = new URL(raw);
    return u.protocol === "https:" && (u.hostname === "pixabay.com" || u.hostname.endsWith(".pixabay.com"));
  } catch {
    return false;
  }
}

/**
 * Pixel dimensions for JPEG/PNG byte streams (no image library in Workers).
 * JPEG: scan segments for SOF0/SOF2. PNG: IHDR width/height. Null otherwise.
 */
export function parseImageDimensions(
  bytes: Uint8Array,
  mime: string,
): { width: number; height: number } | null {
  if (mime === "image/png") {
    if (bytes.length < 24) return null;
    const dv = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
    const width = dv.getUint32(16, false);
    const height = dv.getUint32(20, false);
    return width > 0 && height > 0 ? { width, height } : null;
  }
  if (mime === "image/jpeg") {
    if (bytes.length < 4 || bytes[0] !== 0xff || bytes[1] !== 0xd8) return null;
    let i = 2;
    while (i + 9 < bytes.length) {
      if (bytes[i] !== 0xff) { i++; continue; }
      const marker = bytes[i + 1];
      if (marker === 0xd9 || marker === 0xda) break; // EOI / SOS
      const len = (bytes[i + 2] << 8) | bytes[i + 3];
      if (len < 2) return null;
      if (marker === 0xc0 || marker === 0xc1 || marker === 0xc2) {
        const height = (bytes[i + 5] << 8) | bytes[i + 6];
        const width = (bytes[i + 7] << 8) | bytes[i + 8];
        return width > 0 && height > 0 ? { width, height } : null;
      }
      i += 2 + len;
    }
    return null;
  }
  return null;
}
