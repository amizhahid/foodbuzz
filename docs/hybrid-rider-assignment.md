# Hybrid automatic rider assignment — Phase 1 audit & design

Date: 2026-12-11 · Scope: platform-delivery orders only; restaurant-own-rider
orders (`delivery_type='restaurant'`) are untouched.

## Existing architecture (reused, not duplicated)

- **Lifecycle:** `lib/orderStatus.ts` `canTransition`; partner transitions
  `accept → preparing → ready → handover` (restaurant riders) / rider app
  for platform. Assignment today happens only via admin:
  `POST /v1/admin/orders/:id/auto-dispatch` (nearest verified+online rider
  without a picked-up delivery, haversine to restaurant, immediate assign)
  and `POST /v1/admin/orders/:id/assign-rider` (manual, verified+active,
  no already-assigned guard — reassigns silently today).
- **Riders:** registration via `POST /v1/rider/register`; availability is
  `is_online` toggled by `POST /v1/rider/status`; GPS via
  `POST /v1/rider/location` stamps `current_lat/lng + last_seen_at`
  (also written by status updates). Earnings model: rider keeps
  `delivery_fee_poisha` of delivered orders (`GET /v1/rider/earnings`) —
  offer estimate = order's delivery fee.
- **Order↔rider:** `orders.rider_id` (+ restaurant-rider name/phone for
  restaurant delivery). `serializeOrder(s)` already returns
  `riderAvatarUrl`; this work adds `riderName` + `assignmentStatus`.
- **Notifications:** `lib/push.ts` — `sendPushToUser`, `sendPushToAdmins`,
  `pushInBackground(ctx, …)` (no-ops safely without Firebase config).
- **Remote config:** versioned draft/publish/rollback with strict
  validation — the assignment settings live there as a new validated
  `assignment` section (enabled, timeoutSec 10–300 default 30,
  maxDistanceKm 1–100 default 25, maxRetries 0–10 default 3). Installed
  v14 ignores the unknown top-level key safely.

## Design (this implementation)

- **Trigger:** partner `accept` on a platform order kicks the engine
  (fire-and-forget after the transition; acceptance never fails because of
  assignment). Also reusable via admin retry.
- **Engine (`lib/assignment.ts`):** lazy expiry (no cron on Workers free):
  every assignment touchpoint first expires stale offers, then advances.
  Candidate ranking: verified+active+online, GPS fresh (≤120s) and within
  max distance of the restaurant, no picked_up/on_the_way delivery;
  ranked by pickup distance → workload (assigned-not-delivered count) →
  most recent GPS. Riders who declined/expired/cancelled this chain are
  excluded until an admin retry resets the chain (retry marker event).
  Offers are capped at `maxRetries` per chain; exhausted/waiting states
  push-notify admins. Offer creation is race-safe via a partial unique
  index (one `offered` row per order).
- **Acceptance:** conditional UPDATEs only — offer `offered→accepted`
  (rider match + not expired), then orders `rider_id IS NULL → rider`;
  losers get 409/410 and any partial state is compensated. Decline
  advances the chain; offline riders are excluded at ranking time and a
  rider going offline mid-offer is handled by expiry (their accept would
  still be honored if before expiry — documented, matches “cancel the
  pending offer” via expiry path when they next go offline the offer is
  stale-checked on next touch; admin can cancel immediately). Update during
  implementation: toggling offline via `POST /v1/rider/status` now cancels
  the rider's pending offers immediately (`riderWentOffline`) and advances
  each chain.
- **Admin override:** assignment view (status, current offer+expiry,
  assigned rider, full offer history), ranked available-riders list for
  the order, cancel-offer, retry-assignment; manual assign keeps existing
  verified+active rule, and reassignment now **requires `force:true`**
  (409 without), records previous→new rider + admin + reason in
  `order_events`, cancels any pending offer, and pushes both riders.
  Auto-dispatch endpoint unchanged (immediate admin-triggered assign).
- **Customer privacy:** offer payloads carry order code, restaurant
  name/address, delivery address text (needed for the delivery), fees —
  never customer name/phone.

## Schema (migration 0016, additive)

`rider_assignment_offers` (+ partial unique active-offer index, rider and
order indexes). No changes to orders/items/payments; historical rows keep
`rider_id` semantics. `orders.rider_id` remains the single source of
truth for assignment; offers are process state with full history retained.

## Android (branch only, no APK in this phase)

Rider: pending-offer card with countdown + Accept/Decline (15s polling
while active). Admin: assignment dialog on platform orders (status,
offer expiry, ranked riders, assign/reassign with reason, cancel, retry).
Both compile-verified only; installed v10–v14 clients are unaffected
(backend additive; assignment triggers only create offer rows + pushes).

## Implementation status (2026-12-11)

- **Backend implemented + locally verified** (`apps/api`): migration `0016`
  (partial-unique active-offer index), `lib/assignment.ts` engine (ranked
  candidates, lazy expiry, bounded retries, atomic conditional accept with
  busy/order-state guards, structured `assignment_*` JSON logs), partner
  accept hook, rider offer list/accept/decline + offline-cancel, admin
  assignment view / available-riders / cancel-offer / retry, assign-rider
  force+reason reassignment (previous rider notified, same-rider assign
  idempotent, status guard), auto-dispatch cancels pending offers,
  serializer `assignmentStatus` (+`riderName`) with missing-table-safe
  fallback, validated `assignment` remote-config section (safe defaults;
  installed clients ignore unknown top-level keys — no config publish is
  required for the defaults to take effect).
- **Local E2E: 37/37 passed** against `wrangler dev` + local D1 covering
  all 18 requested scenarios, the authorization matrix for every new
  endpoint, config validation rejections, simultaneous-accept race
  (exactly one winner), and pre-existing-order immutability. Two checks
  simulate time (backdated expiry / GPS) in the disposable local DB only.
  `tsc --noEmit` clean.
- **Android implemented, compile-verified only (no APK built, no device):**
  rider offer cards with live countdown + Accept/Decline (15s polling while
  the workspace is active), admin assignment panel (status, offer expiry,
  ranked available riders with distance/workload/GPS freshness, manual
  assign, confirmed reassign with recorded reason, cancel offer, retry,
  history). Installed v15 and earlier simply don't render the new UI.
- **Staging:** backend deploy via the standard provisioning workflow
  (applies migration 0016 remotely, then deploys `--env staging`) after
  local verification; production untouched. No remote-config publish
  (defaults apply server-side; publishing `assignment` values remains an
  optional admin action through the existing draft→publish flow).
