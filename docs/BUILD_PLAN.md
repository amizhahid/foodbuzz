# FoodBuzz — Build Plan v2 (foodpanda-style, Bangladesh, $0 budget)

> Status: **Phase 3 implemented** (maps, push-ready FCM, reviews, favourites, scheduled orders; wallet/subscription/chat remain) — rewritten for **Cloudflare Free only, zero investment**
> Market: Bangladesh · Payments: **bKash / Nagad / COD** · Auth: **Email OTP** · Maps: **decided below (free stack)**
> Delivery: **both models** — FoodBuzz's own riders *and* restaurant's own riders

---

## 0. The $0 rule

Every service in this plan is free-tier or free forever. No credit card anywhere.
Cloudflare Free has a safety property we rely on: **when a daily limit is hit,
requests fail until midnight UTC — you can never receive a bill.** The cost of
success is hitting a ceiling (handled in §9), not money.

Only two future unlocks exist, both optional and revenue-triggered:
Workers Paid ($5/mo) when free ceilings start blocking orders, and a
$bKash/Nagad$ merchant API when a trade licence exists (§7).

---

## 1. Recommendation (TL;DR)

| Layer | Choice | Cost |
|---|---|---|
| Repo | GitHub monorepo, Actions CI/CD | Free |
| Customer app | **Kotlin + Jetpack Compose** (Android) | Free |
| Rider app | Same codebase, separate flavour | Free |
| Restaurant + Admin | React on **Cloudflare Pages** | Free |
| API | **Workers + Hono (TypeScript)** | Free: 100k req/day |
| Database | **D1** | Free: 100k writes/day, 5M reads/day, 5 GB |
| Images + map tiles | **R2** | Free: 10 GB, zero egress |
| Config / hot cache | **KV (read-heavy only)** | Free: 100k reads/day, ⚠️ 1k writes/day |
| Live tracking | **Durable Objects (SQLite)** per active order | Free: 100k req/day |
| Async jobs | **Cron Triggers** (scan D1) instead of Queues | Free |
| Email OTP sending | **Brevo free API** (300 emails/day, no card/domain) | Free |
| Auth | Email OTP → JWT access (15 min) + rotating refresh token in D1 | Free |
| Maps display | **MapLibre GL + PMTiles (Bangladesh extract) hosted on R2** | Free |
| Rider navigation | Deep-link intent → rider's own **Google Maps app** | Free, no API key |
| Push | **FCM** (Firebase project, free, no billing) | Free |
| Payments | **COD + manual bKash/Nagad** (send → TrxID → admin verifies) | Free |
| Bot protection | **Turnstile** on web, rate limits in Worker | Free |
| App distribution (MVP) | Direct APK download / GitHub Releases | Free (Play Store $25 is Phase 2) |

---

## 2. System shape (4 surfaces)

```
┌─────────────────┐  ┌─────────────────┐
│  Customer App   │  │   Rider App     │   Android (Kotlin/Compose, MapLibre)
└────────┬────────┘  └────────┬────────┘
         └─────────┬──────────┘
                   │  HTTPS · WS tracking · FCM push
┌──────────────────▼────────────────────────────┐
│        Cloudflare Workers API (Hono)           │
│  D1 · R2 · KV · Durable Objects · Cron         │
└──────┬──────────────────────┬─────────────────┘
       │                      │
┌──────▼─────────┐   ┌────────▼────────┐
│ Restaurant Web │   │   Admin Web     │   Cloudflare Pages (React)
└────────────────┘   └─────────────────┘
```

The existing `index.html` landing site becomes the marketing + APK-download
page on Pages. It also hosts the restaurant-rider tracking link (§5).

---

## 3. Customer app (MVP)

- Browse **without an account** (saves OTP emails + Worker requests); OTP only at login/checkout
- Home feed, categories, search, filters (cuisine, rating, price, offers, delivery mode)
- Restaurant page: menu, photos (R2), add-ons/modifiers, delivery-mode badge
  ("FoodBuzz delivery" / "Restaurant delivery")
- Cart (single-restaurant, like foodpanda), promo codes
- Checkout: saved address or **map pin drop** (§8), payment method (§7),
  delivery instructions, phone number for the rider
- Order timeline + **live rider map** (MapLibre + tiles from R2)
- Order history, reorder, favourites, ratings/reviews
- FCM push at every status change; email receipt (within Brevo quota)

## 4. FoodBuzz rider app (MVP)

- Online/offline toggle, incoming offers (accept/decline, timeout via Cron)
- Pickup with restaurant PIN, dropoff with customer PIN/OTP proof
- **Background GPS only while on a delivery** (battery + write budget)
- Navigation button → opens Google Maps app (free turn-by-turn)
- Earnings, delivery history, cash-on-delivery reconciliation list

