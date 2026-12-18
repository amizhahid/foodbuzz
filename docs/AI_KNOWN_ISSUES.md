# FoodBuzz Known Issues & Risks

> **Rule:** Only record verified issues, documented risks, or explicitly cited historical reports.

---

## 1. Active Coordination & Process Risks

1. **PR #16 Marked `MERGED` While Branch Remains Active (Verified):**
   - `gh pr view 16` shows `state: "MERGED"`, yet `design/full-foodbuzz-reference-ui` remains the active development branch with subsequent commits (`771f329`, etc.). Agents must not assume `main` contains all recent `design/full-foodbuzz-reference-ui` commits without checking `git log`.
2. **Phase 11 (`771f329`) Independent Review Complete — LOW Findings Only (Verified, Item 5):**
   - Independently reviewed by OpenCode (Item 5): `OrderSync.kt` gate/classifiers verified against server `recomputeParentStatus`; lifecycle/polling wiring in `MainActivity.kt`, `OrdersScreen.kt`, `RestaurantMobileScreen.kt`, `RiderParentDetailScreen.kt` checked. No HIGH/MEDIUM defects found; six LOW cosmetic/self-healing findings recorded in §2 below. Android code was **not** changed and no APK was built; on-device verification remains pending (see §3.1).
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
- No unread badges/read receipts; freshness is 5s polling while the chat dialog is open plus best-effort FCM push to other participants.

**Item 8 (loyalty/subscriptions v1) implementation notes**
- Backend (`0029_loyalty_subscriptions.sql`, `lib/loyalty.ts`, `routes/loyalty.ts`, earn hooks in rider/partner deliver paths, `test/loyalty.test.ts`) + Android Wallet loyalty card implemented and compile/JVM-test verified; **not device-verified, no APK built**.
- Earn is 1 pt/৳1 on delivered totals (subscription multiplier applies); redeem is 100 pts = ৳1 to Wallet. V1 economics (≈1% back, 1.5% on Plus) are deliberately conservative and should be repriced with real order data before marketing.
- `free_delivery_waived` is stored on plans but **not yet applied at checkout** (v1 keeps checkout money math untouched); subscriptions are paid from Wallet balance only (no card/bKash path yet), and redeem's points-debit → wallet-credit is two sequential writes (crash window needs a compensating manual adjustment — documented in `routes/loyalty.ts` design).

---

## 3. Historical / Unverified Items (From Commit & PR #16 History)

1. **On-Device Verification Pending for Test 20 & Phase 11:**
   - PR #16 notes no Android emulator is available in the sandbox; on-device tap/navigation/checkout-guard behavior (Test 20) and Phase 11 live polling behavior require physical-device verification by the owner.
2. **Minimum App Version Constraint for Remote Config (Verified in `39c9fc8`):**
   - Commit `39c9fc8` notes Remote Config publishers must keep `minimum_app_version <= 18` for `Current` (`com.foodbuzz`) compatibility.
3. **Durable Objects Environment Inheritance Warning (Resolved in `df8d55f`, Watch for Future Bindings):**
   - `apps/api/wrangler.toml` documents that Wrangler named environments (`[env.staging]`, `[env.production]`) do not inherit top-level `durable_objects` or `[[migrations]]`; any new Durable Object bindings must be declared per environment.
