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

/** Loose BD-friendly phone check: optional +880/0 prefix, 11–15 digits total. */
export function isValidPhone(input: unknown): input is string {
  if (typeof input !== "string") return false;
  const cleaned = input.replace(/[\s-]/g, "");
  return /^\+?\d{11,15}$/.test(cleaned);
}

export function isValidLatLng(lat: unknown, lng: unknown): boolean {
  return (
    typeof lat === "number" && Number.isFinite(lat) && lat >= -90 && lat <= 90 &&
    typeof lng === "number" && Number.isFinite(lng) && lng >= -180 && lng <= 180
  );
}
