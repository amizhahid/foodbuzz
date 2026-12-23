import { execFileSync } from "node:child_process";
import { it } from "vitest";

it("opens approved accounts and stock at zero while preserving the original ledger and support history", () => {
  execFileSync("python3", ["-B", "-c", `
from pathlib import Path
from tempfile import TemporaryDirectory
from contextlib import closing
import sqlite3
from scripts.launch_database import build, migrate, verify, write_checks

with TemporaryDirectory() as tmp:
    source, target = Path(tmp)/"source.sqlite", Path(tmp)/"launch.sqlite"
    with closing(sqlite3.connect(source)) as db:
        migrate(db)
        db.executescript("""
        INSERT INTO users(id,email,role,created_at,updated_at,password_hash) VALUES
          ('owner','o@example.test','restaurant',1,1,'test-only'),
          ('driver','r@example.test','rider',1,1,NULL),
          ('guest','c@example.test','customer',1,1,NULL),
          ('demo','a@example.test','admin',1,1,NULL);
        INSERT INTO riders(id,user_id,is_active,is_verified,is_online,current_lat,created_at,updated_at)
          VALUES('rd','driver',1,1,1,22,1,1);
        INSERT INTO restaurants(id,name,slug,owner_user_id,is_active,is_open,rating_avg,rating_count,commission_percent,created_at,updated_at)
          VALUES('shop','Shop','shop','owner',1,1,4.7,12,11,1,1);
        INSERT INTO menu_images(id,mime_type,data,created_at) VALUES ('image','image/png',X'01',1);
        INSERT INTO categories(id,restaurant_id,name) VALUES('cat','shop','Food');
        INSERT INTO menu_items(id,restaurant_id,category_id,name,price_poisha,stock_quantity,image_url,created_at,updated_at)
          VALUES('product','shop','cat','Rice',12500,8,'https://foodbuzz-api-staging.example/v1/partner/images/image',1,1);
        INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,rider_id,payment_method,
            payment_status,subtotal_poisha,delivery_fee_poisha,total_poisha,placed_at,updated_at)
          VALUES('order','TEST','guest','shop','platform','placed','rd','cod','paid',100000,4000,104000,1,1);
        UPDATE orders SET status='delivered' WHERE id='order';
        INSERT INTO partner_requests(id,restaurant_id,owner,request_key,kind,method,amount,account,created_at,due_at)
          VALUES('withdraw','shop','owner','req','withdrawal','cash',79900,'',1,2);
        INSERT INTO wallet_accounts VALUES('guest',1,1);
        INSERT INTO wallet_ledger(id,user_id,kind,amount_poisha,admin_id,reason,created_at)
          VALUES('entry','guest','manual_adjustment',1,'demo','sample',1);
        INSERT INTO support_tickets(id,user_id,subject,created_at,updated_at) VALUES('ticket','guest','Test',1,1);
        """)
        assert db.execute("SELECT reserved FROM partner_totals").fetchone() == (79900,)
        assert db.execute("SELECT balance FROM rider_net").fetchone()[0] > 0
    original = source.read_bytes()
    approved = {"users":["owner","driver","guest"],"restaurants":["shop"],"riders":["rd"]}
    result = build(target,source,approved)
    assert result["setup"]["users"] == 3
    assert result["opening_balance_poisha"] == 0
    assert original == source.read_bytes()
    checks = Path(tmp)/"opening.sql"
    write_checks(checks)
    statements = [s for s in checks.read_text().split(";") if s.strip()]
    def violations(db):
        return [name for sql in statements for cursor in [db.execute(sql)]
                for row in cursor for (name,*_), flag in zip(cursor.description,row) if flag]
    with closing(sqlite3.connect(target)) as db:
        assert not violations(db)
        assert db.execute("SELECT price_poisha,stock_quantity,image_url FROM menu_items").fetchone() == (12500,8,'/v1/partner/images/image')
        assert db.execute("SELECT count(*) FROM menu_images").fetchone() == (1,)
        assert db.execute("SELECT commission_percent,balance,reserved FROM restaurants r JOIN partner_balances b ON b.id=r.id").fetchone() == (11,0,0)
        assert db.execute("SELECT is_online,current_lat FROM riders").fetchone() == (0,None)
        assert db.execute("SELECT balance FROM rider_net").fetchone() == (0,)
        assert db.execute("SELECT COUNT(*) FROM users WHERE role='admin'").fetchone() == (0,)
        for table in ('support_tickets','partner_requests','orders','wallet_ledger','wallet_accounts','rider_fee_credits'):
            assert not db.execute("SELECT 1 FROM "+table).fetchone()
        db.execute("UPDATE partner_totals SET reserved=1")
        assert "partner_totals" in violations(db)
        try:
            verify(db)
        except ValueError as exc:
            assert "partner_totals" in str(exc)
        else:
            raise AssertionError("One poisha was missed")
    try:
        build(source)
    except FileExistsError:
        pass
    else:
        raise AssertionError("An existing DB could be overwritten")
    invalid = Path(tmp)/"incomplete.sqlite"
    try:
        build(invalid,source,{**approved,"users":["driver"]})
    except sqlite3.IntegrityError:
        assert not invalid.exists()
    else:
        raise AssertionError("Imported a business missing its owner")
`]);
});
