"""One-time staging -> staging setup transfer. Never print row data or activate a reset."""
import json
import os
from pathlib import Path
import re
import secrets
import sqlite3
import subprocess
import sys
from urllib.request import Request, urlopen
from uuid import UUID

sys.path.insert(0, str(Path("scripts").resolve()))
from staging_preflight import cf, require, staging_config, DB_ID, WORKER
from launch_database import migrate, opening_checks, ZERO_FIELDS

NAME = "foodbuzz-db-staging-fresh"
CANDIDATE = "1438b6d6-6b4a-4434-a9e7-76ceb1d758ee"
TABLES = (
    "users", "delivery_zones", "restaurants", "riders", "global_categories",
    "categories", "menu_items", "modifier_groups", "modifier_options", "menu_images",
    "user_avatars", "discovery_collections", "home_banners", "home_placements",
    "promos", "subscription_plans", "delivery_reward_rates", "rider_cash_policy",
    "order_routing_settings", "remote_config_versions", "remote_config_current",
)
ZERO = {"restaurants": {"is_open": 0, "rating_count": 0, "rating_avg": 0, "busy_until": None},
        "riders": {"is_online": 0, "current_lat": None, "current_lng": None, "last_seen_at": None},
        "promos": {"used_count": 0}}
MEDIA = {"menu_images": "id", "user_avatars": "user_id"}


def request(path, payload):
    account = os.environ["CLOUDFLARE_ACCOUNT_ID"]
    req = Request(f"https://api.cloudflare.com/client/v4/accounts/{account}/d1/database{path}",
                  data=json.dumps(payload).encode(), headers={"Content-Type": "application/json",
                  "Authorization": "Bearer " + os.environ["CLOUDFLARE_API_TOKEN"]})
    with urlopen(req, timeout=90) as response:
        body = json.load(response)
    require(body.get("success"), "Cloudflare request failed")
    return body["result"]


def database(uid):
    def run(sql, params=()):
        if uid == DB_ID:
            require(sql.startswith("SELECT "), "Source is read only")
        result, = request(f"/{uid}/query", {"sql": sql, "params": list(params)})
        require(result.get("success"), "D1 query failed")
        return result["results"]
    return run


def media(source, target, table, key, length):
    column = MEDIA[table]
    for start in range(0, length, 40000):
        sql = f"SELECT hex(substr(data,{start+1},40000)) AS chunk FROM {table} WHERE {column}=?"
        chunk = source(sql, [key])[0]["chunk"]
        require(re.fullmatch("[0-9A-F]+", chunk), "Invalid image data")
        target(f"UPDATE {table} SET data=CAST(data || X'{chunk}' AS BLOB) WHERE {column}=?", [key])
        require(target(sql, [key])[0]["chunk"] == chunk, "Media transfer mismatch")


def copy(source, target, schema, *, verify_only=False):
    for table in TABLES:
        cols = [col[1] for col in schema.execute(f"PRAGMA table_info({table})")]
        names = ",".join(cols)
        fields = ",".join("length(data) AS data" if c == "data" else c for c in cols)
        where = " WHERE environment='staging'" if table.startswith("remote_config_") else ""
        select = f"SELECT {fields} FROM {table}{where} ORDER BY {cols[0]}"
        if table == "remote_config_versions":
            select += ",version"
        rows = source(select)
        for row in rows:
            row.update(ZERO.get(table, {}))
        if verify_only:
            require(target(select) == rows, f"Stale copy in {table}")
            print(f"Verified {table}: {len(rows)}", flush=True)
            continue
        # Bind all values as JSON, including account data. No interpolated customer text.
        expressions = ",".join("X''" if c == "data" else f"json_extract(value,'$.{c}')" for c in cols)
        # Only migration defaults are replaceable in this brand-new, unbound DB.
        if schema.execute(f"SELECT 1 FROM {table} LIMIT 1").fetchone():
            target(f"DELETE FROM {table}{where}")
        for index in range(0, len(rows), 50):
            batch = rows[index:index+50]
            target(f"INSERT INTO {table} ({names}) SELECT {expressions} FROM json_each(?)",
                   [json.dumps(batch, ensure_ascii=False)])
            if table in MEDIA:
                for row in batch:
                    media(source, target, table, row[MEDIA[table]], row["data"])
        require(target(select) == rows, f"Mismatch in {table}")
        print(f"Verified {table}: {len(rows)}", flush=True)
    require(not target("PRAGMA foreign_key_check"), "Broken foreign keys")
    for table, sql in opening_checks(schema):
        if table not in TABLES or table in ZERO_FIELDS:
            require(not target(sql), f"Unexpected activity: {table}")
    require(not target("SELECT 1 FROM promos WHERE used_count<>0 LIMIT 1"), "Unexpected promo uses")
    require(target("SELECT 1 FROM users WHERE role='admin' AND is_active=1 AND deleted_at IS NULL LIMIT 1"),
            "No active administrator")


