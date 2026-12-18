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

describe("migration chain (fresh database)", () => {
  it("applies every migration in order without error, including 0027-0029", () => {
    const run = runFreshChain();
    expect(run.applied).toContain("0027_restaurant_busy_mode.sql");
    expect(run.applied).toContain("0028_order_messages.sql");
    expect(run.applied).toContain("0029_loyalty_subscriptions.sql");
    expect(run.applied.length).toBeGreaterThanOrEqual(29);
    for (const table of ["order_messages", "loyalty_ledger", "subscription_plans", "user_subscriptions", "restaurants", "orders", "parent_orders"]) {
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
