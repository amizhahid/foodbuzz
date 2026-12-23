import { describe, expect, it } from "vitest";
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";

/**
 * Priority 1 regression (AI1 H1): migration 0028 used `XOR`, which SQLite
 * does not parse, aborting the ordered migration chain before 0029.
 * This applies the COMPLETE ordered migration set to a fresh in-memory
 * SQLite database via python3's sqlite3 (the same engine family D1 uses)
 * and verifies the corrected CHECK semantics. Disposable local DB only —
 * nothing is applied to staging/production.
 */
const MIGRATIONS_DIR = join(dirname(fileURLToPath(import.meta.url)), "..", "migrations");

const PYTHON_SCRIPT = `
import sqlite3, sys, os, json
migdir = sys.argv[1]
files = sorted(f for f in os.listdir(migdir) if f.endswith('.sql'))
con = sqlite3.connect(':memory:')
applied = []
for f in files:
    with open(os.path.join(migdir, f)) as fh:
        con.executescript(fh.read())
    applied.append(f)
tables = [r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='table'")]
plans = con.execute("SELECT COUNT(*) FROM subscription_plans").fetchone()[0]
def ins(oid, pid, mid):
    con.execute(
        "INSERT INTO order_messages (id, order_id, parent_order_id, sender_user_id, sender_role, body, created_at) VALUES (?, ?, ?, ?, 'customer', 'hi', 1)",
        (mid, oid, pid, 'user-1'),
    )
checks = {}
for name, oid, pid in [('both_null', None, None), ('both_set', 'o', 'p'), ('order_only', 'o', None), ('parent_only', None, 'p')]:
    try:
        ins(oid, pid, 'm-' + name)
        con.commit()
        checks[name] = 'ok'
    except Exception as e:
        con.rollback()
        checks[name] = str(e)
print(json.dumps({'applied': applied, 'tables': tables, 'plans': plans, 'checks': checks}))
`;

interface MigrationRun {
  applied: string[];
  tables: string[];
  plans: number;
  checks: Record<string, string>;
}

function runFreshChain(): MigrationRun {
  const out = execFileSync("python3", ["-c", PYTHON_SCRIPT, MIGRATIONS_DIR], { encoding: "utf8", maxBuffer: 10 * 1024 * 1024 });
  const lastLine = out.trim().split("\n").pop() ?? "{}";
  return JSON.parse(lastLine) as MigrationRun;
}

