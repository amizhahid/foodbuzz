# FoodBuzz — Free Accounts Checklist ($0, no credit card)

Everything below is free-tier. **Do not add a billing method to Cloudflare** —
on the Free plan, over-limit requests simply fail until the next UTC day, so a
bill is impossible.

## Phase 0 — needed to deploy staging

### 1. Cloudflare (free)
1. Sign up at <https://dash.cloudflare.com/sign-up> (no card).
2. Log in locally: `cd apps/api && npx wrangler login`
3. Create databases and paste the IDs into `apps/api/wrangler.toml`:
   ```bash
   npx wrangler d1 create foodbuzz-db
   npx wrangler d1 create foodbuzz-db-staging
   ```
4. Secrets (never commit values):
   ```bash
   npx wrangler secret put JWT_SECRET          # staging: add --env staging
   npx wrangler secret put BREVO_API_KEY       # see Brevo below
   ```
5. GitHub repo secrets (Settings → Secrets and variables → Actions):
   `CLOUDFLARE_API_TOKEN` (My Profile → API Tokens → *Edit Cloudflare Workers* template,
   scoped to the account), `CLOUDFLARE_ACCOUNT_ID` (Workers & Pages → Account ID).

### 2. Brevo — email OTP sender (free: 300 emails/day)
1. Sign up at <https://www.brevo.com> (no card; account approval may take a little while).
2. Settings → SMTP & API → API Keys → create an **API key** (starts `xkeysib-…`).
3. Settings → Senders & IP → **Senders**: add + verify the email you will send
   OTPs *from* (no custom domain needed on free tier; emails carry a small Brevo footer).
4. Put the key in Cloudflare secrets as `BREVO_API_KEY`, sender as `BREVO_SENDER_EMAIL`.

### 3. GitHub (free)
- Repo is GitHub-ready: `.github/workflows/{api,android,web}.yml` run checks on PRs.
- Android CI builds debug APKs as artifacts — handy for beta testing without a local SDK.
  (First Android dev machine should also run `gradle wrapper` and commit `gradlew`.)

## Phase 1+ — when those features are built

| Service | Why | Cost |
|---|---|---|
| Firebase project (Spark plan) | FCM push notifications for Android | Free — do **not** upgrade to Blaze |
| Protomaps | Download Bangladesh PMTiles extract, upload the file to R2 (`wrangler r2 object put`) | Free download; attribution "© OpenStreetMap contributors" in apps |
| Google Maps app on rider phones | Turn-by-turn navigation via intent link | Free, no API key/billing |
| Domain (optional, ~৳1,000/yr) | Nicer email sender + custom API domain later | Optional — not needed to launch |

## Explicitly NOT now (money or paperwork)

- **Google Play Developer** — $25 one-time. Beta via direct APK/GitHub Releases instead.
- **bKash/Nagad merchant API** — needs trade licence + TIN + approval. MVP uses
  manual Send-Money + TrxID verification (see `BUILD_PLAN.md` §7).
- **Cloudflare Workers Paid** — $5/mo escape hatch *only* if free daily ceilings
  start blocking real orders after revenue arrives.
- **Google Maps Platform / SMS OTP** — replaced by MapLibre+R2 tiles and Email OTP.
