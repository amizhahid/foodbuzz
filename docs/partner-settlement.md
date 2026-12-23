# Restaurant and grocery settlement

Partners use **Reports → Partner wallet**. Admins use **Manage → Businesses** for partner finances and **Manage → Riders** for COD, transfers, payouts and limits. Each page has **Review** for pending requests and **Accounts** for individual balances and statements. Test 38 and older clients still show these tools inside Reports.

The requester cannot approve or reject their own partner request. Switching workspace keeps the same user ID. A different admin must verify the receipt and review it. For example, a ৳7,990 withdrawal can leave ৳7,990 reserved and ৳0 available. “Payments awaiting verification” only counts incoming payments from the business. The withdrawal remains reserved until reviewed. Enter the actual receipt number, not the amount.

The wallet starts at zero after migration 0045. Only orders placed after activation enter it. Earlier sales stay in reporting as estimates; reconcile those separately. Retain existing rates; new restaurant and grocery registrations start at 15% and 10%. Commission changes apply to future orders.

At checkout the server snapshots the commission rate and whether a store-specific item coupon applies. Delivery earns the merchandise subtotal less commission (rounded once in poisha) and store-specific item discounts. FoodBuzz funds platform offers and membership benefits. Credit the delivery fee only for partner delivery. For partner-delivered COD, subtract the entire cash amount already collected. Platform COD, wallet and verified prepaid orders are FoodBuzz collections. Each delivered suborder settles once; the parent never creates another partner credit. Cancelled and rejected items do not settle.

Example: ৳1,000 items, ৳60 delivery, 15%. With a FoodBuzz rider the partner earns ৳850; with its own courier collecting ৳1,060 it owes ৳150. Combined, these orders leave ৳700 payable to the partner. Do not also collect the ৳150 separately.

- A negative balance is owed to FoodBuzz. At the default ৳3,000 threshold new checkout is blocked for that partner until verified debt drops below it. Existing orders continue. Admin can change the threshold; zero disables it.
- Request at least ৳500 from available credit. Each request reserves funds immediately. Review withdrawals every Monday (Bangladesh time); the date is a schedule, not an automatic bank payment. Check the current statement and confirm ownership and payout destination before sending money. Reject an obsolete request with a reason before paying.
- Cash, bKash, Nagad and bank transfers are external. Confirm bank instructions directly with FoodBuzz. Never enter a PIN or OTP. For incoming payments verify the actual sender, amount, destination and provider reference. For cash use a unique numbered receipt. Record outgoing payouts only after sending. Never transfer again after a timeout: check the statement and retry with the same reference.
- Use Previous/Next to review statements and download each page of up to 100 entries. Keep exports and provider receipts for weekly reconciliation. The commission settled figure includes offsets against amounts otherwise payable. It is not a bank balance.
- Refresh the queue before sending. An ownership or balance change can block approval even after external payment. If funds have moved, keep the request pending, retain the receipt, stop further transfers and reconcile with finance before retrying. Never resubmit the transfer to resolve a conflict.

Migration 0046 initializes per-store totals from the 0045 ledger. Each sale, reservation and decision updates one totals row in the same transaction. Checkout reads the store and its indexed totals rather than scanning sales. Keep sales append-only and review requests through the API. Historical commission overrides, including grocery rates different from 10%, require individual review under Manage → Businesses → Accounts.

Growth counts one signed-in customer per Dhaka day starting at their first home or restaurant-list view after 0046. Same-day cart additions and subsequent orders count once each. Anonymous browsing and pre-migration activity are excluded. This uses existing requests, with at most one browse insert and two funnel updates per customer-day. Check live D1 and Worker totals against daily limits before increasing traffic.

## Staging recovery

Preflight must show the complete 0045 schema, valid foreign keys and a recovery bookmark. Apply only 0046; verify zero pending migrations, then check authenticated roles on staging. On failure suspend reviews and transfers, preserve requests, terms and sales and check the actual D1 migration history. Use a reviewed forward repair and reconcile the affected interval against orders and external receipts before resuming. Do not reset the database or replay payouts.
