# FoodBuzz Next — Remote Configuration & Server-Driven UI: Architecture Audit (Phase 0)

Date: 2026-12-11 · Scope: audit before any implementation. Package in scope: `com.foodbuzz.next` only.
Standard app (`com.foodbuzz`) must remain behaviourally unchanged.

## 1. Android architecture (as-is)

- Single-module Kotlin/Compose app (`apps/android`), two product flavors on one codebase:
  - `standard` → `com.foodbuzz`, v18/0.9.0, prop-driven `API_BASE_URL` (default emulator).
  - `next` → `com.foodbuzz.next`, v5/0.5.0-next, staging-pinned at build time **and** runtime
    (`ApiClient.baseUrl()` returns staging when `BuildConfig.IS_NEXT`), `ENVIRONMENT="staging"`.
- Entry: `MainActivity` → `setContent` → session restore (`SessionStore`, SharedPreferences) →
  `UnifiedShell(session)` → workspace routing by probed capabilities (customer/rider/partner/admin);
  plain customers never see the workspace picker.
- Customer navigation: hand-rolled sealed `CustomerScreen` state in `CustomerShell`
  (Home, Restaurant, Cart, Checkout, Orders, OrderDetail, Search, Grocery, Account, Addresses,
  Favourites, Explore) — no Jetpack Navigation graph. Adding a remote-config refresh hook in
  `MainActivity`/`UnifiedShell` therefore touches no navigation code.
- Networking: singleton `object ApiClient` over OkHttp (15s connect / 30s read), no HTTP disk cache,
  manual 401→refresh→retry, `ApiException(code)` errors. Images via Coil (disk cache on);
  custom `ImageLoader` in `FoodBuzzApp` sends a descriptive UA (Wikimedia 403 fix).
- Persistence today: SharedPreferences only (`SessionStore`, `PushRegistrar`, onboarding flag).
  No DataStore, no Room. A last-known-good config store can reuse SharedPreferences (JSON string),
  consistent with existing patterns; no new dependency required.
- Lifecycle refresh precedent: Home already refreshes discovery on `ON_RESUME` + every 60s.
  A global config refresh can hook the same `LifecycleEventObserver` pattern at app level.
- Feature differentiation today: `BuildConfig.IS_NEXT` (9 call sites) + `ENVIRONMENT` BuildConfig
  field. No remote feature-flag system exists — this is the gap Phase 1 fills.
  **Constraint:** any new fetch path must be gated `IS_NEXT` (and self-guard inside `ApiClient`)
  so the standard build never calls it.

## 2. API / networking (as-is)

- Cloudflare Worker (Hono) `apps/api/src/index.ts` mounts feature routers:
  `/v1/cart`, `/v1/orders`, `/v1/addresses`, `/v1/payments`, `/v1/partner`, `/v1/admin`,
  `/v1/rider`, `/v1`, `/v1/devices`, `/v1/auth`, `/v1/home`, `/v1/profile`, `/v1/users`,
  `/v1/discovery`, `/v1/categories`.
- Auth: `requireUser` (Bearer access token) in `lib/auth.ts`; `requireAdmin` (role check) exists
  per-router in `routes/admin.ts` (401 unauthenticated / 403 non-admin). Reuse the same pattern.
- Environment: `c.env.ENVIRONMENT` — `staging` ([env.staging], D1 `foodbuzz-db-staging`),
  `production` ([env.production]), unset locally (→ treat as `local`). Environment-specific
  config rows keyed by this value give staging/production separation for free.
- Caching: discovery/list edge TTLs (20–60s) + `purgePublicCaches()` (Cache-API deletes, free).
  No ETag/conditional-request usage exists yet — config endpoint will introduce it.
- Money/pricing: integer poisha server-side; config must never carry prices (content/layout only).

## 3. Discovery API (as-is) — the SDUI substrate already exists

`GET /v1/discovery/home` returns one ordered payload; sections carry server `order`:
`restaurants_nearby` (10, restaurant_carousel), `promotional_collections` (20, promo_carousel),
`collection:<slug>` (34+, collection), `featured_restaurants` (38), `try_something_new` (40),
`featured_products` (45, product_carousel), `fast_delivery` (50).
Android `DiscoverySectionBlock` renders types: restaurant_carousel, banner, product_carousel,
collection, promo_carousel — unknown types render nothing (safe-ignore precedent).
**Gap:** ordering/titles/visibility are baked into the Worker; an admin cannot reorder or rename
without a deploy, and the app cannot disable a section type without a release.

