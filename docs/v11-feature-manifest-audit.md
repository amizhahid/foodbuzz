# Consolidated integration & release-readiness audit — candidate v11

Date: 2026-12-11 · Baseline installed client: v10 (`com.foodbuzz.next`
v10/0.10.0-next). Scope: customer, Business Partner, Admin, Rider for both
Restaurant and Grocery. **No APK built; no deploy in this audit.**

## Feature manifest

Legend: **v10** = already in installed v10 · **Live** = on staging backend
now (works with v10 today) · **v11-branch** = implemented in branch,
compile-verified, needs authorized APK · **Tested** = how verified here.

| Capability | v10 | Live backend | v11 branch | Tested |
|---|---|---|---|---|
| Food discovery/home/search/categories/collections | ✅ | ✅ restaurant-only enforced | — (unchanged) | Suites + staging reads |
| Restaurant detail/menu/cart/checkout/tracking | ✅ | ✅ (+`businessType` additive) | — | Suites + staging order compare |
| Reviews (verified orders, distribution, replies, moderation) | ✅ (write/edit/delete, partner reply, admin moderation) | ✅ migration 0012 deployed earlier | — | Reviews suite green |
| Remote config (ETag/LKG/rollback/audit) | ✅ | ✅ staging v9 | — | Announcement + phase7 suites |
| Home Announcement (message/bg/icon-image/schedule) | ✅ renders | ✅ scheduled serving live | Admin Android tab (below) | Announcement suite + live publish |
| Admin web: Remote Config + Home Announcement + Business Mgmt | ❌ (web only) | ✅ API live | Web code ready; **hosted deploy waits merge-to-main** | Build + local screenshot + API suites |
| Admin Android: Announcement tab | ❌ (v10 lacks it) | API live | ✅ branch | Compile |
| Admin Android: type badge on businesses | ❌ | API field live after deploy* | ✅ branch | Compile |
| Admin Android: business filter/delete/type-change | ❌ | ✅ API live | ❌ not implemented (gap) | API suite local |
| Grocery customer: shops/products/cart/checkout/tracking | ❌ (v10 Grocery page reads restaurant list) | ✅ typed endpoints live | ✅ branch (Next-gated) | Full local journey incl. rider delivery |
| Partner panel: Restaurant mode | ✅ | ✅ | labels type-aware | Suites |
| Partner panel: Grocery mode | ❌ label only in v10? no | ✅ same APIs | ✅ branch (subtitle/badge/Menu→Products/roleLabel) | Suites + compile |
| Rider workflows (both types) | ✅ | ✅ via assignment flow | — | Stage-2 suite (grocery delivery) |
| Workspace-switch performance | ⚠️ sequential (v10) | ✅ batch serializer live (orders ~14× local) | ✅ parallel+dedupe+cancellable (branch) | Local timings; device pending FBPerf |
| Branding: launcher label/icon | ✅ FoodBuzz/burgundy (in v10) | — | `brand_name` token branch (parser/header, def. FoodBuzz) | Compile |
| Production signing stub | — | — | ✅ branch fail-closed (inactive) | Dry-run verified earlier |

\* Admin restaurants list `businessType` field is committed in this audit
round but **not yet deployed** (deploy held for owner approval per stage
rules); Android badge activates once both land (badge defaults safely to
“Restaurant” on older payloads).

## Findings

### Critical
None. No auth bypass, no cross-type leakage found, no broken restaurant
flow. Deletion/type-change guards verified.

### Medium
1. **Android admin parity gap:** in-app admin lacks business filter,
   type-change, and safe-delete (web has all three). Grocery businesses
   are manageable in-app only via generic restaurant controls. Recommend
   adding to v11 branch follow-up or accepting web-only management.
2. **v10 Grocery page semantics:** until v11, the installed Grocery tab
   shows restaurants as “shops” (legacy behavior preserved by design).
   Backend separation prevents leakage but cannot fix the legacy screen.
3. **Grocery category chips** in the Next GroceryScreen still filter by
   legacy keyword heuristics (name/description) rather than product
   global categories — functional, coarse.
4. **Hosted dashboard lag:** Business Management + Home Announcement web
   UIs are branch-only until merge-to-main deploy (GitHub won’t dispatch
   the preview workflow from a non-default branch).

### Low
- Partner item form wording remains food-flavored in places (hints/
  subtitles); core labels (Products, type badge) are type-aware.
- Grocery detail endpoint returns no modifier groups (variants exist in
  partner CRUD and in the shared menu endpoint used by shop detail, so
  customer detail via menu is complete; the typed detail serializer is
  intentionally minimal).
- Discovery TTFB ~0.6–0.77s on staging remains the slowest public call
  (sequential-by-design dedup) — backend restructure deferred.
- `FBPerf` device measurements outstanding (no emulator/device here).

### Security spot-checks (this audit)
- Admin business endpoints: anon 401 / customer 403 / partner 403 matrix
  green; partner self-retype 422; deletion exact-name + active-order 409;
  audit rows written. Feature flags remain UX-only; server enforces all
  authorization. FBPerf logs paths/status/ms only (Next-gated).