const UPGRADE_PYTHON_SCRIPT = `
import sqlite3, sys, os, json
migdir = sys.argv[1]
files = sorted(f for f in os.listdir(migdir) if f.endswith('.sql'))
pre = [f for f in files if f < '0030_']
post = [f for f in files if f >= '0030_']
assert pre and post
con = sqlite3.connect(':memory:')
con.execute('PRAGMA foreign_keys = ON')
for f in pre:
    with open(os.path.join(migdir, f)) as fh:
        con.executescript(fh.read())
# Legacy pre-0030 data: delivered history (no delivery-intent markers),
# an active subscription, and a released wallet hold that predates triggers.
con.execute("INSERT INTO users (id,email,role,created_at,updated_at) VALUES ('u1','u1@example.test','customer',1,1)")
con.execute("INSERT INTO users (id,email,role,created_at,updated_at) VALUES ('p1','p1@example.test','restaurant',1,1)")
con.execute("INSERT INTO restaurants (id,owner_user_id,name,slug,created_at,updated_at) VALUES ('r1','p1','Legacy Kitchen','legacy-kitchen',1,1)")
con.execute("INSERT INTO orders (id,order_code,user_id,restaurant_id,delivery_type,status,placed_at,updated_at) VALUES ('legacy-o1','FB-L1','u1','r1','platform','delivered',10,10)")
con.execute("INSERT INTO parent_orders (id,order_code,user_id,address_text,payment_method,status,placed_at,created_at,updated_at) VALUES ('legacy-p1','FB-LP1','u1','Dhaka','cod','delivered',10,10,10)")
con.execute("INSERT INTO orders (id,order_code,user_id,restaurant_id,delivery_type,status,parent_order_id,placed_at,updated_at) VALUES ('legacy-s1','FB-LS1','u1','r1','platform','delivered','legacy-p1',10,10)")
con.execute("INSERT INTO user_subscriptions (id,user_id,plan_id,status,starts_at,ends_at,purchase_key,created_at,updated_at) VALUES ('legacy-sub','u1','plan-plus','active',0,9999999999999,'legacy-active-key',1,1)")
price = con.execute("SELECT price_poisha FROM subscription_plans WHERE id='plan-plus'").fetchone()[0]
con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,created_at) VALUES ('legacy-res','u1','reservation',?,'legacy-res-key',1)", (price,))
con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,reservation_id,reason,created_at) VALUES ('legacy-rel','u1','release',?,'release:legacy-res','legacy-res','expired',2)", (price,))
con.commit()
for f in post:
    with open(os.path.join(migdir, f)) as fh:
        con.executescript(fh.read())
con.commit()
def cols(table):
    return [r[1] for r in con.execute(f'PRAGMA table_info({table})')]
legacy_o = con.execute("SELECT delivered_at, loyalty_points_earned FROM orders WHERE id='legacy-o1'").fetchone()
legacy_p = con.execute("SELECT delivered_at, loyalty_points_earned FROM parent_orders WHERE id='legacy-p1'").fetchone()
cursors = dict(con.execute("SELECT kind, generation FROM loyalty_backfill_cursors").fetchall())
indexes = {r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='index'")}
triggers = {r[0] for r in con.execute("SELECT name FROM sqlite_master WHERE type='trigger'")}
legacy_sub = con.execute("SELECT status FROM user_subscriptions WHERE id='legacy-sub'").fetchone()[0]
second_active_error = ''
try:
    con.execute("INSERT INTO user_subscriptions (id,user_id,plan_id,status,starts_at,ends_at,purchase_key,created_at,updated_at) VALUES ('second-active','u1','plan-pro','active',0,9999999999999,'second-active-key',1,1)")
    con.commit()
except sqlite3.Error as e:
    con.rollback()
    second_active_error = str(e)
# With its matching wallet debit present, the one-active-plan index still wins.
pro_price = con.execute("SELECT price_poisha FROM subscription_plans WHERE id='plan-pro'").fetchone()[0]
con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,created_at) VALUES ('second-res','u1','reservation',?,'wallet-reservation:subscription:second-active-key',2)", (pro_price,))
con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,reservation_id,created_at) VALUES ('second-deb','u1','debit',?,'debit:second-res','second-res',3)", (pro_price,))
con.commit()
second_active_unique_error = ''
try:
    con.execute("INSERT INTO user_subscriptions (id,user_id,plan_id,status,starts_at,ends_at,purchase_key,created_at,updated_at) VALUES ('second-active','u1','plan-pro','active',0,9999999999999,'second-active-key',1,1)")
    con.commit()
except sqlite3.Error as e:
    con.rollback()
    second_active_unique_error = str(e)
con.execute("INSERT INTO user_subscriptions (id,user_id,plan_id,status,starts_at,ends_at,purchase_key,created_at,updated_at) VALUES ('expired-ok','u1','plan-pro','expired',0,1,'expired-key',1,1)")
con.commit()
replay_debit_error = ''
try:
    con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,reservation_id,created_at) VALUES ('legacy-deb','u1','debit',?,'debit:legacy-res','legacy-res',3)", (price,))
    con.commit()
except sqlite3.Error as e:
    con.rollback()
    replay_debit_error = str(e)
print(json.dumps({
    'pre': len(pre), 'post': post,
    'order_cols': cols('orders'), 'parent_cols': cols('parent_orders'),
    'legacy_o': list(legacy_o), 'legacy_p': list(legacy_p),
    'cursors': cursors, 'indexes': sorted(indexes), 'triggers': sorted(triggers),
    'legacy_sub': legacy_sub, 'second_active_error': second_active_error,
    'second_active_unique_error': second_active_unique_error,
    'expired_rows': con.execute("SELECT COUNT(*) FROM user_subscriptions WHERE id='expired-ok'").fetchone()[0],
    'replay_debit_error': replay_debit_error,
    'replay_debit_rows': con.execute("SELECT COUNT(*) FROM wallet_ledger WHERE id='legacy-deb'").fetchone()[0],
}))
`;

interface UpgradeRun {
  pre: number;
  post: string[];
  order_cols: string[];
  parent_cols: string[];
  legacy_o: [number | null, number | null];
  legacy_p: [number | null, number | null];
  cursors: Record<string, number>;
  indexes: string[];
  triggers: string[];
  legacy_sub: string;
  second_active_error: string;
  second_active_unique_error: string;
  expired_rows: number;
  replay_debit_error: string;
  replay_debit_rows: number;
}

function runUpgradeChain(): UpgradeRun {
  const out = execFileSync("python3", ["-c", UPGRADE_PYTHON_SCRIPT, MIGRATIONS_DIR], { encoding: "utf8", maxBuffer: 10 * 1024 * 1024 });
  return JSON.parse(out.trim().split("\n").pop() ?? "{}") as UpgradeRun;
}

