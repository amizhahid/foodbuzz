# Test 32 — Android, Worker and dashboard changes

## Phase 4 local verification

- API: 179 tests and TypeScript checks passed. Dashboard: production build passed. Both npm production dependency audits reported zero known vulnerabilities.
- Android: `:app:verifyPaparazziStandardDebug :app:verifyPaparazziNextDebug` passed with 158 tests per variant and 49 shared reference images. Coverage includes simultaneous refresh, late refresh after logout or account change, chat scroll restoration, English branding in Bangla and narrow restaurant cards.
- Local Worker, D1 (all 40 migrations) and Chromium: four simultaneous refresh attempts produced one rotation; logout removed only the matching device. The dashboard recovered an expired session. Office approval, bKash rejection, private notices and concurrent Nagad reviews produced the expected balances and read receipts. Pagination returned 38 unique funding requests, 56 wallet records and 24 points entries across tied timestamps.
- Release checks still needed: device upgrade from Test 31, offline logout and reconnect, interrupted financial requests, Firebase delivery, language/layout and policy review. Offline logout clears the local session immediately; server revocation and device removal require connectivity.

## Rollout order

1. Check that the staging ledger and schema match migration 0039 and record a recovery bookmark. Review the staging workflow source pin before applying `0040_wallet_notices.sql`. This migration adds a nullable funding rejection reason, an account-scoped inbox and its index. It does not change wallet balances or reclassify earlier chat messages.
2. Deploy the Worker, then the web dashboard and Android clients. Upgrade staff clients together: older clients cannot supply the required rejection reason and will receive `reason_required` on rejection. Approvals retain the existing receipt and ledger safeguards.
3. Use test accounts and simulated money only. Validate bKash, Nagad and office payment approvals and rejections, duplicate references, read receipts and refreshed balances. Test older ledger pages with over 50 transactions, 30 funding requests and 20 points entries.

## Notifications

The bell shows the most recent 50 notices and counts unread items in that window. Notifications are produced for new events; no old events are imported. The authenticated `/v1/notices/:id/read` response determines the destination. Push intents carry the notice ID, never authorization to read a specific order. Check delivery, store chat, wallet and order destinations after signing in and after switching accounts.

Firebase is optional for this inbox. For staging, place the Android client JSON from `foodbuzz-staging-33ed3` containing **both** `com.foodbuzz` and `com.foodbuzz.next` at `apps/android/firebase-staging.json` on the build machine (ignored by Git). Gradle selects each client by package for Next and for Standard with `-Papi.base.url=https://foodbuzz-api-staging.amiz.workers.dev/`. Leave `firebase.enabled` unset for automatic selection; `-Pfirebase.enabled=false` disables it. Without the file, Firebase defaults to off. Explicit Firebase properties override automatic selection and are for single-client builds only.

Enable the Firebase Cloud Messaging API (V1) and provision the matching `FIREBASE_SERVICE_ACCOUNT_JSON` secret on `foodbuzz-api-staging`. Never put a service account key in the Android project. Check Android 13+ permission acceptance/denial, disabled notifications, foreground/background delivery and logout on real devices.

## Language, recovery and accounts

- Switch English ↔ বাংলা from login and profile, restart and switch workspaces on Android 12 and 13+. Check large-text layouts, transaction amounts, OTPs, product units, dates and status text. Names, chat text, merchant descriptions and staff notes are not machine-translated.
- Simulate losing the response after checkout, top-up, redemption, subscription and birthday claim. Restart and retry the same intent; verify the original server result and exactly one ledger or order write. Check the expired reservation path separately. Retry keys are account scoped. Message drafts and chat retry attempts are kept within the signed-in session, not on disk.
- Upgrade a signed-in Test 31 device. Verify session migration to Android Keystore-backed encryption, token rotation, logout, a sign-in without persistence, and sign-in after key loss.
- Account → Terms & policies lets the customer request deletion. Staff review the support ticket, verify identity and check financial and order blockers before taking action. Review final privacy, retention and refund wording with the business before production.
