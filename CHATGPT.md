# 👋 ChatGPT — Read This First: FoodBuzz Project Handoff

> **How to use this file:** The user will paste/upload this whole document to you before asking you to work on the project. Treat it as the single source of truth about the current state. Read it fully before suggesting or writing code. If anything here conflicts with the code, **the code wins** — check the files mentioned.
>
> **Your working rules for this project**
> 1. **$0 budget is a hard constraint.** Everything must run on Cloudflare **Free** tier + other free tiers. Never propose paid plans, paid APIs (Google Maps Platform, SMS, etc.), or services requiring a credit card. If a feature needs something paid, say so and offer the free alternative.
> 2. **Work in small, verifiable steps.** After every change: typecheck / build / test, then commit with a clear message and push to `main` (CI deploys staging automatically — see §9).
> 3. **Money is always integer poisha** (1/100 BDT) in the database/API. Never floats.
> 4. **The server recomputes all prices.** Never trust client-sent totals, fees, or discounts.
> 5. **Permissions are enforced server-side** (role/ownership checks on every endpoint). Hiding UI is never security.
> 6. **Never ask the user to paste secrets into chat.** Secrets live in GitHub Secrets / `wrangler secret put` / local `.dev.vars` (git-ignored). This file lists secret *names* only.
> 7. Keep the free-tier limits in §5 in mind for every design decision (especially: 10 ms Worker CPU, D1 write budget, KV write budget).

---

## 1. What FoodBuzz is

A **foodpanda-style food delivery platform for Bangladesh**, built to a **$0 infrastructure budget**:

- **One unified Android app** (`com.foodbuzz`, Kotlin/Jetpack Compose) with role workspaces chosen after login: **Customer** (foodpanda-style UI), **Rider**, **Restaurant Partner**, **Admin**
- **React web dashboards** (restaurant + admin) on Cloudflare Pages
- **API on Cloudflare Workers** (Hono + TypeScript) with **D1** (SQLite), **R2**, **KV**, **Durable Objects** (live GPS)
- **Payments:** Cash on Delivery + **manual bKash/Nagad** (customer sends money, submits TrxID, admin verifies before the restaurant may accept). Official bKash/Nagad APIs need a merchant account + trade licence — not now.
- **Auth:** email + **password** for all roles (PBKDF2), **email-code (OTP) sign-in** as a secondary option, **forgot-password via emailed reset code**, email verification **optional** (never blocks use)
- **Delivery:** *both* models — FoodBuzz's own riders (auto-dispatch) **and** restaurants' own riders (browser tracking link, no app install)
- **GitHub:** private repo `github.com/amizhahid/foodbuzz`, branch `main`, GitHub Actions CI/CD

Live staging right now:
- API: `https://foodbuzz-api-staging.amiz.workers.dev`
- Dashboard: `https://foodbuzz-web-dashboard.pages.dev`
- Landing + rider tracking page: `https://foodbuzz-web.pages.dev` (`/track.html?token=…&mode=rider`)

---

## 2. Repo layout

```
foodbuzz/
├── CHATGPT.md              ← you are here
├── README.md               ← status summary + quick start
├── apps/
│   ├── android/            ← ONE unified Android app (Kotlin/Compose)
│   │   └── app/src/main/java/com/foodbuzz/
│   │       ├── MainActivity.kt        ← session restore + UnifiedShell (workspace routing)
│   │       ├── data/ApiClient.kt      ← ALL API calls (OkHttp + org.json, token auto-refresh)
│   │       ├── data/PushRegistrar.kt  ← opt-in FCM (inactive by default)
│   │       └── ui/                    ← screens per workspace (see §7)
│   ├── api/                ← Cloudflare Worker API (Hono + TS)
│   │   ├── src/index.ts               ← app entry, OTP auth, CORS, public browse, mounts routes
│   │   ├── src/routes/                ← cart.ts orders.ts partner.ts admin.ts rider.ts
│   │   │                              addresses.ts social.ts (reviews/favourites)
│   │   │                              devices.ts passwordAuth.ts
│   │   ├── src/lib/                   ← crypto, jwt, password, session, pricing,
│   │   │                              email (Brevo), push (FCM), tracking (DO), orderStatus, validate
│   │   ├── migrations/0001..0005_*.sql
│   │   └── seed/seed_demo.sql         ← ⚠️ MUST stay OUT of migrations/ (see §10)
│   ├── web-dashboard/      ← React+Vite restaurant/admin consoles → Pages
│   └── web/                ← landing page + track.html (rider tracking page) → Pages
├── packages/shared/openapi.yaml
├── docs/
│   ├── BUILD_PLAN.md       ← original plan (status line says what's superseded)
│   ├── GITHUB_SETUP.md     ← GitHub/Cloudflare configuration checklist
│   ├── FREE_ACCOUNTS.md    ← $0 accounts checklist (Cloudflare, Brevo, Firebase…)
│   ├── ui-preview.png/html ← foodpanda-style UI preview renders
│   └── auth-preview.png/html
└── .github/workflows/      ← api.yml, android.yml, web.yml, web-dashboard.yml,
                             provision-cloudflare.yml (one-time setup, idempotent)
```

