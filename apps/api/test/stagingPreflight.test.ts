import { execFileSync } from "node:child_process";
import { it } from "vitest";

it("checks the staging schema within D1 limits and rejects partial migration states", () => {
  execFileSync("python3", ["-B", "-c", `
import sqlite3
from scripts.staging_preflight import schema, staging_config, verify_listing, REVIEWED

def listing(names):
    return "Migrations to be applied: " + " ".join(names)

verify_listing(listing(reversed(REVIEWED)), REVIEWED)
verify_listing("No migrations to apply!", [])
for invalid in (REVIEWED[:-1], REVIEWED * 2, REVIEWED + ["0038_unknown.sql"]):
    try:
        verify_listing(listing(invalid), REVIEWED)
    except SystemExit:
        pass
    else:
        raise AssertionError("Accepted an unexpected Wrangler listing")

files = staging_config()
db = sqlite3.connect(":memory:")
db.row_factory = sqlite3.Row
db.execute("CREATE TABLE _cf_reserved (id INTEGER)")

def read(sql):
    assert "_cf_reserved" not in sql
    return db.execute(sql).fetchall()

def verify(count):
    db.setlimit(sqlite3.SQLITE_LIMIT_COMPOUND_SELECT, 5)
    return schema(files, [{"name": f.name} for f in files[:count]], read)

for n, f in enumerate(files, 1):
    db.executescript(f.read_text())
    if n == 37:
        assert verify(37) == REVIEWED
    if n == 38:
        try:
            verify(37)
        except SystemExit as exc:
            assert "Pending schema already present" in str(exc)
        else:
            raise AssertionError("Accepted partial application")
assert verify(38) == []
db.execute("ALTER TABLE support_tickets RENAME COLUMN ticket_code TO other_code")
try:
    verify(38)
except SystemExit as exc:
    assert "ticket_code" in str(exc)
else:
    raise AssertionError("Missing column was not detected")
`]);
});