## 4. Admin surfaces (as-is)

- Web dashboard (`apps/web-dashboard`, React): `AdminConsole.tsx` — single scrolling console
  (stats, payment claims, orders, riders, restaurants incl. rename/commission, users).
  No tabs; new sections are appended cards. This is the Phase 4 management surface.
- Android admin workspace: tabbed (Payments…Categories, Reviews). Merchandising (placements,
  collections, banners, coupons) is already admin-editable server-side — remote config extends,
  not duplicates, that system.
- Banners/coupons/collections already publish without APK via `home_banners`, `promos`,
  `discovery_collections`, `home_placements` (migrations 0006/0009/0010).

## 5. Database & migrations (as-is)

- D1 (SQLite), migrations 0001–0012 applied pattern: additive files, `wrangler d1 migrations apply`.
  Latest: 0012 (reviews moderation). Next free number: **0013**.
- Conventions: TEXT ids (`randomId()`), epoch-ms INTEGER timestamps, `is_hidden`-style flags,
  audit columns (`moderated_by/at`). Config tables should follow: versions + audit rows.

## 6. Image delivery (as-is)

- No R2. Uploads are D1 BLOBs in `menu_images`, served immutable at `/v1/partner/images/:id`
  (`Cache-Control: public, max-age=86400, immutable`); restaurant `image_url` is a stored URL/path;
  discovery absolutizes URLs server-side. Banner URLs elsewhere are versioned (`?v=`).
  Remote-config banner/announcement images reuse the same URL rules (http(s) or `/v1/partner/images/…`).

## 7. Offline & caching (as-is)

- No HTTP disk cache in OkHttp; Coil caches images; discovery is edge-cached 20–60s;
  sessions persist in SharedPreferences. App degrades: lists error → retry UI.
- **Gap for config:** no last-known-good persisted UI config. Phase 1 adds SharedPreferences
  persistence (validated JSON + ETag + version), bundled compiled-in defaults as final fallback,
  and keep-last-good on any fetch/parse failure.

## 8. Target design (Phases 1–5, implemented after this report)

1. **Config service (backend):** `remote_config_versions` (environment, version, status
   draft/published/superseded, config_json, etag), `remote_config_current` pointer,
   `remote_config_audit`. Public `GET /v1/config` with ETag + `If-None-Match` → 304,
   `Cache-Control: public, max-age=60, must-revalidate`. Admin: get (current+draft+history+audit),
   save draft, publish, rollback (rollback = new published version copying an old config;
   history never rewritten).
2. **Validated schema (server is authority):** strict whitelist — feature keys, section types
   (`restaurant_carousel`, `restaurant_list`, `product_carousel`, `promo_carousel`/
   `promotion_carousel`, `time_collection`, `time_banner`, `announcement_banner`,
   `category_shortcuts`), limits (1–50), title/description lengths, hex theme tokens,
   image URL rules, slug ids unique. Unknown keys/types rejected at publish with error list.
   The app *additionally* ignores unknown section types/features safely (forward compatibility).
3. **Android (Next only):** `RemoteConfigRepository` — SharedPreferences last-known-good store,
   conditional fetch on cold start + foreground (`ON_START`, throttled), strict parse
   (invalid → keep last-good), `minimum_app_version` gate vs Next versionCode.
   Consumption: homepage section visibility/order/title/limit mapping onto discovery keys,
   announcement banner, `customer_reviews` gate on the Reviews tab,
   `featured_restaurants`/`time_collections` gates, category-shortcut visibility.
   Standard flavor: repository never invoked; `ApiClient` fetch self-guards on `IS_NEXT`.
4. **Admin UI (web):** Remote Configuration card in `AdminConsole` — current/eTag/version,
   feature toggles, draft JSON editor, save/publish, history + rollback, validation errors.
5. **Security:** no code/scripts from server — data-only JSON, whitelist rendering in native
   components, admin auth on every mutation, audit actor+timestamp, secrets never in config
   (validated key whitelist rejects any secret-shaped extras), env-keyed rows.

## 9. Migration plan

1. `0013_remote_config.sql`: tables + indexes + seeded v1 published config for
   `staging`, `production`, `local` (identical safe default; rows independent thereafter) +
   seed audit rows. Additive only; rollback = drop tables (no data deps).
2. Local: apply migration to local D1, run config API suite (ETag/304, validation,
   draft→publish visibility, rollback, 403 non-admin, env isolation).
