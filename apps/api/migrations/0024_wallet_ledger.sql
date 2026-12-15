-- Tender representation: orders.payment_method has a CHECK constraint
-- from 0001 that cannot be altered in place (SQLite/D1 cannot rebuild the
-- table safely here), so the effective tender lives in new tender_type
-- columns (own CHECK allows 'wallet'); payment_method remains the legacy
-- rail value ('wallet' orders store 'cod' there and are identified by
-- tender_type). All app logic reads COALESCE(tender_type, payment_method).
ALTER TABLE orders ADD COLUMN tender_type TEXT CHECK (tender_type IS NULL OR tender_type IN ('cod', 'bkash', 'nagad', 'wallet'));
ALTER TABLE parent_orders ADD COLUMN tender_type TEXT CHECK (tender_type IS NULL OR tender_type IN ('cod', 'bkash', 'nagad', 'wallet'));
UPDATE orders SET tender_type = payment_method;
UPDATE parent_orders SET tender_type = payment_method;

-- FoodBuzz Wallet: account + immutable ledger.
-- Balances are DERIVED from ledger entries (never stored as authoritative
-- counters): available = credits(refund_credit/reversal/release/manual
-- adjustment signed) - reservations; debits consume reservations.
-- wallet_accounts is the per-customer account record only.
CREATE TABLE IF NOT EXISTS wallet_accounts (
  user_id TEXT PRIMARY KEY REFERENCES users(id),
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS wallet_ledger (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id),
  kind TEXT NOT NULL CHECK (kind IN ('refund_credit','manual_adjustment','reservation','debit','release','reversal')),
  -- Signed for manual_adjustment (positive credit / negative debit);
  -- strictly positive for every other kind. Integer poisha only.
  amount_poisha INTEGER NOT NULL CHECK (amount_poisha != 0 AND (kind = 'manual_adjustment' OR amount_poisha > 0)),
  source_key TEXT,
  order_id TEXT REFERENCES orders(id),
  parent_order_id TEXT REFERENCES parent_orders(id),
  reservation_id TEXT,
  refund_id TEXT REFERENCES refunds(id),
  admin_id TEXT REFERENCES users(id),
  reason TEXT,
  idempotency_key TEXT,
  created_at INTEGER NOT NULL
);

-- Exactly-once per (user, kind, source): duplicate callbacks/retries/
-- concurrent duplicate calls conflict here instead of double-applying.
CREATE UNIQUE INDEX IF NOT EXISTS idx_wallet_ledger_source
  ON wallet_ledger(user_id, kind, source_key) WHERE source_key IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_wallet_ledger_user_created
  ON wallet_ledger(user_id, created_at DESC, id DESC);
CREATE INDEX IF NOT EXISTS idx_wallet_ledger_order ON wallet_ledger(order_id);
CREATE INDEX IF NOT EXISTS idx_wallet_ledger_parent ON wallet_ledger(parent_order_id);
CREATE INDEX IF NOT EXISTS idx_wallet_ledger_reservation ON wallet_ledger(reservation_id);
