-- Hybrid automatic rider assignment: one active offer per order at a time
-- (partial unique index), full offer history retained. Orders keep using
-- rider_id as the assignment source of truth; offers are process state.
-- Additive only — no changes to existing order/rider records.

CREATE TABLE rider_assignment_offers (
  id TEXT PRIMARY KEY,
  order_id TEXT NOT NULL REFERENCES orders(id),
  rider_id TEXT NOT NULL REFERENCES riders(id),
  status TEXT NOT NULL DEFAULT 'offered'
    CHECK (status IN ('offered', 'accepted', 'declined', 'expired', 'cancelled')),
  offered_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  responded_at INTEGER,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE UNIQUE INDEX idx_assignment_offer_active
  ON rider_assignment_offers(order_id) WHERE status = 'offered';
CREATE INDEX idx_assignment_rider_status
  ON rider_assignment_offers(rider_id, status, expires_at);
CREATE INDEX idx_assignment_order_created
  ON rider_assignment_offers(order_id, created_at);