describe("migration chain (fresh database)", () => {
  it("applies every migration in order without error, including 0027-0029", () => {
    const run = runFreshChain();
    expect(run.applied).toContain("0027_restaurant_busy_mode.sql");
    expect(run.applied).toContain("0028_order_messages.sql");
    expect(run.applied).toContain("0029_loyalty_subscriptions.sql");
    expect(run.applied).toContain("0030_wallet_reservation_guards.sql");
    expect(run.applied).toContain("0031_loyalty_delivery_intents.sql");
    expect(run.applied).toContain("0032_single_active_subscription.sql");
    expect(run.applied.map(name => name.slice(0, 4))).toEqual(
      run.applied.map((_, i) => String(i + 1).padStart(4, "0")),
    );
    for (const table of ["order_messages", "loyalty_ledger", "subscription_plans", "user_subscriptions", "loyalty_backfill_cursors", "restaurants", "orders", "parent_orders"]) {
      expect(run.tables, table).toContain(table);
    }
    expect(run.plans).toBe(2);
  });

  it("order_messages CHECK enforces exactly one of order_id / parent_order_id", () => {
    const run = runFreshChain();
    expect(run.checks.both_null).toMatch(/CHECK/i);
    expect(run.checks.both_set).toMatch(/CHECK/i);
    expect(run.checks.order_only).toBe("ok");
    expect(run.checks.parent_only).toBe("ok");
  });

  it("0028 contains no XOR operator (regression guard)", () => {
    const sql = readFileSync(join(MIGRATIONS_DIR, "0028_order_messages.sql"), "utf8");
    expect(sql).not.toMatch(/\bXOR\b/);
    expect(sql).toContain("(order_id IS NOT NULL) != (parent_order_id IS NOT NULL)");
  });
});

describe("migration chain (upgrade from 0029 with legacy data)", () => {
  it("applies 0030-0049 without retroactive accrual or data loss and enforces new DB invariants", () => {
    const run = runUpgradeChain();
    expect(run.pre).toBe(29);
    expect(run.post).toEqual([
      "0030_wallet_reservation_guards.sql",
      "0031_loyalty_delivery_intents.sql",
      "0032_single_active_subscription.sql",
      "0033_membership_benefits.sql",
      "0034_customer_support.sql",
      "0035_smart_order_routing.sql",
      "0036_atomic_cart_item_identity.sql",
      "0037_menu_item_favourites.sql",
      "0038_admin_operations.sql",
      "0039_wallet_funding.sql",
      "0040_wallet_notices.sql",
      "0041_delivery_otp.sql",
      "0042_tier_delivery_rates.sql",
      "0043_cod_deposits_online_cancel.sql",
      "0044_rider_settlement.sql",
      "0045_partner_wallet.sql",
      "0046_partner_totals_funnel.sql",
      "0047_promo_broadcasts.sql",
      "0048_offers_default_on.sql",
      "0049_guest_funnel.sql",
    ]);
    // Legacy delivered history is preserved but deliberately not backfilled.
    for (const col of ["delivered_at", "loyalty_points_earned", "delivered_actor_type", "delivered_actor_id"]) {
      expect(run.order_cols).toContain(col);
      expect(run.parent_cols).toContain(col);
    }
    expect(run.legacy_o).toEqual([null, null]);
    expect(run.legacy_p).toEqual([null, null]);
    expect(run.cursors).toEqual({ order: 0, parent: 0 });
    for (const idx of ["idx_orders_loyalty_recovery", "idx_parent_orders_loyalty_recovery", "idx_user_one_active_subscription"]) {
      expect(run.indexes).toContain(idx);
    }
    for (const trg of ["wallet_ledger_debit_requires_active_reservation", "wallet_ledger_release_requires_open_reservation", "user_subscription_requires_wallet_debit"]) {
      expect(run.triggers).toContain(trg);
    }
    // Existing active plan survives; a concurrent second active plan is rejected;
    // expired history rows remain insertable for lazy expiry / audit.
    expect(run.legacy_sub).toBe("active");
    expect(run.second_active_error).toMatch(/subscription_wallet_debit_required/);
    expect(run.second_active_unique_error).toMatch(/UNIQUE/i);
    expect(run.expired_rows).toBe(1);
    // Trigger backstop also rejects replaying a legacy released hold.
    expect(run.replay_debit_error).toMatch(/wallet_reservation_not_active/);
    expect(run.replay_debit_rows).toBe(0);
  });
});
