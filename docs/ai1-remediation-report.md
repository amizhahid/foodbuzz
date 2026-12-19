# AI1 Remediation Report — Items 2–8 Findings (Priority 1–5 + related)

Branch: `orch/remediation-items2-8` (pushed; not merged)
Worktree: `/teamspace/studios/this_studio/ai-orchestrator/foodbuzz/worktrees/remediation-items2-8`
Base: `1bb87f157622a227b584c9414a1bb1625b6d65e9` (import commit `c1398203868fb688bfbbb74487546cb69080ac13` carries the reviewed AI2 working-tree state, archive SHA-256 `d68c7621…`, byte-identical file copies)
Original worktree `/teamspace/studios/this_studio/ai-orchestrator/foodbuzz/worktrees/item2-settlements` and the review archive are preserved unchanged (original `0028` SHA-256 still matches the archive copy; status still 34 entries).
No deploy, no remote migration, no APK build, no merge. Migrations `0027`–`0029` have still never been applied anywhere.

Verification (this branch, final sweep): `apps/api` typecheck pass; `npm test` **14 files, 127/127 pass**; `apps/web-dashboard` build pass; Android `./gradlew :app:compileNextDebugKotlin :app:compileStandardDebugKotlin :app:testNextDebugUnitTest :app:testStandardDebugUnitTest` (GRADLE_USER_HOME=/tmp/opencode/gradle-home) **BUILD SUCCESSFUL** both flavors. API tests use fake D1; migration chain test uses a disposable in-memory SQLite DB via python3.

---

## P1 — Migration 0028 SQLite syntax (AI1 H1) — commit `aaf750810643b70d1eaed412771097049f4d3168`

1. **Original defect:** `CHECK ((order_id IS NOT NULL) XOR (parent_order_id IS NOT NULL))` — SQLite has no `XOR` operator (`near "XOR": syntax error`, reproduced locally), aborting ordered migration application before `0029`.
2. **Files changed:** `apps/api/migrations/0028_order_messages.sql`, `apps/api/test/migrations.test.ts`, `apps/api/test/node-shims.d.ts` (new).
3. **Correction:** portable boolean inequality `((order_id IS NOT NULL) != (parent_order_id IS NOT NULL))`, identical exactly-one semantics; no schema/data change beyond the operator.
4. **Tests:** fresh in-memory DB applies the **complete ordered chain (29 migrations)** cleanly; new tables/plans present; CHECK rejects both-NULL and both-set, accepts exactly-one; XOR regression guard. 3/3 pass.
5. **Limitations:** verified on local SQLite (python3 sqlite3), not a live D1 apply (prohibited this phase). `0028` was never applied anywhere, so correcting it in-branch is safe; no already-applied migration was edited.
6. **AI1 review requested:** yes.

## P2 — Loyalty redemption atomicity (AI1 H3, M1, H5) — commit `c286d05240f66f2cec2522c8f0e8a158c37bcb51`

1. **Original defect:** points debit (`.run()`) and wallet credit were sequential independent writes; a crash/retry returned `replayed:true` from the debit row without guaranteeing the wallet credit — points lost for nothing. Related: subscription `purchase_key` was globally scoped (M1 cross-user replay/leak); Android minted a fresh UUID per tap, so response-loss retries double-charged (H5).
2. **Files changed:** `apps/api/src/routes/loyalty.ts`, `apps/api/migrations/0029_loyalty_subscriptions.sql` (unique index → `(user_id, purchase_key)`), `apps/api/test/loyalty.test.ts`, `apps/android/.../ui/WalletScreen.kt`.
3. **Correction:** redemption is **one D1 batch**: conditional points debit (balance-guarded INSERT…SELECT) + wallet credit INSERT…SELECT gated on `EXISTS` of that redeem row (same-transaction visibility) and `NOT EXISTS` of a prior wallet entry — both legs commit or roll back together; insufficient/concurrent losers insert 0+0. Same-key races resolve via unique-index abort → winner lookup → replay; same key + different payload → `409 idempotency_conflict`/`purchase_key_conflict`. Subscription keys scoped per user. Android retains per-plan subscribe keys and the pending redeem key+amount across ambiguous failures, clearing only on confirmed success.
4. **Tests:** failure injection (injected wallet-credit throw → 500, points **and** wallet unchanged, same-key retry then succeeds exactly once); concurrent same-key (201+replayed 200, one entry); concurrent different-key overspend (201+409, balance never negative); cross-user same purchase key creates **own** subscription per user; same-user/different-plan and same-key/different-points conflicts 409. Loyalty suite 18/18.
5. **Limitations:** batch-atomicity relies on D1 batch transaction semantics (tested via a snapshot-rollback fake + failure injection; no live D1 run this phase). Android retained keys are in-memory (`remember`) — process death between ambiguous attempt and retry still mints a new key (documented residual; server purchase/redeem keys remain the exactly-once guard *within* a retained key). Subscription reserve→debit retains its pre-existing TTL-recoverable design.
6. **AI1 review requested:** yes — especially batch/EXISTS semantics against real D1.

