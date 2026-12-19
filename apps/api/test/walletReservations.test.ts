import { describe, expect, it } from "vitest";
import { execFileSync } from "node:child_process";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import { reserveWalletFunds } from "../src/lib/wallet";

const MIGRATIONS_DIR = join(dirname(fileURLToPath(import.meta.url)), "..", "migrations");

const SQLITE_SCRIPT = `
import sqlite3, sys, os, json
migdir = sys.argv[1]
con = sqlite3.connect(':memory:')
con.execute('PRAGMA foreign_keys = ON')
for f in sorted(name for name in os.listdir(migdir) if name.endswith('.sql')):
    with open(os.path.join(migdir, f)) as stream:
        con.executescript(stream.read())
con.execute("INSERT INTO users (id,email,role,created_at,updated_at) VALUES ('u','u@example.test','customer',1,1)")
con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,created_at) VALUES ('seed','u','manual_adjustment',100000,'seed',1)")
price = con.execute("SELECT price_poisha FROM subscription_plans WHERE id='plan-plus'").fetchone()[0]

# A stale hold was released. Replaying its source must fail before a subscription can be inserted.
con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,created_at) VALUES ('res-expired','u','reservation',?,'wallet-reservation:subscription:expired-key',2)", (price,))
con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,reservation_id,reason,created_at) VALUES ('rel-expired','u','release',?,'release:res-expired','res-expired','expired',3)", (price,))
con.commit()
expired_error = ''
try:
    con.execute('BEGIN')
    con.execute("INSERT OR IGNORE INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,reservation_id,created_at) VALUES ('deb-expired','u','debit',?,'debit:res-expired','res-expired',4)", (price,))
    con.execute("INSERT INTO user_subscriptions (id,user_id,plan_id,status,starts_at,ends_at,purchase_key,created_at,updated_at) VALUES ('sub-expired','u','plan-plus','active',4,99,'expired-key',4,4)")
    con.commit()
except sqlite3.Error as e:
    con.rollback()
    expired_error = str(e)
expired_subs = con.execute("SELECT COUNT(*) FROM user_subscriptions WHERE purchase_key='expired-key'").fetchone()[0]
expired_debits = con.execute("SELECT COUNT(*) FROM wallet_ledger WHERE reservation_id='res-expired' AND kind='debit'").fetchone()[0]

# An open reservation alone is not payment: a subscription insert without its
# matching debit must abort and roll back.
con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,created_at) VALUES ('res-no-debit','u','reservation',?,'wallet-reservation:subscription:no-debit-key',4)", (price,))
con.commit()
no_debit_error = ''
try:
    con.execute('BEGIN')
    con.execute("INSERT INTO user_subscriptions (id,user_id,plan_id,status,starts_at,ends_at,purchase_key,created_at,updated_at) VALUES ('sub-no-debit','u','plan-plus','active',4,99,'no-debit-key',4,4)")
    con.commit()
except sqlite3.Error as e:
    con.rollback()
    no_debit_error = str(e)
no_debit_subs = con.execute("SELECT COUNT(*) FROM user_subscriptions WHERE purchase_key='no-debit-key'").fetchone()[0]
con.execute("INSERT OR IGNORE INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,reservation_id,reason,created_at) VALUES ('rel-no-debit','u','release',?,'release:res-no-debit','res-no-debit','failed batch cleanup',5)", (price,))
con.commit()

# An active reservation can be debited and subscribed in one ordered transaction.
con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,created_at) VALUES ('res-active','u','reservation',?,'wallet-reservation:subscription:active-key',5)", (price,))
con.commit()
con.execute('BEGIN')
con.execute("INSERT OR IGNORE INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,reservation_id,created_at) VALUES ('deb-active','u','debit',?,'debit:res-active','res-active',6)", (price,))
con.execute("INSERT INTO user_subscriptions (id,user_id,plan_id,status,starts_at,ends_at,purchase_key,created_at,updated_at) VALUES ('sub-active','u','plan-plus','active',6,99,'active-key',6,6)")
con.commit()

# Debit wins against a later TTL release; the release trigger suppresses it.
# A second different-key concurrent plan can reserve funds but cannot commit
# another active subscription; batch rollback leaves only a hold, which the
# caller releases on conflict.
pro_price = con.execute("SELECT price_poisha FROM subscription_plans WHERE id='plan-pro'").fetchone()[0]
con.execute("INSERT INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,created_at) VALUES ('res-second','u','reservation',?,'wallet-reservation:subscription:second-key',7)", (pro_price,))
con.commit()
second_active_error = ''
try:
    con.execute('BEGIN')
    con.execute("INSERT OR IGNORE INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,reservation_id,created_at) VALUES ('deb-second','u','debit',?,'debit:res-second','res-second',8)", (pro_price,))
    con.execute("INSERT INTO user_subscriptions (id,user_id,plan_id,status,starts_at,ends_at,purchase_key,created_at,updated_at) VALUES ('sub-second','u','plan-pro','active',8,99,'second-key',8,8)")
    con.commit()
except sqlite3.Error as e:
    con.rollback()
    second_active_error = str(e)
second_subscription_count = con.execute("SELECT COUNT(*) FROM user_subscriptions WHERE user_id='u' AND status='active'").fetchone()[0]
second_debit_count = con.execute("SELECT COUNT(*) FROM wallet_ledger WHERE reservation_id='res-second' AND kind='debit'").fetchone()[0]
con.execute("INSERT OR IGNORE INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,reservation_id,reason,created_at) VALUES ('rel-second','u','release',?,'release:res-second','res-second','active-plan-conflict',9)", (pro_price,))
con.commit()

con.execute("INSERT OR IGNORE INTO wallet_ledger (id,user_id,kind,amount_poisha,source_key,reservation_id,reason,created_at) VALUES ('rel-active','u','release',?,'release:res-active','res-active','expired',10)", (price,))
active_release_rows = con.execute("SELECT COUNT(*) FROM wallet_ledger WHERE reservation_id='res-active' AND kind='release'").fetchone()[0]
available = con.execute("SELECT COALESCE(SUM(CASE WHEN kind IN ('refund_credit','reversal','release') THEN amount_poisha WHEN kind='manual_adjustment' THEN amount_poisha WHEN kind='reservation' THEN -amount_poisha ELSE 0 END),0) FROM wallet_ledger WHERE user_id='u'").fetchone()[0]
reserved = con.execute("SELECT COALESCE(SUM(CASE WHEN kind='reservation' THEN amount_poisha WHEN kind IN ('debit','release') THEN -amount_poisha ELSE 0 END),0) FROM wallet_ledger WHERE user_id='u'").fetchone()[0]
print(json.dumps({'expired_error': expired_error, 'expired_subscriptions': expired_subs, 'expired_debits': expired_debits, 'no_debit_error': no_debit_error, 'no_debit_subscriptions': no_debit_subs, 'active_subscription': con.execute("SELECT COUNT(*) FROM user_subscriptions WHERE purchase_key='active-key'").fetchone()[0], 'second_active_error': second_active_error, 'second_subscription_count': second_subscription_count, 'second_debit_count': second_debit_count, 'active_release_rows': active_release_rows, 'available': available, 'reserved': reserved}))
`;

