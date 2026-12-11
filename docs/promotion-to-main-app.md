# Promoting FoodBuzz Next into `com.foodbuzz` — Readiness Audit & Migration Plan

Status: **NOT READY — blockers below. No promotion performed.**
Date: 2026-12-11 · Evidence gathered live from repo, staging, and release assets.

## Executive summary

The Next implementation (remote config, Phase 7 rendering, reviews, discovery,
merchandising) is functionally mature on staging. Promotion to the main
`com.foodbuzz` identity is blocked primarily by **signing** and **production
backend state**, not by app code:

1. **No production signing key exists in the repo or CI.** `build.gradle.kts`
   defines no `signingConfigs`; the `release` build type has minify only.
   Every staged APK (Current and Next) is signed with the shared Android
   **debug** certificate (SHA-256
   `4e7f33a06f2d78857d0ae3e728dce8656574131dc4aa31eacf5c0be0a77476e0`).
   Publishing a production `com.foodbuzz` signed with that debug key is
   prohibited (and would strand any real production installs signed with the
   original key, if one exists outside this repo’s history).
2. **Production backend is not deployed.** `foodbuzz-api.amiz.workers.dev`
   returns 404 (no such Worker). The production D1 (`foodbuzz-db`) exists in
   Cloudflare config but has **no migrations applied** in this project’s
   history. Staging (`foodbuzz-api-staging`, `foodbuzz-db-staging`) is healthy
   through migration 0013.
3. **Firebase is not configured.** Code reads BuildConfig placeholders and
   no-ops safely; there is no `google-services.json`. Notifications cannot be
   claimed working until a Firebase project is wired and device-tested.
4. **No device/emulator verification capability** exists in the dev sandbox
   (no `/dev/kvm`). On-device upgrade/retention tests are still outstanding.

## 1. Single source of truth (target end state)

- One app: `com.foodbuzz`; one flavor/target; one release process; one
  documented environment strategy (local → staging → production).
- Today: two flavors (`standard` = `com.foodbuzz` v18 unchanged behaviour,
  `next` = `com.foodbuzz.next` v7 staging-pinned, `IS_NEXT`-gated branches).
- Promotion mechanics (when approved): make the Next codebase the standard
  flavor’s implementation — i.e. remove the `next` flavor, retarget
  `standard` to the Next feature set (remote config always on, staging pin
  replaced by CI-provided `API_BASE_URL` per environment), delete `IS_NEXT`
  gates in favour of the already-remote feature flags, keep git history
  (normal commits, no rewrite). The separate Next application is then
  retired by simply no longer publishing it; installs of `com.foodbuzz.next`
  remain but receive no further builds (communicate + remote-config
  announcement through v7 before retiring).

## 2. Signing & identity protection

- Current state: **no release signing configured anywhere** (gradle or CI:
  `android.yml` runs `assembleDebug` only). No keystore material in repo
  (verified) — correct hygiene, but the original production key (if a real
  `com.foodbuzz` production build was ever distributed) is **not located**.
- Required before promotion:
  1. Locate/backup the original production signing key with the owner;
     if it truly never existed (all distributed builds are debug-signed
     staging builds), record that decision explicitly — then a fresh
     production key may be created, stored **only** in protected CI secrets
     (GitHub Actions secrets / Play App Signing), never committed.
  2. Document certificate fingerprints (debug fingerprint above is public;
     record the production fingerprint here once established).
  3. Add `signingConfig` fed from CI secrets (env/gradle properties from
     secrets), separate debug vs production keys, fail closed if absent.
  4. Verify upgrade compatibility with `apksigner` on the exact production
     artifact before any device rollout.
- Never publish production signed with the debug certificate.

## 3. Backend & database compatibility

- Migrations 0001–0013 (additive; latest 0013 remote config). Staging:
  all applied ✅. Production: Worker undeployed, D1 migrations not applied
  (unverified from sandbox — no Cloudflare token available locally; verify
  via an approved admin path before promotion).
- Promotion plan (each step explicitly approved, staging-only until then):
  1. Snapshot/backup production D1 (export) and verify integrity.
  2. Apply 0001→0013 to production in order via the provision mechanism
     (extend the workflow with a production job only under explicit
     approval; never reset data).
  3. Audit seeded/demo rows vs real records (customers/restaurants/riders/
     admins), role assignments, FKs/indexes (schema is constrained in DDL;
     verify `PRAGMA foreign_key_check` on both DBs post-migration).
  4. Rollback/forward-recovery: additive migrations only; documented
     recovery runbook exists for 0011 (`docs/migration-0011-recovery.md`);
     rehearse a disposable-copy restore before production.
