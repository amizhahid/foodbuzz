# FoodBuzz: 90-day pilot

These are planning assumptions in taka, not live pricing or measured results. Name a single Bangladesh launch neighbourhood before signing partners. Start within a 3 km service radius of the busiest restaurant cluster; check actual road times at lunch and dinner. Use Bangladesh calendar days.

## Commercial offer

- Restaurant commission: 15% of eligible merchandise subtotal; grocery: 10%. Offer half rates for each partner's first 30 days. Record start/end and agreed rates; check settlements against the signed rate for each order before paying. Exclude delivery fees from commission.
- Credit each delivery's recorded fee to the assigned rider, once per delivery. Reconcile any platform-funded fee waivers separately. From migration 0044 onward, settle fees against COD before collecting cash. Do not separately pay fees already offset.
- Offer new customers one ৳40 discount on a minimum ৳400 basket. Stop at 20% of target deliveries or the monthly cash cap below, whichever comes first. Track redemption and repeat purchase by cohort. Include referral and delivery subsidies in the same cap.
- Defer paid promotion and new membership sales during the pilot. Honour existing benefits. Afterwards test Plus at ৳99/month and Pro at ৳199/month only if expected benefit costs, including points and delivery subsidies, stay below 70% of net subscription receipts. Count only the month's earned portion.

## Targets and cash needs

Download the [editable calculator](foodbuzz-launch-calculator.csv) and open it in a spreadsheet with formulas enabled. Replace rows 2–17 with operating figures. The matched ৳60 charge and payout are placeholders. Enter fee waivers once under other subsidies. Break-even assumes per-order revenue and cost stay constant as volume changes.

|30-day month|Active restaurants + groceries|Delivered/day|Delivered/month|First-order offers|Promo cap|Contribution/order|After ৳60,000 fixed costs|
|---|---:|---:|---:|---:|---:|---:|---:|
|1|12 + 3|20|600|120|৳4,800|৳19.25|−৳48,450|
|2|20 + 5|40|1,200|240|৳9,600|৳46.25|−৳4,500|
|3|28 + 7|65|1,950|390|৳15,600|৳53|+৳43,350|

Model: ৳500 commissionable basket, 70% restaurant and 30% grocery by merchandise value. Full commission = ৳67.50; assume 100%, 20%, then 0% of value at half rate (replace with actual partner mix). Deduct ৳8 promotion, ৳4 processing/support/refund allowance and ৳2.50 Normal points allowance per delivery. Delivery spread and membership revenue assumed zero. Fixed costs are placeholders for staffing, space and overhead. Taxes, start-up costs and payment delays need separate budgeting.

At full rates break-even is ceil(60,000 / 53) = **1,133 deliveries/month**, about 38/day. At ৳350 baskets, with the same ৳12 cost allowance and 0.5% points, contribution falls to ৳33.50 and break-even rises to 1,792/month. Plan for at least ৳52,950 cumulative operating deficit through month 2 plus working capital. The pilot still ends ৳9,600 below cumulative break-even. Never finance operations with COD, partner payables or customer wallet balances.

## Operating rhythm

1. Dispatch lead: initially cover both peaks with two riders and one backup. Recalculate peak coverage weekly as ceiling(peak orders/hour × average trip minutes / 45). Check idle time and earnings per online hour with riders. Status time includes idle and forgotten online sessions; verify against shift logs.
2. Finance lead: reconcile **historical handovers first** against receipts. Pre-0044 COD remains gross; fees from before cutover stay on the old payout process. Enter verified past receipts once; flag missing evidence for review before contacting riders. Receipt dates in the ledger reflect entry time. At shift end count net cash with the rider, issue a unique receipt, post once and check remaining balance. Retry with the same receipt. Escalate discrepancies the same day; preserve original records.
3. Each Monday reconcile delivered baskets, signed commissions, actual rider payouts, platform-funded discounts, points, refunds and processing fees. Recompute contribution and break-even; do not treat dashboard estimates as settled cash. Compare cancellation reasons by order placement period. Investigate missing reasons separately.
4. Open a second zone only after four consecutive weeks with ≥50 deliveries/day, ≥90% delivered within 45 minutes, ≤5% cancellations, ≥30% 30-day repeat purchase among mature cohorts, positive zone profit and zero unexplained overnight COD. Check Cloudflare usage daily and keep peak usage below 70% of free limits before expansion. Use manual cohort and timing checks where reports lack these measures.

## Staging migration 0043 recovery

Run the staging preflight against the ordered 0042 ledger, then apply only 0043. Verify schema, foreign keys, and zero pending migrations. Existing cancellations have no reason; online history starts at cutover. If application checks fail, pause handover entry, revert the preview and Worker to the previous staging versions, and keep the additive tables, columns, view and trigger. Reconcile any in-flight receipts before resuming. For partial schema or trigger failures, inspect the ledger and D1 recovery point, preserve newer transactions and use a reviewed forward repair; never reset or rerun a partially applied migration.

## Net settlement and migration 0044

Net due to FoodBuzz = delivered COD − recorded deposits − new delivery fee credits + recorded rider payouts. A negative result means FoodBuzz owes the rider. Example: ৳1,700 COD and ৳180 fee credits leave ৳1,520 to deposit. Prepaid deliveries also earn credits. Multi-store deliveries count once, at the parent. Credits start on the first delivery status transition after migration. The customer wallet is separate.

Riders use Earnings to send funds externally to the configured bKash/Nagad account, then report amount, sender and transaction ID. Check the actual receiving account, amount, sender, date and ID in Growth reports before verifying. Pending submissions reserve the amount for review but do not reduce debt or release the COD pause. Reject invalid submissions with a reason. A cash receipt is for physical cash only. Record payouts only after sending money. Never send a second payment because a save timed out; check the statement and retry with the same reference.

The global COD pause starts disabled (0) for historic reconciliation. Once balances are checked, set a threshold in Growth. The gate uses the current net amount, not projected orders. Prepaid assignments and existing trips continue. Reminders run from 20:00 Bangladesh time, up to five eligible riders per five-minute run until midnight, once per rider per day. Statements show the latest 100 entries and all-time totals.

Before staging apply, verify the 0043 ledger and recovery bookmark. Verify 0044, foreign keys and zero pending migrations afterwards. If checks fail, pause settlement operations, set the cap to zero, and preserve the receipts, credits and payout records. A previous Worker displays gross balances: do not use it to collect cash. Repair forward from the actual schema and reconcile the cutover interval against delivery events and physical receipts before resuming.
