/**
 * Server-side image compression for the shared image store.
 *
 * Fail closed: the database only receives the re-encoded WebP derivative.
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
  _mimeType: string,
): Promise<CompressedImage> {
  if (!images || typeof images.input !== "function") {
    throw new Error("image_processing_unavailable");
  }
  try {
    const result = await images
      .input(new Response(bytes).body!)
      .transform({ width: STORED_IMAGE_MAX_WIDTH, fit: "scale-down" })
      .output({ format: "image/webp", quality: STORED_IMAGE_QUALITY });
    const res = result.response();
    if (!res.ok || res.headers.get("content-type")?.split(";")[0] !== "image/webp")
      throw new Error("invalid_output");
    const out = new Uint8Array(await res.arrayBuffer());
    if (out.length < 30 || out.length > 1024*1024 ||
        String.fromCharCode(...out.slice(0,4)) !== "RIFF" ||
        String.fromCharCode(...out.slice(8,12)) !== "WEBP") throw new Error("invalid_output");
    const view = new DataView(out.buffer);
    const chunk = String.fromCharCode(...out.slice(12,16));
    const width = chunk === "VP8X" ? 1 + (view.getUint32(24,true) & 0xffffff)
      : chunk === "VP8L" ? 1 + (view.getUint16(21,true) & 0x3fff)
      : chunk === "VP8 " ? view.getUint16(26,true) & 0x3fff : 0;
    if (!width || width > STORED_IMAGE_MAX_WIDTH) throw new Error("invalid_output");
    return { bytes: out, mimeType: "image/webp", compressed: true };
  } catch {
    throw new Error("image_processing_unavailable");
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