- Authoritative pricing/authorization stays server-side (see §7/§8).

## 4. API versioning & backward compatibility

- Current: unversioned paths under `/v1/*`; additive response fields;
  Android parsers tolerate missing/unknown fields (`optStr` null-safe,
  unknown remote-config keys ignored).
- Gaps to close: no published API contract doc; no schema validation on
  responses (client-side tolerant parsing exists); timeouts 15s/30s exist;
  retry only for auth refresh — add bounded GET retry with backoff for
  discovery/config reads. Order placement already sends `Idempotency-Key`
  (server dedupes) ✅; payment verification is manual (bKash/Nagad TrxID)
  until merchant APIs exist — keep duplicate-claim guards.

## 5. Remote configuration reliability (production readiness)

Implemented & live on staging: ETag/conditional requests (304), versioned
draft→publish→rollback with audit, strict whitelist validation,
environment-keyed configs, last-known-good persistence, bundled safe
defaults, minimum-app-version gate, 30s refresh throttle + foreground
refresh. A bad config cannot break core navigation: invalid payloads are
rejected keeping last-good; features default on; auth/cart/orders never
depend on remote config. Remaining: promote the config to production only
via the production deploy approval; keep staging/production rows separate
(never copy staging data config to production blindly).

## 6. Remote design system

Validated tokens only (colors, typography, spacing, radius), supported card
variants/layouts, section arrangements, promo/collection banners, empty
states — all data-only JSON, no executable styling. Schema is additive:
older apps ignore unknown fields (proven by v5/v6 clients on Phase-7
configs). New tokens that need new rendering branches still require an
approved native build — by design.

## 7. Security & privacy audit (findings)

- Auth: email OTP + password (PBKDF2), access/refresh rotation; OTP/login
  throttling (429) ✅. **General API rate limiting absent** — add before
  production exposure.
- Authorization enforced server-side everywhere (partner ownership derived
  from session, admin role checks, rider scoping); feature flags are UX
  gates only ✅.
- Uploads: type whitelist (jpeg/png/webp) + 1MB cap in shared store ✅;
  extend with dimension/bomb guards before scale.
- Image URLs: config accepts only https/http or `/v1/partner/images/` ✅.
- Secrets: none in repo (scanned); Firebase via BuildConfig placeholders;
  Cloudflare/Brevo secrets only in GitHub-hosted CI ✅. Tokens persist in
  SharedPreferences (upgrade to EncryptedSharedPreferences pre-production).
- Logs: no tokens/passwords logged by design; add diagnostic mode per §11
  with explicit redaction.

## 8. Payments & order integrity

Server recomputes all prices (integer poisha), promo validity/redemption
ledger with caps, minimum-order and delivery-mode rules server-side,
idempotent order creation, manual payment-claim verification by admins.
Client totals never trusted ✅. Pre-production tests still needed on a
device with the real checkout path (local suites cover pricing rules:
`apps/api/test/pricing.test.ts` 10 tests ✅).

## 9. Image & media

Purposes are distinct in schema/API: `image_url` (primary), `logo_url`,
`cover_url`, menu images (D1 BLOB store, immutable cache headers), gallery
via menu/branding stores, promo banners. Logo is never substituted for
primary/cover in Next cards (primary-only with branded fallback) ✅.
Gaps: no generated variants/resizing (serve originals; add thumb variants
for mobile bandwidth), broken-URL fallback is client placeholder only,
cache-busting via `?v=` on banners exists ✅.

## 10. Performance & reliability

Discovery is a single edge-cached payload (60s) with slim cards; explore is
paginated; Coil lazy-loads/caches images; config fetch is throttled and
conditional. Gaps: no HTTP disk cache for API GETs (short-TTL edge cache
mitigates), no skeleton screens on discovery (spinner only), retry UX for
discovery exists only as branch candidate (not in v7). Test on throttled
networks before promotion sign-off.

## 11. Monitoring & diagnostics

Today: Worker logs + health endpoints; no crash reporting, no config-failure
metrics, no slow-request tracking. Before production: add privacy-safe
diagnostics (error codes, config version/ETag-staleness, image load
failures — never tokens/PII/payment secrets), a developer diagnostics
surface (Next-only debug screen is acceptable pre-retirement), and alerting
on 5xx / failed publishes / payment-verification backlog.