type SqliteOutcome = {
  expired_error: string;
  expired_subscriptions: number;
  expired_debits: number;
  no_debit_error: string;
  no_debit_subscriptions: number;
  active_subscription: number;
  second_active_error: string;
  second_subscription_count: number;
  second_debit_count: number;
  active_release_rows: number;
  available: number;
  reserved: number;
};

function runSqlite(): SqliteOutcome {
  const output = execFileSync("python3", ["-c", SQLITE_SCRIPT, MIGRATIONS_DIR], { encoding: "utf8" });
  return JSON.parse(output.trim().split("\n").pop() ?? "{}") as SqliteOutcome;
}

describe("wallet reservation lifecycle guards", () => {
  it("does not reuse a released reservation to debit or activate a subscription", () => {
    const result = runSqlite();
    expect(result.expired_error).toMatch(/wallet_reservation_not_active/);
    expect(result.expired_subscriptions).toBe(0);
    expect(result.expired_debits).toBe(0);
    expect(result.no_debit_error).toMatch(/subscription_wallet_debit_required/);
    expect(result.no_debit_subscriptions).toBe(0);
  });

  it("allows an active reservation debit and subscription in one ordered transaction", () => {
    const result = runSqlite();
    expect(result.active_subscription).toBe(1);
    expect(result.second_active_error).toMatch(/UNIQUE/i);
    expect(result.second_subscription_count).toBe(1);
    expect(result.second_debit_count).toBe(0);
    expect(result.available).toBe(100_000 - 19_900);
    expect(result.reserved).toBe(0);
  });

  it("does not release a reservation after the debit wins", () => {
    const result = runSqlite();
    expect(result.active_release_rows).toBe(0);
    expect(result.reserved).toBe(0);
  });
});

function reserveDb(existing: { id: string; amount_poisha: number; has_debit: number; has_release: number }) {
  return {
    prepare(sql: string) {
      return {
        bind(...binds: unknown[]) {
          return {
            async all() {
              return { results: [] };
            },
            async run() {
              if (sql.includes("INSERT OR IGNORE INTO wallet_accounts")) return { success: true, meta: { changes: 0 } };
              if (sql.includes("INSERT INTO wallet_ledger") && sql.includes("'reservation'")) return { success: true, meta: { changes: 0 } };
              return { success: true, meta: { changes: 0 } };
            },
            async first() {
              if (sql.includes("FROM wallet_ledger r") && sql.includes("has_release")) {
                expect(binds).toEqual(["u", "wallet-reservation:subscription:key-12345"]);
                return existing;
              }
              return null;
            },
          };
        },
      };
    },
  } as unknown as D1Database;
}

describe("reserveWalletFunds settled replay handling", () => {
  it("returns terminal expired/consumed errors instead of replaying them as active holds", async () => {
    const expired = await reserveWalletFunds(
      reserveDb({ id: "res-1", amount_poisha: 19_900, has_debit: 0, has_release: 1 }),
      "u", 19_900, { idempotencyKey: "subscription:key-12345" },
    );
    expect(expired).toEqual({ ok: false, status: 409, error: "wallet_reservation_expired" });

    const consumed = await reserveWalletFunds(
      reserveDb({ id: "res-2", amount_poisha: 19_900, has_debit: 1, has_release: 0 }),
      "u", 19_900, { idempotencyKey: "subscription:key-12345" },
    );
    expect(consumed).toEqual({ ok: false, status: 409, error: "wallet_reservation_consumed" });
  });
});
