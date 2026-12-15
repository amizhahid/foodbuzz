# Follow-up Task: Partner Delivery-Status Authorization (Platform Orders)

Status: **PROPOSED — not yet implemented.** Created from the Reorder work
(commit `4e5047b`/`63abe38`) after a staging positive-path test exercised
partner transitions end-to-end. Implementation should land as its own
commit on `design/full-foodbuzz-reference-ui`, deploy via the staging
provision workflow, and only after owner approval of the rule below.

## Problem (evidence)

`POST /v1/partner/orders/:id/transition` (`apps/api/src/routes/partner.ts`)
accepts actions `accept`, `reject`, `preparing`, `ready`, `handover`,
`on-the-way`, `delivered` (`ACTION_TO_STATUS` → shared `canTransition`
state machine in `lib/orderStatus.ts`).

Existing guards in that handler:

- `assign-rider` — platform orders rejected (`409 platform_delivery_order`).
- `handover` — platform orders rejected (`409 platform_delivery_use_rider_app`),
  and a restaurant rider must be assigned first.
- `accept` — prepaid (bKash/Nagad) orders blocked until payment verified.
- `canTransition` — state-machine legality for every action.

**Gap:** `on-the-way` and `delivered` have **no delivery-type guard**.
A restaurant partner holding a *platform-delivery* order can call
`ready → on-the-way → delivered` directly through the API, bypassing
rider assignment, pickup, and GPS tracking entirely. The Android partner
UI does not expose this path for platform orders (its
`picked_up → On the way` / `on_the_way → Mark delivered` buttons are
unreachable there because platform status `picked_up` is only set by the
rider flow), so this is a direct-API authorization hole, not a UI issue.
Consequences if abused: forged delivery (COD order reads delivered while
`payment_status` stays `cod_due` — the partner path does not settle COD
the way the rider path does), corrupted rider earnings/assignment
bookkeeping, and false customer tracking state.

Verified rider-side scoping is correct today: `POST /v1/rider/orders/:id/transition`
requires the order's `rider_id = caller` (404 otherwise), parent
pickup/delivery confirmations are parent-level only, and assignment
offers require `is_verified = 1` + online + active
(`lib/assignment.ts`). Admin actors currently have cancel/reassign
corrections only — no general status-force endpoint exists, and none is
proposed here.

## Proposed authorization rule

In the partner transition handler, before the `canTransition` check:

```
if (order.delivery_type === "platform" &&
    (action === "handover" || action === "on-the-way" || action === "delivered")) {
  return c.json({ error: "platform_delivery_use_rider_app" }, 409);
}
```

(handover already has this guard; the change adds `on-the-way` and
`delivered` to the same condition, reusing the existing error code so
clients see one consistent refusal.)

Resulting matrix:

| Actor | delivery_type | accept | reject | preparing | ready | assign-rider | handover | on-the-way | delivered |
|---|---|---|---|---|---|---|---|---|---|
| Partner (owner) | platform | ✅ | ✅ | ✅ | ✅ | ❌ 409 (existing) | ❌ 409 (existing) | ❌ 409 **(new)** | ❌ 409 **(new)** |
| Partner (owner) | restaurant | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ | ✅ |
| Rider (assigned) | platform | — | — | — | — | — | pickup ✅ | ✅ | ✅ |
| Rider (not assigned) | any | — | — | — | — | — | ❌ 404 (existing) | ❌ 404 | ❌ 404 |
| Customer (owner) | any | — | cancel only (existing) | — | — | — | — | — | — |
| Admin | any | existing corrections (cancel/reassign/verify-rider) unchanged; no new force-deliver power in this change | | | | | | | |

Parent (multi-vendor) platform orders: the rule applies per sub-order
exactly as today — partners still `accept/preparing/ready` each sub
(which kicks the hybrid assignment chain), and the assigned rider drives
parent pickup → on-the-way → delivered. `recomputeParentStatus` behavior
is unchanged because status transitions themselves are unchanged for
allowed actions.

## Implementation steps (when approved)

1. `apps/api/src/routes/partner.ts`: extend the existing handover guard
   to `on-the-way`/`delivered` for `delivery_type === "platform"`
   (single `if`, same error/status). No schema migration, no API shape
   change, no Android change (partner UI buttons are already unreachable
   for platform orders; if desired later, hide them explicitly too).
2. Regression tests (below) as local E2E against wrangler dev, mirroring
   `apps/api/test/reorder_concurrency_e2e.py` style, plus any pure
   helper tests if the guard is extracted.
3. Deploy via provision workflow to staging; re-run the staging
   positive-path reorder E2E (partner lifecycle to `ready` must still
   work; `on-the-way` via partner must now 409).

## Regression test matrix (to implement with the fix)

For each: fresh disposable accounts/business/orders on local dev (or
staging with clearly-named test business), assert status + error code.

Partner actor:
- platform order: accept ✅, preparing ✅, ready ✅; then
  `on-the-way` → 409 `platform_delivery_use_rider_app`; `delivered` → 409;
  `handover` → 409 (existing); `assign-rider` → 409 `platform_delivery_order` (existing).
- restaurant order: assign-rider ✅ → handover ✅ → on-the-way ✅ → delivered ✅ (full lifecycle still works).
- partner of vendor A on vendor B's order (any action) → 404 `order_not_found` (existing scoping).
- invalid jump (e.g. placed → delivered) → 409 `invalid_status_transition` (existing).
- prepaid platform order: accept before payment verified → 409 `payment_not_verified` (existing, unchanged).

Rider actor:
- assigned rider, platform order: pickup ✅ → on-the-way ✅ → delivered ✅ (COD settles paid).
- non-assigned rider: all transitions → 404.
- parent bundle: sub-order `deliver`/`on-the-way` → 409 (existing); parent-level pickup gating (`pickups_pending`) unchanged.

Admin actor:
- cancel from cancellable states ✅ (existing); cancel from delivered → 409 (existing).
- rider verify (`PATCH /v1/admin/riders/:id {isVerified:true}`) ✅ (existing) — enables assignment offers.

End-to-end (staging, disposable data):
- Platform order: partner accept/preparing/ready → rider assigned via offers →
  rider pickup/on-the-way/delivered → customer reorder still works (this
  guards the just-shipped reorder path against the new rule).
- Restaurant-delivery order: partner full lifecycle incl. delivered → reorder works.

## Out of scope for this follow-up

- Admin force-deliver/correction endpoints (separate decision if ever needed).
- Partner UI button gating changes (unreachable today; optional polish later).
- Any checkout/payment/rider-assignment behavior changes.
