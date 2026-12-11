# FoodBuzz — permanent agent rules (read first, every task)

> **⛔ START HERE — MANDATORY BEFORE ANY WORK:** Every AI coding session must
> read **both** root files completely before doing anything else:
> 1) this `AGENTS.md` and 2) `FOODBUZZ_AI_DEVELOPMENT_GUIDE.md`.
> Then check Git branch + working tree and inspect project state.
> **Precedence:** the no-APK rule below and the production-safety rules are
> the highest priority. If any later task, document, or instruction appears
> to conflict with them, they win — stop and ask. Never weaken them without
> explicit owner authorization.

Monorepo: `apps/android` (unified app), `apps/api` (Cloudflare Worker + D1),
`apps/web-dashboard` (React admin/partner), `apps/web` (landing/tracking).
Branch: `design/full-foodbuzz-reference-ui` → PR #16 (never merge/close
without explicit instruction). Deep dive: `FOODBUZZ_AI_DEVELOPMENT_GUIDE.md`.
Architecture: `docs/remote-config-architecture.md`,
`docs/promotion-to-main-app.md`, `docs/production-signing-identity-audit.md`,
`docs/production-signing-setup.md`.

## ⛔ ABSOLUTE RULE: NO NEW APK WITHOUT EXPLICIT PERMISSION

**Highest-priority project rule.** Never build, assemble, sign, publish,
upload, distribute, or generate any APK/AAB unless the owner explicitly
authorizes it. This applies to *every* task — UI, bug fixes, screens,
navigation, images, branding, API/backend, dependencies, refactoring, and
even new remote-config features. A task request alone is **not** permission
to build an APK.

Authorization phrase (from the owner): **“I AUTHORIZE A NEW FOODBUZZ APK BUILD.”**
Until that exact authorization is given, the restriction is active.
Prohibited without it: `assembleDebug`, `assembleRelease`,
`assembleNextDebug`, `assembleNextRelease`, `bundleRelease`, and any
equivalent or indirectly packaging artifact-generating command.

If a change genuinely requires a new APK: **stop before any APK-producing
command**, explain exactly why remote delivery is impossible, name the
native Android components that must change, describe impact/alternatives,
and wait for approval. Never silently build.

## Mandatory startup procedure (every task/session)

1. Read this `AGENTS.md`.
2. Read `FOODBUZZ_AI_DEVELOPMENT_GUIDE.md`.
3. Check current Git branch and working tree.
4. Inspect current project state before changing anything.
5. Follow these files even if a later task appears to suggest building an
   APK. If anything here is missing/incomplete/contradictory, repair the
   docs before normal development. Never weaken the no-APK rule without
   explicit owner authorization.

## Project identity (do not confuse name vs package)

- **Main working app: FoodBuzz Next codebase, presented as “FoodBuzz”.**
  Package ID **`com.foodbuzz.next`** (unchanged), baseline **v8 / 0.8.0-next**,
  launcher name “FoodBuzz”, burgundy icon, staging debug signing
  (`4e7f33a0…76e0`), staging backend. Staging release:
  `foodbuzz-next-remote-ui-staging`.
- Do not create a new app/flavor/package. Do not revert to the old Current
  behavior. Keep original `com.foodbuzz` app, data, history and release
  assets safe until an explicitly approved migration/retirement.
- Visible name ≠ package ID. Promotion to `com.foodbuzz` is a separate,
  gated migration (`docs/promotion-to-main-app.md`) — not done by renaming.

## Remote-first (default delivery = remote, not APK)

Improve the installed app through the existing remote configuration
(`/v1/config`: ETag + conditional requests/304, last-known-good, offline
fallback, strict schema validation, safe defaults, version tracking,
draft→publish workflow, rollback, audit history, environment separation,
startup + foreground refresh with throttling, backward compatibility),
existing APIs,
backend services and dashboard-managed content. Remote-compatible scope:
homepage sections/content/order/titles, promos & announcements, restaurant
images/logos/covers, categories & collections, food/product content,
design tokens/colors/typography, supported card/layout variants, remote
branding text, feature visibility, existing navigation destinations,
discovery/merchandising. Never build a parallel remote system; never
publish config that assumes native capability the installed v8 lacks.
Invalid remote config must never crash the app; no executable code or
arbitrary scripts via config — validated data/tokens/components only.

