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
    prior = ["0043_cod_deposits_online_cancel.sql", "0044_rider_settlement.sql", *REVIEWED]
    if n == 39:
        assert verify(39) == ["0040_wallet_notices.sql", "0041_delivery_otp.sql", "0042_tier_delivery_rates.sql", *prior]
    if n == 40:
        assert verify(40) == ["0041_delivery_otp.sql", "0042_tier_delivery_rates.sql", *prior]
        try:
            verify(39)
        except SystemExit as exc:
            assert "Pending schema already present" in str(exc)
        else:
            raise AssertionError("Accepted partial application")
    if n == 41:
        try:
            verify(40)
        except SystemExit as exc:
            assert "Pending schema already present" in str(exc)
        else:
            raise AssertionError("Accepted partial application")
        assert verify(41) == ["0042_tier_delivery_rates.sql", *prior]
    if n == 42:
        assert verify(42) == prior
    if n == 43:
        assert verify(43) == ["0044_rider_settlement.sql", *REVIEWED]
    if n == 44:
        assert verify(44) == REVIEWED
    if n == 45:
        assert verify(45) == REVIEWED[1:]
    if n == 46:
        assert verify(46) == REVIEWED[2:]
    if n == 47:
        assert verify(47) == REVIEWED[3:]
    if n == 48:
        assert verify(48) == REVIEWED[4:]
assert verify(49) == []
try:
    verify(44)
except SystemExit as exc:
    assert "Pending schema already present" in str(exc)
else:
    raise AssertionError("Accepted partial COD migration")
db.execute("ALTER TABLE support_tickets RENAME COLUMN ticket_code TO other_code")
try:
    verify(49)
except SystemExit as exc:
    assert "ticket_code" in str(exc)
else:
    raise AssertionError("Missing column was not detected")
`]);
});
