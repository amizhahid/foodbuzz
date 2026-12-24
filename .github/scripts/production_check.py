"""Read-only verification of the clean launch database before production deploy.

Aborts unless the database is the exact foodbuzz-db-launch, fully migrated,
and empty except optionally for the single production admin created by an
earlier attempt of the same guarded launch job.
"""
import json
import os
import sys
import urllib.request

NAME = "foodbuzz-db-launch"
UUID = "02a2153a-bb5c-4984-a9cb-4933cad273cc"
ADMIN_EMAIL = "admin@foodbuzz.com.bd"
ACCOUNT = os.environ["CLOUDFLARE_ACCOUNT_ID"]
TOKEN = os.environ["CLOUDFLARE_API_TOKEN"]


def cf(path, body=None):
    req = urllib.request.Request(
        f"https://api.cloudflare.com/client/v4/accounts/{ACCOUNT}{path}",
        method="POST" if body is not None else "GET",
        data=json.dumps(body).encode() if body is not None else None,
        headers={"Authorization": f"Bearer {TOKEN}", "Content-Type": "application/json"},
    )
    with urllib.request.urlopen(req, timeout=60) as response:
        data = json.load(response)
    if not data.get("success"):
        raise SystemExit(f"Cloudflare request failed: {str(data)[:300]}")
    return data["result"]


def query(sql, params=None):
    result = cf(f"/d1/database/{UUID}/query", {"sql": sql, "params": params or []})
    if not result or not result[0].get("success"):
        raise SystemExit("D1 query failed")
    return result[0]["results"]


def require(ok, message):
    if not ok:
        raise SystemExit(message)


db = cf(f"/d1/database/{UUID}")
require(db["uuid"] == UUID and db["name"] == NAME, "Wrong launch database identity")
migrations = query("SELECT COUNT(*) AS n FROM d1_migrations")
require(migrations[0]["n"] >= 49, "Launch database is not fully migrated")
for table in ("orders", "parent_orders", "wallet_ledger", "loyalty_ledger", "support_tickets", "cart_items"):
    count = query(f"SELECT COUNT(*) AS n FROM {table}")[0]["n"]
    require(count == 0, f"Unexpected activity in launch database: {table}")
users = query("SELECT email, role FROM users")
require(all(u["role"] == "admin" and u["email"] == ADMIN_EMAIL for u in users) and len(users) <= 1,
        "Launch database already has non-admin accounts")
print(f"Launch database verified: migrated, empty except {len(users)} launch admin(s).")
