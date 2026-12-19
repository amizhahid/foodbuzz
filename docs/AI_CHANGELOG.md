# FoodBuzz AI Changelog

> **Purpose:** Chronological record of verified commits and agent-attributed work on `design/full-foodbuzz-reference-ui`.  
> **Note:** Entries below are seeded from verified `git log` history. Where agent attribution was not recorded in the commit metadata, it is marked as historical/unattributed rather than guessed.

---

## Verified Recent Commits (`design/full-foodbuzz-reference-ui`)

| Date | Commit | Summary | Attribution | Verification Status |
|---|---|---|---|---|
| 2026-12-18 | `a8b9c55` (+ docs commit) | AI1 remediation round 2 on `orch/ai1-full-remediation`: P2 wallet reservation/single-active subscription guards (`0030`, `0032`), P3 delivery-time loyalty intents + fair keyset/CAS recovery (`0031`), P4 settlement gross external/refunds/Wallet separation + error propagation, P5 vendor-thread reply metadata/Android selector + lifecycle gates, L1 effective busy-ETA/cache TTL, L2/L5 partner/grocery transition gates, L8 rider parent detail polling | **AI1** | Verified locally: API **16 files / 148 tests PASS** + typecheck PASS; dashboard build PASS; Android compile + JVM unit tests **100/100 each flavor**; disposable SQLite fresh/upgrade chains PASS. No deploy, remote migration, merge, or APK build; AI2 review requested |
| 2026-12-18 | `c4f47cd` | AI2 remediation branch `orch/remediation-items2-8` reviewed by AI1: P1 migration 0028 approved; P2–P5 rejected with actionable findings | **AI1 review / AI2 implementation** | Review only; no deploy/migration/merge/APK |
| 2026-12-16 | *(pending)* | Add GitHub coordination docs (`docs/AI_*.md`) per `COORD-001` | **AI3** | Verified doc-only change |
| 2026-12-16 | `771f329` | Phase 11: Order synchronization performance improvements (lifecycle-aware 10s polling, single-flight gate, immediate local transition application) | **AI2** (per owner assignment) | Committed & pushed; independent review pending |
| 2026-12-16 | `a387101` | Checkout UX hardening: synchronous submission guard, back-nav protection, ambiguous `cart_empty` guidance (`staging-test19-checkout-guard`, `staging-test20-checkout-guard`) | Historical (pre-AI3) | Commit & tags verified in git; PR #16 reports 80/80→88/88 Android tests + Test 20 prerelease APKs |
| 2026-12-16 | `deab678` | Allow assigned-rider preparation before restaurant acceptance (shared prep either order) | Historical (pre-AI3) | Commit verified in git; commit message reports `rider_first_prep_e2e.py` + Vitest 47/47 + Android 72/72 |
| 2026-12-16 | `df8d55f` | Fix `GET /orders/:id/track` 500 on staging: declare Durable Objects per environment in `wrangler.toml` | Historical (pre-AI3) | Commit verified in git; commit message reports `test/track_e2e.py` 30 checks pass |
| 2026-12-16 | `39c9fc8` | Current/Next parity audit + alignment: one feature set, two environments | Historical (pre-AI3) | Commit verified in git; commit message reports 72/72 Android tests both flavors |
| 2026-12-16 | `ac39a9f` | Idempotent cart adds: `Idempotency-Key` replay protection + migration `0026_cart_add_idempotency.sql` | Historical (pre-AI3) | Commit verified in git; commit message reports `cart_concurrency_e2e` pass |
| 2026-12-16 | `b668408` | Cart integrity: atomic merges, navigation-proof sync ownership, no lost adds | Historical (pre-AI3) | Commit verified in git |
| 2026-12-16 | `072df39` | Fix online riders receiving no offers: placement matching gate + GPS freshness recovery | Historical (pre-AI3) | Commit verified in git |
| 2026-12-15 | `ae6376d` | Single prepaid refunds: derived refund-due obligation credited to wallet on admin confirmation | Historical (pre-AI3) | Commit verified in git |
| 2026-12-15 | `a5915e7` | FoodBuzz Wallet: derived-balance ledger, refund credits, wallet checkout, admin adjustments (`staging-test-wallet`) | Historical (pre-AI3) | Commit verified in git |
| 2026-12-15 | `811d12c` | Shared processing: parallel assignment at placement + rider preparation actions + atomic transitions | Historical (pre-AI3) | Commit verified in git |
| 2026-12-15 | `89c0c25` | Enforce partner delivery authorization: platform orders cap partners at `ready` | Historical (pre-AI3) | Commit verified in git |
