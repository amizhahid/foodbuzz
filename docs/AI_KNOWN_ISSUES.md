# FoodBuzz Known Issues & Risks

> **Rule:** Only record verified issues, documented risks, or explicitly cited historical reports.

---

## 0. AI1 Round-2 Remediation Status (2026-12-18, `orch/ai1-full-remediation`)

**Resolved on this branch (implementation commit `a8b9c55`, base `1bb87f1`, parent `c4f47cd`; docs in `docs/ai1-remediation-round2-report.md`):**
- P2: released/consumed wallet reservations are rejected (`wallet_reservation_expired` / `wallet_reservation_consumed`); `0030` DB triggers enforce reservation/debit/subscription coupling; `0032` partial unique index enforces one active subscription; `/subscribe` handles active-plan and concurrent same-key/different-key races and releases losing holds; Android applies subscription state before re-enabling and rotates checkout/subscription keys on expired reservation.
- P3: `0031` persists delivery-time `delivered_at` / `loyalty_points_earned` / actor markers, recovery indexes, and per-kind CAS keyset cursors; sweep filters completed rows and wraps under CAS so failed early rows cannot starve later rows; repair uses the stored points snapshot, repairs COD + missing delivery event + parent sub statuses idempotently, and excludes pre-0031 NULL-marker deliveries from retroactive accrual; cron output exposes events/sub-status/error/cursor-conflict counts.
- P4: settlement separates gross external bKash/Nagad receipts, completed Wallet refunds, outstanding refund liability, net prepaid retained, and internal Wallet tender (paid/reversed/net); terminal orders keep financial flows visible; flow lookups are chunked and errors fail the report instead of silently zeroing liability.
- P5: chat messages expose `threadKind`/`threadId`/`vendorOrderId`/`vendorName`; parent GET returns `vendors`; POST routes `vendorOrderId` into the vendor's private thread; Android chat adds vendor reply selector/private-reply UI and gates polling by workspace `isActive` + RESUMED; same gating added to rider offer loop, rider parent detail, partner chat dialogs, Home discovery loop and `BannerSlider`.
- L1: discovery cache TTL capped by nearest active `busy_until`; Fast Delivery and `/restaurants?sort=fastest` order by effective busy-boosted ETA; edge cache clamps producer TTL.
- L2/L5: partner board transition response reloads when the Active/History filter switched; grocery fetches are gated and invalidated on local transition. L4/L6/L7 were fixed in the previous remediation commit `0e72d607`.
- L8: rider parent detail refreshes on entry/resume and every 10s only while workspace-active + RESUMED, stopping on terminal parent status.

**Remaining limitations / disclosed risks:**
- **L3 (LOW) deferred:** `OrdersScreen` manual pull-to-refresh can return success without a fresh fetch when a poll/refresh is already in flight (`syncGate.tryBegin() ?: return true`). UI-only/self-healing; outside current scope; tracked for a future UI/device pass.
- **Live D1 unverified:** migrations `0030`–`0032` triggers/partial index, D1 batch semantics, cron sweep and edge cache were tested only in local SQLite/fake D1, not on live D1. Migrations `0027`–`0032` have never been applied anywhere.
- **No Android device/instrumented run:** both flavors compile and JVM unit tests pass (100 each), but lifecycle gating, polling, chat selector, and Compose UI behavior are not device-verified; no APK/AAB built. Android in-memory retained keys still reset on process death.
- **Keyless chat API sends:** optional `clientMessageId` is still accepted for legacy API callers, with **no** retry dedupe; invalid non-null keys return 400. Shipped Android always sends a key.
- **Subscription policy:** one active plan per customer; overlapping purchase is rejected (no upgrade/proration path). Migration `0032` would fail safely if pre-existing duplicate active rows existed (feature was never migrated/deployed, so none are expected).
- **Loyalty cutoff/sweep:** pre-0031 delivered rows with NULL markers never accrue automatically (no retroactive backfill was run); `0031` migration sets no retroactive points; failed repair rows retry only after a cursor wrap; no live cron pass observed.
- **Settlement model:** metrics reflect the existing claim/refund model; legacy single-order `refund_due` states are not retroactively reconstructed.
- **No non-actions breached:** no deploy, remote migration, merge, production change, or APK/AAB build occurred.

---

## 1. Active Coordination & Process Risks

1. **PR #16 Marked `MERGED` While Branch Remains Active (Verified):**
   - `gh pr view 16` shows `state: "MERGED"`, yet `design/full-foodbuzz-reference-ui` remains the active development branch with subsequent commits (`771f329`, etc.). Agents must not assume `main` contains all recent `design/full-foodbuzz-reference-ui` commits without checking `git log`.
