# AI1 Remediation Report — Round 2 (P2–P5 re-review + L1/L2/L5/L8)

Branch: `orch/ai1-full-remediation` (pushed; not merged)  
Worktree: `/data/tmp/ai1-full-remediation`  
Reviewed prior tip / parent: `c4f47cd5103570ec29b1b2ed92c0765629ce568b` (`orch/remediation-items2-8`)  
Implementation commit: `a8b9c55bc9e2aa65dbb9db25a47ac664e2dffbc2`  
Docs/report commit: this report's commit on the branch tip  
Exact base / merge-base: `1bb87f157622a227b584c9414a1bb1625b6d65e9`  
Implementation diff vs parent: 39 files, +2,808/−385 (34 tracked files modified, 3 migrations + 2 test files added; docs added separately in this commit).

**No deployment, no remote migration, no production data change, no PR merge, and no APK/AAB build was performed.** Migrations `0027`–`0032` have still never been applied to any D1 database. The dirty main checkout `/data/workspace/foodbuzz` and the prior review clone `/data/tmp/ai1-remediation-items2-8` were left untouched.

---

## P2 — Wallet reservation and subscription concurrency — AI1 P2 REJECTED findings

1. **Original defects:** (a) a released/expired wallet reservation could be found by source key and replayed into a debit + active subscription with zero net charge; (b) concurrent different-key purchases could create overlapping active subscriptions, and `/subscribe` relied on a latest-`ends_at` read; (c) Android could re-enable Subscribe before the loyalty refresh and did not rotate checkout keys on `wallet_reservation_expired`.
2. **Files changed:** `apps/api/migrations/0030_wallet_reservation_guards.sql`, `apps/api/migrations/0032_single_active_subscription.sql`, `apps/api/src/lib/wallet.ts`, `apps/api/src/routes/loyalty.ts`, Android `WalletScreen.kt`, `CheckoutScreen.kt`, `Common.kt`, tests `walletReservations.test.ts` (new), `sqliteFinancial.test.ts` (new), `loyalty.test.ts`, `CheckoutGuardTest.kt`.
3. **Correction:**
   - **DB-level guards (0030):** `wallet_ledger_debit_requires_active_reservation` rejects a debit unless its matching reservation is unreleased and for the same user/amount; `wallet_ledger_release_requires_open_reservation` ignores releases after a committed debit or a prior release, and rejects missing/mismatched reservations; `user_subscription_requires_wallet_debit` rejects an active subscription insert unless the same transaction contains the matching plan-priced debit for that purchase key. The subscription trigger is scoped `WHEN NEW.status = 'active'` so expired audit rows remain insertable.
   - **Single active subscription (0032):** partial unique index `idx_user_one_active_subscription ON user_subscriptions(user_id) WHERE status = 'active'`. `/subscribe` lazily expires elapsed plans, rejects a second active purchase, preserves idempotent same-key replay (lookup precedes active check), resolves same-key races to the original purchase, and on a different-key race releases its unspent hold and returns `active_subscription_exists`.
   - **Wallet replay rejection:** `reserveWalletFunds` now returns `wallet_reservation_expired` for a released reservation and `wallet_reservation_consumed` for an already-debited one instead of treating either as a live hold.
   - **Android:** `WalletScreen` applies the returned subscription before re-enabling controls and rotates the pending key on `wallet_reservation_expired`; `CheckoutSubmissionGuard.onWalletReservationExpired()` rotates the checkout idempotency key; friendly strings added in `Common.kt`.
4. **Tests/concurrency/failure evidence:**
   - `walletReservations.test.ts` (4 tests, real Python `sqlite3` with the full migration chain): released hold cannot debit or activate (trigger errors `wallet_reservation_not_active`, `subscription_wallet_debit_required`); active reservation + debit + subscription succeeds once and a second active row fails with `UNIQUE`; release after debit is a no-op; `reserveWalletFunds` returns terminal errors for released/consumed rows.
   - `sqliteFinancial.test.ts` (real `node:sqlite` through a D1 adapter, full migrations): route-level released-reservation replay returns `409 wallet_reservation_expired`, leaves balances unchanged, then a fresh key succeeds and replays idempotently; two concurrent same-key `/subscribe` requests produce `[200, 201]` with one debit/one subscription (one `replayed: true`); two concurrent different-key purchases produce `[201, 409]`, exactly one active plan/debit, and no orphan hold.
   - `loyalty.test.ts`: rejects second active purchase; per-user purchase key scoping; same-key/different-plan conflict.
