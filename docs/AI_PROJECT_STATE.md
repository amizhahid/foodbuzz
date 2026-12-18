# FoodBuzz Project State

> **Last Verified:** 2026-12-16 by **AI3** (via `git` and `gh` CLI)  
> **Coordination Issue:** https://github.com/amizhahid/foodbuzz/issues/27

---

## 1. Verified Repository & Branch State

- **Repository:** `https://github.com/amizhahid/foodbuzz`
- **Active Development Branch:** `design/full-foodbuzz-reference-ui` (tracks `origin/design/full-foodbuzz-reference-ui`)
- **Latest Verified Commit (`HEAD`):** `771f329` — *Phase 11: Order synchronization performance improvements (lifecycle-aware 10s polling, single-flight gate, immediate local transition application)*
- **Previous Commit:** `a387101` — *Checkout UX hardening: synchronous submission guard, back-nav protection, ambiguous cart_empty guidance* (tagged `staging-test19-checkout-guard`, `staging-test20-checkout-guard`)
- **`origin/main` `HEAD`:** `5674e29` — *Bump FoodBuzz Next to v18 (0.18.0-next) for staging — authorized build*
- **PR #16 (`design/full-foodbuzz-reference-ui` → `main`):** State is **`MERGED`** on GitHub (199 comments), though `design/full-foodbuzz-reference-ui` continues to receive commits after that merge.
- **Open PRs:** Dependabot backlog `#17`–`#26` plus older Dependabot PRs (`#2`, `#4`, `#6`–`#11`, `#13`, `#14` observed via `gh pr list` 2026-12-17). Triage of `#17`–`#26` is in §6 below; none merged by agents (merge requires owner/lead authorization).
- **Working Tree:** Clean on `design/full-foodbuzz-reference-ui` at `771f329` (prior to `COORD-001` doc additions).

---

## 2. Monorepo Architecture (Verified from Files)

| Component | Path | Stack / Key Details |
|---|---|---|
| **Android App** | `apps/android` | Unified Kotlin/Compose codebase; `Current` (`com.foodbuzz`) and `Next` (`com.foodbuzz.next`, baseline v8 / `0.8.0-next`) flavors sharing feature parity (`39c9fc8`). |
| **Backend API** | `apps/api` | Cloudflare Worker + Hono (`src/index.ts`), D1 (`migrations/0001`–`0026`, latest `0026_cart_add_idempotency.sql`), and `OrderTracker` SQLite Durable Object (`TRACKING` binding declared per environment in `apps/api/wrangler.toml`). |
| **Web Dashboard** | `apps/web-dashboard` | React + Vite admin/partner dashboard. |
| **Web Landing/Tracking** | `apps/web` | Web landing and order-tracking app. |

---

## 3. Historical Agent Reports (From Commit Messages & PR #16 Comments — Not Independently Re-run by AI3)

- **Staging Worker:** PR #16 latest comment reports staging Worker `bb1b0895` deployed at commit `deab678` (no backend changes in `a387101`).
- **Staging APK Releases:** GitHub tags `staging-test19-checkout-guard` and `staging-test20-checkout-guard` exist on `a387101`. PR #16 latest comment reports Test 20 Current (`com.foodbuzz` v18) and Next (`com.foodbuzz.next` v24) prerelease APKs published under `staging-test20-checkout-guard`.

---

## 4. Unverified Claims / Pending Checks

- **Phase 11 (`771f329`):** Independently source-reviewed under Item 5 (OpenCode) — see `AI_KNOWN_ISSUES.md` §2 (no HIGH/MEDIUM findings; six LOW items). Android suites were not re-run in that review (no Gradle/APK run); on-device verification still pending (§3/§5).
- **On-device Test 20 verification:** PR #16 latest comment notes physical-device pass (scenarios A–I) is pending owner verification.
- **Live staging Worker & D1 state:** Not directly queried by AI3 during onboarding.

---

## 5. Current Blockers & Pending Approvals

