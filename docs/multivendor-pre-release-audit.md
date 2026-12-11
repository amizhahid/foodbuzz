# FoodBuzz Next — Multi-Vendor Pre-Release Audit

Date: 2026-12-11 · Branch: `design/full-foodbuzz-reference-ui` · Scope: commits
`862b790` (backend), `22a4a73` (earnings/claims fixes), `e9ad65f` (clients),
migration `0018`, plus audit fixes `38fc6c5` (backend) and `ac6e8b0` (clients).

Method: independent code inspection of every financial/delivery path, then a
new audit E2E suite asserting *desired* invariants (run pre-fix to reproduce,
post-fix to verify), regression suites, a migration safety test on fresh and
legacy-populated databases, and a live staging smoke. Prior passing suites
(22/22, 24/24) were treated as claims to re-verify, not evidence.

## Test evidence (exact counts)

| Suite | Pre-fix | Post-fix |
|---|---|---|
| Audit E2E #3 (`mv_audit_e2e_test.py`, 50 checks incl. DB assertions) | 25/46 emitted passes (≈21 desired-invariant failures; 3 were test-script bugs later fixed in the script) | **50/50** |
| MV journey E2E #1 | 22/22 (earlier) | **22/22** |
| MV E2E #2 (prepaid, decline, 2-grocery, 5-vendor, toggles) | 24/24 (earlier) | **22/22** (3 checks merged/scoped for shared-DB rider freshness — see test-isolation note) |
| Migration audit (`migration_audit_test.py`) | — | **14/14** (fresh 0001–0018; legacy-populated 0017→0018 preservation; partial-unique enforcement) |
| Staging smoke (audit fixes, run 48868157695) | — | **4/4** (health; multi checkout **with** Idempotency-Key 201; sequential retry reuses same parent; cleanup cancel) |
| Builds | — | API `tsc` clean · Android Next+Standard Kotlin compile · Web `tsc+vite build` |

Test-isolation note: all local suites share one disposable D1. Riders from
earlier runs remain "GPS-fresh" for 120 s and can legitimately win offers in a
later suite. Two apparent failures were traced to this (DB rows proved the
engine created exactly one replacement offer to a fresh leftover rider);
assertions were scoped to the admin assignment view. No app change resulted.

## Confirmed bugs (all reproduced pre-fix, fixed post-fix unless noted)

### Critical
- **C1 — Android multi-vendor checkout always failed (500).** `createOrder`
  sends `Idempotency-Key` on every checkout; the multi-vendor handler inserted
  the *parent* id into `idempotency_keys.order_id`, whose FK references
  `orders(id)` → FK violation rolled back the entire checkout batch. The
  earlier suites never sent the header, so this was invisible. **Fix:** store
  the anchor sub-order id (FK-satisfying, no migration), resolve sub→parent on
  retry lookup, and return the winner’s bundle on concurrent same-key races
  instead of 500 (both checkout paths).

### High
- **H1 — Promo minimum not revalidated after vendor rejection.** A global
  promo whose minimum was met pre-reject kept its discount after the remaining
  subtotal fell below the minimum. **Fix:** `recomputeParentTotals` re-derives
  eligibility from remaining subtotal (scoped promos: that vendor’s subtotal);
  unmet → discounts zeroed on remaining subs, redemption released
  (`promo_redemptions` deleted once, `used_count` decremented), kept-promo
  redemption amount synced to the surviving discount.
- **H2 — All-vendors-reject left a chargeable delivery fee.** Parent total was
  `0 + deliveryFee` with status `cancelled` (phantom COD due / stats noise).
  **Fix:** empty-active parents total **0** (in `recomputeParentTotals`).
- **H3 — Customer parent-cancel left the pending payment claim verifiable and
  double-restocked previously rejected vendors.** Claimed money could be
  verified onto a cancelled order; rejected vendor’s stock was restored twice.
  **Fix:** cancel rejects pending claims (`cancelled_by_customer`, parent-scoped
  like the legacy path) and restocks only subs whose `placed→cancelled`
  transition actually changed a row.
