"""Read-only checks before and after the explicitly dispatched staging release."""

import hashlib
from datetime import datetime
import json
import os
from pathlib import Path
import re
import sqlite3
import subprocess
import sys
import tomllib
from urllib.error import HTTPError
from urllib.request import Request, urlopen

WORKER = "foodbuzz-api-staging"
DATABASE = "foodbuzz-db-staging"
DB_ID = "24c0ac24-ac14-4427-8fbe-d760d006fe50"
FRESH_NAME = "foodbuzz-db-staging-fresh"
FRESH_ID = "1438b6d6-6b4a-4434-a9e7-76ceb1d758ee"
CLIENT = {"User-Agent": "FoodBuzz-Staging-Verification/1.0", "Accept": "application/json"}
# https://developers.cloudflare.com/d1/platform/limits/
D1_COMPOUND_SELECT_LIMIT = 5
REVIEWED = [
    "0045_partner_wallet.sql",
    "0046_partner_totals_funnel.sql",
    "0047_promo_broadcasts.sql",
    "0048_offers_default_on.sql",
    "0049_guest_funnel.sql",
]


def require(ok, message):
    if not ok:
        raise SystemExit(message)


def staging_config():
    config = tomllib.loads(Path("wrangler.toml").read_text())
    stage = config["env"]["staging"]
    variables = dict(stage["vars"])
    if "REPORTING_START_BD" in variables:
        value = variables.pop("REPORTING_START_BD")
        try:
            parsed = datetime.strptime(value, "%Y-%m-%dT%H:%M")
        except (TypeError, ValueError):
            raise SystemExit("Invalid staging reporting start")
        require(parsed.strftime("%Y-%m-%dT%H:%M") == value and parsed > datetime(1970, 1, 1, 6),
                "Invalid staging reporting start")
    require(stage["name"] == WORKER and variables == {"ENVIRONMENT": "staging",
            "FRESH_TEST_DATA": "true", "FRESH_START_ID": FRESH_ID},
            "Incorrect Worker or environment")
    require(re.fullmatch("[0-9a-f-]{36}", FRESH_ID) and FRESH_ID != DB_ID and
            stage["d1_databases"] == [dict(binding="DB", database_name=DATABASE,
                                          database_id=DB_ID, migrations_dir="migrations"),
                                      dict(binding="FRESH_DB", database_name=FRESH_NAME,
                                          database_id=FRESH_ID, migrations_dir="migrations")],
            "Unexpected database binding")
    require(stage["durable_objects"]["bindings"] == [dict(name="TRACKING", class_name="OrderTracker")],
            "Tracking must bind to the staging Worker")
    require(json.loads(Path("package-lock.json").read_text())["packages"]["node_modules/wrangler"]["version"] == "3.114.17",
            "Unreviewed Wrangler version")
    files = sorted(Path("migrations").glob("*.sql"))
    require([f.name[:4] for f in files] == [f"{i:04}" for i in range(1, 50)]
            and [f.name for f in files[33:38]] == ["0034_customer_support.sql", "0035_smart_order_routing.sql",
                                                     "0036_atomic_cart_item_identity.sql", "0037_menu_item_favourites.sql", "0038_admin_operations.sql"]
            and files[38].name == "0039_wallet_funding.sql"
            and files[39].name == "0040_wallet_notices.sql"
            and files[40].name == "0041_delivery_otp.sql"
            and files[41].name == "0042_tier_delivery_rates.sql"
            and files[42].name == "0043_cod_deposits_online_cancel.sql"
            and files[43].name == "0044_rider_settlement.sql"
            and [f.name for f in files[44:]] == REVIEWED, "Unreviewed migration chain")
    require(hashlib.sha256(files[32].read_bytes()).hexdigest() ==
            "74d01564ab8cd6f4fc0592712ec13bf8ab8e5314311a0932e568ae1073864a78",
            "Applied 0033 changed")
    return files


def cf(path, sql=None):
    account = os.environ["CLOUDFLARE_ACCOUNT_ID"]
    require(re.fullmatch("[0-9a-f]{32}", account), "Missing or invalid account")
    request = Request("https://api.cloudflare.com/client/v4/accounts/" + account + path,
                      data=json.dumps({"sql": sql, "params": []}).encode() if sql else None,
                      headers={**CLIENT, "Authorization": "Bearer " + os.environ["CLOUDFLARE_API_TOKEN"],
                               "Content-Type": "application/json"})
    try:
        with urlopen(request, timeout=30) as response:
            body = json.load(response)
    except HTTPError as exc:
        if sql:
            errors = json.load(exc).get("errors", [])
            for error in errors:
                print("D1 read failed:", error.get("code"), error.get("message"))
        raise
    require(body.get("success") is True, "Cloudflare request failed")
    return body["result"]