- **Blockers:** None for documentation/review work.
- **Pending Approvals:**
  - Owner physical-device verification of Test 20 APKs (reported in PR #16).
  - Independent code review of `771f329` (Phase 11 `OrderSync`) — done at source level under Item 5 (LOW findings only, `AI_KNOWN_ISSUES.md` §2); device confirmation still the owner's.
  - Dependabot merges (#17–#26 and older) — triage complete (§6 below); merges await owner/lead authorization. Android coupled upgrades (#20+#25, #22, #23) additionally need coordinated toolchain work + authorized APK/device testing.
  - No APK build, PR merge, or production deployment is authorized.

---

## 6. Dependabot Triage #17–#26 (Item 6, 2026-12-17)

Method: `gh pr view/checks/diff` for every PR; existing CI results from `.github/workflows/android.yml` (compile + unit tests only — that workflow never builds an APK, per permanent no-APK policy); API majors additionally tested in a scratch copy of `apps/api` (outside the repo, deleted after): baseline → `hono@5.0.1` → `@cloudflare/workers-types@5.20261209.1` → `wrangler@4.173.1`, each step `tsc --noEmit` + full vitest, finishing with `wrangler deploy --dry-run --env staging`. **No PR was merged/closed and no dependency was changed in-tree** (merges need owner/lead authorization); no remote command (deploy/migrate) was run.

| PR | Bump | Evidence | Verdict |
|---|---|---|---|
| #21 | `@cloudflare/workers-types` 4.x → 5.20261209.1 (API, dev types) | Scratch: typecheck green (cumulative with Hono 5). Types-only, no runtime change. | **Merge first** (lowest risk; do before #19/#24 so lockfile resolves cleanly). |
| #19 | `hono` 4.13.24 → 5.0.1 (API runtime) | Scratch cumulative: typecheck + 94/94 tests green; only `hono` + `hono/cors` imported (ESM-only v5 is fine for Wrangler bundling — proven by dry-run below). v5.0.1 release notes: rejected legacy route shapes we don't use. | **Merge, then staging smoke** (health, orders, claims paths) before any production consideration. |
| #24 | `wrangler` 3.114 → 4.173.1 (API tooling) | Scratch cumulative: install/version/typecheck/94 tests green; `wrangler deploy --dry-run --env staging` **passed** (548 KiB bundle incl. Hono 5; DO + D1 bindings parsed). Dry-run does not validate remote `d1 migrations apply` behaviour. | **Merge after #19/#21**; first real use must be a supervised staging deploy (owner/lead), not production. |
| #17 | `actions/setup-java` 4 → 6 (CI) | PR CI (`Android build APKs`) **pass** 2m53s. v6 notes: ESM migration "not a user-facing breaking change"; our inputs (`distribution: temurin`, `java-version: 17`) unchanged. | **Merge** (CI-only). |
| #18 | `gradle/actions/setup-gradle` 4 → 5 (CI) | PR CI **pass** 3m28s. Sole breaking change: requires runner ≥ v2.327.1 (Node 24) — GitHub-hosted `ubuntu-latest` satisfies it; we pass no inputs. | **Merge** (CI-only; merge with #17, CI re-validates). |
| #25 | gradle-wrapper 8.10.2 → 9.9.4 (Android) | PR CI **pass** 4m02s (compile + unit tests under Gradle 9 with AGP 8.8/Kotlin 2.0.21). | **Mergeable alone**, but sequence deliberately: it is the prerequisite half of #20. Prefer landing #25 then the combined #20 attempt. |
| #20 | AGP `com.android.application` 8.8.0 → 9.5.3 (Android) | PR CI **fail** 1m22s: `Minimum supported Gradle version is 9.6.0. Current version is 8.10.2` — AGP 9 alone cannot apply. | **Hold as standalone.** Retry only combined with #25 (Gradle 9.9.4) on one branch; then expect follow-on audit (compileSdk 35 support, deprecated AGP APIs, JDK). Needs authorized APK/device test after CI green. |
| #22 | `okhttp` 4.12.0 → 5.5.1 (Android) | PR CI **fail** 55s: `okhttp-android:5.5.1 requires … compile against version 37 or later` (project compileSdk/targetSdk 35). Core networking surface is small (`ApiClient.kt`, interceptor in `FoodBuzzApp.kt`) but the blocker is platform level, not API usage. | **Hold.** Requires coordinated compileSdk 37 migration (also its own risk review); do not merge standalone. |
| #23 | MapLibre `android-sdk` 11.8.0 → 13.8.0 (Android) | PR CI **fail** 1m27s: MapLibre 13 metadata is Kotlin 2.2.0 vs project Kotlin 2.0.21 (`Module was compiled with an incompatible version of Kotlin`). Map surface is concentrated in `MapComponents.kt`. | **Hold.** Requires Kotlin upgrade (2.0.21 → ≥2.2) first/coordinated, then MapLibre API audit of `MapComponents.kt`. |
| #26 | Firebase BOM 33.1.2 → 35.3.0 (Android) | PR CI **pass** 2m48s (compile + unit tests). Runtime risk is FCM behaviour, which CI cannot exercise. | **Mergeable after #17/#18/#25 sequence**, ideally batched with the Android toolchain work; verify push on a device under an authorized APK build before relying on it. |

**Recommended order:** #21 → #19 (+ staging smoke) → #24 (supervised staging deploy) · #17 + #18 (CI only) · #25 → combined #20 retry · #26 with Android batch · #22/#23 only inside their coordinated migrations (compileSdk 37 / Kotlin ≥2.2). Re-check each PR's CI at merge time — results above are the 2026-12-14 runs.

**Adjacent backlog (not triaged this round):** older open Dependabot PRs observed via `gh pr list` — #14/#8 TypeScript 7, #13 Vite 8, #11/#10 React 19-era bumps, #9 Vitest 5, #7 `@vitejs/plugin-react` 6, plus Actions majors #2/#4/#6. Same rule applies: all majors, none merged without the same scratch/CI testing + authorization.