2. **Phase 11 (`771f329`) Independent Review Complete — LOW Findings Only (Verified, Item 5):**
   - Independently reviewed by OpenCode (Item 5): `OrderSync.kt` gate/classifiers verified against server `recomputeParentStatus`; lifecycle/polling wiring in `MainActivity.kt`, `OrdersScreen.kt`, `RestaurantMobileScreen.kt`, `RiderParentDetailScreen.kt` checked. No HIGH/MEDIUM defects found; six LOW cosmetic/self-healing findings recorded in §2 below. Android code was **not** changed and no APK was built; on-device verification remains pending (see §3.1).
   - Round-2 remediation on `orch/ai1-full-remediation` (`a8b9c55`) addresses **L1, L2, L5, L8** (plus earlier L4/L6/L7); **L3** (manual refresh no-op behind an in-flight poll) remains a disclosed LOW deferral (see §0). No device verification was performed.
3. **Dependabot PR Backlog (Triaged, Item 6):**
   - Open PRs `#17`–`#26` audited 2026-12-17 — full verdicts/evidence in `AI_PROJECT_STATE.md` §6. API majors #19/#21/#24 scratch-tested green (incl. Wrangler 4 staging dry-run); CI-green: #17, #18, #25, #26; CI-red with pinned root causes: #20 (needs Gradle ≥9.6, i.e. #25), #22 (needs compileSdk 37), #23 (needs Kotlin ≥2.2). None merged — merges await owner/lead authorization. Older Dependabot PRs (#2, #4, #6–#11, #13, #14) remain untriaged.

---

## 2. Phase 11 Independent QA Review (Item 5, source-level; no APK/device run)

Scope: commit `771f329` diff (`OrderSync.kt` new, `MainActivity.kt`, `OrdersScreen.kt`, `RestaurantMobileScreen.kt`, `RiderParentDetailScreen.kt`, `OrderSyncTest.kt`). Method: line-by-line source review against server behaviour in `routes/orders.ts`; Android suites were **not** re-run (no Gradle/APK in this environment) — Phase 11's own reported 96/96 results stand unverified here.

**Verified good**
- `OrderSyncGate`: stale `finish()` cannot release a newer flight; `noteLocalUpdate()` invalidates any fetch started before a local transition (latest-wins); all ops non-suspending (safe in `finally` under cancellation). `supersede` correctly invalidates the previous token instead of queueing.
- `derivedParentStatus` matches server `recomputeParentStatus` exactly (sticky `on_the_way`/terminal, empty-active → `cancelled`, `picked_up` > all-`ready` > preparing/ready > accepted > placed).
- Poll loops are genuinely lifecycle-gated: `repeatOnLifecycle(RESUMED)` + `isActive` (wired from `MainActivity` at both `OrdersScreen`/`OrderDetailScreen` call sites — the only call sites; grep-verified), terminal statuses stop OrderDetail/`ParentProgressCard` polling, GPS poll stays 7s and stops off `on_the_way`.
- Partner board: filter snapshot + post-fetch filter re-check, `supersede` on history switch, immediate local transition application with terminal orders leaving the active board, `activeOrdersCount` maintained. Payment gate untouched (verified in diff).
- No backend/API contract changes in Phase 11 (zero API diff) — compatible with Items 2–4 API additions.

**Findings (all LOW; cosmetic or self-healing within one poll/reload; fix opportunistically with device verification, do not fast-fix blind)**
1. **OrderDetail sticky error banner:** `refreshOrder` only clears `error` when `!wasLoaded`, so a failed *manual* refresh after first load leaves the banner even after a later successful poll. (`OrdersScreen` list does not have this — it uses a transient note.)
2. **RiderParentDetail stale error:** `reload()` sets `error` on any fetch exception without an `isCurrent(token)` check, so a superseded fetch failing late can banner over freshly applied transition state.
3. **Partner grocery list race:** the poll's `groceryOrders = fetchPartnerOrders("all")` is ungated, so a poll fetch started before a transition can overwrite the locally applied transition for up to one 10s cycle. The main board list is gated; `loadAll()` initial/manual loads are likewise ungated.
4. **Deliver local mirror gaps:** `applyParentOrderToBundle` on `delivered` flips sub statuses but not sub `paymentStatus` (server flips COD `cod_due → paid` on all subs), so sub cards can briefly show COD-due until reload; its status mirror also settles a hypothetical `placed` sub that the server's deliver path would not (unreachable after the depart gate requires all subs picked up).
5. **Pull-to-refresh no-op during poll:** `refreshOrders` returns `true` (success) when `tryBegin()` skips because a poll is in flight, so a manual pull during a poll fetch stops the indicator without guaranteeing fresh data.
6. **Rider parent detail has no periodic poll** (entry `reload()` only), unlike customer `ParentProgressCard`. Partner-side changes (e.g. a sub becoming ready) appear only on re-entry/manual reload — freshness gap by design in Phase 11, worth a follow-up decision.