def query(sql):
    require(sql.startswith(("SELECT ", "PRAGMA foreign_key_check")), "Expected a read-only query")
    result, = cf(f"/d1/database/{DB_ID}/query", sql)
    require(result["success"] is True, "D1 query failed")
    return result["results"]


def wrangler(*args):
    return subprocess.check_output(["node_modules/.bin/wrangler", *args], text=True,
                                   env={**os.environ, "NO_COLOR": "1"})


def identity():
    db = cf(f"/d1/database/{DB_ID}")
    require(db["uuid"] == DB_ID and db["name"] == DATABASE, "Staging D1 identity mismatch")
    workers = cf(f"/workers/scripts-search?name={WORKER}&per_page=100&page=1")
    require(sum(item.get("script_name") == WORKER for item in workers) == 1, "Staging Worker mismatch")
    settings = cf(f"/workers/scripts/{WORKER}/settings")
    bindings = settings["bindings"]
    databases = [b for b in bindings if b["type"] == "d1"]
    current = {b["name"]: b["id"] for b in databases}
    target = {"DB": DB_ID, "FRESH_DB": FRESH_ID}
    require(len(current) == len(databases) and (current == target or (
        current == {"DB":DB_ID} and not os.environ.get("EXPECTED_VERSION"))),
        "Unexpected staging database binding")
    fresh = cf(f"/d1/database/{FRESH_ID}")
    require(fresh["uuid"] == FRESH_ID and fresh["name"] == FRESH_NAME, "Wrong staging candidate")
    if current == target:
        values = {b["name"]:b.get("text") for b in bindings}
        require(values.get("FRESH_START_ID") == FRESH_ID and values.get("FRESH_TEST_DATA") == "true",
                "Incorrect staging candidate mode")
    require(any(b["name"] == "ENVIRONMENT" and b.get("text") == "staging" for b in bindings),
            "Missing live staging marker")
    require(any(b["name"] == "TRACKING" and b.get("class_name") == "OrderTracker"
                and b.get("script_name") in (None, WORKER) for b in bindings),
            "Live tracking binding mismatch")
    names = {item["name"] for item in json.loads(wrangler("secret", "list", "--name", WORKER, "--format", "json"))}
    require("JWT_SECRET" in names and "FRESH_JWT_SECRET" in names and "FIREBASE_SERVICE_ACCOUNT_JSON" in names
            and "ALLOW_DEV_OTP" not in names, "Invalid staging secret configuration")
    deployments = cf(f"/workers/scripts/{WORKER}/deployments")["deployments"]
    versions = deployments[0]["versions"]
    require(len(versions) == 1 and versions[0]["percentage"] == 100, "Unexpected staging traffic split")
    version = versions[0]["version_id"]
    require(re.fullmatch("[0-9a-f-]{36}", version), "Invalid live version ID")
    print(f"Active staging Worker version (100%): {version}")
    if os.environ.get("EXPECTED_VERSION"):
        require(version == os.environ["EXPECTED_VERSION"], "Live deployment version differs from Wrangler")
    with urlopen(Request(f"https://{WORKER}.amiz.workers.dev/health", headers=CLIENT), timeout=20) as response:
        health = json.load(response)
    require(health.get("env") == "staging" and health.get("status") == "ok", "Unexpected health response")
    print("Staging Worker, live DB and tracking bindings, secrets and health verified.")
    return current == target


