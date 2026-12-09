# FoodBuzz API (Cloudflare Worker)

Hono + D1 on the **Cloudflare Free** plan. Full plan: [`../../docs/BUILD_PLAN.md`](../../docs/BUILD_PLAN.md).

## Local development (free, no accounts needed)

```bash
cd apps/api
cp .dev.vars.example .dev.vars   # local-only secrets; ALLOW_DEV_OTP=true returns the code in the response
npm install
npm run db:migrate:local
npm run db:seed:local            # demo restaurants/menus
npm run dev                      # http://localhost:8787
```

Smoke test:

```bash
curl http://localhost:8787/health
# Request an OTP (dev mode returns devCode):
curl -X POST http://localhost:8787/v1/auth/email/otp/request \
  -H 'Content-Type: application/json' -d '{"email":"test@example.com"}'
# Verify -> tokens, then:
curl http://localhost:8787/v1/me -H "Authorization: Bearer <accessToken>"
curl http://localhost:8787/v1/restaurants
```

Checks: `npm run typecheck && npm test`

## Deploy to Cloudflare Free (staging)

One-time, $0, no card (see [`../../docs/FREE_ACCOUNTS.md`](../../docs/FREE_ACCOUNTS.md)):

```bash
npx wrangler login
npx wrangler d1 create foodbuzz-db          # paste database_id into wrangler.toml
npx wrangler d1 create foodbuzz-db-staging  # paste into [env.staging]
npm run db:migrate:remote                   # prod DB (use --env staging DB name for staging)
npm run db:seed:remote                      # optional demo data
npx wrangler secret put JWT_SECRET          # >=32 random chars
# Brevo free (300 emails/day): create account, verify sender email, then:
npx wrangler secret put BREVO_API_KEY
npx wrangler secret put BREVO_SENDER_EMAIL  # or set as [vars]
npm run deploy:staging
```

Never set `ALLOW_DEV_OTP=true` outside local `.dev.vars`.

## Endpoints (Phase 0)

| Method | Path | Auth |
|---|---|---|
| GET | `/health`, `/v1/health` | — |
| POST | `/v1/auth/email/otp/request` | — |
| POST | `/v1/auth/email/otp/verify` | — returns access (15m) + refresh (30d, rotating) |
| POST | `/v1/auth/refresh` | refresh token |
| POST | `/v1/auth/logout` | — (revokes refresh token) |
| GET | `/v1/me` | Bearer access token |
| GET | `/v1/restaurants?q=&deliveryMode=` | — (edge-cached 60s) |
| GET | `/v1/restaurants/:id/menu` | — (edge-cached 60s, incl. modifier groups) |
| PATCH | `/v1/me` | Bearer — update displayName/phone |
| GET/POST/DELETE | `/v1/addresses` | Bearer — saved addresses (pin lat/lng + text) |
| GET | `/v1/cart` | Bearer |
| POST | `/v1/cart/items` | Bearer — single-restaurant cart, modifiers validated server-side |
| PATCH/DELETE | `/v1/cart/items/:itemId` | Bearer — qty (0 removes) |
| POST/DELETE | `/v1/cart/promo` | Bearer |
| POST | `/v1/cart/clear` | Bearer |
| GET | `/v1/payments/config` | — wallet numbers for manual bKash/Nagad |
| POST | `/v1/orders/quote` | Bearer — zone fee + totals preview |
| POST | `/v1/orders` | Bearer — checkout (Idempotency-Key header supported); server recomputes all prices |
| GET | `/v1/orders`, `/v1/orders/:id` | Bearer (owner) |
| POST | `/v1/orders/:id/payment/claim` | Bearer — submit bKash/Nagad TrxID for verification |
| POST | `/v1/orders/:id/cancel` | Bearer — cancel while `placed` & unpaid |
| GET | `/v1/orders/:id/track` | Bearer (owner) — latest rider GPS from Durable Object |
| GET/PATCH | `/v1/partner/restaurant` | Bearer (restaurant owner) — settings, open/closed |
| GET/POST/PATCH | `/v1/partner/menu`, `/categories`, `/menu-items` | Bearer (owner) — menu management |
| GET | `/v1/partner/orders?filter=active\|history\|new` | Bearer (owner) |
| POST | `/v1/partner/orders/:id/transition` | Bearer (owner) — accept (blocked until prepaid verified) / reject / preparing / ready / assign-rider / handover / on-the-way / delivered |
| POST | `/v1/partner/orders/:id/tracking-link` | Bearer (owner) — browser tracking token for restaurant's own rider |
| GET/POST | `/v1/public/track/:token/location` | — token-authenticated rider location sharing + customer view |
| GET | `/v1/admin/stats` | Bearer (admin) |
| GET/POST | `/v1/admin/payment-claims`, `/:id/verify`, `/:id/reject` | Bearer (admin) — bKash/Nagad verification queue |
| GET | `/v1/admin/orders` | Bearer (admin) |
| POST | `/v1/admin/orders/:id/auto-dispatch` | Bearer (admin) — nearest online verified free rider |
| POST | `/v1/admin/orders/:id/assign-rider` · `/:id/cancel` | Bearer (admin) |
| GET/PATCH | `/v1/admin/riders`, `/v1/admin/restaurants` | Bearer (admin) — verify riders, commission/delivery-mode |
| POST/GET | `/v1/rider/register`, `/v1/rider/me`, `/v1/rider/status` | Bearer — rider onboarding (admin verifies) |
| POST | `/v1/rider/location` | Bearer (rider) — GPS ping → rider row + order Durable Object |
| GET | `/v1/rider/orders`, `/v1/rider/orders/:id`, `/v1/rider/earnings` | Bearer (rider) |
| POST | `/v1/rider/orders/:id/transition` | Bearer (rider) — pickup / on-the-way / deliver (COD marked paid) |
| POST/GET | `/v1/orders/:id/review` | Bearer (owner) — rate a delivered order (updates restaurant rating) |
| GET | `/v1/restaurants/:id/reviews` | — public reviews + average rating |
| GET/POST/DELETE | `/v1/favourites`, `/v1/favourites/:restaurantId` | Bearer — favourite restaurants |
| GET/POST/DELETE | `/v1/devices` | Bearer — FCM push token registration (push sends only when `FIREBASE_SERVICE_ACCOUNT_JSON` is set) |
| POST | `/v1/orders` (body `scheduledAt`) | Bearer — optional scheduled delivery (1 min–7 days ahead) |

**Promoting an admin** (after the user signs up once via OTP):
`npx wrangler d1 execute foodbuzz-db --remote --command="UPDATE users SET role='admin' WHERE email='you@example.com'"`
(local demo seed already includes `admin@foodbuzz.demo`.)
