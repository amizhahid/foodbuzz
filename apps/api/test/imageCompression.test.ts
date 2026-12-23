import { describe, expect, it } from "vitest";
import {
  compressImageForStorage,
  pixabayCandidateUrls,
  type ImagesBindingLike,
} from "../src/lib/images";

const original = new Uint8Array(1000).fill(7);
const smaller = new Uint8Array(120);
smaller.set(new TextEncoder().encode("RIFF"));
smaller.set(new TextEncoder().encode("WEBPVP8 "),8);
smaller[26]=80;

function fakeBinding(output: Uint8Array, seen?: { transform?: unknown; format?: unknown }): ImagesBindingLike {
  return {
    input: () => ({
      transform: (options: Record<string, unknown>) => {
        if (seen) seen.transform = options;
        return {
          output: async (opts: Record<string, unknown>) => {
            if (seen) seen.format = opts;
            return {
              response: () =>
                new Response(output, { headers: { "Content-Type": "image/webp" } }),
            };
          },
        };
      },
    }),
  };
}

describe("compressImageForStorage", () => {
  it("stores only the compressed derivative when the binding shrinks the image", async () => {
    const seen: { transform?: unknown; format?: unknown } = {};
    const out = await compressImageForStorage(fakeBinding(smaller, seen), original, "image/jpeg");
    expect(out).toMatchObject({ mimeType: "image/webp", compressed: true });
    expect(out.bytes).toHaveLength(120);
    expect(seen.transform).toMatchObject({ width: 900, fit: "scale-down" });
    expect(seen.format).toMatchObject({ format: "image/webp", quality: 78 });
  });

  it("refuses missing bindings, invalid WebP and oversized derivatives", async () => {
    const wide=smaller.slice();
    new DataView(wide.buffer).setUint16(26,901,true);
    for(const binding of [undefined,fakeBinding(original),fakeBinding(wide)])
      await expect(compressImageForStorage(binding,original,"image/png")).rejects.toThrow("image_processing_unavailable");
  });

  it("keeps only the derivative even when larger and refuses processing failures", async () => {
    const bigger = await compressImageForStorage(fakeBinding(smaller), original.slice(0,60), "image/jpeg");
    expect(bigger.bytes).toEqual(smaller);
    const broken: ImagesBindingLike = {
      input: () => { throw new Error("binding down"); },
    };
    await expect(compressImageForStorage(broken, original, "image/jpeg")).rejects.toThrow("image_processing_unavailable");
  });
});

describe("pixabayCandidateUrls", () => {
  it("prefers the small webformat variant and falls back to large", () => {
    expect(
      pixabayCandidateUrls({
        webformatURL: "https://cdn.pixabay.com/photo_web.jpg",
        largeImageURL: "https://cdn.pixabay.com/photo_large.jpg",
      }),
    ).toEqual([
      "https://cdn.pixabay.com/photo_web.jpg",
      "https://cdn.pixabay.com/photo_large.jpg",
    ]);
  });

  it("rejects non-Pixabay and insecure URLs", () => {
    expect(
      pixabayCandidateUrls({
        webformatURL: "https://evil.com/a.jpg",
        largeImageURL: "http://cdn.pixabay.com/b.jpg",
      }),
    ).toEqual([]);
  });
});
