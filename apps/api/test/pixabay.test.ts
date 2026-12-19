import { describe, expect, it } from "vitest";
import {
  clampPixabaySearch,
  isAllowedPixabayImageUrl,
  mapPixabayHit,
  parseImageDimensions,
} from "../src/lib/pixabay";

describe("clampPixabaySearch", () => {
  it("accepts a normal query with defaults", () => {
    expect(clampPixabaySearch("chicken biryani", undefined, undefined)).toEqual({
      ok: true, q: "chicken biryani", page: 1, perPage: 12,
    });
  });
  it("rejects blank/short queries", () => {
    expect(clampPixabaySearch(" ", 1, 12)).toEqual({ ok: false, error: "valid_search_query_required" });
    expect(clampPixabaySearch("a", 1, 12)).toEqual({ ok: false, error: "valid_search_query_required" });
    expect(clampPixabaySearch(undefined, 1, 12)).toEqual({ ok: false, error: "valid_search_query_required" });
  });
  it("clamps page/perPage into range and truncates q to 100", () => {
    const r = clampPixabaySearch("x".repeat(150), 99, 500);
    expect(r.ok && r.q.length === 100 && r.page === 10 && r.perPage === 20).toBe(true);
    const r2 = clampPixabaySearch("ok food", 0, 1);
    expect(r2.ok && r2.page === 1 && r2.perPage === 3).toBe(true);
  });
});

describe("mapPixabayHit", () => {
  it("maps a full hit", () => {
    const m = mapPixabayHit({
      id: 42, previewURL: "https://cdn.pixabay.com/p.jpg", largeImageURL: "https://cdn.pixabay.com/l.jpg",
      webformatURL: "https://cdn.pixabay.com/w.jpg", pageURL: "https://pixabay.com/photos/x-42/",
      user: "chefana", imageWidth: 6000, imageHeight: 4000,
    });
    expect(m).toEqual({
      id: 42, previewUrl: "https://cdn.pixabay.com/p.jpg", fullUrl: "https://cdn.pixabay.com/l.jpg",
      sourcePage: "https://pixabay.com/photos/x-42/", contributor: "chefana", width: 6000, height: 4000,
    });
  });
  it("falls back to webformatURL and rejects unusable hits", () => {
    const m = mapPixabayHit({ id: 7, previewURL: "p", webformatURL: "w" });
    expect(m?.fullUrl).toBe("w");
    expect(mapPixabayHit({ id: "x" })).toBeNull();
    expect(mapPixabayHit({ id: 1 })).toBeNull();
    expect(mapPixabayHit(null)).toBeNull();
  });
});

describe("isAllowedPixabayImageUrl", () => {
  it("allows pixabay https hosts only", () => {
    expect(isAllowedPixabayImageUrl("https://cdn.pixabay.com/a.jpg")).toBe(true);
    expect(isAllowedPixabayImageUrl("https://pixabay.com/a.jpg")).toBe(true);
    expect(isAllowedPixabayImageUrl("http://cdn.pixabay.com/a.jpg")).toBe(false);
    expect(isAllowedPixabayImageUrl("https://evil.com/a.jpg")).toBe(false);
    expect(isAllowedPixabayImageUrl("https://pixabay.com.evil.com/a.jpg")).toBe(false);
    expect(isAllowedPixabayImageUrl(42)).toBe(false);
  });
});

describe("parseImageDimensions", () => {
  it("parses PNG IHDR", () => {
    const b = new Uint8Array(33);
    b.set([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a], 0);
    const dv = new DataView(b.buffer);
    dv.setUint32(16, 640, false);
    dv.setUint32(20, 480, false);
    expect(parseImageDimensions(b, "image/png")).toEqual({ width: 640, height: 480 });
  });
  it("parses JPEG SOF0", () => {
    // FF D8 | FF C0 len=8 precision=8 height=0x01E0 width=0x0280 ...
    const b = new Uint8Array([0xff, 0xd8, 0xff, 0xc0, 0x00, 0x11, 0x08, 0x01, 0xe0, 0x02, 0x80, 0x03, 1, 1, 1, 0, 0, 0]);
    expect(parseImageDimensions(b, "image/jpeg")).toEqual({ width: 640, height: 480 });
  });
  it("returns null for junk/other types", () => {
    expect(parseImageDimensions(new Uint8Array([1, 2, 3]), "image/jpeg")).toBeNull();
    expect(parseImageDimensions(new Uint8Array([1, 2, 3]), "image/webp")).toBeNull();
  });
});
