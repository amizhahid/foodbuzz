# Business Partner — second-stage integration audit

Date: 2026-12-11 · Scope: disposable test businesses/accounts only (local DB
+ read-only staging checks + one disposable staging test order cancelled
after comparison in stage-1 perf work). No APK built, nothing deployed in
this stage, production untouched.

## 1. Complete grocery journey — PASS (local, disposable accounts)

Register grocery partner (businessType=grocery) → admin detail shows type →
products created via partner menu endpoints (incl. out-of-stock behavior) →
customer grocery list/search/detail → cart → COD checkout
(`businessType:"grocery"` snapshot) → partner accept/preparing/ready →
admin assigns verified rider → rider pickup → on-the-way → deliver →
customer detail shows `delivered` + grocery snapshot + intact items.

## 2. Grocery identification in rider/admin/partner workflows — PASS

Rider active list and customer detail expose `businessType:"grocery"`;
partner orders and admin views serialize the same snapshot field.
Admin business list/detail carry explicit type + status.

## 3. Promotion isolation — PASS

Restaurant promo present in restaurant coupons/discovery flow; grocery
promo absent from food discovery and from restaurant coupons; applying a
restaurant-scoped promo in a grocery cart is rejected server-side.
(B1 note: discovery promo rail is capped at 8 and platform promos fill it
locally — inclusion of a scoped promo is proven via the coupons endpoint
and cross-apply rejection rather than rail position.)

## 4. Type changes — GAP FOUND AND FIXED (branch, not deployed)

Pre-fix probe (disposable local data): admin re-typed a grocery business
with a LIVE cart — succeeded (200); checkout then produced a
“restaurant” order containing the grocery product, and the business
appeared in food search. Unsafe silent re-labeling.

Fix (this stage, branch-only commit): `businessTypeChangeBlocked` guard on
**both** admin PATCH paths (`/businesses/:id` and legacy
`/restaurants/:id`) — 409 `business_type_change_blocked` with
{activeOrders, cartItems} counts when active orders or live cart items
exist. Verified: blocked by cart, blocked by active order (both paths),
allowed after terminal-only history; historical order keeps its frozen
`grocery` snapshot. **Not deployed** — staging runs the pre-guard
validator until an approved deploy.

## 5. Deleted-business invisibility — PASS

After soft-deletion: absent from grocery list, food search, discovery
sensitivity (restaurant-type paths unaffected), grocery detail 404,
cart-add of its (hidden) product rejected, and checkout from a
pre-deletion cart rejected. Fresh-cart checkout after deletion blocked
by inactive-business checks in placement.

## 6. Historical records after deletion — PASS

Delivered-order business: deletion succeeds (terminal only), counts
{productsDeleted:1, productsHidden:1}; customer can still read the order
(status/type/items snapshot intact); admin still sees the business as
`deleted` via audit; second delete → 409 `already_deleted`.

## 7. Deletion matrix — PASS (after fix below)

- Active order → 409 `active_orders_exist`
- Wrong confirmName → 422; non-admin → 403
- Completed-only → deletable, history preserved
- Cancelled-only → deletable (via reject-then-delete in suite)
- No orders, live cart only → deletable **after fix**: audit found the
  first version 500’d on cart FK (`cart_items.menu_item_id` NO ACTION
  blocked product deletion). Fixed by clearing the business’s cart items
  as the first batch statement (+ `cartItemsCleared` count in response).
  Suite re-ran green including pre-deletion-cart checkout rejection.

## 8. Admin authorization — PASS

All new endpoints × {anonymous 401, customer 403, partner 403, admin
allowed}: businesses list/detail/PATCH/DELETE matrix green. Partner
self-retype still 422 (admin-only).

## 9. Fresh-database migration chain — PASS

Empty DB → migrations 0001…0014 applied sequentially (plain SQLite):
clean. Seeded owner→grocery business→products→order+item chain, ran the
handler’s deletion batch verbatim: referenced product hidden (not
deleted), unreferenced deleted, placements 0, order snapshot intact,
business soft-deleted, audit row written, `foreign_key_check` clean.
Disposable-copy test of 0014 alone was also PASS in stage 1.

## 10. Existing v10 experiences — PASS (local + staging reads)

Restaurant registration/menu/cart/order lifecycle green post-changes;
discovery sections present; public list defaults remain restaurant-only
with `businessType` additive; staging health/config/discovery 200.
Installed v10 Grocery page behavior is unchanged by design (it reads the
default restaurant list) — real grocery shops appear there only after a
future approved APK (documented limitation, not a regression).

## Fixes made this stage (branch only, NOT deployed)

1. Type-change guard (both admin PATCH paths) — 409 with counts.
2. Deletion batch now clears cart items first (`cartItemsCleared` in
   response) — fixes FK 500 found by the audit.

## Recommendation — next phase (awaiting approval)

1. Native customer grocery experience in branch: Grocery page reads
   `type=grocery` + grocery shop detail; Business Partner Panel mode
   completion (product wording/stock prominence already partially in).
2. Deploy the two backend fixes above to staging (approved provision run
   at the guard commit) once reviewed.
3. Merge-to-main dashboard deploy so Business Management + Home
   Announcement are on the hosted admin panel.
4. Only then consider an authorized APK build (v11 candidate) carrying
   Android perf + announcement tab + grocery surfaces together, with
   `FBPerf` device verification.
