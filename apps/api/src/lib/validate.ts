export function normalizeEmail(input: unknown): string | null {
  if (typeof input !== "string") return null;
  const email = input.trim().toLowerCase();
  if (email.length === 0 || email.length > 254) return null;
  // Deliberately simple: deliverability is proven by the OTP round-trip itself.
  if (!/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email)) return null;
  return email;
}

export function isOtpCode(input: unknown): input is string {
  return typeof input === "string" && /^\d{6}$/.test(input);
}