3. Android: repository + Home/Reviews gating (Next), Paparazzi renders (reordered/renamed
   sections, announcement, unknown type ignored, zero/offline defaults).
4. Web admin card; build dashboard (typecheck via build).
5. Bump Next to v6; build both variants; stage **Next asset only**.
   **Backend deploy (migration 0013 + Worker) requires separate approval** — until then the
   Next app falls back to bundled defaults/last-known-good (by design, test 6).

## 10. Non-goals / honesty

- No arbitrary server code, no script loading, no dynamic native code delivery.
- Remote config cannot add new native components, permissions, or screens — only configure
  already-shipped component types, content, ordering, visibility, and whitelisted theme tokens.
- `minimum_app_version` can *block* a too-new config, not force an upgrade flow (future work).
## Implementation record (Phases 1–6)

- Backend `39fb52a`: migration 0013 + `routes/remoteConfig.ts` (`GET /v1/config` ETag/304;
  admin draft/publish/rollback/history/audit; strict whitelist validator;
  env-keyed by Worker `ENVIRONMENT`).
- Android+web `406c26a`: `RemoteConfigRepository` (SharedPreferences last-known-good,
  ON_START refresh, min-version gate), `applyRemoteConfig` discovery mapping,
  announcement banner, reviews/categories gates — all `IS_NEXT`-guarded including
  inside `ApiClient.fetchRemoteConfigRaw`; web AdminConsole manager card.
- Next bumped to v6/0.6.0-next; standard remains v18/0.9.0 behaviourally unchanged.

### Phase 6 verification mapping

1. Banner/content without APK — announcement + section titles publish via API and are
   rendered by the already-installed Next build (Paparazzi render + API suite).
2. Section order without APK — publish reorder verified in API suite and render.
3. Feature disable without APK — `featured_restaurants:false` verified API-side and
   gated in-app; `customer_reviews` gates the Reviews tab.
4. Restaurant images without APK — `image_url` write paths (partner/admin) + discovery
   payloads were already remote; unchanged by this work.
5. Survives restarts — validated config persisted to SharedPreferences and restored
   synchronously in `RemoteConfigRepository.init` (code-verified).
6. Offline — fetch failure/304/invalid payload keeps last-known-good; bundled v1
   defaults before first fetch (code-verified + parser tests).
7. Rollback — API suite: rollback to v1 published as v3 and served live.
8. Unknown components — parser drops unknown types; render test asserts drop + no crash.
9. Current/Next independent — standard never calls `/v1/config` (IS_NEXT guards in
   repository, fetch, and all UI call sites); standard release asset digest unchanged.
10. Existing functionality — both variants build; reviews suite (previous turn) and
    config suite (26 checks) green locally; dashboard builds.

Backend (migration 0013 + Worker) is **not deployed**; staging deploy needs separate
approval. Until then Next falls back to bundled defaults/last-known-good by design.

## Phase 7 — Advanced remote UI control & dynamic design system

Audit conclusion: visibility/order/title/limit/announcement/feature gates were already
remote in v6. Grid presentation, per-card variants (aspect/height/density/meta toggles),
see-all/empty behavior, category ordering/limits/icon styles, applied theme tokens, and
the featured_products/promotions/explore_filters gates require new *rendering branches*
inside existing Kotlin components — server JSON cannot create Compose code. Those
branches were added natively (below); everything they render remains data-only and
validated. No second config system, no new tables (config_json text), no new category DB
(existing global registry + homepage chips), no duplicated promo/collection logic
(existing validity/redemption + collections engine unchanged).

### Schema additions (additive; v6 clients ignore unknown fields)
- Features: + `featured_products`, `promotions`, `explore_filters` (all default true).
- Section: `layout` carousel|grid (grid only for restaurant/list/product/promo types),
  `see_all`, `empty_behavior` hide|placeholder, `show_more`, `icon_style`
  tile|circle|plain, `order` (unique slugs ≤24, category display order), `imageUrl`
  (collection/banner override), `card` object.
- Card: `variant` standard|compact|wide, `density` comfortable|compact,
  `image_aspect` standard|wide|square|portrait, `image_height_dp` 72..240,
  `radius_dp` 4..32, `show_review_count/show_delivery_time/show_min_order/show_offer`
  booleans. `show_rating` accepted but normalized always `true` — the rating row
  (incl. `★ 0.0 (0 reviews)`) can never be hidden remotely.