## P3 — Loyalty earning reliability (AI1 H4) — commit `0dc744f14f7863ba4ed8be461a813116cfdbae81`

1. **Original defect:** delivery status claim was a standalone UPDATE; earn/COD/event effects followed in a later batch. A crash in between left the order `delivered` with no earn entry, and idempotent delivery replays returned early without repairing it — earn lost forever.
2. **Files changed:** `apps/api/src/lib/loyalty.ts` (`repairDeliveredSideEffects`, `backfillLoyaltyEarnings`, `hasEarnEntry`), `apps/api/src/lib/cron.ts` (sweep wired into every maintenance pass, bounded 200/kind), `apps/api/src/routes/rider.ts` (single+parent delivery earn already present; replay-repair hooks), `apps/api/src/routes/partner.ts` (replay-repair hook), `apps/api/test/loyalty.test.ts`, `apps/api/test/cron.test.ts`.
3. **Correction:** recoverable, idempotent reconciliation — the sweep scans delivered singles and parents (oldest first, bounded) and applies earn (INSERT OR IGNORE on `earn:order:<id>` / `earn:parent:<id>`, subscription multiplier at repair time) plus COD `cod_due→paid` repair (conditional updates; parent repair also fixes sub `payment_status`). Delivery-retry early-returns invoke the same repair best-effort. **Parent double-earn is structurally impossible:** singles sweep excludes `parent_order_id IS NOT NULL`, parent earn keys on the parent only, partner hook already guarded `!parent_order_id`.
4. **Tests:** crash-simulated delivered single+parent credited once (sub-order earns nothing, COD repaired), second sweep `alreadyCredited=2`/no double credit; concurrent sweeps credit once per delivery; direct repair second-call no-op; cron integration (first pass credits+repairs, second pass zeros) and scheduled-wiring query counts. Full suite 127/127.
5. **Limitations:** repair applies the *current* subscription multiplier (original delivery-time multiplier is not stored per order); order **events** lost in the claim→batch crash window are not reconstructed (earn + COD status are); sweep is bounded per cron pass (200/kind/5 min) so a huge historical backlog drains over multiple passes; fake-DB tests, no live cron run.
6. **AI1 review requested:** yes.

## P4 — Settlement refund_due correctness (AI1 H2) — commit `c384513ef1fa8f488691d48a5b16056f6681c433`

