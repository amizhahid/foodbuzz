# Android admin operations

Both Android flavors share `AdminMobileScreen`. Support & Refunds, Smart Order
Routing, Intervention Settings, Riders and Customers use the authenticated API.
The server reloads the actor and checks their role on every request.

## Database and rollout

`0038_admin_operations.sql` is additive and follows the unchanged 0001–0037
chain. It adds ticket metadata and retry keys, session versions and deletion
markers, dispatch settings and offer rationale, indexes and race guards.
It does not remove or anonymise order, payment, review or identity records.
Existing users and JWTs start at access version zero.

For a separately authorized staging rollout, verify the `APPROVED_SOURCE`
in `.github/workflows/api.yml`. The integration branch pins `f54e16d`:
the workflow requires that commit to be an ancestor of main and its API
tree to match. Squashing or rebasing can invalidate this check; in that
case review and repin the source separately before rollout. Never bypass
the gate. Check the exact ledger through 0037, foreign keys, D1 identity,
Worker bindings and Time Travel recovery bookmark before applying only 0038.
Verify the ledger, schema and foreign keys again. Deploy the Worker and
updated web dashboard together before distributing the new Android client.
Old dashboard updates lacking a ticket or routing revision are rejected.
Do not roll back to a Worker that ignores account access versions or permits
unverified refund completion after these controls have been used. Prefer a
forward fix. Never replay a wallet credit to recover a UI failure.

## Operational semantics

- Open = submitted. Pending = under review or waiting for customer. Resolved =
  resolved or closed. Urgent excludes resolved/closed. Pending refunds include
  requested, approved and historical manual-pending records. Counts are
  global; queue filters affect results only.
- Ticket ownership is restricted to active administrators. Internal notes are
  staff-only. Android support replies reuse `clientKey` per attempt, scoped
  to the ticket and sender. Older clients can omit it. Order chat retains
  its separate `clientMessageId` contract. Admin conversation pages contain
  30 messages, newest page first, chronological within each page.
- A ticket status change never transfers money. Approval reserves one claim
  against the canonical paid delivery, including all its suborders. A separate
  explicit confirmation writes the refund, immutable wallet credit, ticket
  receipt and audit in one D1 transaction. This credits FoodBuzz Wallet, not
  an external payment rail. A supplied reference cannot complete a refund.
  Unlinked, unpaid and duplicate claims cannot be credited. Cancellation and
  overpayment obligations use the existing order refund workflow. Legacy
  manual-pending records require reconciliation before any further payment.
- Disabling smart routing stops new kitchen windows and automatic escalation.
  Existing restaurant-first gates remain in force. Automatic rider offers can
  be paused independently. Clearing offer overrides restores published numeric
  defaults; a published assignment disable cannot be bypassed by that switch.
  Manual assignment is admin-only. Restaurants are selected at checkout;
  there is no automatic restaurant reassignment or cancellation.
- Account deletion is terminal soft deletion, not erasure. The action requires
  a reason and current revision, revokes credentials, removes push registrations
  and disables dispatch. Active orders must be resolved first. Outstanding
  refunds, wallet balances/reservations, unsettled payments/payouts and active
  memberships prevent deletion. Admin and business owner accounts are excluded.
  Suspension is reversible but existing session credentials remain invalid.