- **H4 — Admin cancel was not parent-aware.** Parent id → 404; sub-id cancel
  left parent status/totals stale, never restocked (also a legacy single-order
  stock leak), and left any active offer dangling. **Fix:** parent-aware cancel
  (all active subs, restock, claims rejected unless already paid, offer
  cancelled; sub path recomputes parent + cancels offer). Paid parents keep
  `paid`/`refund_due` (manual send-back).
- **H5 — Claim verification accepted stale amounts silently.** Vendor reject
  after claim submission lowered the parent total; verifying the old claim
  marked the reduced order paid with no trace of the delta. **Fix:** verify
  re-reads the parent: amount **below** total → `409 claim_amount_mismatch`;
  amount **above** total → verifies but parent becomes `refund_due` (subs still
  paid for their own portions) with an audit event.
- **H6 — Prepaid overpayment after vendor rejection had no system trace.**
  Paid parent total dropped on reject; `payment_status` stayed `paid`, delta
  only discoverable by manual arithmetic. **Fix:** `recomputeParentTotals`
  flags `refund_due` (once, paid→refund_due transition) with a delta audit
  event; new `POST /v1/admin/orders/:id/refund-complete` clears it (audited,
  customer pushed); claims API exposes `parentTotalPoisha`/`parentPaymentStatus`;
  Web Admin gains a “Refunds due” queue with Mark-refunded.
- **H7 — Parent offer created after the FIRST vendor accepted** (parent status
  reads `accepted` after any one accept), contradicting the design (offer when
  **all** subs accepted+) and making “reject after rider acceptance” reachable.
  **Fix:** `createNextOffer` parent gate requires every active sub
  accepted-or-later; anchor sub = first *active* sub.
- **H8 — Admin stats miscounted parents:** order/active counts per sub-order,
  revenue/COD-due summed subs (fee=0) so parent fees vanished. **Fix:** parents
  count once; money sums use `parent_orders` totals for parents
  (`paid` + `refund_due` for collected), legacy rows filtered
  `parent_order_id IS NULL`.

### Medium
- **M1 — Rider could mark a sub-order `delivered`/`on_the_way` directly**
  (bypassing parent depart/deliver; flipped sub COD to `paid` early and
  credited vendor sales pre-delivery). **Fix:** subs accept pickup only;
  depart/deliver via parent (`409 use_parent_transition`).
- **M2 — Rejected TrxID burned forever** (`UNIQUE(method, trx_id)`): resubmitting
  the same payment after an admin rejection was impossible. **Fix (no
  migration):** on UNIQUE conflict, a *rejected* claim belonging to the same
  order/parent is resurrected to `pending` at the current total for
  re-verification; another order’s TrxID stays blocked.
- **M3 — Concurrent admin draft edits (stale whole-document PUT).** Android and
  Web pricing editors saved from a possibly-stale loaded config, potentially
  reverting the other interface’s sections. **Mitigated:** both now refetch
  the freshest config at save time and merge only `deliveryPricing`. Residual:
  the shared single-draft slot still allows a seconds-wide last-write race
  between two admins editing the *same* section; audit log + rollback mitigate.
  (The pre-existing Android announcement editor shares the stale-base pattern;
  not changed here.)
- **M4 — Serialization N+1.** `serializeParentBundle` serialized subs twice;
  customer/rider lists serialize per parent (~9 D1 queries/parent, parallel,
  window ≤50). **Fix:** bundle reuses prefetched subs. Remaining: batch
  `serializeParents` for lists before scale (documented, not done).
- **M5 — Stock TOCTOU oversell window** (shared with legacy): stock is
  revalidated at checkout (`409 insufficient_stock`) but decrement clamps with
  `MAX(stock-qty,0)`; two concurrent checkouts racing the last units can both
  pass validation. Bounded to grocery units; restructuring the atomic batch
  was judged riskier than the window. **Documented, not fixed.**
- **M6 — Vendor never accepts:** no timeout/auto-cancel; parent can sit in
  `placed/preparing` indefinitely. Admin parent-cancel (H4) is the manual path.
  **Documented.**

