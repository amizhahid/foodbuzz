"""Build a new offline launch candidate. Never modify, reset or deploy a source DB."""
import argparse
import json
import os
from pathlib import Path
import sqlite3
from contextlib import closing
from urllib.parse import urlsplit

MIGRATIONS = Path(__file__).resolve().parents[1] / "migrations"
# Only setup tables may contain rows. New tables default to empty until reviewed.
SETUP = {
    "remote_config_versions", "remote_config_current", "remote_config_audit",
    "subscription_plans", "loyalty_backfill_cursors", "discovery_collections",
    "global_categories", "users", "riders", "restaurants", "partner_totals",
    "delivery_zones", "menu_images", "categories", "menu_items", "modifier_groups",
    "modifier_options",
}
ZERO_FIELDS = {
    "partner_totals": "sales commission earnings collected payments withdrawals reserved pending",
    "partner_balances": "balance",
    "rider_net": "collected deposited earned paid balance",
    "restaurants": "rating_avg rating_count is_open",
    "riders": "is_online",
}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def migrate(db):
    db.execute("PRAGMA foreign_keys=ON")
    files = sorted(MIGRATIONS.glob("*.sql"))
    require([f.name[:4] for f in files] == [f"{i:04}" for i in range(1, 50)],
            "Review launch policy for the changed migration chain")
    for file in files:
        db.executescript(file.read_text())


def import_approved(db, source, approved):
    """Only explicitly approved identities and stores, with their catalog dependencies."""
    require(set(approved) == {"users", "restaurants", "riders"}, "Expected three approval lists")
    for ids in approved.values():
        require(isinstance(ids, list) and all(isinstance(i, str) and i.strip() for i in ids)
                and len(set(ids)) == len(ids), "Expected unique nonempty IDs")
    source.row_factory = sqlite3.Row
    source.execute("PRAGMA query_only=ON")
    source.execute("BEGIN")
    images = set()

    def copy(table, columns, where, value, *, single=False, upsert=False):
        # Identifiers/expressions come only from the fixed calls below, never from the manifest.
        rows = source.execute(f"SELECT {columns} FROM {table} WHERE {where}", (value,))
        names = [col[0] for col in rows.description]
        sql = f"INSERT INTO {table} ({','.join(names)}) VALUES ({','.join('?' for _ in names)})"
        if upsert:
            sql += " ON CONFLICT(id) DO UPDATE SET " + ",".join(f"{n}=excluded.{n}" for n in names if n != "id")
        ids = []
        for row in rows:
            values = dict(row)
            url = values.get("image_url")
            if url:
                path = urlsplit(url).path
                if path.startswith("/v1/partner/images/"):
                    images.add(path.split("/")[-1])
                    values["image_url"] = path
                else:
                    require("foodbuzz-api-staging" not in url.lower(), "Review staging image URL")
            for key in ("cover_image_id", "logo_image_id"):
                if values.get(key):
                    images.add(values[key])
            if values.get("gallery_image_ids"):
                gallery = json.loads(values["gallery_image_ids"])
                require(isinstance(gallery, list) and all(isinstance(i, str) for i in gallery), "Invalid gallery")
                images.update(gallery)
            db.execute(sql, tuple(values.values()))
            ids.append(row["id"])
        require(not single or len(ids) == 1, f"Missing or ineligible {table} record")
        return ids

    for uid in approved["users"]:
        copy("users", "id,email,display_name,phone,role,created_at,updated_at,settings_json",
             "id=? AND is_active=1 AND deleted_at IS NULL", uid, single=True)
    for rid in approved["riders"]:
        copy("riders", "id,user_id,vehicle_type,vehicle_number,is_verified,is_active,created_at,updated_at",
             "id=? AND is_active=1 AND is_verified=1", rid, single=True)
    for store in approved["restaurants"]:
        copy("delivery_zones", "id,name,polygon_json,fee_base_poisha,fee_per_km_poisha,avg_speed_kmh,is_active,created_at",
             "id IN (SELECT zone_id FROM restaurants WHERE id=?)", store, upsert=True)
        copy("restaurants", """id,owner_user_id,name,slug,description,image_url,address_text,lat,lng,zone_id,
            delivery_mode,commission_percent,0 AS is_open,is_active,min_order_poisha,created_at,updated_at,
            logo_image_id,cover_image_id,gallery_image_ids,eta_minutes,opens_at,closes_at,business_type,
            member_discount_enabled,partner_limit""",
             "id=? AND is_active=1 AND owner_user_id IS NOT NULL", store, single=True)
        copy("global_categories", "id,name,description,image_url,sort_order,is_active,created_at,updated_at",
             "id IN (SELECT global_category_id FROM menu_items WHERE restaurant_id=?)", store, upsert=True)
        copy("categories", "id,restaurant_id,name,image_url,sort_order,is_hidden", "restaurant_id=?", store)
        copy("menu_items", """id,restaurant_id,category_id,name,description,price_poisha,image_url,is_veg,
            is_available,sort_order,created_at,updated_at,stock_status,is_hidden,compare_at_poisha,prep_time_min,
            ingredients,dietary_info,is_featured,global_category_id,unit,stock_quantity""", "restaurant_id=?", store)
        copy("modifier_groups", "id,menu_item_id,name,min_select,max_select,sort_order",
             "menu_item_id IN (SELECT id FROM menu_items WHERE restaurant_id=?)", store)
        copy("modifier_options", "id,group_id,name,price_delta_poisha,is_available",
             "group_id IN (SELECT g.id FROM modifier_groups g JOIN menu_items m ON m.id=g.menu_item_id WHERE m.restaurant_id=?)", store)
    for image in sorted(images):
        copy("menu_images", "id,mime_type,data,created_at,pixabay_id,pixabay_page_url,pixabay_contributor",
             "id=?", image, single=True)


