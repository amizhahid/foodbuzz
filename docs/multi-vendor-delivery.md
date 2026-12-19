# Multi-vendor cart, one parent delivery, one rider — design

Date: 2026-12-11 · Scope: one customer checkout may contain items from many
restaurants/grocery shops; exactly **one** rider collects all portions and
delivers to the customer. No per-vendor rider assignments.

## Existing architecture (audit summary)

- Cart: one row per user (`carts.restaurant_id` nullable), add-item rejected
  cross-restaurant (`cart_has_other_restaurant`), promo discount computed on
  the whole cart subtotal, prices always server-side snapshots.
- Orders: single-business rows (`restaurant_id` + `business_type` snapshot),
  zone-based delivery fee (`delivery_zones`, tiered per-km with ROAD_FACTOR
  1.35 straight-line fallback), stock decrement at placement (0017),
  manual bKash/Nagad claims anchored to `orders.id` (FK), partner accept
  gate on prepaid status, per-order events.
- Assignment: `rider_assignment_offers` keyed by `orders.id` (partial-unique
  one active offer), engine triggers on partner accept, admin override.
- Tracking: Durable Object per order id; rider posts only at `on_the_way`.
- Remote config already provides versioned draft→publish→rollback+audit —
  delivery pricing reuses it (same pattern as the `assignment` section).

## Design decisions

1. **Parent only for multi-vendor.** Single-vendor checkout keeps the exact
   legacy path (one `orders` row, zone fee unless pricing engine enabled) —
   zero regression for existing clients and flows. Multi-vendor checkout
   creates one `parent_orders` row + one existing `orders` row per vendor
   ("sub-order", `parent_order_id` set, `pickup_sequence` = route order).
2. **Parent owns:** customer, address, grand totals, ONE delivery fee,
   payment status/method, the single `rider_id`, derived status.
   **Sub-orders own:** business id/type, items, vendor subtotal + allocated
   discount, vendor lifecycle status (placed→accepted→preparing→ready),
   pickup address. Parent delivery fee lives only on the parent (never
   double-counted); vendor settlement = sub-order subtotal − allocated
   discount (delivery fee excluded), platform keeps the delivery fee;
   rider earning = parent delivery fee (existing earnings policy).
3. **Payment:** one claim anchored to the first sub-order (`order_id`) plus
   `payment_claims.parent_order_id`; admin verify propagates `paid` to the
   parent and every sub-order. COD collects the (possibly adjusted) parent
   total once. Vendor rejection removes that sub-order from parent totals
   (recomputed from remaining subs; sub row preserved for audit) and
   restocks its tracked items — unrelated vendors unaffected.
4. **Assignment:** offers gain `parent_order_id` (table rebuilt in 0018;
   two partial-unique indexes). Engine resolves a delivery target (order or
   parent), ranks by distance to first pickup, offers only when every
   sub-order is accepted+ (parent status gate). Accept assigns the parent;
   decline/expiry re-offers the whole parent. Admin assign/auto-dispatch/
   cancel/retry/view operate on the parent id transparently.
5. **Rider flow:** confirm pickup per sub-order (existing rider transition on
   the sub-order, authorized via parent rider); depart (`on_the_way` on the
   parent) is blocked until all active sub-orders are picked up — admin
   force-depart endpoint is the documented exception (marks remaining subs
   picked with audit events). Deliver completes the parent + active subs.
   Tracking DO key = parent id; customer sees one rider + pickup progress.
6. **Pricing (authoritative, backend):** remote-config `deliveryPricing`
   section (draft/publish/rollback/audit inherited). Formula:
   `clamp(base + round(perKm × routeKm) + extraRestaurantPickups×restFee +
   extraGroceryPickups×grocFee + mixedFee?, min, max?)` where routeKm is the
   straight-line pickup-sequence distance × ROAD_FACTOR 1.35 (existing
   fallback convention — documented as estimate, not road routing).
   Pickup sequence: greedy nearest-neighbour starting from the stop farthest
   from the customer. Missing business coords → direct first-business→
   customer leg only. Toggles gate multi-vendor / per-type multi-pickup /
   mixed checkouts (409s). When `enabled=false` (default), single-vendor
   orders keep legacy zone fees; multi-vendor always uses the formula with
   published-or-default values.
7. **Vendor screens unchanged:** partners see only their sub-orders via the
   existing `restaurant_id` scoping; transitions recompute parent status.
   Cancel of the whole parent (customer) cancels + restocks all subs.