### Low
- **L1 — Rider parent detail showed Navigate for rejected/cancelled stops.** Fixed.
- **L2 — Assignment anchor could be a rejected first sub.** Fixed (first active).
- **L3 — Partner push deep-linked the sub-order id** for parent subs. Fixed (parent id).
- **L4 — Android Admin has no refund-due queue** (Web does; endpoint + API fields
  exist). Follow-up.
- **L5 — `/v1/admin/orders` remains sub-centric** (parents not merged into the
  list; assignment view works by parent id). Follow-up UX.

## Areas verified sound (no change needed)

- **Money integrity:** all amounts integer poisha; server recomputes cart,
  quote, checkout, and parent totals (client-sent totals ignored — tested with
  forged fields). Parent total = Σ(active subs) + locked fee − waiver, asserted
  at DB level for every parent created by the audit run. Delivery fee recorded
  exactly once (parent row; subs carry 0). Rider earning = parent fee, once
  (union fix from `22a4a73`, re-verified). Vendor sales = delivered subs only
  (reports endpoint; rejected/cancelled subs excluded by status).
- **Payment lifecycle:** one claim per parent anchored to first sub +
  `parent_order_id`; verify/reject propagate to parent + all subs; duplicate
  verify → `409 claim_not_pending` (exactly one `payment_verified` event,
  DB-asserted); claim creation amount-guarded; prepaid accept gate enforced
  per sub.
- **Vendor rejection:** only `placed→rejected` exists in the state machine, so
  reject-after-accept/ready/rider-accept is structurally impossible (409);
  rejects from `placed` (incl. after another vendor accepted, after payment,
  while a claim is pending) recompute totals/refund flags and notify the
  customer with the reason in the parent timeline.
- **Assignment:** partial-unique indexes (DB-proven), conditional atomic
  accept, lazy expiry on every touchpoint, decline/expiry re-offers whole
  parent, rider-offline cancels *offered* (not accepted) offers, admin
  assign/auto-dispatch cancels active offers and requires force+reason to
  replace an accepted rider. One rider per parent; subs never get `rider_id`.
- **Lifecycle:** per-sub pickup, depart gate `409 pickups_pending`
  (rejected/cancelled excluded), force-depart writes per-sub audit events,
  tracking DO keyed by parent and published only `on_the_way`.
- **Cancellation 409 catalog (intentional):** customer cancel non-`placed` →
  `order_cannot_be_cancelled`; paid → `paid_order_needs_support`; invalid
  transitions → `invalid_status_transition`; claim on non-unpaid →
  `order_not_awaiting_manual_payment`; duplicate verify →
  `claim_not_pending`; under-amount verify → `claim_amount_mismatch`;
  refund-complete when not `refund_due` → `payment_not_refund_due`;
  force-depart guards (`not_parent_order`, `rider_not_assigned`, status).
  No partial-refund rail exists anywhere (legacy included): paid-order refunds
  are manual bKash/Nagad send-backs, now surfaced via `refund_due`.
- **Security probes (executed):** other customer/vendor/rider get 404 on
  parent bundle, tracking, partner transitions, sub pickup; wrong rider accept
  → 403; non-admin config draft / claim verify → 403. Ownership checks are
  server-side on every parent route.
- **Cart/checkout:** server-side cart survives logout/login/app restart by
  construction (keyed by user); duplicate adds merge by item via cart row
  unique handling in existing code; stock/availability/open/platform-capability
  revalidated at checkout; rapid taps guarded client-side (`busy`) plus
  server idempotency (now race-safe); timeout retry reuses the same key → same
  order. Cart prices are add-time snapshots (legacy semantics — menu price
  changes after add are not reflected until re-add).

## Delivery pricing verification

Engine (`lib/deliveryPricing.ts`): `clamp(base + round(perKm×routeKm) +
extraRest×fee + extraGroc×fee + mixedFee?, min, max?)`, all integer poisha,
config validated at publish (ranges 0..1,000,000, `max ≥ min`, unknown fields
rejected), read-side clamps defend against malformed stored config. Fee and
`route_distance_km` are snapshotted on the parent at checkout; later pricing
publishes never alter existing parents (tested). Toggles produce the four
documented 409s. Android + Web editors read the same published document and
now merge-on-save (M3). Preview figures in both UIs are labelled examples;
the backend is authoritative.

