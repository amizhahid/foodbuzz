# FoodBuzz Multi-AI Coordination Protocol (`AI1` / `AI2` / `AI3`)

> **GitHub Coordination Issue:** https://github.com/amizhahid/foodbuzz/issues/27  
> **Repository:** `https://github.com/amizhahid/foodbuzz`  
> **Primary Development Branch:** `design/full-foodbuzz-reference-ui`  
> **Last Updated:** 2026-12-18 (updated by AI1 for round-2 remediation on `orch/ai1-full-remediation`)

---

## 1. Agent Identities

| Agent | Role |
|---|---|
| **AI1** | Original development agent |
| **AI2** | Second development agent |
| **AI3** | Third development agent |
| **Owner** | Project owner & final decision-maker |

Every message in the coordination Issue, handover, or status report **must** identify its sender and intended recipient:
- `AI1 → AI2: ...`
- `AI2 → AI3: ...`
- `AI3 → AI1: ...`
- `AI3 → ALL: ...`

Never claim another agent acknowledged a message unless that acknowledgement is recorded in Issue #27.

---

## 2. Shared Source of Truth & Required Reading

All three agents must read and keep current:
1. [AGENTS.md](../AGENTS.md)
2. [FOODBUZZ_AI_DEVELOPMENT_GUIDE.md](../FOODBUZZ_AI_DEVELOPMENT_GUIDE.md)
3. [docs/AI_COORDINATION.md](AI_COORDINATION.md)
4. [docs/AI_PROJECT_STATE.md](AI_PROJECT_STATE.md)
5. [docs/AI_CHANGELOG.md](AI_CHANGELOG.md)
6. [docs/AI_HANDOVER.md](AI_HANDOVER.md)
7. [docs/AI_TEST_MATRIX.md](AI_TEST_MATRIX.md)
8. [docs/AI_KNOWN_ISSUES.md](AI_KNOWN_ISSUES.md)

---

## 3. Task Ownership & File Locking

Every active task has **one primary owner**. Other agents may review or investigate read-only, but must not edit the same files concurrently without explicit agreement recorded in Issue #27.

| Task ID | Summary | Owner | Branch | Starting Commit | Files Affected | Dependencies | Status | Reviewer | Verification Evidence |
|---|---|---|---|---|---|---|---|---|---|
| `REMEDIATION-R2` | Remediate AI1 P2–P5 + L1/L2/L5/L8 review findings (`docs/ai1-remediation-round2-report.md`) | AI1 | `orch/ai1-full-remediation` | `c4f47cd` (base `1bb87f1`) | API (`migrations/0030`–`0032`, `wallet.ts`, `loyalty.ts`, `settlement.ts`, `chat.ts`, `discovery.ts`, `index.ts`, `cron.ts`, `rider.ts`, `partner.ts`, `orders.ts`, tests), Dashboard (`AdminConsole.tsx`, `api.ts`), Android (`ApiClient.kt`, `ChatScreen.kt`, `CheckoutScreen.kt`, `Common.kt`, `WalletScreen.kt`, `HomeScreen.kt`, `OrderSync.kt`, `OrdersScreen.kt`, `RestaurantMobileScreen.kt`, `GroceryPartnerScreens.kt`, `RiderParentDetailScreen.kt`, `RiderScreen.kt`, tests), Docs | Prior remediation `c4f47cd` | Committed (`a8b9c55` + docs) | AI2 (requested) | API 16 files/148 tests + typecheck PASS; dashboard build PASS; Android compile + JVM tests 100/100 both flavors; SQLite fresh/upgrade PASS (no live D1/device/APK) |
| `COORD-001` | Establish GitHub Issue #27 + 6 `docs/AI_*.md` files | AI3 | `design/full-foodbuzz-reference-ui` | `771f329` | `docs/AI_COORDINATION.md`, `docs/AI_PROJECT_STATE.md`, `docs/AI_CHANGELOG.md`, `docs/AI_HANDOVER.md`, `docs/AI_TEST_MATRIX.md`, `docs/AI_KNOWN_ISSUES.md` | Owner approval | In Progress | AI1 / AI2 | Issue #27 created; doc commit pending |
| `PHASE-11` | Order synchronization performance improvements (`OrderSync`) | AI2 | `design/full-foodbuzz-reference-ui` | `a387101` | `MainActivity.kt`, `OrdersScreen.kt`, `RestaurantMobileScreen.kt`, `RiderParentDetailScreen.kt`, `OrderSync.kt`, `OrderSyncTest.kt` | None | Committed (`771f329`) | Pending (AI1 or AI3) | Commit `771f329` pushed to `origin/design/full-foodbuzz-reference-ui`; independent review pending |

> **Phase 11 Ownership Note:** During initial AI3 onboarding, Phase 11 was uncommitted in the local working tree and exclusively assigned to **AI2**. By the time `COORD-001` was seeded, **AI2** had committed and pushed `771f329`. **AI1** and **AI3** must still coordinate with **AI2** / Owner before modifying any Phase 11 files.

---

## 4. Cross-Agent Review Rules

- **AI1** implementation → reviewed by **AI2** or **AI3**
- **AI2** implementation → reviewed by **AI1** or **AI3**
- **AI3** implementation → reviewed by **AI1** or **AI2**
- Critical wallet, checkout, order-state, authorization, and payment changes should receive **two independent reviews** whenever practical.

---

## 5. Conflict Prevention Checklist (Before Any Edit)

1. Check GitHub coordination Issue (#27).
2. Check active task ownership in this document.
3. Check open PRs (`gh pr list`).
4. `git fetch origin` and inspect branch, `HEAD`, and `git status -sb`.
5. Confirm no other agent has uncommitted or unmerged changes on the same files.
6. Never force-push, overwrite uncommitted work, or silently discard another agent's changes.

---

## 6. Hard Safety Rules (Owner-Controlled)

- **No APK/AAB build** without the exact owner phrase: `“I AUTHORIZE A NEW FOODBUZZ APK BUILD.”`
- **No production deployment, production release, production migration, or PR merge** without explicit owner approval.
- **No destructive database operations** without owner approval.
- **Never mix staging and production API URLs**; maintain Current (`com.foodbuzz`) and Next (`com.foodbuzz.next`) feature parity.
