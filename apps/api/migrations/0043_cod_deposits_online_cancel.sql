-- COD deposit ledger, rider online sessions, cancellation reasons (additive).
-- COD deposits: admin-recorded cash handovers from riders. A rider's COD
-- outstanding = delivered COD collected (all time) - deposited (all time).
CREATE TABLE IF NOT EXISTS rider_cod_deposits (
  id TEXT PRIMARY KEY,
  rider_id TEXT NOT NULL REFERENCES riders(id),
  amount_poisha INTEGER NOT NULL CHECK (amount_poisha > 0),
  receipt TEXT NOT NULL UNIQUE,
  note TEXT,
  recorded_by TEXT NOT NULL REFERENCES users(id),
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_cod_deposits_rider ON rider_cod_deposits(rider_id, created_at DESC);

CREATE VIEW rider_cod_balances AS
SELECT r.id, u.display_name AS name,
  COALESCE((SELECT SUM(total_poisha) FROM orders
    WHERE rider_id=r.id AND parent_order_id IS NULL AND status='delivered'
    AND COALESCE(tender_type,payment_method)='cod'),0)
  + COALESCE((SELECT SUM(total_poisha) FROM parent_orders
    WHERE rider_id=r.id AND status='delivered' AND COALESCE(tender_type,payment_method)='cod'),0) AS collected,
  COALESCE((SELECT SUM(amount_poisha) FROM rider_cod_deposits WHERE rider_id=r.id),0) AS deposited
FROM riders r JOIN users u ON u.id=r.user_id WHERE u.deleted_at IS NULL;

-- Online sessions: one row per online/offline toggle (from now on; history
-- before this migration is unknown and reports treat it as 0).
CREATE TABLE IF NOT EXISTS rider_online_events (
  id TEXT PRIMARY KEY,
  rider_id TEXT NOT NULL REFERENCES riders(id),
  is_online INTEGER NOT NULL CHECK (is_online IN (0, 1)),
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_rider_online_events ON rider_online_events(rider_id, created_at);

INSERT INTO rider_online_events
SELECT lower(hex(randomblob(16))), id, 1, unixepoch()*1000 FROM riders WHERE is_online=1;

CREATE TRIGGER rider_status_transition AFTER UPDATE OF is_online ON riders
WHEN OLD.is_online <> NEW.is_online
BEGIN
  INSERT INTO rider_online_events VALUES (lower(hex(randomblob(16))), NEW.id, NEW.is_online, NEW.updated_at);
END;

-- Cancellation reasons: free-text reason captured at cancel time (customer
-- app chips or admin note), reported in admin growth funnel.
ALTER TABLE orders ADD COLUMN cancel_reason TEXT;
ALTER TABLE parent_orders ADD COLUMN cancel_reason TEXT;