## 5. BOTH delivery models (core design)

Every restaurant has `delivery_mode ∈ {PLATFORM, RESTAURANT, BOTH}`, snapshotted
onto each order as `delivery_type`. One model per order — never mixed.

| | **PLATFORM** (own riders) | **RESTAURANT** (their riders) |
|---|---|---|
| Who delivers | FoodBuzz rider app | Restaurant's own delivery person |
| Dispatch | Auto-dispatch: nearest free rider (distance + prep time) | Restaurant assigns name/phone in dashboard |
| Status flow | Rider app buttons | Restaurant web dashboard buttons |
| Live tracking | Rider-app GPS → Durable Object | **Tracking web-link**: delivery person opens it on phone browser → browser geolocation streams to same Durable Object. No app install |
| Delivery fee goes to | Platform (rider payout = configured cut) | Restaurant keeps/charges its own fee |
| COD cash | Rider remits to platform | Restaurant keeps with order settlement |
| Commission | Configurable per restaurant, higher (covers rider ops) | Configurable per restaurant, lower (platform is marketplace only) |

Admin sees two queues: "Platform deliveries" and "Restaurant deliveries",
with the second monitored for late handoffs (Cron flags orders stuck > X min).

## 6. Restaurant + Admin web (MVP)

**Restaurant:** menu/category/item CRUD + photos to R2 · hours & open/closed ·
order board (accept/reject, prep time, assign own rider if applicable) ·
live tracking-link generator · sales & payout summary · settings incl. delivery mode.

**Admin:** zones & delivery-fee slabs · restaurants/riders/customers management ·
both dispatch queues + manual override · **payment verification queue (§7)** ·
promo & commission config · refunds · complaints · analytics (orders, GMV,
avg delivery time, rider utilization, per-model split).

---

## 7. Payments — bKash / Nagad / COD (Bangladesh reality)

⚠️ **Honest constraint:** the official bKash/Nagad checkout APIs require an
approved **merchant account** (trade licence, TIN, bank account, 1–3 week
approval). A personal wallet cannot integrate. So:

### MVP — manual mobile banking ($0, works today)
1. Customer picks **bKash** or **Nagad** at checkout.
2. App shows the business wallet number + exact amount + order reference.
3. Customer pays via their bKash/Nagad app (*Send Money* / *Payment*).
4. Customer enters **TrxID + sender number** in the app (`POST /orders/{id}/payment/claim`).
5. Order → `payment_status = PENDING_VERIFICATION`; restaurant does **not** prep yet.
6. Admin (or auto-rule later) verifies the TrxID against the wallet statement,
   taps *Verify* → `PAID` → restaurant accepts. Reject → customer notified, re-pay or cancel.
7. Refunds: admin sends money back, records refund TrxID in app. COD orders
   never prepaid, so no refund path needed (only goodwill wallet credit later).

Anti-fraud: TrxID uniqueness enforced in D1 (`UNIQUE(trx_id, method)`), amount
must match, claim expiry 30 min. This is how most BD startups launch; it costs
nothing and needs no paperwork.

**COD** stays first-class: pay cash to rider (platform) or restaurant rider;
collected COD amount recorded at dropoff.

### Phase 2 — official API (when a trade licence exists)
Server-side provider interface already defined in MVP
(`create → execute/query → refund`, token cached in KV — 1 write/hour, inside budget).
Swap the manual adapter for bKash Tokenized Checkout / Nagad PGW without touching
the apps. Aggregator (SSLCommerz/Shurjopay) is the alternative — also needs trade licence.

---

## 8. Maps — decided ($0 stack, no map API bill ever)

| Need | Solution | Cost |
|---|---|---|
| Map display (customer + rider) | **MapLibre GL Native (Android)** + vector tiles | Free/open-source |
| Tile hosting | **Protomaps PMTiles — Bangladesh extract, hosted in R2**, served via CDN | Free (R2 10 GB) |
| Attribution | "© OpenStreetMap contributors" label (required, shown in-app) | — |
| Customer address | **Draggable map pin + manual text** (flat/house/road/area + phone). No geocoder dependency | Free |
| Phone GPS | Android location (Fused Location) | Free, no key |
| Restaurant/rider positions | Coordinates stored in D1 at onboarding (pin on dashboard map) | Free |
| Distance / fee / ETA | Haversine straight-line × 1.35 road factor; fee slabs by distance; ETA = prep time + distance ÷ ~20 km/h (configurable per zone) | Free (Worker math) |
| Serviceability | Zone polygons in D1; Worker point-in-polygon with precomputed bounding boxes | Free |
| Rider turn-by-turn | **Intent → Google Maps app** (`google.navigation:q=lat,lng`) already on rider's phone | Free, no billing |