5. **Limitations:** live D1 trigger/batch semantics were not exercised; concurrent tests use real SQLite transactions through a real single-connection SQLite adapter (in-process batches serialize, as D1 batches do in one transaction). Single-active policy rejects a second purchase rather than offering upgrade/proration; Android retained keys are in-memory.

## P3 — Loyalty delivery-time intent and fair crash recovery — AI1 P3 REJECTED findings

1. **Original defects:** (a) the 200-row sweep re-read the same oldest rows forever, starving later deliveries; (b) repair recalculated the subscription multiplier at repair time instead of delivery time; (c) no launch cutoff for pre-loyalty delivered history; (d) per-row repair errors were dropped from cron output; (e) a crash after the delivered status claim could lose the delivery event as well as earn/COD repair.
2. **Files changed:** `apps/api/migrations/0031_loyalty_delivery_intents.sql`, `apps/api/src/lib/loyalty.ts`, `apps/api/src/lib/cron.ts`, `apps/api/src/index.ts`, `apps/api/src/routes/rider.ts`, `apps/api/src/routes/partner.ts`, `apps/api/src/routes/orders.ts`, tests `loyalty.test.ts`, `sqliteFinancial.test.ts`, `cron.test.ts`.
3. **Correction:**
   - **Durable delivery intent (0031):** `orders`/`parent_orders` gain `delivered_at`, `loyalty_points_earned` (non-negative check), `delivered_actor_type`, `delivered_actor_id`; partial recovery indexes cover marker-bearing rows; `loyalty_backfill_cursors` tracks per-kind keyset state and a CAS generation. Rider/partner delivery claims compute and persist the delivery-time points snapshot in the status claim; replay hooks call repair.
   - **Sweep:** selects only delivered rows with non-null markers that still need an earn, COD repair (`cod_due → paid`, plus parent sub COD), missing delivery event, or parent sub-order delivery repair. Orders by `(delivered_at, id)` using keyset pagination; CAS cursor update rejects concurrent regressions (`cursorConflicts`); an exhausted cursor wraps under CAS so a failed early row is retried after later rows. Repair commits earn (using the persisted points, never a re-read multiplier), COD updates, parent sub `delivered` status, and a stable `delivery-event:order:<id>` / `delivery-event:parent:<id>` row in one batch; `INSERT OR IGNORE`/conditional updates keep retries/concurrent sweeps idempotent.
   - **Cutoff:** pre-0031 delivered rows keep NULL markers and are excluded from automatic accrual (no retroactive liability).
   - **Observability:** `runMaintenanceCron` reports `loyaltyEventsRepairedCount`, `loyaltySubStatusesRepairedCount`, `loyaltyBackfillErrors`, `loyaltyCursorConflicts`; the scheduled handler logs the result and catches/logs failures.
4. **Tests/concurrency/failure evidence:**
   - `loyalty.test.ts` (23 tests): crash recovery single/parent; cutoff legacy rows; delivery-time snapshot survives subscription expiry and repair does not recalc; concurrent sweeps credit once; repair replay is a no-op; keyset sweep processes 501 rows when the first row fails, retries it after wrap, and never duplicates; overlapping cursor sweeps keep unique side effects.
   - `sqliteFinancial.test.ts`: 501-row real-SQLite sweep credits every row exactly once across 200/200/101 passes (plus empty pass); NULL-marker legacy delivered row earns 0.
   - `cron.test.ts` (12 tests): first cron pass recovers a crashed delivery once, second pass is a no-op; scheduled handler wiring/output fields.
5. **Limitations:** no live D1 cron run; keyset wrap retries failed rows only after a full pass; batch/statement error atomicity assumes D1 batch contract; no historical pre-launch backfill was run (deliberately, per cutoff policy).

## P4 — Settlement financial definitions and error propagation — AI1 P4 REJECTED findings

