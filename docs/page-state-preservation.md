# Page-state preservation & smart API caching (navigation performance)

Date: 2026-12-11 · Scope: branch implementation, compile-verified, **no APK
built** (permanent no-APK rule). Reaches installed app only with a future
authorized build. Backend unchanged in this work.

## Root cause

Customer navigation (`CustomerShell`) and workspace switching
(`UnifiedShell`) both used a single-active-branch `when`: leaving a screen
disposed its composition, destroying every `remember` state (data, scroll
position via `LazyListState`, filters, search query). Returning recreated
the screen, re-ran `LaunchedEffect(Unit)` loads behind full loaders —
e.g. Food → Grocery → Food restarted Home’s 6-request sequential load
from scratch. Workspace switches did the same to Admin/Rider/Partner
(13/4/6 sequential calls). In-flight GET dedupe (stage-2) only covered
*simultaneous* duplicates, not returns.

## Design (three layers, reuse existing machinery)

1. **Composition preservation (primary fix).** Tab-level customer screens
   (Home/Food, Grocery, Search, Account, Orders, Favourites) and visited
   workspaces (Customer/Rider/Partner/Admin) stay composed once visited,
   stacked in a `Box` with the active one on top and inactive ones at
   alpha 0 + `invisibleToUser()` semantics. Scroll positions, loaded data,
   filters and queries survive navigation with zero refetch.
   Deliberately **not** preserved (always freshly composed): Cart,
   Checkout, Restaurant detail, Explore, Addresses, OrderDetail — prices,
   menus and checkout must never be stale.
2. **Visibility-gated loops.** Preserved-but-hidden screens pause their
   periodic work via an `isActive` flag (`rememberUpdatedState`):
   Home 60s discovery/browse refresh, ON_RESUME refresh, banner pager
   auto-advance; Partner 20s order polling; Rider detail GPS loop.
   Loops resume the moment the screen becomes active again.
3. **Token-keyed GET response cache in `ApiClient`** (extends the existing
   dedupe; still no second cache system): raw-body cache, fresh
   `JSONObject` per hit (no shared mutable state), keyed by
   `accessToken.hashCode() + path` (never shared across accounts/roles),
   size-capped with clear-on-overflow.

### Cache TTL / invalidation policy

| Data | TTL | Why |
|---|---|---|
| Discovery, public restaurants/menu, grocery, home banners/coupons | 30s | Public, edge-cached server-side too |
| Global categories | 60s | Near-static registry |
| Me/profile | 30s | Token-keyed, low churn |
| Partner menu/coupons/restaurant/reviews, admin lists/stats/riders/restaurants/users/merchandising, rider me/earnings | 15s | Dashboard reads; refresh loops/pull-refresh overwrite quickly |
| **Never cached** | 0 | Cart, all orders (list/detail/tracking), payment claims — always live |

Invalidation: any successful non-GET request (except the internal auth
refresh) clears the whole cache (order placement, cart edits, transitions,
publishes all self-heal instantly); logout clears it; token rotation makes
old keys unreachable. Errors are never cached (only HTTP 200 stored).

## Expected request counts (return visits)

| Journey | Before | After |
|---|---|---|
| Food → Grocery → Food | ~6+ requests + loaders | **0** (composed state) |
| Home → Search → Home | ~6 + query reset | **0**, query preserved |
| Dashboard → Orders → Dashboard (Admin internal) | 0 (already retained) | 0 (unchanged) |
| Customer → Admin → Customer | 13–14 + 6 sequential | **0** (both preserved) |
| Process restart within TTL | full reload | cache hits for TTL’d GETs |

## Risks & mitigations

- **Memory:** at most 6 customer tabs + 4 workspaces retained, each
  disposed on logout/shell teardown; images live in Coil’s existing cache.
- **Stale data:** preserved screens rely on their existing refresh loops
  (gated, resume on activation) + cache TTLs; operational lists
  (orders/cart/payments) are never cached and destination screens that
  could go stale (cart/checkout/detail) are never preserved.
- **Touch/semantics leakage:** inactive layers are alpha-0 +
  `invisibleToUser()` and sit *below* the active full-screen layer.
- **Background work:** all identified loops gated by `isActive`
  (Home refresh/pager/resume, Partner polling, Rider GPS).
- **Cancellation:** structured concurrency as reviewed in stage 2;
  cancellable OkHttp execute (prior commit) frees abandoned sockets.

## Verification status

- Compile: both flavors (`compileNextDebugKotlin`,
  `compileStandardDebugKotlin`) ✅ — no packaging tasks run.
- Device behavior (scroll restoration, zero-refetch returns, no loader
  flash): **not yet verified** — no emulator/device in sandbox. First
  authorized build should confirm with `FBPerf` logs: return visits must
  show CACHE HITs / no fresh GET bursts and preserved scroll offsets.