**Route distance limitation (unchanged, documented in code, design doc, and
both admin UIs):** straight-line pickup-sequence distance × legacy
`ROAD_FACTOR` 1.35 — an estimate, never presented as road distance. It cannot
"fail" (pure math; missing coordinates drop legs, distance can be 0 → fee =
clamped base). Options investigated: OSRM public demo server (free, but
demo-only terms/no SLA — unsuitable as production dependency); self-hosted
OSRM/Valhalla (needs an always-on server — incompatible with the $0
Cloudflare-only constraint); Google/Mapbox Directions (paid, needs billing —
requires owner approval per project rules). Recommendation: keep the estimate
at launch with its current labelling; if road-accurate pricing is later
approved, call the provider only at quote/checkout time and snapshot the
result on the parent (fee-locking already supports this), falling back to the
estimate on provider failure.

## Migration 0018 review

Additive-only verified on a legacy-populated 0017 database: no legacy table
dropped/renamed (only `parent_orders` added), legacy orders/offers/claims
byte-identical after applying, FK enforcement passes, and the dual partial
unique indexes reject a second active parent offer at the DB level. Rollback
safety: **no new migration was introduced by the audit fixes** — the
idempotency fix stores an existing sub-order id instead of altering the FK;
`refund_due` needs no column change (`parent_orders.payment_status` is
free-text; sub-orders keep `paid`). Reverting the *code* therefore needs no
data migration; reverting 0018 itself would require dropping `parent_orders`
and rebuilding offers (history loss) and is not recommended — forward-fix only.

## Files / APIs changed by audit fixes

Backend (`38fc6c5`): `apps/api/src/routes/orders.ts` (recompute + promo
revalidation + refund_due flag, customer cancel, idempotency anchor/lookup/
race, TrxID resurrection, bundle single-serialize), `lib/assignment.ts`
(all-accepted gate, active anchor), `routes/rider.ts` (sub depart/deliver
guard), `routes/partner.ts` (push parent id), `routes/admin.ts`
(parent-aware cancel, verify amount handling, claims parent fields,
`POST /admin/orders/:id/refund-complete`, stats, workload).
Clients (`ac6e8b0`): Android pricing refetch-merge + rejected-sub navigate
guard; Web pricing refetch-merge + Refunds-due queue.

## Performance notes

Checkout = constant query count + one batch O(items+vendors). Assignment
ranking = 1 query. Bundle serialization halved by the prefetch fix. Remaining
hot spot: customer/rider order lists serialize parents per-row (~9 queries
each, parallel, ≤50 window) — acceptable at current scale on D1, batch before
growth. Customer tracking polls only while `on_the_way` (7 s, client) against
a single DO read.

## Remaining limitations & next steps

1. Manual refund send-back remains off-platform by design; `refund_due` +
   Web queue + `refund-complete` close the traceability gap. Android refund
   queue is a follow-up (L4).
2. Stock TOCTOU (M5) and vendor-no-show timeout (M6) need product decisions.
3. List serialization batching (M4) and admin list parent grouping (L5)
   before scale.
4. Road-routing provider decision (paid API approval) if accurate fees are
   ever required.
5. **Not device-verified:** no emulator/device in the sandbox — rider
   multi-pickup GPS gate, navigation intents, MapLibre rendering, and grouped
   cart keyboard geometry still need a real-device pass after the next
   authorized APK. Paparazzi/compile evidence only.
6. Historical note: disposable *local* DB parents created by pre-fix suites
   retain old empty-active totals; staging/production data is unaffected
   (feature reached staging only via smoke parents with correct totals, and
   the audit-fix deploy's smoke parent cancelled cleanly).

## Deployment record

Backend fixes deployed to **staging only** via temp-tag
`provision-cloudflare.yml` run `48868157695` (success; tag deleted; no
migration changes). Staging smoke 4/4 including the Idempotency-Key path.
Production untouched. No APK built/signed/published (standing rule).
