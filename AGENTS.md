# FoodBuzz — repository agent rules

Monorepo: `apps/android` (unified app), `apps/api` (Cloudflare Worker + D1),
`apps/web-dashboard` (React admin/partner), `apps/web` (landing/tracking).
Branch: `design/full-foodbuzz-reference-ui` → PR #16 (do not merge/close
without explicit instruction). Full promotion audit:
`docs/promotion-to-main-app.md`. Remote-config architecture:
`docs/remote-config-architecture.md`.

## Hard rules

- **Remote-first.** Ordinary UI, layout, design-token, content and feature
  changes ship through remote configuration (`/v1/config`, data-only,
  whitelist-validated) or existing merchandising APIs — **no new APK**.
  A new APK requires genuinely new native capability and explicit approval.
- **FoodBuzz Next (`com.foodbuzz.next`, v7) is the staging test baseline.**
  Do not build/stage a new Next APK without explicit approval. Never touch
  FoodBuzz Current (`com.foodbuzz`) assets unless a task says so.
- **Staging only by default.** Production deploys, production D1 migrations
  and production config publishes require explicit authorization. Never
  deploy staging config to production.
- **$0 infrastructure:** Cloudflare Free tier only. No billing methods, no
  paid services. Money is integer poisha in DB/API; server recomputes all
  prices. Payments: bKash/Nagad (manual TrxID verification) or COD only.
- **Secrets never** in git, APKs, logs, or chat. Refer to secrets by name.
  No production-signed build with a debug certificate, ever.
- Preserve existing API contracts, auth, cart/checkout, dispatch and schema
  except additive, explicitly requested features. Migrations are additive
  files (`apps/api/migrations/NNNN_*.sql`); never edit applied ones.
- Approvals, payments and permissions are enforced **server-side** — remote
  feature flags are UX gates, never authorization.

## How to work

- Inspect before changing (architecture docs above). Reuse the existing
  remote-config service, discovery engine, collections and global category
  registry — do not build parallel systems.
- Verify by running: API `npx tsc --noEmit` + local suites, Android Kotlin
  compile (both flavors when shared code changes), dashboard `npm run build`.
  Never claim device verification without a real device/emulator run.
- Builds (when approved): `./gradlew -Papi.base.url=https://foodbuzz-api-staging.amiz.workers.dev/ :app:assembleNextDebug`
  from `apps/android` with `ANDROID_HOME=/data/tmp/opencode/android-sdk`.
  Verify APKs with `aapt`/`apksigner`; publish as **new** release assets —
  never delete/replace previous assets.
- Commit in small layers, push the branch, comment on PR #16.