- Theme tokens: `primary_color #780020`, `secondary_color #390014`,
  `orange_color #FF7100`, `gold_color #FFB629`, `cream_color #FFF9F2`,
  `announcement_color`, optional `accent_color` (all #RRGGBB);
  `card_radius_dp` 4..32 (18), `section_spacing_dp` 4..40 (12),
  `card_spacing_dp` 4..24 (12); `typography` section_title_sp 12..24 (17),
  card_title_sp 12..20 (15). Defaults equal current branding exactly.

### Android application of tokens (Next only)
Card radius/spacing, section spacing, title sizes, gold star/badge tint, cream home
background, announcement colors; uniform card heights per variant (208/248/288dp
carousel widths, grid cells fill). Collection titles stay per-campaign (engine-owned);
remote config controls their visibility/order/banner/presentation. Standard flavor:
all defaults equal current design and every consumption path is IS_NEXT-gated.

### Verification (local; staging deploy + v7 APK pending approval)
- Backend: 23-check suite green (validation rejections for grid-on-collection,
  card ranges/unknown fields, theme ranges/colors/typography, empty_behavior, duplicate
  order; normalization incl. forced show_rating=true; publish visibility; rollback to
  v1-shaped config for older clients).
- Android: both variants compile; Next Paparazzi render inspected (promo first,
  renamed Nearby 2-col grid of compact cards — rating shown without count, no ETA/
  min-order, no See All — Featured placeholder). No APK assembled/staged for Phase 7.
- Web: dashboard builds; manager screenshot captured against local API showing theme
  editor, per-section controls, live mobile preview on real discovery data, history,
  rollback buttons, audit trail.
- On-device staging tests (order/card/promo/category/theme/feature changes on the
  installed app, restart persistence, offline) remain **unverified** until the v7
  native build is approved, staged, and installed on a device/emulator.

## Missing-section-content investigation + collection See All removal (post-v7 device report)

Device report: headings/See All visible, section content underneath missing.
Reproduction with the REAL staging payload through the app's own parser
(`fetchDiscoveryHome`, incl. lat/lng variant) and renderer in Paparazzi —
plain Column, LazyColumn replica, and manual product/banner sections — renders
content for every populated section (promos, lunch collection, featured,
try-something-new, nearby, featured products, banner). Live API verification
shows all sections populated under no-coords/coords/area fetches; parser keys
match slim payloads; no duplicate LazyRow keys; config v5 (old shape) parses
with safe defaults and gates nothing populated. The device symptom was NOT
reproduced in JVM; the remaining variable is device-side fetch state at test
time, which the previous code swallowed silently (`runCatching` around the
discovery fetch). Hardening added: HomeScreen (Next) records discoveryError
on load/ON_RESUME/60s refresh and shows a retry card when no sections loaded.

Time-collection See All removal (commit 5638b99, Next only): renderer hard
rule (collections excluded from See All in Next regardless of config),
applyRemoteConfig forces seeAll=false for collections, backend validator
normalizes see_all=false for time_collection, web preview mirrors it.
Banners/cards/taps, titles, descriptions, time badges and scheduling
untouched; standard flavor's collection See All unchanged. NOT deployed and
no v8 APK staged yet (approval pending at time of writing).

Cafe FoodBuzz image: separate data root cause — `restaurants.image_url` was
NULL in staging DB (logo_url/cover_url present), so primary-only Next cards
correctly showed the placeholder. Fixed remotely via admin PATCH setting
image_url to the restaurant's own cover asset URL (logo not used; cover/logo
unchanged; reversible). Verified live in menu + all discovery payloads;
existing v7 installs pick it up on refresh with no new APK.

## v7 baseline directive (no v8): what is remote vs native

Installed v7 (`com.foodbuzz.next` v7) is the baseline. No new APK is built for
changes the v7 renderer already supports. Audit:

Remotely configurable in v7 (validated schema, published via admin/API):
- Homepage sections: visibility, order, titles, descriptions, limits,
  layout carousel|grid, see_all (including time collections), empty_behavior,
  banner image override, announcements (message/image/visibility)
- Restaurant/product/promo card presentation: variant, density, image
  aspect/height, radius, show_review_count / show_delivery_time /
  show_min_order / show_offer (rating row always shown)