---

## 3. Stack & versions (do not casually upgrade)

| Layer | Choice |
|---|---|
| Android | Kotlin **2.0.21**, AGP **8.8.0**, Gradle **8.10.2** (wrapper committed), Compose BOM 2024.12.01, minSdk 26, target/compileSdk 35, Java 17 |
| Maps (Android) | **MapLibre GL Native 11.8.0** (`org.maplibre.gl:android-sdk`) — ⚠️ 13.x is compiled with Kotlin 2.2 metadata and **fails** on Kotlin 2.0.21; upgrade Kotlin+AGP together if ever switching. Style URL = `BuildConfig.MAP_STYLE_URL` (default OpenFreeMap liberty, free). Production plan: self-hosted Protomaps PMTiles on R2 |
| Push (Android) | Firebase BoM 33.1.2 + messaging, **opt-in**: inactive unless built with `-Pfirebase.enabled=true` + real Firebase props (no `google-services.json` needed; manual `FirebaseApp` init in `PushRegistrar.kt`) |
| API | Hono 4 + TypeScript on Cloudflare Workers (wrangler **3.114**), D1, R2, KV (read-mostly), Durable Objects (SQLite), Cron not used, Queues not used |
| Web dashboards | React 18 + Vite 5 + TypeScript → Cloudflare Pages |
| Email | **Brevo free** (300/day) via HTTPS API from the Worker. Sender must be validated *inside Brevo* (Settings → Senders) — see §10 |
| Auth | Email+password (PBKDF2 50k + pepper) **and** email OTP codes; JWT access 15 min + rotating refresh 30 days (hashed in D1) |
| CI/CD | GitHub Actions; APKs distributed via **GitHub Releases** (Actions artifact quota is full — upload is best-effort `continue-on-error`) |

---

## 4. Feature status (what's built)

**Customer app:** email-OTP + password login/registration, location explainer, foodpanda-style home (pink header, promo hero, quick actions, category circles, offer tiles), restaurant pages with modifiers, cart (single-restaurant, promos `WELCOME10`/`FREEDEL`), checkout (saved/new pin addresses with MapLibre pin-drop, zone distance fees, COD/bKash/Nagad, scheduled orders), live rider tracking map, order timeline, TrxID claim, favourites, reviews, account screen (addresses CRUD, vouchers, invite share). Bottom nav: Food · Grocery · Search · Carts · Account. *Grocery tab is shop-style browsing over the same catalog (restaurants = shops, menu items = products) — there is no separate grocery inventory.*

**Rider app:** registration (admin-verified), online toggle, assigned orders, call/navigate intents, GPS sharing while delivering (app-open only), pickup→delivered flow, COD cash marking, earnings summary.

