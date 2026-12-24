# Zero opening balances

## Web dashboard cutover

**Admin → Settings → Fresh start** shows a read-only preview of the connected database. A statistics reset is independent of the full switch. Full fresh start is disabled in a normal deployment. Do not bind the empty launch database to staging.

For a separately approved full start, rehearse with a disposable pair of databases first:

1. Freeze traffic and drain writes and background jobs. Retain the original database and its recovery bookmark. Prepare an isolated candidate as below. For this dashboard switch, all nondeleted accounts, shops, riders and catalog items must match; a partial import will be rejected. Review account access, settings, configuration, inventory, prices and login recovery independently. Verify the zero checks **before** stamping the database. Provision working sign-in/email recovery for the admin. No staging credentials or configurations go to production.
2. After approval, insert a single `audit_logs` record **only in the candidate** with a new unique `id`, `action='approve'`, `entity_type='fresh_candidate'`, `entity_id` equal to the exact environment, the reviewing `actor_id`, `actor_type='admin'` and `created_at` in epoch milliseconds. Keep the candidate private. During the maintenance window only, deploy with the source still bound as `DB`, the candidate bound as `FRESH_DB`, `FRESH_START_ID` matching the stamp and a new, independent `FRESH_JWT_SECRET` Worker secret. Keep `FRESH_TEST_DATA` unset; only disposable local/staging rehearsals with confirmed synthetic data can use `true` to bypass the source obligation check. Production always enforces this check.
3. This temporarily pauses normal Worker traffic and cron. Use an existing admin session or password login to open `#fresh-start`. Check the environment and totals. Resolve outstanding work before switching, including any real liabilities not represented in the system. Type `FULL FRESH START` and confirm. A single conditional audit insert activates the candidate for subsequent requests and cron. Old sessions expire. Verify sign-in, configuration, zero balances, catalog and reports. No orders, support tickets or ledgers are deleted.
4. After verification, promote the new binding to `DB` and its session secret to `JWT_SECRET` together, remove temporary bindings and retain the old database as an archive. This removes the temporary per-request marker lookup. Before activation, abort by reverting the temporary bindings. After activation, stop writes and reconcile any new activity before an approved rollback; never point users back to a stale database.

## Staging-only rehearsal

The approved staging setup uses `foodbuzz-db-staging-fresh`, never the production launch database. The manual copy workflow creates a new database only and copies staging accounts, catalog, images and settings. Account password hashes stay within staging; tokens, OTPs, devices, activity, support records and ledgers do not transfer. The candidate has a separate session secret. Only `ENVIRONMENT=staging` with `FRESH_TEST_DATA=true` keeps the original staging app live before confirmation. The API checks the candidate at preview and confirmation; changes to account access or catalog data can invalidate the copy. Prepare a new candidate if needed. Stop testing during the actual switch so requests don't straddle the two databases.

No read, preview, deployment or statistics reset activates the candidate. Only confirming **Full fresh start** inserts the switch marker. After a confirmed staging switch preserve the original password pepper when promoting bindings, including the original fallback if it was used. Keep the original staging database for recovery.

## Offline preparation

Use a **new** database for launch. The optional [reporting date](launch-reporting.md) changes analytics only. It cannot clear balances or support queues.

From `apps/api`, with Python 3.11 or newer and a private directory outside the repository:

```sh
python3 -B scripts/launch_database.py /private/empty.sqlite
python3 -B scripts/launch_database.py --checks-only /private/opening.sql
```

The empty file is an offline rehearsal with migration defaults, no administrator and no catalog. For an import rehearsal, use a trusted, consistent SQLite snapshot through migration 0049 and a private JSON manifest, for example `{"users":["owner","driver"],"restaurants":["shop"],"riders":["rd"]}`. Review emails and roles, especially admins, and include the owners and riders' user IDs. Only include confirmed launch accounts and active stores. Reconcile any real customer funds, payouts, withdrawals, memberships and unresolved tickets separately before switching. Keep the old database available for those records.

```sh
python3 -B scripts/launch_database.py /private/candidate.sqlite \
  --source /private/snapshot.sqlite --approved /private/approved.json
```

The tool refuses to overwrite files. It copies selected accounts, preferences, verified riders, businesses, associated zones, menus, prices, stock and linked catalog images. Review inventory, commission rates and URLs. Shops start closed and riders offline. Passwords, sessions, verification history, orders, financial records, support, reviews and analytics stay behind. Configure production email reset, independent secrets, production app settings, delivery policies and promotions separately. Test login and images on a disposable rehearsal copy.

For an approved cutover, provision an isolated D1 database and apply the reviewed migrations using Wrangler without demo seeds. The SQLite rehearsal is not a D1 upload or migration ledger. Import only reviewed setup rows, respecting foreign keys and letting triggers initialize balances. Check expected account and catalog counts independently. Run `opening.sql` against the candidate before traffic: every flag must be zero and the final foreign key check must return no rows. Stop on errors or discrepancies. Keep staging separate. Changing the production Worker binding requires separate approval.
