# FoodBuzz Known Issues & Risks

> **Rule:** Only record verified issues, documented risks, or explicitly cited historical reports.

---

## 1. Active Coordination & Process Risks

1. **PR #16 Marked `MERGED` While Branch Remains Active (Verified):**
   - `gh pr view 16` shows `state: "MERGED"`, yet `design/full-foodbuzz-reference-ui` remains the active development branch with subsequent commits (`771f329`, etc.). Agents must not assume `main` contains all recent `design/full-foodbuzz-reference-ui` commits without checking `git log`.
2. **Phase 11 (`771f329`) Pending Independent Review (Verified):**
   - `OrderSync.kt` and polling/state-sync changes in `MainActivity.kt`, `OrdersScreen.kt`, `RestaurantMobileScreen.kt`, and `RiderParentDetailScreen.kt` were committed by **AI2** at `771f329` and have not yet been independently reviewed by **AI1** or **AI3**.
3. **Dependabot PR Backlog (Verified):**
   - Open PRs `#17`–`#26` are automated Dependabot dependency bumps; none are merged or approved.

---

## 2. Historical / Unverified Items (From Commit & PR #16 History)

1. **On-Device Verification Pending for Test 20 & Phase 11:**
   - PR #16 notes no Android emulator is available in the sandbox; on-device tap/navigation/checkout-guard behavior (Test 20) and Phase 11 live polling behavior require physical-device verification by the owner.
2. **Minimum App Version Constraint for Remote Config (Verified in `39c9fc8`):**
   - Commit `39c9fc8` notes Remote Config publishers must keep `minimum_app_version <= 18` for `Current` (`com.foodbuzz`) compatibility.
3. **Durable Objects Environment Inheritance Warning (Resolved in `df8d55f`, Watch for Future Bindings):**
   - `apps/api/wrangler.toml` documents that Wrangler named environments (`[env.staging]`, `[env.production]`) do not inherit top-level `durable_objects` or `[[migrations]]`; any new Durable Object bindings must be declared per environment.
