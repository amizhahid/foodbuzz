# Workspace-switching performance — second-stage audit (post-batch-serializer)

Date: 2026-12-11 · Scope: verify deployed staging batch serializer, review
Android parallel-loading changes (branch `1dbba49`), role isolation,
partial-failure behavior, overload risk, instrumentation. **No APK built**
(permanent no-APK rule); Android items below are branch-only until an
approved build. Backend batch serializer (`e95abc9`) is already live.

## 1. Deployed staging serializer — correctness verified

- **Local equivalence (primary proof):** fresh customer order on local
  stack — batch list item (`GET /v1/orders`) deep-equals single-order
  detail (`GET /v1/orders/:id`, the unchanged `serializeOrder` path), and
  partner batch list also deep-equals it. Both paths share the new
  `composeOrder()`; batch fetches orders/items/events/latest-claims/
  avatars with single `IN (…)` queries (items/events/claims in parallel).
- **Real staging proof:** disposable staging customer (`timetest@…`)
  placed a COD order (201), then batch list (`GET /v1/orders`, 417ms incl.
  network) **deep-equals** single detail (332ms) on the deployed Worker;
  test order cancelled afterwards (200). Admin single-GET does not exist
  (404) — admin correctness rests on the identical shared composer +
  locally verified customer/partner paths.
- **Timing (local, same DB):** admin orders 131.6ms → ~8–10ms (13 orders);
  savings scale with order count (~5 queries/order → 5 queries total).
- Regression: reviews/orders suite green, vitest 16/16, `tsc` clean.
- Staging sample limitation: the disposable staging customer had 0 prior
  orders, hence the create-compare-cancel test order above (cleaned up).

## 2. Android parallel-loading review (branch code, compile-verified)

Findings per screen:

- **Cancellation/lifecycle:** `coroutineScope` structured concurrency —
  leaving a workspace cancels its `LaunchedEffect` scope and all child
  `async`s at their next suspension point; no state writes occur after
  disposal (`await()` throws `CancellationException` first). Residual:
  OkHttp `execute()` is blocking on `Dispatchers.IO`, so an in-flight
  socket read finishes server-side and is discarded client-side (bounded
  by the existing 15s connect / 30s read timeouts). Acceptable; a future
  async-enqueue refactor could make it instant but is not required.
- **Loading semantics:** Admin `loading=false` after the core five succeed
  (failure still lands in the existing error state via `finally`);
  secondary sections are individually `runCatching`-isolated exactly as
  before. Partner unblocks after restaurant identity; Rider after rider
  identity. No stale financial/order data is presented as current — core
  operational lists are awaited before unblock.
- **Duplication on rapid switching:** each entry re-runs `loadAll()`.
  Mitigated in this stage by **in-flight GET dedupe** in `ApiClient`
  (branch): concurrent identical GETs share one network call; entries are
  removed on completion (zero staleness). Residual: sequential re-entry
  after completion still refetches by design (freshness > speed for
  operational data).
- **Home dependency preserved:** addresses still resolve before discovery
  (lat/lng); banners/coupons/favourites parallel around it.
- **Probing:** me/rider/partner probes run concurrently; picker still
  gates destinations on their results (no unauthorized flash).

## 3. Role isolation

- Dedupe keys include the access-token hash — identical paths under
  different accounts/roles never share a call or result.
- All workspace state remains per-composition `remember` (destroyed on
  switch); no new shared caches hold user data. ProfileRepository cache is
  email-scoped and cleared on logout (existing behavior, untouched).
- Server-side authorization unchanged on every endpoint; a cached
  *permission* is never treated as proof — picker gates are UX, APIs still
  enforce role/ownership per request.
- Verified locally: unauthenticated admin calls → 401 `unauthorized`;
  unknown order → 404 `order_not_found`; unknown route → 404 `not_found`
  (consistent `{error: code}` shapes the client maps via `friendlyError`).

## 4. Partial failures, timeouts, retries, offline

- Core-fetch failure → existing error banner + `loading=false` (finally);
  secondary-fetch failure → that section stays empty, rest unaffected.
- Timeouts: connect 15s / read 30s (existing). No blind retries added;
  auth refresh-retry unchanged. Offline: dashboards show error/empty
  states; customer home keeps last-known-good remote config and renders
  shell from cache-independent UI (verified by code inspection; no device
  available for a live offline test — flagged, not claimed).
- Discovery failure (Next): dedicated retry card from stage 1 remains in
  branch code; installed v9 keeps its previous silent behavior until an
  approved build.

## 5. Overload analysis (parallel dashboards)

- Total request count is unchanged (parallel ≠ more requests); partner
  actually drops 6 → 5 after dedupe removal, and in-flight dedupe caps
  burst duplicates from rapid switching.
- Backend work per switch drops sharply (order lists: ~5 queries total
  instead of ~5/order). OkHttp defaults cap per-host concurrency (5), so
  bursts self-limit without client changes.
- Free-tier math at staging scale is trivial; at production scale the
  binding constraint is requests/day (100k) — worst case a single admin
  switch = ~14 requests; even 100 admins × 50 switches/day ≈ 70k. Monitor
  via Worker analytics when production is approved; no action needed now.

## 6. Instrumentation added (branch, Next-only, logcat `FBPerf`)

- `ApiClient.execute`: per-request method/path/status/duration for every
  call in Next builds (no bodies, tokens, or PII logged).
- `UnifiedShell`: tap→first-frame workspace-switch timing for picker
  transitions. These produce the before/after device measurements once an
  approved build is installed (`adb logcat -s FBPerf`).

## 7. Live on staging vs branch-only (clear separation)

| Improvement | Status |
|---|---|
| Batch order serialization (admin/partner/rider/customer lists) | **Live on staging** (`e95abc9`), helps installed v9 immediately |
| Android parallel loads + early unblock | Branch `1dbba49`, compile-verified — needs approved APK |
| In-flight GET dedupe + FBPerf instrumentation | Branch this commit — needs approved APK |
| Discovery retry card (stage 1) | Branch — needs approved APK |

## 8. Remaining risks & next steps

- Device-side timing still unmeasured (no emulator/device in sandbox);
  FBPerf logging in branch gives exact tap→frame + per-endpoint numbers on
  first authorized build.
- Blocking OkHttp `execute()` limits cancellation promptness (bounded by
  timeouts); async-enqueue refactor is a future candidate, not required.
- Discovery TTFB ~0.7s on staging remains (sequential-by-design dedup
  semantics) — restructuring needs its own correctness pass.
- Rapid switch-spam still refetches after completion by design (freshness);
  revisit only with device data.