1. **Original defects:** (a) a parent paid, partially refunded and returned to `paid` was reported at its reduced total as gross received with no completed-refund figure; (b) Wallet tender was counted as external prepaid cash; (c) claim/refund lookup failures were swallowed into zero liability; (d) large all-time `IN` lists could exceed D1's 100-bind limit.
2. **Files changed:** `apps/api/src/lib/settlement.ts`, `apps/web-dashboard/src/api.ts`, `apps/web-dashboard/src/admin/AdminConsole.tsx`, tests `settlement.test.ts`, `sqliteFinancial.test.ts`.
3. **Correction:**
   - `prepaidPaidPoisha` = gross **external** bKash/Nagad receipts from the latest verified claim (legacy paid rows without a claim fall back to total).
   - `prepaidRefundedPoisha` = completed customer-Wallet refund credits against external prepaid deliveries.
   - `refundDuePoisha` = outstanding liability (`refund_due` parent: max(claim − adjusted total − completed credits, 0); cancelled/rejected terminal prepaid: max(gross − completed credits, 0)); `prepaidNetRetainedPoisha` = gross − completed − due.
   - `walletPaidPoisha` / `walletReversedPoisha` / `walletNetRetainedPoisha` come from Wallet ledger debits/reversals and are never counted as external cash.
   - Terminal cancelled/rejected orders stay excluded from `orderCount`/GMV/delivered counts, but their prepaid receipt/refund flow remains visible so prepaid liabilities are not dropped.
   - Flow queries are chunked at 40 delivery IDs per query (`FLOW_BIND_CHUNK = 40`, 80 binds) and query errors propagate (fail the endpoint) rather than becoming zero liability.
   - Dashboard columns/labels/types updated for the new metrics.
4. **Tests:** `settlement.test.ts` (12 tests): refund_due gross-up and no-claim fallback; cancelled refund_due excluded; legacy refunded contributes 0 prepaid; **post-refund-complete parent** reports gross 100,000, completed refund 30,000, due 0, net 70,000; Wallet tender/reversal separated; claim/refund lookup failures reject the report; existing windows/HTTP cases. `sqliteFinancial.test.ts`: real SQLite settlement fixture covers external paid, refund_due, cancelled, parent/child, refunds, Wallet debit, then renames `payment_claims` to prove lookup failure fails the report. `apps/web-dashboard` build passes.
5. **Limitations:** no live-data report run; definitions reflect existing refund model (latest verified claim per parent/single and completed `refunds` rows); legacy single orders that never stored `refund_due` are still only reflected through existing statuses.

## P5 — Chat vendor-reply path, hidden-workspace polling, keyless policy — AI1 P5 REJECTED findings

1. **Original defects:** (a) Android customer/rider could read merged parent chat but had no way to reply inside a specific vendor's private thread; (b) a chat dialog (and other polling loops) could keep polling inside hidden preserved workspaces; (c) API accepted keyless sends without documented retry semantics.
2. **Files changed:** `apps/api/src/routes/chat.ts`, Android `ApiClient.kt`, `ChatScreen.kt`, `OrdersScreen.kt`, `RiderParentDetailScreen.kt`, `RiderScreen.kt`, `RestaurantMobileScreen.kt`, `GroceryPartnerScreens.kt`, `HomeScreen.kt`, tests `chat.test.ts`.
3. **Correction:**
   - **Vendor metadata and reply routing:** every serialized message includes `threadKind` (`delivery`/`vendor`/`order`), `threadId`, `vendorOrderId`, `vendorName`. Parent GET also returns `vendors` (`vendorOrderId`, `restaurantId`, `restaurantName`, `status`). POST accepts `vendorOrderId` for parent targets and authorizes/routes into that sub-order's private vendor thread; replays return the same thread metadata.
   - **Android chat:** `ChatScreen` adds delivery/vendor reply selector chips, shows per-message vendor labels/private-reply affordance, sends `vendorOrderId` with keyed idempotency (dedupe key includes target vendor), and `OrderChatDialog`/`OrderChatScreen` stop polling when the workspace is inactive or lifecycle is not RESUMED. Call sites pass `isActive`.
   - **Other lifecycle gates:** rider offer loop, rider parent detail refresh, rider chat dialog, partner chat dialogs, customer order detail chat, Home 60s discovery loop and `BannerSlider` auto-scroll are gated by workspace `isActive` + `RESUMED` as applicable.
   - **Keyless policy:** optional `clientMessageId` remains accepted for legacy/API callers but provides **no** retry dedupe; this is documented in `chat.ts`. Non-null invalid IDs return 400. The shipped Android client always sends a valid key.