Notes & trade-offs: tile extract updated manually (re-download PMTiles monthly,
replace R2 object — 1 op). Static route line in-app is straight point-to-point
in MVP; the Google Maps intent covers real navigation. Place search/autocomplete
is Phase 2 (free-tier geocoder) — pin-drop covers MVP fully, and suits BD
addresses, which are often landmark-based text anyway.

---

## 9. Free-tier budget engineering (the heart of this plan)

### Hard ceilings (Cloudflare Free, per UTC day unless noted)

| Service | Free limit | Design rule |
|---|---|---|
| Workers requests | **100,000/day** | Cache public GETs at edge (Cache API) + Android HTTP cache; images/map tiles served by R2/CDN/Pages, never through Worker; guest browsing is cached |
| Worker CPU | **10 ms/request** | Lightweight Hono handlers, WebCrypto JWT, no heavy JSON/crypto libs, paginate everything |
| D1 reads | 5M rows/day | Indexed queries only; menus cached in KV/edge |
| D1 writes | **100,000/day** | Location upserts throttled (see below); `order_events` only on status change |
| KV writes | ⚠️ **1,000/day** | KV is **read-only at runtime**: zone config, fee slabs, flags, menu snapshots — rewritten by Cron a few times/hour. OTP codes live in D1 |
| Durable Objects | 100,000 req/day | One DO **per active order only**; adaptive ping: 15 s moving on delivery → stops at dropoff; WS push to customer (no polling) |
| Queues | 10,000 ops/day | **Not used in MVP** — Cron scans D1 for timeouts/retries (free) |
| R2 | 10 GB, 1M writes/mo, no egress | Menu photos auto-resized to WebP (~100–200 KB); PMTiles BD extract well under limit |
| Pages | Unlimited requests, 500 builds/mo | Dashboards + landing + tracking-link pages |
| Cron | Included | Offer timeouts, late-order flags, KV snapshot refresh, daily cleanup/reports |

### Worked example — 300 orders/day in one city (rough request budget)
- Browsing (edge/Android cached, ~15% miss): ~8–10k Worker req/day
- Auth OTP (login only, guests browse free): ~600
- Orders/cart/checkout writes & reads: ~6k
- Rider GPS pings (avg 25 min delivery, 20 s ping ≈ 75/order): ~22k DO req
- Customer tracking: WebSocket via DO, no per-5s polling: included above
- Restaurant/admin panels: ~3k
- **Total ≈ 40k of 100k/day** — headroom to ~700–800 orders/day before ceilings.

### When ceilings bite (future, revenue-funded)
First upgrade is Workers Paid $5/mo (10M req/mo, D1 25B reads/50M writes/mo included).
Until revenue exists, exceeding a limit only pauses service until UTC midnight BD morning —
annoying, never a bill. Cache rules should be tightened before that day arrives.

---

## 10. Auth — Email OTP ($0)

- Flow: email → 6-digit code (10 min expiry) → verify → JWT (15 min) + rotating
  refresh token (hashed in D1, 30 days). Code stored **hashed** in D1 `otp_codes`.
- Limits: 60 s resend cooldown · max 10 codes/email/hour · per-IP/hour cap ·
  max 3 verify attempts per code. All enforced with cheap D1 counters.
- Sending: **Brevo free API** via Worker `fetch` — 300 emails/day, no credit card,
  no domain needed (verify your sender email once). Provider interface
  (`sendEmail()`) allows swapping to Resend (3k/mo) or Cloudflare Email Sending
  the day a domain exists. 300 OTPs/day ≈ 300 new logins/day — plenty at launch,
  and returning users need no OTP until refresh expiry.
- Staff/restaurant/admin log in with the same OTP + role claim; admin dashboard
  additionally sits behind **Cloudflare Access (free ≤50 users)**.
- Phone number is still collected (delivery contact) — just not SMS-verified.

---

## 11. Data model (D1) — core tables

`users`, `addresses` (lat/lng + text), `otp_codes`, `refresh_tokens`,
`restaurants` (incl. `delivery_mode`, `commission_percent`, lat/lng),
`restaurant_hours`, `categories`, `menu_items`, `modifier_groups`,
`modifier_options`, `carts`, `cart_items`, `orders`
(`delivery_type`, `payment_method`, `payment_status`),
`order_items`, `order_events`, `payment_claims` (method, trx_id UNIQUE, sender, amount, verified_by),
`external_payments` (Phase 2 API refs), `refunds`,
`riders`, `rider_payouts`, `restaurant_payouts`, `delivery_zones` (polygon JSON),
`fee_slabs`, `promos`, `promo_redemptions`, `reviews`,
`notifications`, `support_tickets`, `audit_logs`.
Money = integer poisha (1/100 BDT) everywhere. Rider live GPS lives in the
order's Durable Object (ephemeral), **not** D1.

