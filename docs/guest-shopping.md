# Guest shopping

Deploy migration `0049_guest_funnel.sql` and the Worker before distributing
the Android changes. Existing clients keep using their signed-in flows. No
existing accounts, carts, orders or balances are backfilled.

Guests use public catalog endpoints. `POST /v1/cart/guest-item` validates a
product and its options without creating a server cart. Quantity changes,
notes and removals stay on the device. `POST /v1/orders/guest-fee` accepts
store IDs and a map pin, not saved address IDs or account discounts.
It shares the delivery calculation with the authenticated quote.

Signing in as a customer moves the local lines into a private, account-specific
retry queue. Each line uses the existing authenticated add with a stable
idempotency key, never a client-supplied price. An identical account line
increments; different modifiers or notes remain separate. A rejected line
can be retried or explicitly skipped. Checkout still requires the user to
review and submit the order. Other roles retain their workspace picker.

Growth counts guest visits, not unique people. A random ID rotates at sign-in
or after 24 hours. Anonymous stages are best-effort client events; the
checkout sign-in requires an authenticated customer. The next standalone
or parent order within 24 hours of that handoff is attributed once; delivery
comes from that order's status. Reporting groups by visit start in Dhaka
time. Signed-in browsing days remain separate. Old visits are pruned in
bounded batches after 92 days.

Rollback: before client rollout, restore the preceding Worker and dashboard;
leave the additive migration in place. After client rollout keep both guest
preview routes available while rolling back the UI. To stop attribution
without touching orders, use a reviewed follow-up migration dropping only
the `guest_single` and `guest_multi` triggers. Never reset the database.
