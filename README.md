# FoodBuzz

[![API](https://github.com/amizhahid/foodbuzz/actions/workflows/api.yml/badge.svg)](https://github.com/amizhahid/foodbuzz/actions/workflows/api.yml)
[![Android](https://github.com/amizhahid/foodbuzz/actions/workflows/android.yml/badge.svg)](https://github.com/amizhahid/foodbuzz/actions/workflows/android.yml)
[![Dashboard](https://github.com/amizhahid/foodbuzz/actions/workflows/web-dashboard.yml/badge.svg)](https://github.com/amizhahid/foodbuzz/actions/workflows/web-dashboard.yml)

A food-delivery platform (foodpanda-style) for Bangladesh: customer + rider Android apps, backed entirely by **Cloudflare Free** (Workers/D1/R2/KV/Durable Objects) — $0 budget, no paid plans.

- **Payments:** bKash / Nagad (manual TrxID verification) + Cash on Delivery
- **Delivery:** both models — FoodBuzz's own riders *and* restaurants' own riders
- **Auth:** Email OTP (Brevo free)
- **Maps:** MapLibre + OpenStreetMap tiles hosted on R2

> 📋 **Plan & architecture:** see [`docs/BUILD_PLAN.md`](docs/BUILD_PLAN.md) — $0 stack, free-tier budget engineering, dual delivery model, payment flow, data model, API outline, and roadmap.
> 🆓 **Free accounts to create:** [`docs/FREE_ACCOUNTS.md`](docs/FREE_ACCOUNTS.md) — Cloudflare + Brevo, no credit card.

## Status — Phase 3 (maps, push-ready, reviews/favourites/scheduled) ✅

- `apps/api` — Cloudflare Worker (Hono + D1 + Durable Objects): everything from Phase 2, plus **reviews** (with restaurant rating recompute), **favourites**, **scheduled orders** (`scheduledAt`), **device registration + FCM HTTP v1 push sender** (activates when `FIREBASE_SERVICE_ACCOUNT_JSON` is set; order transitions notify customers/restaurants best-effort). 14 unit tests + 19-check Phase-3 integration suite passing locally.
- `apps/web-dashboard` — React console (Cloudflare Pages) with a redesigned UI (sidebar shell, status pills, stat cards): restaurant dashboard and admin console from Phase 2, now with scheduled-order labels. Demo logins: `partner@` / `admin@` / `rider@foodbuzz.demo`.
- `apps/android` — Kotlin/Jetpack Compose, **one unified app** (`com.foodbuzz`): after login, plain customer accounts go straight into ordering, while rider/restaurant/admin accounts get a workspace picker with every service they qualify for — Customer (ordering, MapLibre pin-drop checkout + live tracking map, favourites, reviews, scheduled orders), Rider (deliveries, GPS sharing, earnings), Restaurant Partner (mobile order board, menu toggles, own-rider tracking links), Admin (payment verification, dispatch, rider verification). Opt-in FCM client (inactive until Firebase project values are supplied as Gradle properties). Single debug APK; build with `-Papi.base.url=<worker-url>` for physical devices.
- `apps/web` — marketing landing page + public tracking page (`track.html`), deploys to Cloudflare Pages.
- GitHub Actions: API typecheck/tests + staging deploy, Android APK build, Pages deploys (landing + dashboard).

## Quick start

```bash
# API (local, no accounts needed):
cd apps/api && cp .dev.vars.example .dev.vars && npm install
npm run db:migrate:local && npm run db:seed:local && npm run dev   # http://localhost:8787

# Landing page:
npm run web:serve                                                  # http://localhost:8000
```

Android: open `apps/android` in Android Studio (needs SDK) or just push to
GitHub and download the debug APKs from the Actions run.

## Project Structure

```
foodbuzz/
├── apps/
│   ├── android/   # Unified Android app (Kotlin/Compose): customer + rider + restaurant + admin workspaces
│   ├── api/       # Cloudflare Worker API (Hono, D1 migrations, tests)
│   └── web/       # Landing page -> Cloudflare Pages
├── packages/shared/   # OpenAPI spec
├── docs/              # BUILD_PLAN.md · FREE_ACCOUNTS.md
└── .github/workflows/ # api.yml · android.yml · web.yml
```

## License

MIT