## Regression results (this audit, local disposable DB + staging reads)

- Suites green: business (stage 1), business stage-2 (journey, promo
  isolation, type-change guard, deletion matrix, authZ), phase7,
  announcement, reviews — all failures: none.
- API vitest 16/16; `tsc` clean; dashboard build clean; both Android
  flavors compile (incl. new badge/roleLabel changes).
- Staging reads: health 200, config v9 (announcement visible, owner-edited
  message intact), food list restaurant-only, grocery shops 200,
  discovery 200, admin endpoints 401 unauthenticated.
- Fresh-DB 0001→0014 chain + deletion simulation: PASS (stage-2).

## Recommendation

Branch is ready for an explicitly authorized build sequence:
1. Approve staging deploy of the small additive admin-list `businessType`
   field (or fold into the v11 train).
2. Optionally close the Android-admin parity gap in branch first
   (filter/type/delete) — small, compile-checkable.
3. Authorize **v11** build carrying: grocery customer experience,
   partner-mode completion, Android admin announcement + type badge,
   performance package, discovery retry card. Verify on device with
   `FBPerf` (switch timings), grocery journey, and announcement edit
   round-trip.
4. Merge-to-main separately for hosted dashboard (Business Management +
   Home Announcement + Remote Config preview).

Until authorization: **no APK built/published, no deploy, no package
change** — v10 remains the installed baseline and all previous release
assets are preserved.

## Post-audit preparation (owner-approved, pre-v11)

- **Backend deployed to staging** (`e7f08af`): type-change guard +
  deletion cart-cleanup (see stage-2 audit). Admin-list `businessType`
  field + grocery `?cuisine=` filter committed in branch (`b0945e7`);
  staging deploy of those rides the merge-to-main workflow below.
- **Android admin parity (branch, compile-verified, not built):**
  Next-only type filter chips (All/Restaurant/Grocery), type-change
  action (server 409 surfaced), and safe-delete dialog (detail counts,
  exact-name confirmation, active-order block) mirroring web safeguards.
- **Grocery typed categories (branch):** Next GroceryScreen chips now map
  to seeded global category IDs and filter server-side via
  `/v1/grocery/shops?cuisine=` (verified locally: healthy in, drinks out);
  legacy keyword filtering remains only on the standard path.
- **Hosted dashboard:** merge-to-main approved for this prep phase —
  `web-dashboard.yml` deploys on main push (plus API staging deploy and
  landing deploy on the same push). Production alias for the dashboard
  Pages project is the staging admin surface; no production backend is
  deployed by these workflows.
- Remaining before v11 authorization: device verification of the branch
  Android changes (grocery experience, admin parity, perf package) —
  requires the authorized build itself.

Post-preparation update: backend cuisine filter + admin-list
`businessType` deployed to staging via the main-push API workflow
(merge `14f3d59`); hosted web dashboard deployed via the main-push
Pages workflow and bundle-verified to contain Business Management +
Home Announcement + Remote Configuration. Android admin parity and
typed grocery UI remain branch-only pending an authorized v11 build.

## Post-merge audit (2026-12-11, after prep phase)

- **Merge:** PR #16 merged 2026-12-11T12:18:34Z as `14f3d59`
  (parents `a590124` main + `305787d` branch). Diff verified: all
  approved prep content present (AGENTS/guide, migration 0014, grocery
  routes, announcement manager, business management, perf package).
- **Workflows triggered by the merge:** API staging deploy ✅, Web
  Dashboard Pages ✅, Web landing ✅, Android CI ✅ (see below).
- **CI artifact finding:** the pre-existing `android.yml` ran
  `assembleDebug` in the runner (ephemeral) and attempted artifact
  upload — **0 artifacts stored** (account quota; verified via API
  `total_count: 0`), nothing published to any Release.und Policy
  correction applied same day: `android.yml` now runs compile +
  unit-test tasks only (commit `d4c54be`, fast-forwarded to main in
  `fa946a1`); verification run `48782356113` succeeded with
  **total_count: 0 artifacts**. Future ordinary main pushes/PRs generate
  no APK/AAB.
- **Hosted dashboard:** bundle verified live containing Business
  Management + Home Announcement + Remote Configuration.
- **Staging APIs:** health/config/discovery 200; food list
  restaurant-only; grocery shops/cuisine 200; admin businesses 401
  unauthenticated. Disposable staging deletion test PASS: wrong-name
  422 → correct-name 200 (productsDeleted=1, cartItemsCleared present),
  public shop 404 after, admin status `deleted`. (Test business remains
  as a soft-deleted auditable record, by design.)
- **Release assets:** v10/v9/v8/v7/v6-rollback + Current v18 digests all
  unchanged (re-verified post-merge).
- **Branch state:** design branch preserved (not deleted), now merged
  with main (`fa946a1`); further branch work continues from there.