**Restaurant Partner app + web:** order board with status actions, **payment gate** (prepaid orders can't be accepted until admin verifies TrxID), menu management (web: CRUD; mobile: availability toggles), own-rider assignment + browser tracking links, open/closed toggle.

**Admin app + web:** stats, payment verification queue, auto-dispatch (nearest online verified free rider), manual assign/cancel, rider verification, restaurant commission/delivery-mode/open settings.

**Backend extras:** reviews with rating recompute, favourites, scheduled orders, device registration + **FCM HTTP v1 sender** (active only if `FIREBASE_SERVICE_ACCOUNT_JSON` is set — it isn't yet), Durable-Object live GPS (1 DO per order), public tracking-token endpoints.

**Deliberately NOT built yet:** customer wallet/ledger (Account screen shows ৳0 placeholder), FoodBuzz Pro subscription (banner is informational), in-app chat, group orders, referrals engine, PMTiles self-hosting, signed release/AAB + Play Store, iOS. See roadmap §11.

---

## 5. Cloudflare Free — hard limits & how the design respects them

| Service | Free limit | Design rule in this codebase |
|---|---|---|
| Workers requests | 100k/day (**fails, never bills**, past limit) | Public browse edge-cached 60s (`caches.default`); images/tiles/dashboards served by CDN/Pages, never the Worker |
| Worker CPU | **10 ms/request** ⚠️ | Light handlers only, `WebCrypto` native crypto, no bcrypt/heavy JSON libs. Password PBKDF2 = **50k iterations** (~6 ms native) — do not raise casually |
| D1 | 5M reads/day, **100k writes/day**, 5 GB | GPS pings go to Durable Objects, **not** D1; `order_events` only on status change |
| KV | 100k reads/day, **only 1,000 writes/day** ⚠️ | Planned for read-heavy config; currently barely used — never write per-request |
| Durable Objects | 100k req/day (SQLite storage) | One `OrderTracker` DO **per active order**, latest ping only |
| R2 | 10 GB, zero egress | Menu images + (future) PMTiles |
| Pages | Unlimited requests, 500 builds/mo | Landing, dashboard, tracking page |

If staging ever hits a ceiling it *pauses* until midnight UTC — it can never invoice. The planned escape hatch is Workers Paid ($5/mo) **only after revenue exists**.

---

## 6. Local development

### API + local D1 (no accounts needed)
```bash
cd apps/api
cp .dev.vars.example .dev.vars        # ALLOW_DEV_OTP=true locally → OTP codes returned in API responses
npm install
npm run db:migrate:local              # wrangler d1 migrations apply foodbuzz-db --local
npm run db:seed:local                 # demo restaurants/users (seed/seed_demo.sql)
npm run dev                           # http://localhost:8787
npm run typecheck && npm test         # tsc + vitest (14 unit tests)
```
⚠️ If the local DB suddenly says *“no such table”*: the real database IDs were committed to `wrangler.toml`, which changed the local state identity — just re-run `db:migrate:local` + `db:seed:local`.

### Android
```bash
cd apps/android
export ANDROID_HOME=/path/to/sdk      # needs SDK platform 35 + build-tools 35
./gradlew -Papi.base.url=https://foodbuzz-api-staging.amiz.workers.dev/ :app:assembleDebug
# default (no property) = http://10.0.2.2:8787/  (emulator → local Worker)
```
Install the APK over the air or via `adb install`. Four separate flavour APKs were replaced by the single unified APK (`com.foodbuzz`) — see git history if referenced anywhere old.

### Web dashboard
```bash
cd apps/web-dashboard
cp .env.example .env.local            # VITE_API_BASE_URL=http://localhost:8787
npm install && npm run dev            # http://localhost:5173 (CORS-allowed)
npm run build                         # tsc --noEmit && vite build
```

### Demo accounts (local seed / staging)
| Email | Role | Notes |
|---|---|---|
| `partner@foodbuzz.demo` | restaurant (owns `rest-1`) | local seed |
| `rider@foodbuzz.demo` | rider (verified, online) | local seed |
| `admin@foodbuzz.demo` | admin | local seed only |
| `zhahid.zuman@gmail.com` | **admin** | the **staging** admin (renamed seed admin in staging D1; owner's email) |
| `cust@foodbuzz.test` etc. | test users created during dev tests | local only |

Locally, OTP codes are returned in API responses (`devCode`) — **never** enable `ALLOW_DEV_OTP` outside local `.dev.vars`.

---

## 7. Android app map (unified)

- `MainActivity` — restores session → `UnifiedShell`: probes capabilities (`GET /v1/me` role, `GET /v1/rider/me`, `GET /v1/partner/restaurant`). **Plain customer accounts (customer-only) skip the picker entirely** and land straight in ordering with no Workspaces button; accounts with a rider/restaurant/admin capability get the **WorkspacePicker** (Order Food always; Rider registration inside if not yet a rider; Restaurant shows “not linked” state if none; Admin card only if `role=admin`) and **Workspaces** buttons in each workspace header to switch back.
- `CustomerShell` — own nav stack (Home/Restaurant/Cart/Checkout/Orders/Search/Grocery/Account/Addresses/Favourites) + bottom nav + first-run location explainer + promo popup.
- All HTTP via `data/ApiClient.kt` (OkHttp + org.json). Access token in memory + `SessionStore` (SharedPreferences — *TODO: move to EncryptedSharedPreferences before production*); a 401 on an authenticated call triggers **one refresh-and-retry**.
- Themes: brand orange global; customer screens use foodpanda pink (`PandaPink #D70F64` in `ui/Logo.kt`, same file as `LogoMark`/`LogoWordmark`).

## 8. Backend map

**Entry:** `src/index.ts` — CORS, `GET /health`, email-OTP auth (`/v1/auth/email/otp/request|verify`, purpose `login`), `/v1/auth/refresh|logout`, `GET|PATCH /v1/me`, public browse (`GET /v1/restaurants`, `GET /v1/restaurants/:id/menu` incl. modifier groups), mounts all route modules, re-exports `OrderTracker` DO.

| Module | Endpoints (all under `/v1`, Bearer unless noted) |
|---|---|
| `routes/cart.ts` | `GET /cart`, `POST /cart/items`, `PATCH|DELETE /cart/items/:id`, `POST /cart/clear`, `POST|DELETE /cart/promo` |
| `routes/orders.ts` | `POST /orders` (checkout, `Idempotency-Key` header, optional `scheduledAt`), `POST /orders/quote`, `GET /orders`, `GET /orders/:id`, `GET /orders/:id/track`, `POST /orders/:id/payment/claim`, `POST /orders/:id/cancel`; plus public `GET /payments/config` |
| `routes/partner.ts` | `GET|PATCH /partner/restaurant`, `GET|POST /partner/menu…`, `GET /partner/orders`, `POST /partner/orders/:id/transition` (accept/reject/preparing/ready/assign-rider/handover/on-the-way/delivered — **accept blocked until prepaid is paid**), `POST /partner/orders/:id/tracking-link` |
| `routes/admin.ts` | `GET /admin/stats`, `GET /admin/payment-claims`, `POST …/:id/verify|reject`, `GET /admin/orders`, `POST /admin/orders/:id/auto-dispatch|assign-rider|cancel`, `GET|PATCH /admin/riders`, `GET|PATCH /admin/restaurants` |
| `routes/rider.ts` | `POST /rider/register`, `GET /rider/me`, `POST /rider/status`, `POST /rider/location`, `GET /rider/orders(/:id)`, `GET /rider/earnings`, `POST /rider/orders/:id/transition` (pickup/on-the-way/deliver; COD→paid on deliver). Plus public `GET|POST /public/track/:token/location` |
| `routes/addresses.ts` | `GET|POST /addresses`, `DELETE /addresses/:id` |
| `routes/social.ts` | `POST|GET /orders/:id/review`, `GET /restaurants/:id/reviews` (public), `GET|POST|DELETE /favourites…` |
| `routes/devices.ts` | `GET|POST|DELETE /devices` (FCM tokens) |
| `routes/passwordAuth.ts` | `POST /auth/register` (customer/restaurant/rider), `POST /auth/login/password`, `POST /auth/password/forgot/request|confirm`, `POST /auth/email/verification/request`, `POST /auth/email/verify` |

**Order state machine** (`lib/orderStatus.ts`): `placed → accepted → preparing → ready → picked_up → on_the_way → delivered`; `rejected/cancelled` from `placed`, cancel also from accepted/preparing (admin). Payment: `cod_due | unpaid → pending_verification → paid (+ refunded states)`, always integer poisha, fees from zone polygons (`lib/pricing.ts`: haversine × 1.35 road factor, point-in-polygon, promo math — unit-tested).

**DB (D1):** `users, addresses, otp_codes(purpose), refresh_tokens, delivery_zones, restaurants, categories, menu_items, modifier_groups/options, promos, carts, cart_items, riders, orders, order_items, order_events, payment_claims (UNIQUE(method,trx_id)), refunds, reviews, favourites, rider_payouts, restaurant_payouts, notifications, support_tickets, audit_logs, devices, password_login_attempts, idempotency_keys`.

---

## 9. Deployment & GitHub configuration

- **Repo:** `github.com/amizhahid/foodbuzz` (private), `main` only. Pushes to `main` auto-deploy: API → staging Worker (migrations run first), Landing → Pages `foodbuzz-web`, Dashboard → Pages `foodbuzz-web-dashboard`, Android → build check + best-effort artifact (Release assets are the real APK distribution).
- **GitHub Environments:** `staging`, `production` (deployment branches = `main`). Repo-level secrets (visible to all jobs): `CLOUDFLARE_API_TOKEN`, `CLOUDFLARE_ACCOUNT_ID`, `BREVO_API_KEY`, `BREVO_SENDER_EMAIL`, `BKASH_BUSINESS_NUMBER`, `NAGAD_BUSINESS_NUMBER`. Production *variable*: `VITE_API_BASE_URL` = staging Worker URL.
- **Cloudflare resources already provisioned:** D1 `foodbuzz-db` (prod env, **empty — no migrations applied yet**) and `foodbuzz-db-staging` (migrations + demo seed applied) with real IDs committed in `apps/api/wrangler.toml`; Pages projects `foodbuzz-web`, `foodbuzz-web-dashboard`; DO class `OrderTracker` created by migration `v1` in `wrangler.toml` (⚠️ format is `bindings = [{ name = "TRACKING", class_name = "OrderTracker" }]` for wrangler 3.114 — don't “fix” it to the v4 style blind).
- **Worker secrets (staging):** `JWT_SECRET` (auto-generated by the provisioning workflow — value unknown, that's fine), `BREVO_API_KEY`, `BREVO_SENDER_EMAIL`, `BKASH_BUSINESS_NUMBER`, `NAGAD_BUSINESS_NUMBER`. Set via `wrangler secret put … --env staging` or by re-running the **Provision Cloudflare (staging)** workflow (idempotent; forwards any GitHub secrets of the same names + optional inputs `seed_demo`, `admin_email`).
- **Production launch (when ready):** apply migrations to prod DB (`db:migrate:remote`), seed only if wanted, `wrangler secret put … --env production` (incl. a *new* `JWT_SECRET`), `npm run deploy` (= `--env production`), update `VITE_API_BASE_URL`, promote admin via SQL (see `docs/GITHUB_SETUP.md` §7).
- Full checklist: **`docs/GITHUB_SETUP.md`**. Free-account steps: **`docs/FREE_ACCOUNTS.md`**.

---

## 10. Gotchas learned the hard way (read before debugging)

1. **Brevo sender validation is async.** The Brevo API returns success (`201`) even when delivery later fails with *“sender is not valid”* in the Brevo transactional log. Check Brevo’s log, not just our API response. The sending address must be **validated inside Brevo** (Settings → Senders) and, for real deliverability to arbitrary inboxes, on a **custom authenticated domain** (SPF/DKIM) — a `@gmail.com` From will be filtered by Gmail DMARC.
2. **`seed_demo.sql` must never move back into `migrations/`** — Wrangler treats every file there as a migration and it executed out of order on a fresh DB.
3. **CORS allowlist** (`src/index.ts`): production Pages origins + `*.foodbuzz*/foodbuzz-web*/foodbuzz-web-dashboard*.pages.dev` previews + localhost:5173/3000. A missing origin = browser “Failed to fetch” with a *successful* server.
4. **OTP limits:** login codes max **10/email/hour** (shared counter across purposes for the login endpoint), 60 s resend cooldown, 3 verify attempts/code. Password login lockout: 10 fails/email/hour, 30/IP/hour. Codes are purpose-scoped hashes (`login|reset|verify`) — a login code cannot be reused as a reset code.
5. **CI `wrangler-action` ignores job `defaults.run.working-directory`** — it needs its own `workingDirectory:` input or it runs from repo root.
6. **GitHub Actions artifact quota is full** (account-wide). Upload step is `continue-on-error` with 1-day retention; ship APKs via **GitHub Releases** instead.
7. **Dependabot major-version PRs** (Vite 8, Wrangler 4, TypeScript 7, actions majors…) have failing checks — **do not merge majors blindly**; minor/patch bumps are fine after checks pass.
8. **MapLibre 11.8.0 is pinned** (see §3). 13.x needs Kotlin 2.2+.
9. **Restaurant self-registration creates the restaurant closed** (`is_open=0`); the owner opens it from Partner workspace/web after adding menu items. Orders also need the restaurant’s lat/lng for zone fees.
10. **Rider registration = unverified** until an admin verifies (`/admin/riders`) — auto-dispatch only picks verified, online, not-currently-delivering riders.
11. **Refresh tokens are revoked on password reset** — other devices must sign in again (by design).
12. **Local dev OTP codes** are returned in responses only when `ALLOW_DEV_OTP=true` *and* `ENVIRONMENT != production`. Never set in staging/production.

---

## 11. Roadmap / known remaining work

1. **Firebase activation:** create a Firebase project → set Worker secret `FIREBASE_SERVICE_ACCOUNT_JSON` → build Android with `-Pfirebase.enabled=true -Pfirebase.api.key=… -Pfirebase.app.id=… -Pfirebase.project.id=… -Pfirebase.gcm.sender.id=…` (⚠️ one Firebase Android app per package-id — currently a single package `com.foodbuzz`, so one config suffices). Test device registration + a real push.
2. **Wallet + refunds-to-wallet**, then **FoodBuzz Pro** subscription (free delivery over a threshold) — tables `notifications/support_tickets` exist but wallet needs a ledger table + checkout integration.
3. **In-app chat** customer↔rider (natural fit: a DO per order like tracking, or messages in D1 with polling first).
4. **Self-hosted tiles:** download Protomaps Bangladesh PMTiles → put on R2 → point `MAP_STYLE_URL`/build property at it (replaces OpenFreeMap, needed for production scale/ToS).
5. **Production launch:** migrate prod D1, secrets, deploy, promote admin, set `VITE_API_BASE_URL`, build staging-pointed→production APK via `-Papi.base.url=…`.
6. **Release engineering:** signed release/AAB + Play Store ($25 one-time — deliberately deferred; sideloaded Release APKs until then). Reduce APK size with ABI splits/AAB (debug is ~53 MB due to MapLibre native libs).
7. **Security hardening before real users:** EncryptedSharedPreferences for tokens, restaurant menu photo upload UI (R2 presigned uploads — `image_url` fields already exist), email-verify prompt UI in Account screen, WAF rate-limit rules in Cloudflare dashboard for `/login/password`.
8. **iOS later** via the same API (only if the market demands it).

---

## 12. Useful references inside the repo

| Need | File |
|---|---|
| Original plan & phases | `docs/BUILD_PLAN.md` |
| GitHub/Cloudflare setup steps | `docs/GITHUB_SETUP.md` |
| Free accounts checklist | `docs/FREE_ACCOUNTS.md` |
| API endpoint table | `apps/api/README.md` |
| Dashboard runbook | `apps/web-dashboard/README.md` |
| UI design previews | `docs/ui-preview.png` (foodpanda-style), `docs/auth-preview.png` (auth) |
| OpenAPI surface (partial) | `packages/shared/openapi.yaml` |

**Current HEAD:** see `git log --oneline -5`. **Staging smoke test:**
`curl https://foodbuzz-api-staging.amiz.workers.dev/health` → `{"status":"ok","env":"staging",…}`.


## 13. Active UI redesign handoff (2026-12-10)

The project owner supplied two visual reference screenshots for the target FoodBuzz app. **Read `docs/REFERENCE_UI_IMPLEMENTATION.md` before any UI work** and ask the owner to attach both reference images in a new AI session. The brief enumerates customer, rider, restaurant partner, admin, and public web screens; defines the existing Midnight Plum / Warm Gold palette; and lists strict requirements to preserve APIs, auth, payments, order logic, permissions, and Cloudflare Free constraints. Current branch for this redesign: `design/full-foodbuzz-reference-ui`. Treat the screenshots as design acceptance criteria, not proof that the implementation is complete. Inspect the code, implement real screens, run builds/tests, and open a PR; never claim visual mockups are implemented until verified.
