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

## Status — Phase 2 (restaurant + admin + riders) ✅

- `apps/api` — Cloudflare Worker (Hono + D1 + Durable Objects): Email OTP auth, browse/menus, cart/promos, checkout (zone fees, idempotency, COD + manual bKash/Nagad), **partner APIs** (menu management, order board transitions with payment gate, own-rider assignment + tracking links), **admin APIs** (payment verification queue, nearest-rider auto-dispatch, rider verification, commissions, stats), **rider APIs** (register/online/GPS pings, pickup→deliver, COD collection, earnings), **live GPS in Durable Objects** (per-order tracking + public restaurant-rider tracking tokens). 14 unit tests + 49-check Phase-2 integration suite passing locally.
- `apps/web-dashboard` — React console (Cloudflare Pages): restaurant dashboard (order board, menu CRUD, own-rider tracking links) and admin console (verify payments, dispatch, riders, restaurants). Demo logins: `partner@` / `admin@` / `rider@foodbuzz.demo`.
- `apps/android` — Kotlin/Jetpack Compose: **customer app** (ordering + live rider tracking card with map link) and **rider app** (registration, online toggle, assigned orders, call/navigate intents, GPS sharing while delivering, earnings). Both debug APKs compile.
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
│   ├── android/   # Customer + Rider Android apps (Kotlin/Compose, flavours)
│   ├── api/       # Cloudflare Worker API (Hono, D1 migrations, tests)
│   └── web/       # Landing page -> Cloudflare Pages
├── packages/shared/   # OpenAPI spec
├── docs/              # BUILD_PLAN.md · FREE_ACCOUNTS.md
└── .github/workflows/ # api.yml · android.yml · web.yml
```

## License

MIT
