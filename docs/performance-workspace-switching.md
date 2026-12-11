# Workspace-switching performance — audit, root cause, fixes, measurements

Date: 2026-12-11 · Baseline client: installed v8/v9 (`com.foodbuzz.next`) ·
Backend measurements: local wrangler (same handlers/DB) + staging RTT probes.
No APK built for this task (permanent no-APK rule); Android changes are
branch-only until an approved build.

## Root cause (verified by inspection + measurement)

Switching workspace replaces the whole composition (`when (workspace)` in
`UnifiedShell`), discarding all screen state. Each destination then:

1. **Blocks behind a full-content loader** — Admin/Partner/Rider render only
   a centered `BrandLoader` until their entire `loadAll()` completes.
2. **Runs a long sequential request chain** (each `await` = full round-trip):

   | Destination | Sequential chain (before) | Calls |
   |---|---|---|
   | Admin | stats → claims → orders → riders → restaurants → users → banners → promos → placements → collections → categories → reviews → (+config) → restaurants-list | 13–14 |
   | Restaurant | restaurant → orders(active) → orders(history) → orders(active) **again** → menu → coupons | 6 (1 duplicate) |
   | Rider | me → earnings → orders(history) → orders(active) | 4 |
   | Customer (return) | restaurants → banners → coupons → addresses → discovery → favourites | 6 |
   | App-start probing | me → rider/me → partner/restaurant | 3 |

3. **Backend N+1 on every order list:** `serializeOrder` ran 4–5 sequential
   queries per order (order row, items, events, latest claim, rider avatar);
   list endpoints looped it (admin up to 100 orders ≈ 500 sequential
   queries). Measured locally: `GET /v1/admin/orders` (13 orders) = **131.6ms**
   server time before.

Staging RTT from the dev sandbox (same edge the app uses): health TTFB
~0.08–0.11s, `/v1/config` ~0.20–0.25s, `/v1/restaurants` ~0.33s, discovery
~0.69–0.74s. Sequential chains multiply that RTT — 13 calls × ~0.4s avg +
the orders N+1 server cost ≈ the reported 10–15s on mobile networks.
Database indexes were already comprehensive (orders user/restaurant+status/
status/rider/payment, items, events, claims) — **no new migration justified**.

## Fixes applied

### Backend (deployed to staging, commit `e95abc9`, run 48773974563)
- `serializeOrders()` batch serializer: constant ~5 queries total per list
  (orders/items/events/latest-claims/avatars via `IN (…)`, first three in
  parallel), exact same output shape/order; used by admin, partner, rider
  and customer order lists. Single-order path also parallelizes items+events.
- Measured locally (same DB): admin orders **131.6ms → ~8–10ms (~14×)**.
- This helps the **already-installed v9 immediately** (no APK): every order
  list it requests is now server-cheap; the client chain remains sequential
  in v9, so switch time improves partially today.

### Android (branch `04ec0f5`→perf commit, compile-verified, NOT built)
- All four load chains parallelized with `coroutineScope` + `async`:
  independent fetches start together; core data awaited first.
- Shell unblocks early: Admin sets `loading=false` after core
  (stats/claims/orders/riders/restaurants), Partner after restaurant,
  Rider after rider identity — secondary sections fill in behind the shell.
- Partner duplicate `fetchPartnerOrders("active")` removed (count derived
  from the already-fetched active list): 6 → 5 calls.
- App-start capability probing parallelized (3 → 1 round-trip wave).
- Home load: banners/coupons/favourites/restaurants concurrent; address
  lookup still precedes discovery (lat/lng dependency preserved).
- Security unchanged: picker capability gates still precede destinations,
  every API call remains server-authorized, no cross-role caching added,
  no stale financial/order data presented as current (core operational
  lists are part of the awaited core set; secondary fill-in is
  merchandising/profile-adjacent lists).

## Before / after (modeled from measured RTTs; no device available)

| Switch | Requests before → after | Time-to-content before | After (backend live + future APK) |
|---|---|---|---|
| → Admin | 13–14 seq → 13–14 parallel | ~10–15s reported | ~1 round-trip wave (~0.5–1.5s) to core content |
| → Restaurant | 6 seq (1 dup) → 5 parallel | several sec | ~1 wave to orders board |
| → Rider | 4 seq → 4 parallel | several sec | ~1 wave to rider shell/orders |
| → Customer | 6 seq → parallel groups | several sec | ~2 waves (addresses→discovery) |

Backend-only effect on installed v9 today: order-list server time ~14×
lower locally; remaining delay is the client’s sequential round-trips.
Full target (shell ≤1–2s) needs the Android changes shipped in an
approved APK — **not built in this task**.

## Remaining bottlenecks

- Discovery handler TTFB ~0.7s on staging (section builders are sequential
  for shared dedup semantics; restructuring risks correctness — left alone).
- No HTTP disk cache in ApiClient (edge cache covers public GETs; authed
  dashboard GETs are intentionally uncached for freshness).
- Workspace state is still recreated per switch (by design — avoids
  cross-role state leakage); parallel load makes recreation cheap.
- No device measurement yet: sandbox has no emulator/device; timings above
  are endpoint measurements + RTT modeling, clearly labeled as such.

## Tests

- Backend: `tsc` clean; reviews/orders regression suite green; vitest 16/16.
- Android: both flavors compile (`compileNextDebugKotlin`,
  `compileStandardDebugKotlin`) — no packaging tasks run.
- Staging: provision deploy success at exact commit; health/config/
  discovery 200 after deploy.
