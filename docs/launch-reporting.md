# Launch-day statistics

`REPORTING_START_BD` is optional and unset by default. Set it only in the intended Worker's `[env.<environment>.vars]` in `apps/api/wrangler.toml`. Use Bangladesh local time, `YYYY-MM-DDTHH:mm` (24-hour clock, no timezone suffix). No migration, reset job or new analytics writes are needed.

1. After the launch time is confirmed, rehearse on staging first. Pin the reviewed API commit in the deployment workflow. Check admin Dashboard, Growth, partner reports, rider reports and analytics CSVs before and after the cutoff. Refresh clients after activation.
2. Set the production value only with separate production approval. A scheduled future time keeps existing reports until that instant. The first refresh at or after that minute uses the new boundary. An invalid value is an error, not a request to expose all history.
3. To restore normal historical reporting, remove the variable for that environment and redeploy the reviewed configuration. No financial data is changed.

Order analytics use placement time, including the exact launch minute. A checkout placed earlier and delivered later stays out of launch statistics. Guest visits are grouped by start time and signed-in browsing days by first view, so sessions already underway at launch are not new visits. Previous-period comparisons wait until the prior period starts at or after launch. Report ranges continue to roll forward normally.

Live operations, registered businesses, ratings, stock, active subscriptions, order history, order exports, accounting statements, liabilities, COD and withdrawal queues retain their real values. Only activity metrics start fresh. A balance, open task or all-time accounting column may legitimately be nonzero on launch day.