4. **Tests:** `chat.test.ts` (11 tests, final deterministic run 11/11 in the full suite): cross-vendor denial matrix, vendor routing with `vendorOrderId`, merged parent metadata + `vendors` list, terminal `chat_closed` policy, send idempotency replay/conflict, same-millisecond composite cursor, body validation/polling, admin access. No Android instrumented/device test.
5. **Limitations:** no live D1-backed authorization test; no device verification of chat UI or lifecycle; keyless external API callers still lack exactly-once send protection by design.

## L1 — Busy-aware discovery cache and effective-ETA ranking — AI1 L1

- **Files:** `apps/api/src/routes/discovery.ts`, `apps/api/src/index.ts`, `apps/api/test/busy.test.ts`.
- **Correction:** `discoveryCacheMaxAgeSeconds(rows, now, default)` caps cache TTL at the nearest active `busy_until` (default 60s; `/v1/restaurants` uses 20s default). `/v1/discovery/home` Fast Delivery and `/v1/restaurants?sort=fastest` order by effective ETA (stored ETA + active busy boost; invalid boost falls back to +15 as in `lib/busy.ts`). `edgeCached` clamps any producer `Cache-Control` max-age to the route max before storing.
- **Tests:** `busy.test.ts` 10 tests pass, including TTL bounds; Fast Delivery/effective ordering SQL change is also covered by typecheck and suite; no live edge-cache run.
- **Limitation:** discovery responses can still be up to the capped TTL stale; pre-existing cached entries at the edge expire within the old window after deploy.

## L2 — Partner history/filter transition race — AI1 L2

- **Files:** `apps/android/app/src/main/java/com/foodbuzz/ui/OrderSync.kt`, `RestaurantMobileScreen.kt`, `apps/android/app/src/test/java/com/foodbuzz/ui/OrderSyncTest.kt`.
- **Correction:** `applyPartnerTransitionToOrders()` returns `null` when the Active/History filter changed while the transition was in flight; `RestaurantMobileScreen` then reloads the currently shown view (`loadOrders(supersede = true)`) instead of mutating it with old-view logic, and keeps `activeOrdersCount`/`deliveredTotal` consistent.
- **Tests:** 3 new `OrderSyncTest` tests (active terminal removal, in-place patch/history retention, filter-switch reload). Android compile+JVM suite pass (below). No device test.

## L5 — Grocery refresh race — AI1 L5

- **Files:** `RestaurantMobileScreen.kt`.
- **Correction:** separate `groceryOrdersGate`; all grocery fetches (initial load, 10s poll, manual refresh) go through `loadGroceryOrders(supersede = ...)`, and partner transitions call `groceryOrdersGate.noteLocalUpdate()` before applying local state so an in-flight older fetch is discarded. Initial `loadAll()` board fetch is also gated and filter-rechecked.
- **Tests:** full Android compile+JVM pass; `OrderSyncTest` covers gate semantics; no device test.

## L8 — Rider parent detail periodic/lifecycle-aware reload — AI1 L8 (explicitly required)

- **Files:** `RiderParentDetailScreen.kt`; plus lifecycle gating in `RiderScreen.kt`, `HomeScreen.kt`, `GroceryPartnerScreens.kt`, `OrdersScreen.kt`.
- **Correction:** `RiderParentDetailScreen` now performs initial load plus a 10s refresh only while the workspace is active and lifecycle RESUMED, immediately reloads on return/resume, and stops once the parent reaches a terminal status. Errors still respect the current-token guard (L7). Rider offer polling and Home discovery/BannerSlider loops are likewise `isActive` + RESUMED gated.
- **Tests:** Android compile+JVM pass; no instrumented/device lifecycle test (explicit limitation).

## Remaining deferral

