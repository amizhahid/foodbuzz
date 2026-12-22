import { describe, expect, it } from "vitest";
import {
  compressImageForStorage,
  pixabayCandidateUrls,
  type ImagesBindingLike,
} from "../src/lib/images";

const original = new Uint8Array(1000).fill(7);
const smaller = new Uint8Array(120).fill(9);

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

  it("falls back to the original bytes without a binding", async () => {
    const out = await compressImageForStorage(undefined, original, "image/png");
    expect(out).toMatchObject({ mimeType: "image/png", compressed: false });
    expect(out.bytes).toBe(original);
  });

  it("keeps the original when compression would not save space or fails", async () => {
    const bigger = await compressImageForStorage(fakeBinding(new Uint8Array(2000)), original, "image/jpeg");
    expect(bigger).toMatchObject({ compressed: false });
    expect(bigger.bytes).toBe(original);
    const broken: ImagesBindingLike = {
      input: () => { throw new Error("binding down"); },
    };
    const failed = await compressImageForStorage(broken, original, "image/jpeg");
    expect(failed).toMatchObject({ compressed: false });
    expect(failed.bytes).toBe(original);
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
