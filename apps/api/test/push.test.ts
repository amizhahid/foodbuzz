import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import { getAccessToken, pemToDer } from "../src/lib/push";

const RSA = { name: "RSASSA-PKCS1-v1_5", hash: "SHA-256" } as const;

function derToPem(label: string, der: ArrayBuffer): string {
  const bytes = new Uint8Array(der);
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  const lines = btoa(binary).match(/.{1,64}/g) ?? [];
  return `-----BEGIN ${label}-----\n${lines.join("\n")}\n-----END ${label}-----\n`;
}

function b64urlDecode(segment: string): Uint8Array {
  const binary = atob(segment.replace(/-/g, "+").replace(/_/g, "/"));
  const bytes = new Uint8Array(binary.length);
  for (let i = 0; i < binary.length; i++) bytes[i] = binary.charCodeAt(i);
  return bytes;
}

let publicKey: CryptoKey;
let privatePem: string;

beforeAll(async () => {
  const pair = await crypto.subtle.generateKey(
    { ...RSA, modulusLength: 2048, publicExponent: new Uint8Array([1, 0, 1]) },
    true,
    ["sign", "verify"],
  ) as CryptoKeyPair;
  publicKey = pair.publicKey;
  privatePem = derToPem(
    "PRIVATE KEY",
    await crypto.subtle.exportKey("pkcs8", pair.privateKey) as ArrayBuffer,
  );
});

describe("pemToDer", () => {
  it("decodes a standard five-dash PEM private key", async () => {
    const key = await crypto.subtle.importKey(
      "pkcs8", pemToDer(privatePem) as BufferSource, RSA, false, ["sign"],
    );
    const message = new TextEncoder().encode("probe");
    const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", key, message);
    expect(await crypto.subtle.verify("RSASSA-PKCS1-v1_5", publicKey, signature, message)).toBe(true);
  });

  it("tolerates literal backslash-n escapes from double-escaped secrets", () => {
    const escaped = privatePem.replace(/\n/g, "\\n");
    expect([...pemToDer(escaped)]).toEqual([...pemToDer(privatePem)]);
  });
});

describe("getAccessToken", () => {
  afterEach(() => vi.unstubAllGlobals());

  it("signs an RS256 JWT assertion verifiable with the service-account public key", async () => {
    let assertion = "";
    vi.stubGlobal("fetch", async (_url: unknown, init?: { body?: string }) => {
      assertion = new URLSearchParams(init?.body ?? "").get("assertion") ?? "";
      return {
        ok: true,
        status: 200,
        json: async () => ({ access_token: "test-token", expires_in: 3600 }),
      } as Response;
    });

    const token = await getAccessToken({
      project_id: "test-project",
      client_email: "svc@test-project.iam.gserviceaccount.com",
      private_key: privatePem,
    });
    expect(token).toBe("test-token");

    const [header, payload, signature] = assertion.split(".");
    expect(JSON.parse(new TextDecoder().decode(b64urlDecode(header))))
      .toEqual({ alg: "RS256", typ: "JWT" });
    const claims = JSON.parse(new TextDecoder().decode(b64urlDecode(payload))) as {
      iss: string; scope: string; aud: string;
    };
    expect(claims.iss).toBe("svc@test-project.iam.gserviceaccount.com");
    expect(claims.scope).toBe("https://www.googleapis.com/auth/firebase.messaging");
    expect(claims.aud).toBe("https://oauth2.googleapis.com/token");
    expect(await crypto.subtle.verify(
      "RSASSA-PKCS1-v1_5", publicKey, b64urlDecode(signature) as BufferSource,
      new TextEncoder().encode(`${header}.${payload}`),
    )).toBe(true);
  });
});
