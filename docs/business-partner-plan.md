# Business Partner (Restaurant + Grocery) — Phase 1 audit & implementation plan

Date: 2026-12-11 · Baseline: installed v8/v9/v10 clients, staging backend
through migration 0013. No APK authorized in this work.

## Existing architecture (reused, not duplicated)

- **Business = `restaurants` row** (owner_user_id, slug unique, delivery_mode,
  is_open/is_active, rating aggregates, min order, lat/lng, branding columns
  from later migrations). Partner auth/routes (`/v1/partner/*`) and admin
  restaurant management (`/v1/admin/restaurants*`) already operate on it.
- **Products = `menu_items`** (restaurant FK CASCADE, optional category FK
  SET NULL, price poisha, availability, sort). Variants/add-ons are
  modifier groups cascading from menu items. Grocery products reuse this
  exact model — no second product table/system.
- **Categories:** global registry (`global_categories`, migration 0011) +
  per-business custom `categories` (restaurant FK CASCADE). Both modes reuse.
- **Cart:** one business per cart (server-enforced via cart's restaurant);
  pricing/promo/delivery all server-recomputed; order placement supports
  `Idempotency-Key`. **Orders** snapshot restaurant name; `order_items`
  snapshot name/price.
- **Discovery:** `GET /v1/discovery/home` sections (nearby, promos,
  collections, featured, try, featured products, fast) built from
  `restaurants` + `home_placements`. Public list/detail/search/menu in
  `index.ts` + `discovery.ts` serializers.
- **v10 Grocery page (compat constraint):** `GroceryScreen` calls the plain
  restaurant list (`fetchRestaurants("")`) and renders those businesses’
  menus as “grocery shops/products”. Therefore the default public list must
  remain **restaurant-only** (all existing rows are restaurants → behavior
  preserved), and real grocery businesses become visible to the new grocery
  surfaces only via new typed endpoints + a future approved APK. No v10
  breakage by design.

## Schema findings (FK-critical)

- `orders.restaurant_id NOT NULL REFERENCES restaurants` (no cascade) and
  `restaurants` is referenced by menu_items (CASCADE), categories (CASCADE),
  promos, placements, carts. **Business rows must never be hard-deleted** —
  soft-delete (is_active=0) is the only safe deletion shape.
- `order_items.menu_item_id` has **no ON DELETE action** (NO ACTION):
  hard-deleting a referenced menu item fails under FK enforcement.
  Deletion strategy: delete unreferenced products; hide (is_hidden +
  unavailable) referenced ones, preserving order snapshots.
- `orders` has no business-type column → snapshot at placement.
- Indexes already cover orders by user/restaurant+status/status/rider,
  items/events by order. Migration 0014 adds only business-type indexes.

## Plan (phases as instructed)

- **Phase 2 — model:** migration `0014_business_type.sql` (additive):
  `restaurants.business_type` + `orders.business_type` (CHECK
  restaurant|grocery, DEFAULT 'restaurant' backfills existing rows),
  `business_deletion_audit` table, type indexes. Tested on a disposable
  copy of the local D1 file first (Python sqlite3), then applied locally.
- **Phase 3 — grocery API on existing structures:** partner menu endpoints
  double as product endpoints (validated by business type); registration
  accepts optional `businessType`; partner cannot self-change type
  (admin-only); new public `GET /v1/grocery/shops` +
  `GET /v1/grocery/shops/:id` (products via existing menu serializer).
- **Phase 5 — separation (backend-enforced):** public restaurant list/
  search/detail/menu/food-discovery forced `business_type='restaurant'`
  by default (`?type=grocery` only where explicitly grocery-scoped);
  discovery sections restaurant-only incl. pinned products; cart add +
  checkout validate item-business type consistency and snapshot
  `orders.business_type`; promos scoped by business automatically inherit
  separation (restaurant promos never surface for grocery businesses and
  vice versa via existing restaurant-scoped queries + type filters).
- **Phase 6 — admin:** `GET /v1/admin/businesses` (type filter + search +
  owner), `GET /v1/admin/businesses/:id` (detail + counts incl. product
  and active-order counts for the delete dialog), `PATCH …/type`
  (admin-only, validated), **safe deletion** `DELETE
  /v1/admin/businesses/:id` requiring `{confirmName}` exact match:
  blocks with 409 while active (non-terminal) orders exist, else in one
  `db.batch` transaction — deletes placements, deactivates promos,
  deletes unreferenced products, hides referenced products, deletes
  now-empty custom categories, soft-deletes the business
  (is_active=0, is_open=0), writes audit row with admin/product counts.
  Historical orders/items/payments/refunds untouched (FKs intact).
  Web dashboard gains a Business Management section (filter/search/
  detail/delete dialog echoing the required confirmations).
- **Phase 4 — Android panel (branch only, no APK):** terminology becomes
  Business Partner Panel in Next UI (type-aware labels via new
  `businessType` field on the partner model; standard flavor strings
  unchanged); grocery mode reuses the same menu/orders/coupons screens
  with product wording. Compile-only verification.
- **Phase 7 — tests:** local suites for existing-restaurant regression,
  grocery CRUD/orders, separation (discovery/search/cart/checkout),
  deletion safety (counts, history preservation, audit, 403 non-admin,
  409 active-orders block, rollback transactionality), config regression.

## v10 remote-compatibility statement

Backend separation + grocery endpoints are API-only and safe for installed
v8–v10 (defaults preserve today’s behavior). The v10 Grocery page will
keep showing restaurant businesses as today until an approved APK teaches
it `type=grocery`; the Android Business Partner Panel likewise ships only
with an authorized build. Nothing in this plan requires an APK to be safe
on staging, and no APK will be built without explicit authorization.
