import { describe, expect, it } from "vitest";
import { groceryShopImageUrl } from "../src/routes/grocery";

const ORIGIN = "https://foodbuzz-api-staging.amiz.workers.dev";

describe("groceryShopImageUrl", () => {
  it("absolutizes a server-relative legacy shop photo", () => {
    expect(groceryShopImageUrl(ORIGIN, "/v1/partner/images/abc", "logo1")).toBe(
      `${ORIGIN}/v1/partner/images/abc`,
    );
  });

  it("keeps an absolute legacy shop photo as-is", () => {
    expect(groceryShopImageUrl(ORIGIN, "https://example.com/shop.jpg", "logo1")).toBe(
      "https://example.com/shop.jpg",
    );
  });

  it("falls back to the Store Details logo when the legacy photo is missing", () => {
    // FoodBuzz Mart on staging: image_url = null, logo_image_id set.
    expect(groceryShopImageUrl(ORIGIN, null, "8b3bbd15")).toBe(
      `${ORIGIN}/v1/partner/images/8b3bbd15`,
    );
    expect(groceryShopImageUrl(ORIGIN, "", "8b3bbd15")).toBe(
      `${ORIGIN}/v1/partner/images/8b3bbd15`,
    );
  });

  it("returns null when the shop has no imagery at all", () => {
    expect(groceryShopImageUrl(ORIGIN, null, null)).toBeNull();
    expect(groceryShopImageUrl(ORIGIN, undefined, undefined)).toBeNull();
  });
});
