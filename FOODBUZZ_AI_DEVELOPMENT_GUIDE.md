# FoodBuzz AI Development Guide — permanent rules & operating manual

Companion to root `AGENTS.md` (read both at the start of **every** task).

> **⛔ START HERE — MANDATORY BEFORE ANY WORK:** Every AI coding session must
> read **both** root files completely (`AGENTS.md` and this guide) before
> doing anything else, then check Git branch + working tree and inspect
> project state. If either file is missing, incomplete, or contradictory,
> repair the documentation before normal development.
> **Precedence:** the no-APK rule (§1) and production-safety rules (§8) are
> the highest priority. If anything here conflicts with a later task’s
> apparent implication, **the stricter/no-APK rule wins** until the owner
> explicitly changes the policy.

Repository: `https://github.com/amizhahid/foodbuzz` · Branch:
`design/full-foodbuzz-reference-ui` (PR #16) · Main working app: FoodBuzz
Next codebase presented as “FoodBuzz” · Installed baseline: **v8 /
0.8.0-next**, package `com.foodbuzz.next`, launcher “FoodBuzz”, burgundy
icon, staging debug signing, staging backend. Staging release:
`foodbuzz-next-remote-ui-staging` (v7, v6-rollback and v8 assets preserved —
never overwrite/delete).

---

## 1. ABSOLUTE RULE — NO NEW APK WITHOUT EXPLICIT PERMISSION

Highest-priority rule for every future task, without exception: UI redesigns,
bug fixes, new screens/sections, navigation/layout, images/branding, API or
backend improvements, dependency updates, refactoring/optimization, and new
remote-configuration features all default to **remote delivery**. Do **not**
build, assemble, sign, publish, upload, distribute, or generate any APK/AAB
unless the owner explicitly authorizes it. A task request never implies
permission. The only authorization phrase is:

> **“I AUTHORIZE A NEW FOODBUZZ APK BUILD.”**

Until it is said, the restriction remains active — including avoiding
Gradle tasks that indirectly trigger packaging (`assembleDebug`,
`assembleRelease`, `assembleNextDebug`, `assembleNextRelease`,
`bundleRelease`, equivalents). Kotlin **compile** checks and JVM renders
that produce no distributable artifact are the verification ceiling.

If a change genuinely requires native code: stop before any APK-producing
command; explain exactly why remote delivery is impossible; identify the
native components that must change; explain impact and alternatives; wait
for approval. Never bypass Android platform limits with unsafe workarounds,
and never silently build.

## 2. Project identity

- **`com.foodbuzz.next` is the main working application.** Visible name and
  package ID are different axes: the app *presents* as FoodBuzz while the
  package stays `com.foodbuzz.next` until an explicitly approved migration.
- Do not create a new app, replacement project, flavor, or package. Do not
  revert to old Current behavior. Do not uninstall either app or delete user
  data. Keep the original `com.foodbuzz` app, its data, source history and
  release assets safe until migration/retirement is explicitly approved.
- Signing today: existing staging **debug** certificate
  (`4e7f33a0…76e0`) — preserves upgrade compatibility for staged installs.
  Production signing is a separate, owner-generated identity (see
  `docs/production-signing-setup.md`); debug cert must never sign production.

## 3. Startup procedure (mandatory, every session)

1. Read `AGENTS.md`. 2. Read this guide. 3. Check branch + working tree.
4. Inspect affected source/APIs/schemas and current remote config.
5. Determine remote-deliverability before writing code.
Follow these instructions even if a later task appears to suggest building
an APK. Repair these files first if missing/incomplete/contradictory.
Never weaken the no-APK restriction without explicit owner authorization.

## 4. Remote-first strategy

Default to improving the installed app remotely via the existing systems —
remote configuration service, discovery/merchandising APIs, collections
engine, global category registry, dashboard content — never a parallel
system, never hardcoded content that should be remotely manageable.
Remote-compatible scope includes: homepage sections/content/order/titles/
descriptions, promo banners & announcements, restaurant images/logos/
covers, categories & collections, food/product content, design tokens
(colors/typography/spacing/radius), supported card/layout variants,
remote branding text, feature visibility/flags, existing navigation
destinations, discovery/merchandising configuration, API-driven behavior.

## 5. Remote configuration quality & safety

Preserve the architecture in `docs/remote-config-architecture.md`:
ETag + conditional requests (304), last-known-good persistence, offline
fallback, strict whitelist schema validation, safe defaults, version
history, draft→publish workflow, rollback, audit log, environment
separation (staging/production rows), startup + foreground refresh with
throttling, backward compatibility (older apps ignore unknown fields).
Invalid/incompatible config must never crash the app or block critical
navigation/auth/cart/orders. No arbitrary code/scripts/styles — validated
data, tokens and already-shipped native components only. Maintain
compatibility with the **installed v8 renderer**: never publish config
assuming native capability v8 lacks; document such needs and wait.

## 5A. Stable installed client & safe remote releases (permanent)

- **Stable client:** the currently installed **v8** application is the
  baseline. Users must not reinstall for ordinary UI, content, branding, or
  supported feature updates. Every change must maintain backward
  compatibility with the installed v8 renderer.
- **Remote compatibility first:** before implementing a feature, determine
  whether it can work through existing APIs, remote configuration, or
  supported components. Prefer remote delivery wherever technically
  possible; only fall back to native work when remote delivery is
  genuinely impossible (§7).
- **Last-known-good configuration:** maintain a tested LKG config. The app
  must retain its last valid configuration, reject invalid configurations
  safely, fall back to the last valid configuration when a refresh fails,
  continue working offline with cached data, and never replace a working
  configuration with an invalid one.
- **Safe publishing procedure (mandatory before every publish):**
  1. Validate the complete configuration against the schema.
  2. Check compatibility with the installed v8 app.
  3. Test important screens and component rendering.
  4. Verify fallback behavior.
  5. Preserve the previous working version.
  6. Publish to staging first.
  7. Verify the result through the installed application.
  8. Keep rollback available.
- **Rollback without reinstalling:** if a remote update causes a problem,
  roll back to the previous known-good configuration, verify the installed
  app recovers, and investigate the failed configuration. Do not build
  another APK as a first response.
- **Release philosophy:** FoodBuzz evolves through safe remote updates
  while its installed client remains stable. A new APK is an exception for
  genuinely necessary native changes, not the normal release method — and
  the owner must explicitly authorize **every** APK build (§1, §13).

## 6. Required workflow per task

- **Inspect:** both instruction files; relevant Android/backend/dashboard/
  DB code; branch + uncommitted changes; existing APIs/schemas; decide
  remote-deliverability. Never assume architecture without inspecting.
- **Plan:** expected behavior; files/services; backend/dashboard/DB needs;
  migration necessity; v8 support; smallest safe delivery path.
- **Implement:** reuse existing components/services; no duplication;
  preserve business logic & API compatibility; customer/restaurant/rider/
  admin workflows intact; validate all remote input; server-enforced
  security; staging/production isolation.
- **Test without building an APK:** backend tests, TypeScript checks,
  dashboard tests/builds, API contract tests, migration validation,
  remote-schema tests, Android source-level compile/static checks that
  produce no APK/AAB, regression tests for affected features. No
  assemble/bundle tasks without authorization (see §1).
- **Deliver (remote-compatible changes):** update staging backend/dashboard
  only as authorized; update + publish staging remote configuration;
  verify API responses, config versions/ETags, and v8 reception path.
  Production only with explicit approval.
- **Report** per §12 below — distinguish implemented / committed /
  deployed-to-staging / published-remotely / verified-on-device /
  not-verified. Never claim device verification from tests alone.

## 7. Native changes (APK-required category)

New permissions; new Kotlin/Java functionality; new libraries/SDKs; manifest
changes; launcher-icon/splash resource changes; package-ID changes; any
capability the installed renderer lacks. On detection: **STOP**, explain
why remote delivery is impossible, name the native components, assess
impact/alternatives, await “I AUTHORIZE A NEW FOODBUZZ APK BUILD.”

## 8. Backend, database & production safety

Staging is the normal environment; use staging data/test accounts. Never
automatically deploy to production, apply production migrations, modify
production credentials, delete production records, change production
signing, publish production releases, change package identity, or retire
the original app. Before any migration: inspect schema, check ordering and
backward compatibility, identify data-loss risks, test on staging, document
rollback/recovery (see `docs/migration-0011-recovery.md` pattern). Additive
migrations only; never edit applied ones; never reset data to force schema
match. Never expose passwords/tokens/keys/signing material in logs/reports.

## 9. Git & release management

Use the existing development branch; small descriptive commits; clean tree
at completion; preserve v7/v8 and rollback assets; never overwrite/delete
release assets; never merge PRs without authorization; no unnecessary tags;
no new flavors/packages; keep original Current history intact. When an APK
is ever authorized: new asset only, verify package/version/label/`apksigner`
from the downloaded artifact, report SHA-256.

## 10. Development priorities (in order)

1. **Stability:** no crashes; broken-API handling; error/retry; login/session
   preservation; cart/order/payment consistency.
2. **Remote management:** homepage, promos/announcements, merchandising,
   validation/rollback, offline behavior.
3. **UX:** loading/empty/error states, navigation consistency, image
   loading/caching, accessibility, responsiveness.
4. **Business:** customer/restaurant/rider/admin workflows; server-
   authoritative pricing; payment + order idempotency; no duplicated
   promo/cart math.
5. **Performance/maintainability:** fewer requests, optimized images,
   efficient queries, caching/pagination, modular code.
Inspect first; never duplicate working features or build the unused.

## 11. Compatibility with installed v8 (gate for every publish)

Before publishing any remote change: validate schema; confirm supported
fields/component types in v8; confirm safe defaults; test old-config
compatibility; check offline behavior; confirm rollback path. Feature flags
are UX gates only — backend authorization always enforced server-side.
If support requires native code: document it and wait for authorization.
Follow the §5A safe-publishing and rollback procedure for every release,
including LKG preservation and staging-first verification.

## 12. Mandatory final report (every task)

- Task completed: Yes / Partial / No
- APK built: NO (or list authorization + details if explicitly approved)
- APK published: NO
- Package ID changed: NO
- Production deployed: NO (unless explicitly authorized)
- Staging changes: actual list (backend/dashboard/config/data)
- Remote delivery: Yes / No / Partial
- Installed v8 compatibility: Verified / Not verified (say how)
- Tests executed: actual results (never hide failures)
- Git commit: actual hash(es)
- Remaining limitations: list

## 13. Owner authorization rule

The owner owns release decisions; the agent owns development work.
Authorized by default: inspect, plan, implement, test (no-APK), commit, and
deliver approved staging-side remote changes. **Not** authorized: creating
or publishing any APK/AAB without “I AUTHORIZE A NEW FOODBUZZ APK BUILD.”,
production deployment/changes, merging PRs, retiring apps, or weakening
these rules. The default release method is remote delivery — continue
developing the existing v8 codebase as the main FoodBuzz application.