def schema(files, rows, read):
    history = [r["name"] for r in rows]
    require(len(history) in range(39,50), f"Unexpected or partially applied staging migration ledger ({len(history)} rows)")
    for index, name in enumerate(history):
        require(name == files[index].name, f"Unexpected migration at position {index+1}; expected {files[index].name}")
    pending = [f.name for f in files[len(history):]]
    # Compare required structural objects/columns with the reviewed chain
    # without copying customer data. Reject already-present pending objects.
    local = sqlite3.connect(":memory:")
    def objects():
        return set(local.execute("SELECT type,name FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'"))
    def columns():
        return set(local.execute("SELECT m.name,p.name FROM sqlite_master m,pragma_table_info(m.name) p WHERE m.type='table' AND m.name NOT LIKE 'sqlite_%'"))
    for f in files[:len(history)]:
        local.executescript(f.read_text())
    expected_objects, expected_columns = objects(), columns()
    for f in files[len(history):]:
        local.executescript(f.read_text())
    current_objects = {(r["type"], r["name"]) for r in read(
        "SELECT type,name FROM sqlite_master WHERE name NOT LIKE 'sqlite_%'")}
    # D1 also exposes reserved objects in sqlite_master. Inspect only tables
    # from the local, pinned migration chain, in bounded groups. Object checks
    # below still detect unexpected partial applications of pending migrations.
    tables = sorted(name for kind, name in expected_objects if kind == "table")
    require(all(re.fullmatch(r"[a-zA-Z0-9_]+", name) for name in tables), "Unexpected table identifier")
    current_columns = set()
    for start in range(0, len(tables), D1_COMPOUND_SELECT_LIMIT):
        sql = " UNION ALL ".join(
            f"SELECT '{table}' AS tbl, name AS col FROM pragma_table_info('{table}')"
            for table in tables[start:start + D1_COMPOUND_SELECT_LIMIT]
        )
        current_columns.update((r["tbl"], r["col"]) for r in read(sql))
    for required, current, final in [(expected_objects, current_objects, objects()),
                                     (expected_columns, current_columns, columns())]:
        require(not required-current, f"Missing expected schema: {sorted(required-current)}")
        conflicts = (final-required) & current
        require(not conflicts, f"Pending schema already present: {sorted(conflicts)}")
    require(not read("PRAGMA foreign_key_check"), "Foreign-key violations found")
    if len(history) >= 45:
        rates = read("SELECT COUNT(*) AS n FROM restaurants WHERE business_type='grocery' AND commission_percent!=10")
        print("Grocery rates differing from default (preserved):", rates[0]["n"])
    if len(history) >= 46:
        require(not read("""SELECT r.id FROM restaurants r
          LEFT JOIN partner_totals t ON t.restaurant_id=r.id
          LEFT JOIN (SELECT restaurant_id, SUM(subtotal) sales, SUM(commission) commission,
            SUM(subtotal-commission-discount+delivery) earnings, SUM(collected) collected
            FROM partner_sales GROUP BY restaurant_id) s ON s.restaurant_id=r.id
          LEFT JOIN (SELECT restaurant_id,
            SUM(CASE WHEN status='pending' AND kind='withdrawal' THEN amount ELSE 0 END) reserved,
            SUM(CASE WHEN status='pending' AND kind='payment' THEN amount ELSE 0 END) pending,
            SUM(CASE WHEN status='approved' AND kind='withdrawal' THEN amount ELSE 0 END) withdrawals,
            SUM(CASE WHEN status='approved' AND kind='payment' THEN amount ELSE 0 END) payments
            FROM partner_requests GROUP BY restaurant_id) p ON p.restaurant_id=r.id
          WHERE t.restaurant_id IS NULL OR t.sales!=IFNULL(s.sales,0) OR t.commission!=IFNULL(s.commission,0)
            OR t.earnings!=IFNULL(s.earnings,0) OR t.collected!=IFNULL(s.collected,0)
            OR t.reserved!=IFNULL(p.reserved,0) OR t.pending!=IFNULL(p.pending,0)
            OR t.withdrawals!=IFNULL(p.withdrawals,0) OR t.payments!=IFNULL(p.payments,0) LIMIT 1"""),
            "Partner totals disagree with settlement ledger")
    require(not read("SELECT 1 AS duplicate FROM cart_items GROUP BY cart_id,menu_item_id,"
                     "IFNULL(modifiers_json,'[]'),IFNULL(note,'') HAVING COUNT(*)>1 LIMIT 1"),
            "Duplicate cart identities require review before migration")
    print(f"Verified ordered history through {len(history):04}, schema, foreign keys and cart identities.")
    print("Pending:", ", ".join(pending) or "none")
    return pending


def verify_listing(listing, pending):
    # Wrangler 3.114.17 lists in filesystem order but applies by numeric
    # prefix. Sort the list, retaining duplicates. Never sort the D1 ledger.
    found = re.findall(r"[\w-]+\.sql\b", listing)
    if pending:
        require("Migrations to be applied:" in listing and "No migrations to apply!" not in listing
                and sorted(found) == pending == REVIEWED[-len(pending):],
                f"Wrangler and D1 ledger disagree: {found}")
    else:
        require("No migrations to apply!" in listing and not found, "Wrangler did not confirm zero pending migrations")


if __name__ == "__main__":
    mode, = sys.argv[1:]
    require(mode in ("verify", "before", "after"), "Unknown preflight mode")
    files = staging_config()
    already_bound = identity()
    if mode == "before" and not already_bound:
        subprocess.run(["node_modules/.bin/vite-node", "scripts/check_fresh_staging.ts", "--", DB_ID, FRESH_ID],
                       check=True)
    pending = schema(files, query("SELECT name FROM d1_migrations ORDER BY id"), query)
    listing = wrangler("d1", "migrations", "list", DATABASE, "--remote", "--env", "staging")
    require(mode != "after" or not pending, "Unexpected pending migrations after apply")
    verify_listing(listing, pending)
    if mode != "after":
        travel = wrangler("d1", "time-travel", "info", DATABASE, "--env", "staging")
        require("bookmark" in travel.lower(), "No Time Travel bookmark found")
        print(travel)
    if mode == "before":
        with open(os.environ["GITHUB_OUTPUT"], "a") as out:
            print("apply_needed=" + ("true" if pending else "false"), file=out)
