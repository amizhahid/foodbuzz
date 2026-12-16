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
- **Open PRs:** `#17`–`#26` (all Dependabot PRs).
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

- **Phase 11 (`771f329`):** Committed and pushed by AI2; **not yet independently reviewed** by AI1 or AI3, and **no test run executed by AI3** on `771f329`.
- **On-device Test 20 verification:** PR #16 latest comment notes physical-device pass (scenarios A–I) is pending owner verification.
- **Live staging Worker & D1 state:** Not directly queried by AI3 during onboarding.

---

## 5. Current Blockers & Pending Approvals

- **Blockers:** None for documentation/review work.
- **Pending Approvals:**
  - Owner physical-device verification of Test 20 APKs (reported in PR #16).
  - Independent code review of `771f329` (Phase 11 `OrderSync`).
  - No APK build, PR merge, or production deployment is authorized.
