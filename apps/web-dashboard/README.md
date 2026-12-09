# FoodBuzz Web Dashboard (Restaurant + Admin)

React + Vite app deployed to **Cloudflare Pages (free)**. One signed-in session
(email OTP, same API as the Android apps) unlocks the tabs your account has:

- **Restaurant** (`/v1/partner/**`) — order board with status actions, own-rider assignment + tracking links, menu management, open/closed toggle
- **Admin** (`/v1/admin/**`, role `admin` only) — bKash/Nagad payment verification queue, orders + auto-dispatch to the nearest online rider, rider verification, restaurant commission/delivery-mode settings, stats

## Local development

```bash
# terminal 1: API with local D1 + demo seed (apps/api)
npm run dev

# terminal 2: this dashboard
cd apps/web-dashboard
cp .env.example .env   # VITE_API_BASE_URL=http://localhost:8787
npm install
npm run dev            # http://localhost:5173
```

Demo logins (local seed OTP shows on screen in dev mode):
`partner@foodbuzz.demo` · `admin@foodbuzz.demo` · `rider@foodbuzz.demo`

## Production (Cloudflare Pages, $0)

1. Set `VITE_API_BASE_URL` to your deployed Worker URL (Pages → Settings → Environment variables).
2. Deploy via GitHub Actions (`web-dashboard.yml` will be added with the Pages project
   `foodbuzz-web-dashboard`) or manually:
   `npm run build && npx wrangler pages deploy dist --project-name foodbuzz-web-dashboard`

Notes: the order board polls every 15s (free-tier friendly — WebSocket push is a
Phase 3 upgrade). The customer/rider tracking page is the static `apps/web/track.html`
served by the landing Pages project.