- **L3 (Low) — manual refresh can no-op behind an in-flight poll (`OrdersScreen.kt`).** Not part of the owner P2–P5/L1/L2/L5/L8 scope; UI-only refresh-indicator honesty issue (server/order state remains correct and self-heals on next poll/toggle). Deferred as LOW pending a future Android UI pass with device verification. Not hidden: tracked in `AI_KNOWN_ISSUES.md`.
- All higher-severity AI1 findings (H1–H6, M1–M6, P2–P5 rejection findings, L1/L2/L4/L5/L6/L7/L8) are addressed on this branch; P1 migration 0028 was previously approved and remains part of the chain.

## Migrations 0030–0032 (local, unapplied)

- `0030_wallet_reservation_guards.sql`: 3 wallet/subscription triggers.
- `0031_loyalty_delivery_intents.sql`: delivery markers on `orders`/`parent_orders`, partial recovery indexes, `loyalty_backfill_cursors` seeded with `order`/`parent`.
- `0032_single_active_subscription.sql`: partial unique active-subscription index.
- **Fresh chain:** all 32 migration files apply cleanly in fresh in-memory/file SQLite (migration test + disposable `/data/tmp/opencode/verify-fresh.sqlite`: 52 tables, 2 subscription plans, 2 cursor rows, 3 new triggers, 3 new indexes).
- **Upgrade:** apply `0001`–`0029` with legacy delivered orders/parent/sub-order, an active subscription, and a released wallet hold, then `0030`–`0032`: data preserved, legacy delivered rows retain NULL markers (2 rows verified), new indexes/triggers/cursors created; second active subscription rejected (`UNIQUE`); releasing/replaying legacy holds rejected. Verified by `migrations.test.ts` (4 tests) and disposable `/data/tmp/opencode/verify-upgrade.sqlite` (same counts, 2 legacy NULL-marker delivered rows).
- **Not applied to any D1 database.** Live D1 migration/trigger semantics remain unverified until an authorized staging migration/deploy.

## Verification (all after latest relevant edits)

| Check | Result | Evidence |
|---|---|---|
| `apps/api` `npm test` | **PASS — 16 files, 148 tests** | run 2026-12-18 04:33; log `/data/tmp/opencode/api-final-test-3.log` |
| `apps/api` `npm run typecheck` | **PASS** | run 04:33; log `/data/tmp/opencode/api-final-typecheck-3.log` |
| `apps/web-dashboard` `npm run build` | **PASS** | run 04:26 after last dashboard edit 03:32; log `/data/tmp/opencode/dashboard-build-final.log` |
| Android both flavors compile + JVM unit tests (`compileNextDebugKotlin`, `compileStandardDebugKotlin`, `testNextDebugUnitTest`, `testStandardDebugUnitTest`) | **PASS — 100 tests each flavor, 0 failures/errors/skipped; 17 files / 19 test classes** | run 04:07 after last Android source edit 03:58; build artifacts deleted afterward to free disk |
| Migration fresh/upgrade tests | **PASS** | `test/migrations.test.ts` 4 tests; disposable SQLite files above (re-checked read-only 04:36) |
| Real-SQLite financial tests | **PASS** | `test/sqliteFinancial.test.ts` 6 tests and `test/walletReservations.test.ts` 4 tests in suite |
| Physical-device / instrumented Android / ADB / live D1 / live cron / Worker deploy | **NOT RUN** | environment/authorization limits; no APK/AAB built |

**No deploy, remote migration, production data change, merge, or APK/AAB build occurred.** The implementation commit is `a8b9c55bc9e2aa65dbb9db25a47ac664e2dffbc2`; this report is in the following docs commit on `orch/ai1-full-remediation`.

## AI2 review requested

Please independently re-review `orch/ai1-full-remediation` (base `1bb87f1…`, parent `c4f47cd…`, implementation `a8b9c55…` + this docs commit), focusing on:
1. P2 trigger/batch guarantees and `/subscribe` concurrency paths (real SQLite tests + expected D1 semantics).
2. P3 delivery-time marker persistence in all routes, sweep cursor/CAS/wrap fairness, and event/sub-status repair.
3. P4 metric definitions and error propagation against post-`refund-complete` and Wallet flows.
4. P5 vendor routing metadata, Android vendor reply UX, and hidden-workspace lifecycle gates.
5. L1 effective ETA ordering/TTL cap, L2/L5 transition gates, L8 parent-detail polling, and the disclosed L3 deferral.