## 12. API outline (`/v1`, OpenAPI-first)

```
Auth:       POST /auth/email/otp/request · /verify · /refresh · /logout
Browse:     GET  /home · /restaurants · /restaurants/{id} · /restaurants/{id}/menu   (edge-cached)
Orders:     POST /orders · GET /orders · GET /orders/{id}
            POST /orders/{id}/payment/claim        (bKash/Nagad TrxID)
            GET  /orders/{id}/track  → WebSocket (Durable Object)
Rider:      POST /rider/status · GET /rider/offers · POST /rider/offers/{id}/respond
            POST /rider/orders/{id}/pickup · /dropoff · POST /rider/location → DO
Restaurant: GET  /partner/orders · POST …/accept|reject|ready|assign-rider|handover
            CRUD /partner/menu · photos via R2 presigned uploads
Admin:      CRUD zones/fees/promos/commissions · GET /admin/payments/queue · verify/reject
            POST /admin/dispatch/{orderId} (manual override) · refunds · analytics
Public:     GET  /public/track/{token}  (restaurant-rider tracking link page data)
```

## 13. Repo layout (GitHub monorepo)

```
foodbuzz/
├── apps/android/       # Kotlin/Compose · flavours: customer, rider · core: (network, MapLibre, auth)
├── apps/api/           # Hono Worker · wrangler.toml · D1 migrations · DO (order tracking)
├── apps/web/           # React: restaurant + admin dashboards, landing, tracking-link pages (Pages)
├── packages/shared/    # OpenAPI spec + generated types
├── docs/BUILD_PLAN.md  # this file
└── .github/workflows/  # android.yml · api.yml · web.yml
```

GitHub: `main` protected, PR preview deploys (Pages/Worker), Environments
`staging`/`production` hold secrets (Brevo key, JWT pepper, FCM server key).
Android signed with an upload key stored as a GH secret; MVP distribution via
GitHub Releases + landing-page APK download (Play Store $25 later).

## 14. Roadmap (one city, e.g. a Dhaka zone)

| Weeks | Milestone |
|---|---|
| 1–2 | Monorepo, Worker+D1 schema, Email OTP + Brevo, CI/CD, staging deployed |
| 3–4 | Restaurant CRUD + menu/photos (web), customer browse/search (cached), MapLibre + R2 tiles, pin-drop addresses |
| 5–6 | Cart, checkout, **COD + manual bKash/Nagad verification**, restaurant order board |
| 7–8 | Rider app + auto-dispatch (PLATFORM), tracking DO live map |
| 9 | Restaurant-delivery mode: assign rider + tracking-link page |
| 10 | Admin: fees/commissions/zones, both queues, analytics, push (FCM) end-to-end |
| 11–12 | Seed real restaurants, closed beta via APK download, fix, hardening |

Phase 2 (post-revenue): bKash/Nagad merchant API, wallet, subscription,
scheduled orders, in-app chat, Play Store release, iOS.

## 15. Free accounts checklist ($0, no card)

1. Cloudflare (Workers/D1/R2/Pages/KV/DO/Turnstile) — free plan, never add billing
2. GitHub — free
3. Brevo — free 300/day (verify sender email)
4. Firebase — free project (FCM only; no Blaze plan)
5. Protomaps — free PMTiles download (attribution: © OpenStreetMap contributors)
6. Google Play developer — **skip for now** ($25 later); beta via APK

## 16. Risks to respect

- **Free ceilings are availability limits**: a viral lunch rush can exhaust
  100k Worker req/day → service pauses until midnight UTC (≈06:00 BD). Mitigation:
  aggressive caching + DO throttling per §9; $5 Workers Paid is the planned escape hatch.
- **Manual payment verification is ops labour** and the #1 fraud surface —
  TrxID uniqueness + verify-before-prep + admin audit log from day one.
- **OTP inbox deliverability**: Brevo free sender reputation is fine for
  transactional mail at this volume; watch spam-folder complaints, document "check spam".
- **10 ms CPU** forbids heavy libraries; keep Hono lean, avoid bcrypt (use SHA-256/KDF-lite via WebCrypto).
- **Tile freshness**: monthly manual PMTiles refresh; new roads lag until then.
- **Play background-location policy** applies only when publishing later;
  sideloaded beta APKs are unaffected.