## Stable v8 client & safe remote releases (permanent)

- **v8 is the stable installed client and baseline.** Do not require
  reinstalls for ordinary UI, content, branding, or supported feature
  updates. Maintain backward compatibility with the installed v8 renderer
  at all times.
- **Remote compatibility first:** before implementing any feature, determine
  whether it can work through existing APIs, remote configuration, or
  supported components. Prefer remote delivery wherever technically possible.
- **Last-known-good (LKG) is mandatory:** retain the last valid config;
  reject invalid configs safely; fall back to LKG on refresh failure;
  keep working offline from cache; never replace a working config with an
  invalid one.
- **Safe publishing procedure (every remote release):** 1) validate the
  complete config against the schema → 2) check installed-v8 compatibility →
  3) test important screens/component rendering → 4) verify fallback
  behavior → 5) preserve the previous working version → 6) publish to
  staging first → 7) verify through the installed application →
  8) keep rollback available.
- **Rollback without reinstalling:** if a remote update causes a problem,
  roll back to the previous known-good configuration, verify the installed
  app recovers, and investigate the failed config. Do **not** build another
  APK as a first response.
- **Release philosophy:** FoodBuzz evolves through safe remote updates while
  the installed client stays stable. A new APK is an exception reserved for
  genuinely necessary native changes — and the owner must explicitly
  authorize **every** APK build.

## Environment & production safety

- Staging is the normal environment. **Never** deploy to production, apply
  production migrations, modify production credentials, delete production
  records, change production signing, publish production releases/config,
  change package identity, or retire the original app without explicit
  approval. Never copy staging config to production accidentally.
- $0 infrastructure (Cloudflare Free tier only; no billing methods).
  Money = integer poisha in DB/API; server always recomputes prices.
  Payments: bKash/Nagad (manual TrxID verification) or COD only.
- Secrets never in git/APKs/logs/chat — refer by name only. Never print
  tokens/passwords/keys. Production signing must never use the debug cert
  (see `docs/production-signing-setup.md`; owner generates the production
  keystore interactively — agents never handle its passwords/material).
- Migrations are additive (`apps/api/migrations/NNNN_*.sql`); before any
  migration inspect schema, check ordering + backward compatibility,
  identify data-loss risks, test on staging, document rollback/recovery,
  never reset data to force schema match. Never edit applied migrations.

## Workflow (every task)

**Inspect** (both instruction files + relevant source/APIs/DB + branch/tree
+ remote-deliverability) → **Plan** (behavior, files, backend/dashboard/DB
needs, v8 support, smallest safe implementation) → **Implement** (reuse
existing components; preserve APIs/business logic; server-authoritative
pricing/auth; flags are UX gates, never authorization) → **Test without
building an APK** (API tests/tsc, dashboard build, contract/schema tests,
Android source-level compile checks only — no assemble/bundle tasks;
beware tasks that indirectly trigger packaging — they count as APK builds) →
**Deliver** (staging backend/config/dashboard changes only as authorized;
verify API + config versions + v8 reception) → **Report** in the §12
format of the guide, honestly distinguishing implemented / committed /
deployed / published / device-verified / not verified.

## Development priorities (in order)

1. Stability (crashes, API failures, error/retry, login/session, cart/order/
   payment consistency) → 2. Remote management (homepage/promos/
   announcements/merchandising, validation/rollback, offline) → 3. UX
   (loading/empty/error states, navigation, image loading/caching,
   accessibility) → 4. Business functionality (customer/restaurant/rider/
   admin workflows; server-authoritative pricing; idempotency; no duplicated
   promo/cart math) → 5. Performance/maintainability. Inspect first and
   never duplicate working features.

## Git & releases

Small reviewable commits, descriptive messages, clean tree at completion,
push the development branch, comment on PR #16. Preserve v7/v8 and rollback
release assets; **never overwrite/delete existing release assets**, never
merge PRs or create tags/flavors without authorization.

## Final report (mandatory shape)

Task completed: Yes/Partial/No · APK built: NO · APK published: NO ·
Package ID changed: NO · Production deployed: NO (unless explicitly
authorized) · Staging changes: list · Remote delivery: Yes/No/Partial ·
Installed v8 compatibility: Verified/Not verified · Tests executed: actual
results · Git commit: hash · Remaining limitations: list. Never hide
failures; never claim device verification without a real device run.
