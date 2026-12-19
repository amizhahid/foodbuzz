# FoodBuzz AI Test Matrix

> **Rule:** Distinguish **Verified by AI3** from **Historical Agent Reports** (from commit messages / PR #16 comments). Never report a test as passing unless actually executed and observed after the latest relevant edit.

---

## 1. AI1 Round-2 Remediation — Verified 2026-12-18 (`orch/ai1-full-remediation`)

Branch `orch/ai1-full-remediation`, implementation commit `a8b9c55bc9e2aa65dbb9db25a47ac664e2dffbc2` (parent `c4f47cd`), base/merge-base `1bb87f1`. All checks below were executed after the latest relevant source edits in the remediation worktree `/data/tmp/ai1-full-remediation`. No APK/AAB, physical-device, live-D1, or deployment test was run.

| Check / Suite | Scope | Result | Notes |
|---|---|---|---|
| `apps/api` `npm test` | Full API suite (16 files) | **PASS — 148/148 tests** | Run 2026-12-18 04:33; log `/data/tmp/opencode/api-final-test-3.log`. Includes `sqliteFinancial.test.ts` (6 real-`node:sqlite` tests) and `walletReservations.test.ts` (4 real-Python-`sqlite3` tests) |
| `apps/api` `npm run typecheck` | API TypeScript | **PASS** | Run 04:33; log `/data/tmp/opencode/api-final-typecheck-3.log` |
| `apps/web-dashboard` `npm run build` | Dashboard `tsc --noEmit && vite build` | **PASS** | Run 04:26 after last dashboard edit 03:32; log `/data/tmp/opencode/dashboard-build-final.log` |
| Android compile + JVM unit tests (`compileNextDebugKotlin`, `compileStandardDebugKotlin`, `testNextDebugUnitTest`, `testStandardDebugUnitTest`) | Both flavors, 17 files / 19 classes | **PASS — 100 tests per flavor, 0 failures/errors/skipped** | Run 04:07 after last Android source edit 03:58; compile/test only (no APK/AAB task). Build artifacts deleted afterward to free disk. No instrumented/device test |
| Migration chain — fresh SQLite | 32 ordered migrations | **PASS** | `test/migrations.test.ts` (4 tests) + disposable `/data/tmp/opencode/verify-fresh.sqlite`: 52 tables, 2 plans, 2 cursor rows, 3 new triggers, 3 new indexes |
| Migration chain — upgrade 0029→0032 | Legacy delivered rows/active subscription/released wallet hold | **PASS** | `test/migrations.test.ts` + disposable `/data/tmp/opencode/verify-upgrade.sqlite`: data preserved, legacy NULL markers (2 rows), triggers reject released-hold replay, unique index rejects second active subscription |
| Live D1 migration/trigger/cron/batch, Worker deploy, physical-device lifecycle/chat | Environment/authorization limits | **NOT RUN** | No remote migration, deploy, production change, or APK/AAB build occurred |

## 2. Historical AI3 Verification (COORD-001, 2026-12-16)

| Check / Suite | Scope | Result | Notes |
|---|---|---|---|
| `git fetch origin` & `git status` | Repository & branch state | **PASS** | Verified `771f329` on `design/full-foodbuzz-reference-ui` |
| Application / unit / E2E tests | Android, API, Web | **NOT RUN** | `COORD-001` is documentation-only; no code modified |

---

## 3. Historical Agent Test Reports (Not Independently Re-run by AI3)

| Suite / Check | Reported At Commit | Reported Result | Source |
|---|---|---|---|
| Android unit + Paparazzi (`Current` & `Next`) | `a387101` (and PR #16 Test 20 comment) | Reported `80/80` (at `a387101`) and `88/88` both flavors (PR #16 latest comment) | Commit `a387101` / PR #16 |
| `CheckoutGuardTest` | `a387101` | Reported `8/8` pass | Commit `a387101` |
| `RestaurantOrderCardScreenshotTest` | PR #16 latest comment | Reported 4 new Paparazzi tests pass | PR #16 comment |
| `test/rider_first_prep_e2e.py` + Vitest | `deab678` | Reported ALL PASS + Vitest `47/47` | Commit `deab678` |
| `test/track_e2e.py` | `df8d55f` | Reported 30 checks PASS | Commit `df8d55f` |
| `cart_concurrency_e2e` | `ac39a9f` | Reported ALL PASS | Commit `ac39a9f` |
| Physical-device verification (Scenarios A–I) | `a387101` (Test 20) | **PENDING OWNER VERIFICATION** | PR #16 comment |
| Phase 11 `OrderSyncTest.kt` & full Android suite | `771f329` | **NOT YET VERIFIED BY AI3** | Pending review |
