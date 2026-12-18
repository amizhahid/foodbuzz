import { describe, expect, it } from "vitest";
import { isOtpCode, isValidLatLng, isValidPhone, normalizeEmail } from "../src/lib/validate";
import { generateOtpCode } from "../src/lib/crypto";

/**
 * Item 5 test hardening: validate.ts helpers used on auth-critical paths
 * (OTP verification, sender-number checks on payment claims, rider/vendor
 * location pings) previously had only normalizeEmail covered.
 */
describe("isOtpCode", () => {
  it("accepts exactly six ASCII digits, including leading zeros", () => {
    expect(isOtpCode("123456")).toBe(true);
    expect(isOtpCode("012345")).toBe(true);
    expect(isOtpCode("000000")).toBe(true);
    expect(isOtpCode(generateOtpCode())).toBe(true);
  });

  it("rejects wrong lengths, separators, letters and whitespace", () => {
    for (const bad of ["", "12345", "1234567", "123 456", "123-456", "12a456", " 123456", "123456 ", "abcdef"]) {
      expect(isOtpCode(bad), JSON.stringify(bad)).toBe(false);
    }
  });

  it("rejects non-string inputs and non-ASCII digits", () => {
    for (const bad of [123456, null, undefined, true, ["123456"], { toString: () => "123456" }, "١٢٣٤٥٦", "１２３４５６"]) {
      expect(isOtpCode(bad as unknown), String(bad)).toBe(false);
    }
  });
});

describe("isValidPhone", () => {
  it("accepts BD-style numbers with optional +880/0 prefix, spaces and dashes", () => {
    for (const ok of ["01712345678", "+8801712345678", "8801712345678", "01712-345678", "+880 1712 345678", " 01712345678 ".trim()]) {
      expect(isValidPhone(ok), ok).toBe(true);
    }
  });

  it("rejects too short/long, letters, and misplaced plus signs", () => {
    for (const bad of ["", "017123456", "0171234567890123456", "01712abc678", "++8801712345678", "880+1712345678", "+880171234567a"]) {
      expect(isValidPhone(bad), JSON.stringify(bad)).toBe(false);
    }
    expect(isValidPhone(1712345678 as unknown)).toBe(false);
    expect(isValidPhone(null as unknown)).toBe(false);
  });

  it("bounds total length at 11-15 digits after cleaning", () => {
    expect(isValidPhone("1".repeat(10))).toBe(false);
    expect(isValidPhone("1".repeat(11))).toBe(true);
    expect(isValidPhone("1".repeat(15))).toBe(true);
    expect(isValidPhone("1".repeat(16))).toBe(false);
    // Separators do not count toward the digit total.
    expect(isValidPhone("01-7123-45678")).toBe(true);
  });
});

describe("isValidLatLng", () => {
  it("accepts in-range coordinates including the exact poles/antimeridian", () => {
    expect(isValidLatLng(0, 0)).toBe(true);
    expect(isValidLatLng(90, 180)).toBe(true);
    expect(isValidLatLng(-90, -180)).toBe(true);
    expect(isValidLatLng(23.8103, 90.4125)).toBe(true); // Dhaka
  });

  it("rejects out-of-range, non-finite and non-number inputs", () => {
    for (const [lat, lng] of [
      [90.0001, 0], [-90.0001, 0], [0, 180.0001], [0, -180.0001],
      [Number.NaN, 0], [0, Number.NaN],
      [Number.POSITIVE_INFINITY, 0], [0, Number.NEGATIVE_INFINITY],
      ["23.8", 90.4], [23.8, "90.4"], [null, null], [undefined, 0], [true, 0],
    ] as const) {
      expect(isValidLatLng(lat, lng), `${lat},${lng}`).toBe(false);
    }
  });
});

describe("normalizeEmail edge cases", () => {
  it("trims, lowercases and requires a dotted domain with no inner spaces", () => {
    expect(normalizeEmail("\t USER@Example.com \n")).toBe("user@example.com");
    for (const bad of ["", "   ", "no-at-sign", "a@b", "a b@c.com", "a@b .com", "@example.com", "a@.com", "a@@b.com"]) {
      expect(normalizeEmail(bad), JSON.stringify(bad)).toBeNull();
    }
  });

  it("rejects non-strings and over-long input (>254) but keeps the boundary", () => {
    expect(normalizeEmail(42)).toBeNull();
    expect(normalizeEmail(null)).toBeNull();
    const at254 = `${"a".repeat(242)}@example.com`; // 242+1+11 = 254
    expect(at254).toHaveLength(254);
    expect(normalizeEmail(at254)).toBe(at254);
    expect(normalizeEmail(`${at254}a`)).toBeNull();
  });
});