- Design tokens: brand colors, card radius, section/card spacing, typography
- Categories: visibility, limit, show_more, icon_style, order
- Feature gates: featured_restaurants, featured_products, promotions,
  customer_reviews, time_collections, explore_filters, new_homepage,
  announcements (UX gates only, never authorization)
- All content data: banners, coupons/promos, collections (schedule/title/
  banner/order), placements, restaurant images (image_url/logo/cover)

Requires a future approved native build (cannot be expressed in v7):
- New component/section types or layouts beyond carousel/grid + card schema
- Discovery error/retry card (branch-only candidate in HomeScreen; v7 keeps
  silent keep-stale behavior)
- New screens/navigation, permissions, icon/font assets, minimum-version flow
- Collection-specific listing screen beyond existing Explore/restaurant taps

Collection See All is a remote property in v7 (`see_all` per section). The
hard-forcing added in 5638b99 was reverted in-branch so the property stays
admin-controlled; staging config v6 (published as data only, no code deploy)
sets collections see_all=false, all other sections true. Verified end-to-end:
published config fetched via the app's conditional-request path (stale ETag
200, fresh ETag 304) and rendered through the v7 parser/renderer — Lunch
Specials banner+cards with no See All, Nearby/Featured/Try unchanged.
Branch code for a future native build remains unbuilt and undeployed.

## Branding audit: installed v7 presents as FoodBuzz (no new APK)

Owner direction: installed `com.foodbuzz.next` v7 should present as
"FoodBuzz" everywhere possible, package unchanged, no new APK.
Audit of visible surfaces in v7:

| Surface | v7 state | Remote-deliverable? | Action |
|---|---|---|---|
| In-app header wordmark | "Food"+"Buzz" (no "Next") | n/a (already correct) | None needed; branch adds remote `brand_name` for future |
| Login title | "FoodBuzz" | n/a (already correct) | None |
| Announcement banner | config-driven | **Yes** | Published staging config v7: "Welcome to FoodBuzz" (verified through v7 component) |
| Theme colors / tokens | FoodBuzz palette defaults | Yes (already) | No change needed |
| Section/promo/collection titles & banners | content-driven | Yes (already) | No "Next" text present |
| Restaurant imagery | API fields | Yes (already) | Cafe primary image fixed via data |
| Launcher label | "FoodBuzz Next" (`@string/app_name` resValue) | **No — native-fixed in APK** | Branch prep renames to "FoodBuzz"; needs approved APK |
| Launcher icon background | Orange `#FF7100` (next flavor) vs burgundy | **No — native resource** | Branch prep sets `#780020`; needs approved APK |
| Splash screen | System splash from APK icon/theme (no text) | **No — native resources** | Left unchanged; no "Next" text involved |
| Log tags (`FBNext*`) | logcat only, not user-visible | No (irrelevant) | Left as-is |

Branch prep (compiled, NOT built into any APK, NOT deployed):
next flavor label → "FoodBuzz", launcher background → burgundy,
remote `theme.brand_name` token (validator branch + parser + header
wordmark in Next; default "FoodBuzz"; staging validator does not yet
accept the token — publishing it requires a later approved backend
deploy, after which branding text becomes fully remote-editable).

Net effect on the currently installed v7: header/login already say
FoodBuzz; the published "Welcome to FoodBuzz" announcement now appears
on next foreground/start refresh. Launcher name/icon remain "FoodBuzz
Next"/orange until an approved rebuild — by Android platform design,
launcher identity is baked into the installed package and no server
response can change it.

## Home Announcement Manager (admin-managed, v8-compatible)

Admins manage the homepage announcement from the web dashboard's
**Home Announcement** card (existing Remote Configuration draft/publish
machinery — no second system): enable/disable, message (≤200 chars),
background color (via `theme.announcement_color`, live in v8), icon image
(upload via `POST /v1/admin/images` or URL — replaces the bell in v8),
start/expiry (epoch ms via datetime pickers), restore-published-to-draft,
save draft, publish. Text color / icon-background color / native icon
names are validated + stored now for a future approved app build; the
installed v8 safely ignores them (white text, bell-or-image). Scheduling
is enforced **server-side** in `GET /v1/config` (served hidden outside the
window, stored config untouched, `-sched-hidden` ETag variant so
conditional requests flip at boundaries) — no native schedule support
needed. No migration (config_json). Staging backend deployed at `fa2e158`;
dashboard preview workflow exists but GitHub only dispatches workflows
present on the default branch, so the hosted staging dashboard updates
when this branch merges to main (or via local dashboard dev).