def opening_checks(db):
    """Generate read-only checks from the reviewed schema, not the source database."""
    tables = {r[0] for r in db.execute("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%'")}
    require(SETUP <= tables, "Missing setup tables")
    for table in sorted(tables - SETUP):
        yield table, f'SELECT 1 FROM "{table}" LIMIT 1'
    for table, fields in ZERO_FIELDS.items():
        condition = " OR ".join(f"{f} IS NOT 0" for f in fields.split())
        yield table, f"SELECT 1 FROM {table} WHERE {condition} LIMIT 1"


def write_checks(target):
    with closing(sqlite3.connect(":memory:")) as db:
        migrate(db)
        with target.open("x") as output:
            output.write("-- Read only. Each violation flag must be 0. foreign_key_check must return no rows.\n")
            checks = [f'EXISTS({sql}) AS "{table}"' for table, sql in opening_checks(db)]
            # Keep each statement small and within D1 limits. No customer fields are returned.
            for start in range(0, len(checks), 10):
                output.write("SELECT " + ",\n       ".join(checks[start:start+10]) + ";\n")
            output.write("SELECT (SELECT count(*) FROM restaurants) != (SELECT count(*) FROM partner_totals) AS missing_partner_totals,\n"
                         "       (SELECT count(*) FROM riders) != (SELECT count(*) FROM rider_net) AS missing_rider_totals;\n"
                         "PRAGMA foreign_key_check;\n")


def verify(db):
    require(db.execute("PRAGMA integrity_check").fetchone()[0] == "ok", "Integrity check failed")
    require(not db.execute("PRAGMA foreign_key_check").fetchone(), "Broken foreign keys")
    checks = list(opening_checks(db))
    for table, sql in checks:
        require(not db.execute(sql).fetchone(), f"Nonzero opening state: {table}")
    require(not db.execute("SELECT 1 FROM users WHERE password_hash IS NOT NULL LIMIT 1").fetchone(),
            "Source credentials found")
    counts = {t: db.execute(f"SELECT COUNT(*) FROM {t}").fetchone()[0] for t in
              ("users", "restaurants", "menu_items", "riders", "partner_totals", "rider_net")}
    require(counts["restaurants"] == counts["partner_totals"] and counts["riders"] == counts["rider_net"],
            "Missing opening accounts")
    return {"setup": counts, "empty_activity_tables": len(checks) - len(ZERO_FIELDS),
            "opening_balance_poisha": 0, "pending_withdrawals": 0, "support_tickets": 0}


def build(target, source=None, approved=None):
    require((source is None) == (approved is None), "Source and approval manifest must be supplied together")
    # Exclusive creation prevents accidentally opening a live or existing database for writing.
    os.close(os.open(target, os.O_CREAT | os.O_EXCL | os.O_WRONLY, 0o600))
    try:
        with closing(sqlite3.connect(target)) as db:
            migrate(db)
            with db:
                if source is not None:
                    with closing(sqlite3.connect(source.resolve().as_uri() + "?mode=ro", uri=True)) as src:
                        import_approved(db, src, approved)
                return verify(db)
    except BaseException:
        target.unlink(missing_ok=True)
        raise


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("target", type=Path)
    parser.add_argument("--checks-only", action="store_true", help="Write read-only D1 verification SQL instead")
    parser.add_argument("--source", type=Path, help="Read-only SQLite snapshot, never an SQL script")
    parser.add_argument("--approved", type=Path, help="Private JSON file listing approved IDs")
    args = parser.parse_args()
    if args.checks_only:
        require(not args.source and not args.approved, "Checks use the reviewed migration chain only")
        write_checks(args.target)
    else:
        manifest = json.loads(args.approved.read_text()) if args.approved else None
        print(json.dumps(build(args.target, args.source, manifest), indent=2))
