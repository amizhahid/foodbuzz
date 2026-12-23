"""One-shot Actions job. Never reuse a database or change any Worker binding."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tomllib
from urllib.request import Request, urlopen
from uuid import UUID

sys.path.insert(0, str(Path("scripts").resolve()))
from launch_database import write_checks
from staging_preflight import cf, require, staging_config

NAME = "foodbuzz-db-launch"


def create():
    account = os.environ["CLOUDFLARE_ACCOUNT_ID"]
    require(re.fullmatch("[0-9a-f]{32}", account), "Invalid account")
    protected = {item["database_id"] for env in tomllib.loads(Path("wrangler.toml").read_text())["env"].values()
                 for item in env["d1_databases"]}
    existing = cf("/d1/database?per_page=10&page=1")
    require(len(existing) < 10 and protected <= {db["uuid"] for db in existing},
            "Check account identity or D1 Free capacity")
    require(all(db["name"] != NAME for db in existing), "Launch database already exists; stop for review")
    request = Request(f"https://api.cloudflare.com/client/v4/accounts/{account}/d1/database",
                      data=json.dumps({"name": NAME, "primary_location_hint": "apac"}).encode(),
                      headers={"Authorization": "Bearer " + os.environ["CLOUDFLARE_API_TOKEN"],
                               "Content-Type": "application/json"})
    with urlopen(request, timeout=30) as response:
        body = json.load(response)
    require(body["success"] and body["result"]["name"] == NAME, "Creation failed")
    uid = str(UUID(body["result"]["uuid"]))
    require(uid not in {db["uuid"] for db in existing} and cf(f"/d1/database/{uid}")["name"] == NAME,
            "Unexpected target")
    print(f"Created isolated {NAME}: {uid}", flush=True)
    return uid


def verify(uid, files, checks):
    def read(sql):
        result, = cf(f"/d1/database/{uid}/query", sql)
        require(result["success"], "D1 check failed")
        return result["results"]

    require([row["name"] for row in read("SELECT name FROM d1_migrations ORDER BY id")] ==
            [file.name for file in files], "Unexpected migration history")
    for sql in checks.read_text().split(";"):
        sql = "\n".join(line for line in sql.splitlines() if not line.startswith("--")).strip()
        if sql.startswith("SELECT "):
            row, = read(sql)
            require(row and all(value == 0 for value in row.values()), "Nonzero opening state")
        elif sql:
            require(sql == "PRAGMA foreign_key_check" and not read(sql), "Invalid foreign keys")
    for table in ("users", "restaurants", "riders", "menu_items"):
        require(not read(f"SELECT 1 FROM {table} LIMIT 1"), "Unexpected seed data")
    print("Verified 49 migrations, empty activity and accounts, zero opening balances and valid foreign keys.")


if __name__ == "__main__":
    files = staging_config()
    checks = Path(os.environ["RUNNER_TEMP"]) / "opening.sql"
    write_checks(checks)
    uid = create()
    config = Path("launch-only.toml")
    with config.open("x") as out:
        out.write(f'name = "launch-only"\n[[d1_databases]]\nbinding = "LAUNCH"\n'
                  f'database_name = "{NAME}"\ndatabase_id = "{uid}"\nmigrations_dir = "migrations"\n')
    subprocess.run(["node_modules/.bin/wrangler", "d1", "migrations", "apply", NAME,
                    "--config", str(config), "--remote"], check=True, stdin=subprocess.DEVNULL)
    verify(uid, files, checks)