1. **Original defect:** `refund_due` parents contributed their reduced current `total_poisha` to “Prepaid paid”, understating gross cash received by the outstanding refund (verified claim − total) and hiding the liability.
2. **Files changed:** `apps/api/src/lib/settlement.ts`, `apps/web-dashboard/src/api.ts`, `apps/web-dashboard/src/admin/AdminConsole.tsx`, `apps/api/test/settlement.test.ts`.
3. **Correction (financial definitions, now documented in `lib/settlement.ts` header + dashboard copy):** `prepaidPaidPoisha` = **gross received** — `paid` at total; `refund_due` at latest **verified claim amount** (`payment_claims.amount_poisha`, fallback to total if none); `refunded`/`partially_refunded`/unpaid/pending contribute 0. New **`refundDuePoisha`** = outstanding liability per delivery model (claim − total, ≥0). Identity: gross − refundDue = net retained (the previously reported figure). Dashboard table adds a *Refund due* column and relabels prepaid as gross.
4. **Tests:** base fixtures updated (p5: claim 100,000 vs total 70,000 → gross +100,000, liability +30,000 across 7d/30d/all windows and HTTP); dedicated regression (no-claim fallback, cancelled refund_due excluded, delivered-but-refunded legacy counts GMV with 0 prepaid). 9/9 settlement tests.
5. **Limitations:** legacy singles cannot store `refund_due` (derived obligation in existing code), so single-order partially-refunded obligations are not grossed up here; claim lookup is latest-verified-per-parent (matches refund-complete's latest-claim delta). No live-data run.
6. **AI1 review requested:** yes.

## P5 — Multi-vendor chat privacy (AI1 H6 + M2–M6) — commit `b0f16b4f9bbd38460fde545d8dbdc831df48e610`

1. **Original defect:** one parent group thread — every vendor on a multi-vendor checkout could read/post every other vendor’s messages (H6); push notifications included raw message text (M2); sends lacked idempotency (M3); timestamp-only cursor could skip same-ms messages (M4); poll loop was not lifecycle-gated (M5); no terminal-order write policy (M6).
2. **Files changed:** `apps/api/src/routes/chat.ts` (rewritten resolution/routing), `apps/api/migrations/0028_order_messages.sql` (`client_message_id` + unique indexes; never applied anywhere, amended in-branch), `apps/api/test/chat.test.ts`, Android `ChatScreen.kt` / `ApiClient.kt` / `OrdersScreen.kt` / `RiderParentDetailScreen.kt` / `RestaurantMobileScreen.kt`, `docs/AI_KNOWN_ISSUES.md`.
3. **Chosen conversation model (documented in `chat.ts` header + UI notes):** parent id = **delivery thread** (customer, assigned rider, admin only — restaurants get 404); sub-order id = **that vendor’s private thread** (customer, parent rider, that restaurant, admin). Customer/rider/admin reading a parent id get a merged timeline (party to all threads); vendors can only access their own sub thread. Customer/rider posts to a parent may route via `vendorOrderId`. Authorization is server-side on every read/post. Push bodies are generic (“open the chat”), recipients scoped per thread. Cancelled/rejected threads are read-only (`409 chat_closed`); delivered stays open for support. Composite `(created_at,id)` cursor; `clientMessageId` exactly-once sends with replay/conflict semantics; Android polling gated by `repeatOnLifecycle(RESUMED)` with retained client keys.
4. **Tests:** cross-vendor denial matrix (parent 404 for both vendors; cross-sub reads 404; own-thread isolation), vendor routing (customer→vendor B invisible to vendor A, visible in customer merged view), terminal policy, send idempotency replay/conflict, same-millisecond composite cursor. Chat suite 10/10.
5. **Limitations:** customer/rider Android parent chat posts to the delivery thread by default (per-vendor sending from that UI needs a future thread picker; API `vendorOrderId` routing exists server-side); vendor replies appear in the customer merged view but a customer follow-up from the parent screen goes to the delivery thread, not back into the vendor thread. No unread badges. No device verification.
6. **AI1 review requested:** yes — policy choice itself needs owner/product confirmation as AI1 noted.

## Remaining AI1 findings disposition

- **Fixed additionally:** L4 (grocery poll rethrows CancellationException), L6 (successful fetch clears transient detail error), L7 (rider-parent reload only surfaces current-token errors) — commit `0e72d60714244514d46c5f4e424140b0ef87f783`.
- **Deferred (LOW, non-blocking per AI1; outside owner priorities 1–5):** L1 busy-ETA cache TTL ≤60s + Fast-Delivery ordering by base ETA; L2 restaurant history-toggle transition race; L5 ungated grocery refresh race; L8 rider-parent detail has no periodic reload. Each is documented in the AI1 review; none is hidden by this remediation.
- **Item 6 / Phase 11 baseline caveat (from AI1):** unchanged baseline files (`OrderSync.kt`, `cron.ts` original, `wrangler.toml`) were not in the review archive; this branch builds on the full local `1bb87f1` tree, so AI1 can now review against the complete base on this branch. Dependabot merges remain unapproved/undone.

## Handover

- Branch: `orch/remediation-items2-8` (pushed, not merged) — commits: import `c1398203`, P1 `aaf75081`, P4 `c384513e`, P2 `c286d052`, P3 `0dc744f1`, P5 `b0f16b4f`, L4/L6/L7 `0e72d607`, plus this report docs commit.
- Original worktree + review archive (`d68c7621…`) preserved unchanged.
- **AI1 review requested: yes** — please re-review priorities 1–5 on this branch (especially D1 batch semantics for P2, sweep multiplier semantics for P3, and the P5 conversation-model policy decision).
