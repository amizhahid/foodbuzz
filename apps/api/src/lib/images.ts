/**
 * Server-side image compression for the shared image store.
 *
 * Uploaded/Pixabay originals are NEVER persisted as-is when compression is
 * available: the Worker re-encodes at most 900px wide WebP (quality 78)
 * through the Cloudflare Images binding and only the compressed derivative
 * is written to D1. When the binding is unavailable (local dev, or an
 * account without Images enabled) the caller falls back to storing the
 * already size-limited bytes (≤1MB uploads; Pixabay "webformat" variants
 * are ~640px from Pixabay's CDN) — storage stays bounded either way.
 */

export interface ImagesBindingLike {
  input: (source: Uint8Array | ReadableStream) => {
    transform: (options: Record<string, unknown>) => {
      output: (options: Record<string, unknown>) => Promise<{ response: () => Response }>;
    };
  };
}

export interface CompressedImage {
  bytes: Uint8Array;
  mimeType: string;
  compressed: boolean;
}

export const STORED_IMAGE_MAX_WIDTH = 900;
export const STORED_IMAGE_QUALITY = 78;

export async function compressImageForStorage(
  images: ImagesBindingLike | undefined | null,
  bytes: Uint8Array,
  mimeType: string,
): Promise<CompressedImage> {
  if (!images || typeof images.input !== "function") {
    return { bytes, mimeType, compressed: false };
  }
  try {
    const result = await images
      .input(bytes)
      .transform({ width: STORED_IMAGE_MAX_WIDTH, fit: "scale-down" })
      .output({ format: "image/webp", quality: STORED_IMAGE_QUALITY });
    const res = result.response();
    if (!res.ok) return { bytes, mimeType, compressed: false };
    const out = new Uint8Array(await res.arrayBuffer());
    // Only keep the derivative when it actually saves space.
    if (out.length === 0 || out.length >= bytes.length) {
      return { bytes, mimeType, compressed: false };
    }
    return { bytes: out, mimeType: "image/webp", compressed: true };
  } catch {
    return { bytes, mimeType, compressed: false };
  }
}

/** Pixabay download candidates, smallest suitable first (storage saving). */
export function pixabayCandidateUrls(hit: Record<string, unknown>): string[] {
  const allowed = (v: unknown): v is string =>
    typeof v === "string" && /^https:\/\/([a-z0-9-]+\.)*pixabay\.com\//i.test(v);
  // webformatURL is Pixabay's ~640px CDN variant — plenty for menu cards and
  // typically 5–10x smaller than largeImageURL. The large variant is only a
  // fallback when the webformat download is unusable.
  return [hit.webformatURL, hit.largeImageURL].filter(allowed);
}
