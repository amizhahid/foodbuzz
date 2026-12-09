import { describe, expect, it } from "vitest";
import { generateOtpCode, sha256Hex } from "../src/lib/crypto";
import { signAccessToken, verifyAccessToken } from "../src/lib/jwt";
import { normalizeEmail } from "../src/lib/validate";

const SECRET = "test-secret-at-least-32-characters-long";

describe("crypto helpers", () => {
  it("generates 6-digit OTP codes", () => {
    for (let i = 0; i < 50; i++) expect(generateOtpCode()).toMatch(/^\d{6}$/);
  });

  it("sha256Hex is deterministic and input-sensitive", async () => {
    expect(await sha256Hex("foodbuzz")).toBe(await sha256Hex("foodbuzz"));
    expect(await sha256Hex("foodbuzz")).not.toBe(await sha256Hex("foodbuzz!"));
  });
});

describe("jwt", () => {
  it("signs and verifies an access token", async () => {
    const token = await signAccessToken(SECRET, { sub: "u1", email: "a@b.com", role: "customer" });
    const claims = await verifyAccessToken(SECRET, token);
    expect(claims?.sub).toBe("u1");
    expect(claims?.email).toBe("a@b.com");
  });

  it("rejects tampered and wrong-secret tokens", async () => {
    const token = await signAccessToken(SECRET, { sub: "u1", email: "a@b.com", role: "customer" });
    expect(await verifyAccessToken("wrong-secret-wrong-secret-wrong", token)).toBeNull();
    const tampered = `${token.slice(0, -3)}aaa`;
    expect(await verifyAccessToken(SECRET, tampered)).toBeNull();
  });

  it("rejects expired tokens", async () => {
    const token = await signAccessToken(SECRET, { sub: "u1", email: "a@b.com", role: "customer" }, -10);
    expect(await verifyAccessToken(SECRET, token)).toBeNull();
  });
});

describe("validate", () => {
  it("normalizes emails", () => {
    expect(normalizeEmail("  User@Example.COM ")).toBe("user@example.com");
    expect(normalizeEmail("not-an-email")).toBeNull();
    expect(normalizeEmail(42)).toBeNull();
  });
});