## 12. Automated QA

In repo: API vitest (16 tests ✅: pricing + utils). Everything else lives in
ad-hoc local suites (not yet in CI). Required: promote the local suite
collection (auth, menu/coupons, discovery/collections/categories, reviews,
remote config, profile) into repo CI scripts; add Android unit/UI tests;
keep Paparazzi renders for design-token changes. Never claim device
verification from unit tests alone.

## 13. Backup & disaster recovery

Release assets preserved on GitHub (Current v18 + Next v6/v7 in releases) ✅;
git history intact ✅. Missing: documented + rehearsed production DB backup/
restore (see §3), signing-key backup (§2), known-good production build
(once a production-signed build exists). A backup counts only after a
restore test.

## 14. Release & deployment strategy

Promotion sequence (each externally gated):
1. Implement on branch → 2. automated tests → 3. approved staging deploy →
4. real-device staging tests (upgrade, offline, config, checkout) →
5. production approval → 6. production backend (migrations + Worker) →
7. health/smoke verification → 8. monitor → 9. preserve known-good release.
Staging config must never be copied to production by accident (env-keyed
rows + separate D1/Worker names mitigate). No APK for remotely supported
changes — standing rule.

## 15. Feature flags & rollout

Remote flags exist for UX features; rollout = publish to staging env,
verify, then publish production env (separate rows), with instant remote
disable via republish/rollback. Flags never gate authorization-sensitive
operations (backend checks remain) ✅.

## 16. Accessibility & localization

Current: English UI, `Tk` formatting via poisha conversion, Asia/Dhaka
collection scheduling ✅, touch targets generally ≥44dp in new chrome.
Gaps: no Bangla strings/locale, no font-scale/contrast audit, screen-reader
labels partial. Required before wide release: Bangla locale pass, text-
scaling test at 1.3×, contrast check on brand tokens, TalkBack smoke pass.

## 17. Documentation

Exists: `docs/remote-config-architecture.md`, `docs/BRAND_SYSTEM.md`,
`docs/FREE_ACCOUNTS.md`, `docs/GITHUB_SETUP.md`,
`docs/migration-0011-recovery.md`, this file, repo `AGENTS.md` (added with
this audit). Still missing: published API contract, environment/ops runbook,
signing/release instructions (blocked on §2), production recovery procedure.

## 18. Permanent development rule (effective at promotion)

Main app `com.foodbuzz`; Next implementation is the source of truth;
separate Next app retired; remote-first mandatory — ordinary UI/content/
design changes ship via config/data with no APK; new native capabilities
require explicit approval; production deployment requires explicit
authorization.

## 19. Acceptance gate (honest status)

- [ ] Correct package ID — ⏳ code ready, retargeting not performed
- [ ] Correct signing certificate — ⛔ production key not located/established
- [ ] Existing Current installation upgrades — ⛔ unverified (no prod-signed build; no device)
- [ ] Login/authentication — ✅ staging + local suites
- [ ] Existing user data preserved — ⏳ backend data unaffected by flavor change; device retention unverified
- [ ] Firebase/notifications — ❌ not configured
- [ ] Correct backend environment — ✅ staging; production undeployed
- [ ] Database compatibility — ⏳ staging ✅ 0001–0013; production unverified
- [ ] Customer workflows — ✅ local/staging suites (device pending)
- [ ] Restaurant workflows — ✅ local/staging suites (device pending)
- [ ] Rider workflows — ✅ local/staging suites (device pending)
- [ ] Admin workflows — ✅ incl. OTP-verified staging smokes
- [ ] Payment/order workflows — ✅ server-authoritative; live rails future
- [ ] Remote configuration — ✅ live on staging (v6), ETag/LKG/rollback proven
- [ ] Offline fallback — ✅ code-verified; device pending
- [ ] Rollback procedure documented — ✅ this file + 0011 recovery doc (restore rehearsal pending)
- [ ] Next retirement — ⛔ pending signing decision + approval

**Gate verdict: do not promote yet.** Unblock in order: (1) locate or
establish production signing with owner-recorded fingerprints, (2) rehearse
production DB backup + migrations 0001–0013 on a copy, (3) configure
Firebase, (4) move QA suites into CI, (5) device-test upgrade + offline +
checkout on the retargeted build in staging, (6) only then execute §14.
