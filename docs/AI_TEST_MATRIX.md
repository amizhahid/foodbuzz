# FoodBuzz AI Test Matrix

> **Rule:** Distinguish **Verified by AI3** from **Historical Agent Reports** (from commit messages / PR #16 comments). Never report a test as passing unless actually executed and observed after the latest relevant edit.

---

## 1. Verified by AI3 (Current Session)

| Check / Suite | Scope | Result | Notes |
|---|---|---|---|
| `git fetch origin` & `git status` | Repository & branch state | **PASS** | Verified `771f329` on `design/full-foodbuzz-reference-ui` |
| Application / unit / E2E tests | Android, API, Web | **NOT RUN** | `COORD-001` is documentation-only; no code modified |

---

## 2. Historical Agent Test Reports (Not Independently Re-run by AI3)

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
