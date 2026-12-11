# Production Signing Identity Recovery Audit — FoodBuzz (`com.foodbuzz`)

Date: 2026-12-11 · Mode: read-only. No keys were generated, no Gradle signing
configuration was changed, no APK was built or published, production untouched.

## Verdict

**No original production signing key participated in any available FoodBuzz
build.** Every historical APK inspectable — 21 local artifacts spanning
2026-12-09 → 2026-12-11 plus the earliest GitHub release asset downloaded
and verified for this audit — is signed with one and the same certificate:
the Android **debug** certificate generated on this development sandbox
(`~/.android/debug.keystore`, created 2026-12-09 19:41 UTC).

- The original production key was **not found** in the repository, CI
  configuration, CI secret names, git history, development-machine
  configuration, or any distributed artifact.
- Compatibility: there is currently **no production-signed identity to be
  compatible with**. Existing installs (staging test devices) all carry the
  debug certificate; a future production-signed `com.foodbuzz` will not
  upgrade over them (fresh install required) unless — prohibited — it were
  signed with the debug key.
- Control: nobody controls a production key today. The only signing
  identity in existence for this project is the sandbox debug key, which
  Android tooling generated automatically.

## Known certificate fingerprints

| Certificate | SHA-256 | SHA-1 / DN | Where seen |
|---|---|---|---|
| Android debug (only cert found) | `4e7f33a06f2d78857d0ae3e728dce8656574131dc4aa31eacf5c0be0a77476e0` | DN `C=US, O=Android, CN=Android Debug`; valid 2026-12-09 → 2056 | **All** APKs below; matches this machine’s `~/.android/debug.keystore` (verified via keytool fingerprint) |
| Production release | — none found — | — | No artifact, config, or secret reference exists |

Artifacts fingerprinted (package → versions → all cert `4e7f33a0…`):
`com.foodbuzz` v1 (0.1.0) through v18 (0.9.0, current staged Current),
`com.foodbuzz.next` v6 (0.6.0-next) and v7 (0.7.0-next), legacy
`com.foodbuzz.customer/.rider/.restaurant/.admin` v1 (Phase-3 era,
including the downloaded `android-phase3-2026-12-09` release asset
`app-admin-debug.apk`). 21/21 local APKs + 1/1 downloaded release assets:
single certificate, no exceptions.

## Evidence sources inspected

1. **CI workflows** (`.github/workflows/*.yml`): zero signing references
   (no `keystore`, `signing`, `key_alias`, passwords). `android.yml` runs
   only `:app:assembleDebug`. Secret *names* referenced: Cloudflare (2),
   Brevo (3), JWT_SECRET (worker-side, not a repo secret), bKash/Nagad
   numbers (2). `gh secret list` confirms exactly those six repo secrets —
   no signing-related secret exists in GitHub.
2. **Repository configuration**: `build.gradle.kts` has a `release`
   build type (minify on) but **no `signingConfigs` block**; no
   `keystore.properties`; `local.properties` contains only `sdk.dir`;
   no signing-related environment variables on this machine.
3. **Git history** (all refs): `signingConfig` appears only in a 2026-12-11
   documentation commit; **no `.jks/.keystore/.p12/.pk8` file was ever
   committed**; no signing references in docs before this audit series.
4. **Development machine**: filesystem search of home + workspace found
   exactly one keystore — `~/.android/debug.keystore` (auto-generated debug
   identity, fingerprint above). No other keystores, no gradle signing
   properties.
5. **Release history**: 10 GitHub releases (2026-12-09 → 2026-12-11), all
   staging/debug builds; earliest asset fingerprinted for this audit
   matches the debug cert. Tags preserved for every release.
6. **APK metadata sweep**: `aapt` package/version + `apksigner` certificate
   for every local historical APK (table above).

## Verified findings vs assumptions

Verified (direct evidence):
- All available artifacts share the single debug certificate; it is the
  sandbox-generated debug key created 2026-12-09.
- No production signing config, secret, keystore, or certificate exists in
  any source searched.
- Therefore no production-signed `com.foodbuzz` build has ever been
  produced from this repository/CI/machine history.

Assumptions / not inspected (cannot be verified from here):
- The owner’s personal machines, password manager, email/cloud backups, or
  a Google Play Console account were **not** accessible. A production
  keystore or Play App Signing enrollment could exist there — but it has
  signed none of the artifacts above, so it is not the identity of any
  existing install.
- Whether a Play Store listing for `com.foodbuzz` exists at all is unknown
  from repository evidence. **Confirm with the owner / Play Console before
  acting** — this determines whether option A or B below applies.
- The sandbox debug keystore itself is ephemeral: if this machine is
  destroyed, even staging signing identity is lost (future staging APKs
  would not upgrade current test installs).

## Recovery options (owner decision required — none executed)

**Option A — Establish a fresh production key (recommended IF no Play
release exists).** Generate a production keystore offline, store it only
in protected CI secrets (keystore + passwords as secrets, never in git),
add a `signingConfig` fed from CI secrets, record the fingerprint here,
and publish. Cost: existing debug-signed test installs must uninstall once
(acceptable — they are staging test devices only). This is the clean path
if the assumption above (no Play release) holds.

**Option B — Recover an external original key (only if a Play/production
line exists outside this evidence).** Search owner devices/backups and
Play Console → App integrity (including Play App Signing enrollment,
where Google holds the final key and a local upload key may suffice).
Without the key or Play enrollment, the identity is unrecoverable and
Option A becomes a forced new-identity launch (users reinstall).

**Option C — Status quo for staging.** Keep debug signing for staging
builds only; back up the debug keystore securely **now** so staging
upgrade continuity survives sandbox loss. Production signing deferred
until launch readiness (see `docs/promotion-to-main-app.md` gate #2).

## Risks

- **Debug-key ephemerality:** sandbox loss = lost staging signing identity;
  mitigate by backing up `debug.keystore` to the owner’s secure storage.
- **False production launch:** publishing `com.foodbuzz` signed with the
  debug cert (the only key that exists today) would strand users later and
  must not happen — enforced by the gate in the promotion audit.
- **Phantom key chase:** spending effort searching for a production key
  that (per all evidence) never signed anything delays launch; confirm the
  Play-existence question first (one owner check).
- **Secret handling during recovery:** keystore creation/transit must stay
  out of git, chat, and logs; CI secret names only in docs (as here).

## Recommended next steps (awaiting approval)

1. Owner confirms: does a Play Console listing / production-signed build
   exist anywhere outside this repository? (decides A vs B)
2. Back up the debug keystore to owner-secure storage (staging continuity).
3. Decide A or B; if A, generate the production keystore **offline** and
   load it into CI secrets, then wire `signingConfig` in a dedicated,
   approved change with fingerprint recorded in this document.
4. Verify with `apksigner` on a locally built release (when a build is
   approved) before any device rollout.

Stop point reached: audit only — no key generated, no config changed,
no build, no publish, production untouched.
