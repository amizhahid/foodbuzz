# FoodBuzz — GitHub Configuration Guide

The repo (`github.com/amizhahid/foodbuzz`) is already pushed with workflows, Dependabot,
and badges. GitHub itself needs **no billing**, but the deploy workflows need two
Cloudflare secrets and a few one-time settings below. Total setup: ~15 minutes, $0.

> Rule of thumb: **secrets** go in GitHub Environment secrets (never in code),
> **non-secret config** (like the dashboard's API URL) goes in Environment *variables*.

---

## 1. What is already configured in the repo

| Workflow | Trigger | What it does | Needs secrets? |
|---|---|---|---|
| `api.yml` — **API typecheck & tests** | PR + push to `main` (paths `apps/api/**`) | `npm ci`, typecheck, unit tests | No |
| `api.yml` — deploy-staging job | push to `main` only | D1 migrations + `wrangler deploy --env staging` | **Yes** (staging env) |
| `android.yml` — **Android build APKs** | PR + push to `main` (paths `apps/android/**`) | Builds customer + rider debug APKs, uploads as artifacts | No |
| `web.yml` — landing to Pages | push to `main` (paths `apps/web/**`) | Deploys `apps/web` to Pages project `foodbuzz-web` | **Yes** |
| `web-dashboard.yml` — **Dashboard build** | PR + push (paths `apps/web-dashboard/**`) | Typecheck + Vite build | No |
| `web-dashboard.yml` — deploy job | push to `main` only | Builds + deploys to Pages project `foodbuzz-web-dashboard` | **Yes** (production env) |

Also included: `dependabot.yml` (weekly npm/Gradle/Actions update PRs),
status badges in `README.md`, protected-by-convention `main` branch.

**Expected first-run behaviour:** the Android build should pass immediately.
The deploy jobs will fail (red ✗) until §2–§4 are done — that is normal, not a code bug.
After configuring, re-run them: *Actions → select the failed run → Re-run all jobs*.

---

## 2. Create the Cloudflare API token (2 minutes)

1. Go to <https://dash.cloudflare.com/profile/api-tokens> → **Create Token**.
2. Start from the **“Edit Cloudflare Workers”** template (it covers Workers, Pages, D1
   and Durable Objects deploys). Zone resources: *All zones* is fine for a personal account.
3. Create it and copy the token (shown once — store it in a password manager).
4. Your **Account ID**: Workers & Pages overview → right sidebar “Account ID”
   (or locally: `cd apps/api && npx wrangler whoami`).

Never add a billing method to the Cloudflare account: on the Free plan an over-limit
request fails until the next UTC day instead of charging you.

---

## 3. Add GitHub Environments + secrets (5 minutes)

Repo → **Settings → Environments → New environment**:

### Environment: `staging`
- Deployment branches → **Selected branches** → add `main`.
- Secrets (Add secret):
  - `CLOUDFLARE_API_TOKEN` = token from §2
  - `CLOUDFLARE_ACCOUNT_ID` = your account ID

### Environment: `production`
- Same two secrets (the same token value is fine).
- Deployment branches → `main`.
- **Variables** (Add variable — a different tab from Secrets):
  - `VITE_API_BASE_URL` = your deployed Worker URL, e.g.
    `https://foodbuzz-api-staging.<your-subdomain>.workers.dev`
    (the dashboard workflow reads this at build time; until set, the deployed
    dashboard would point at `http://localhost:8787` and won't work publicly).

> The API deploy job reads secrets from the `staging` environment, the dashboard
> deploy job from `production`, and the landing-page job (`web.yml`) has no
> environment — for that one, also add the same two secrets at
> **Settings → Secrets and variables → Actions → Repository secrets**
> (or just add them there and skip the per-environment copies; repository-level
> secrets are visible to all jobs. Per-environment is the cleaner long-term setup —
> if you use environments, still add repository-level ones for the landing job.)

---

## 4. Create the Cloudflare resources the workflows deploy to (5 minutes)

From your machine (needs Node):

```bash
cd apps/api
npx wrangler login
npx wrangler d1 create foodbuzz-db          # note the database_id it prints
npx wrangler d1 create foodbuzz-db-staging  # note its database_id
```

1. Paste each `database_id` into `apps/api/wrangler.toml`
   (`[env.production]` for `foodbuzz-db`, `[env.staging]` for `foodbuzz-db-staging`;
   the top-level placeholder can stay zero — deploys always use `--env`).
   Commit that change — the API workflow uses these IDs for migrations.
2. Apply migrations to staging:
   ```bash
   npx wrangler d1 migrations apply foodbuzz-db-staging --remote --env staging
   npx wrangler d1 execute foodbuzz-db-staging --remote --env staging --file=migrations/seed_demo.sql   # optional demo data
   ```
   (The workflow re-applies migrations on every deploy, so this is mainly to seed.)
3. Worker secrets for staging (repeat with `--env production` when you launch prod):
   ```bash
   npx wrangler secret put JWT_SECRET --env staging          # e.g. output of: openssl rand -hex 32
   npx wrangler secret put BREVO_API_KEY --env staging       # see docs/FREE_ACCOUNTS.md
   npx wrangler secret put BREVO_SENDER_EMAIL --env staging  # your verified Brevo sender
   npx wrangler secret put BKASH_BUSINESS_NUMBER --env staging
   npx wrangler secret put NAGAD_BUSINESS_NUMBER --env staging
   ```
   Never set `ALLOW_DEV_OTP` outside local `.dev.vars`.
4. Durable Objects: nothing manual — the `v1` migration in `wrangler.toml` creates the
   `OrderTracker` class on first deploy. Don't rename it afterwards.

### Create the two Pages projects (names must match the workflows exactly)
Cloudflare dashboard → Workers & Pages → Create → Pages → **Upload assets** (or
“Connect to Git” later) with names:
- `foodbuzz-web` (landing + `track.html` — `web.yml` deploys here)
- `foodbuzz-web-dashboard` (React console — `web-dashboard.yml` deploys here)

A placeholder upload is fine; the next Green workflow run replaces it.

---

## 5. Branch protection (optional, recommended)

Settings → Branches → **Add classic rule** → Branch name pattern: `main`

Recommended for a solo/small project:
- ✅ Require status checks to pass before merging → add:
  **`API typecheck & tests`**, **`Android build APKs`**, **`Dashboard build`**
  (these run on PRs; the deploy jobs intentionally don't — they only run on `main`)
- ✅ Require branches to be up to date before merging
- ✅ Do not allow force pushes / deletions
- ⚠️ “Require a pull request before merging”: turn ON if you want every change
  reviewed via PR (you'll work on feature branches). Leave OFF for solo direct-push workflow,
  in which case status checks are advisory only. Pick one style and stick to it.

---

## 6. Other GitHub settings worth checking

- **Settings → Actions → General**: leave defaults. Artifact retention can be lowered
  (default 90 days) — debug APKs from each Android run are downloadable from the run page.
- **Settings → Code security**: enable “Dependabot alerts” / “Dependabot security updates”
  if offered for your repo type (version-update PRs from `dependabot.yml` work either way).
- **Repo → About (gear icon)**: description + topics were set at creation
  (`android`, `cloudflare-workers`, `food-delivery`, `kotlin`) — edit anytime.
- **Visibility**: created **private**. Settings → General → Danger Zone can switch it
  public later (the MIT `LICENSE` is already in the repo if you open-source it).

---

## 7. Day-to-day workflow after setup

```bash
git checkout -b feat/my-change
# ...work locally (apps/api: npm run dev · dashboard: npm run dev · Android Studio)...
git push -u origin feat/my-change   # open PR on GitHub -> checks run automatically
# merge PR to main ->
#   API  -> migrations + deploy to staging Worker
#   Web  -> Pages deploy (landing / dashboard)
#   Android -> fresh debug APK artifacts on the Actions run
```

- **Promote an admin:** sign up that email once via the app/API, then
  `npx wrangler d1 execute foodbuzz-db-staging --remote --env staging --command="UPDATE users SET role='admin' WHERE email='you@example.com'"`
- **Rotate secrets:** Cloudflare dashboard → API Tokens (token) /
  `wrangler secret put` (values), then update the matching GitHub secrets.
- **First-run failures checklist:** red deploy jobs almost always mean (in order):
  missing environment secrets → token permissions → Pages project name mismatch →
  `database_id` placeholders still zero in `wrangler.toml` → `VITE_API_BASE_URL` unset.
