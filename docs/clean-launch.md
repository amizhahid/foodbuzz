# Zero opening balances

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