**Test hardening added with this review (API only)**
- `test/validate.test.ts`: `isOtpCode` / `isValidPhone` / `isValidLatLng` / `normalizeEmail` edges (previously only email happy-path was covered).
- `test/cron.test.ts` edges: accepted-stuck, exact-threshold boundary, `picked_up`/`on_the_way` exclusion, future-`updated_at` clock skew, empty-DB cron zeros.
- `test/paymentClaims.test.ts` (Item 4) claim edges already cover duplicate/resurrect/SLA; cross-method TrxID namespace case added under Item 5.

**Item 7 (order chat) implementation notes**
- Backend (`0028_order_messages.sql`, `routes/chat.ts`, `test/chat.test.ts`) + Android (`ChatScreen.kt`, `ApiClient` chat methods, entry buttons in customer detail / rider single / rider parent / partner order cards) implemented and Kotlin-compile + JVM-test verified (both flavors), but **not device-verified and no APK built** (owner authorization message was not the exact required phrase — see final Item 7/8 report).
- Chat requires migration `0028` applied and the new Worker deployed before the Android buttons work; until then sends fail with a friendly error and history stays empty.
- Multi-vendor privacy (remediation P5, supersedes the original group-thread v1): parent id = delivery thread (customer/rider/admin only; restaurant partners get 404), each sub-order id = that vendor's private thread (customer, parent rider, that vendor, admin). Customer/rider/admin reading the parent id get a merged timeline as parties to all threads; vendors can only ever access their own sub thread (cross-vendor reads/posts 404). Sends to cancelled/rejected threads are rejected (`chat_closed`); delivered stays open for support. Push bodies carry no message text.
- Round-2 P5 fixes (`a8b9c55`): messages carry `threadKind`/`threadId`/`vendorOrderId`/`vendorName`; parent GET returns `vendors`; `vendorOrderId` POST routes into that vendor's private thread; Android chat has delivery/vendor reply chips and private-reply routing; chat + related loops are gated by workspace `isActive` + RESUMED. Optional `clientMessageId` is accepted for legacy API callers but keyless sends have **no** retry dedupe (invalid non-null key → 400); Android always sends a key.
- Chat requires migrations `0028`–`0032` applied and the new Worker deployed; none has been applied to D1 and no APK has been built. No Android device verification.
- No unread badges/read receipts; freshness is 5s polling while the chat dialog is open in the active workspace plus best-effort FCM push to other participants.

**Item 8 (loyalty/subscriptions v1) implementation notes**
- Backend (`0029_loyalty_subscriptions.sql`, `lib/loyalty.ts`, `routes/loyalty.ts`, earn hooks in rider/partner deliver paths, `test/loyalty.test.ts`) + Android Wallet loyalty card implemented and compile/JVM-test verified; **not device-verified, no APK built**.
- Earn is 1 pt/৳1 on delivered totals (subscription multiplier applies); redeem is 100 pts = ৳1 to Wallet. V1 economics (≈1% back, 1.5% on Plus) are deliberately conservative and should be repriced with real order data before marketing.
- `free_delivery_waived` is stored on plans but **not yet applied at checkout** (v1 keeps checkout money math untouched); subscriptions are paid from Wallet balance only (no card/bKash path yet).
- Round-2 P2/P3 fixes (`a8b9c55`): redemption remains a single atomic D1 batch (fixed in prior remediation); subscription purchase is now guarded by `0030` trigger coupling + `0032` single-active partial unique index, `/subscribe` rejects a second active plan and arbitrates concurrent same/different-key races, Android applies returned state before re-enabling and rotates keys on `wallet_reservation_expired`; delivery-time points/markers (`0031`) make crash repair exact-once at delivery-time multiplier and pre-0031 NULL-marker rows are not retroactively accrued. Migrations `0029`–`0032` are unapplied; no live-D1 or device verification.

---

## 3. Historical / Unverified Items (From Commit & PR #16 History)

1. **On-Device Verification Pending for Test 20 & Phase 11:**
   - PR #16 notes no Android emulator is available in the sandbox; on-device tap/navigation/checkout-guard behavior (Test 20) and Phase 11 live polling behavior require physical-device verification by the owner.
2. **Minimum App Version Constraint for Remote Config (Verified in `39c9fc8`):**
   - Commit `39c9fc8` notes Remote Config publishers must keep `minimum_app_version <= 18` for `Current` (`com.foodbuzz`) compatibility.
3. **Durable Objects Environment Inheritance Warning (Resolved in `df8d55f`, Watch for Future Bindings):**
   - `apps/api/wrangler.toml` documents that Wrangler named environments (`[env.staging]`, `[env.production]`) do not inherit top-level `durable_objects` or `[[migrations]]`; any new Durable Object bindings must be declared per environment.