def prepare(schema):
    existing = cf("/d1/database?per_page=10&page=1")
    uid = str(UUID(CANDIDATE))
    require([db["uuid"] for db in existing if db["name"] == NAME] == [uid] and uid != DB_ID and
            cf(f"/d1/database/{uid}")["name"] == NAME, "Unexpected target")
    dest = database(uid)
    require([r["name"] for r in dest("SELECT name FROM d1_migrations ORDER BY id")] ==
            [f.name for f in staging_config()], "Unexpected migration ledger")
    # The first run finished every row and verified the media byte-for-byte.
    # Resume validation only. Never overwrite any copied rows on retry.
    copy(database(DB_ID), dest, schema, verify_only=True)
    dest("INSERT INTO audit_logs(id,actor_type,actor_id,action,entity_type,entity_id,created_at) "
         "VALUES(?,'operator',?,'approve','fresh_candidate','staging',unixepoch()*1000)",
         [uid,os.environ["GITHUB_ACTOR"]])
    names = json.loads(subprocess.check_output(["node_modules/.bin/wrangler","secret","list","--name",WORKER,"--format","json"]))
    require(not any(item["name"] == "FRESH_JWT_SECRET" for item in names), "Existing secret requires review")
    subprocess.run(["node_modules/.bin/wrangler","secret","put","FRESH_JWT_SECRET","--env","staging"],
                   input=secrets.token_urlsafe(48),text=True,check=True,stdout=subprocess.DEVNULL)
    print("Staging candidate prepared. No activation.")


def test(schema):
    def local():
        db = sqlite3.connect(":memory:")
        db.row_factory = sqlite3.Row
        migrate(db)
        return lambda sql, params=(): [dict(row) for row in db.execute(sql, params)]
    src, dst = local(), local()
    src("INSERT INTO users(id,email,role,created_at,updated_at) VALUES('u','a@example.test','admin',1,1)")
    src("INSERT INTO restaurants(id,owner_user_id,name,slug,rating_avg,rating_count,created_at,updated_at) "
        "VALUES('r','u','Sample','sample',4,3,1,1)")
    src("INSERT INTO menu_images(id,mime_type,data,created_at) VALUES('img','image/jpeg',randomblob(90001),1)")
    src("INSERT INTO support_tickets(id,created_at,updated_at) VALUES('ticket',1,1)")
    src("INSERT INTO promos(id,code,type,used_count,created_at) VALUES('p','TEST','flat',7,1)")
    copy(src,dst,schema)
    copy(src,dst,schema,verify_only=True)
    assert dst("SELECT used_count FROM promos")[0]["used_count"] == 0
    assert src("SELECT data FROM menu_images") == dst("SELECT data FROM menu_images")
    assert src("SELECT 1 FROM support_tickets") and not dst("SELECT 1 FROM support_tickets")


if __name__ == "__main__":
    schema = sqlite3.connect(":memory:")
    migrate(schema)
    {"test":test, "prepare":prepare}[sys.argv[1]](schema)
