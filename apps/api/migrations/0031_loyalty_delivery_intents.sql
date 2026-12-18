-- Durable delivery-time loyalty intent and fair recovery pagination (AI1 P3).
-- Existing delivered rows intentionally retain NULL markers and are not
-- retroactively awarded points. New delivery transitions persist the exact
-- points/multiplier outcome with the delivered status claim, so crash recovery
-- never recalculates against a later subscription state.
ALTER TABLE orders ADD COLUMN delivered_at INTEGER;
ALTER TABLE orders ADD COLUMN loyalty_points_earned INTEGER
  CHECK (loyalty_points_earned IS NULL OR loyalty_points_earned >= 0);
ALTER TABLE orders ADD COLUMN delivered_actor_type TEXT;
ALTER TABLE orders ADD COLUMN delivered_actor_id TEXT;

ALTER TABLE parent_orders ADD COLUMN delivered_at INTEGER;
ALTER TABLE parent_orders ADD COLUMN loyalty_points_earned INTEGER
  CHECK (loyalty_points_earned IS NULL OR loyalty_points_earned >= 0);
ALTER TABLE parent_orders ADD COLUMN delivered_actor_type TEXT;
ALTER TABLE parent_orders ADD COLUMN delivered_actor_id TEXT;

CREATE INDEX idx_orders_loyalty_recovery
  ON orders(status, delivered_at, id)
  WHERE parent_order_id IS NULL AND delivered_at IS NOT NULL AND loyalty_points_earned IS NOT NULL;
CREATE INDEX idx_parent_orders_loyalty_recovery
  ON parent_orders(status, delivered_at, id)
  WHERE delivered_at IS NOT NULL AND loyalty_points_earned IS NOT NULL;

-- Keyset state is per entity type. Generation is a compare-and-swap token so
-- overlapping scheduled invocations cannot move a newer cursor backwards.
CREATE TABLE loyalty_backfill_cursors (
  kind TEXT PRIMARY KEY CHECK (kind IN ('order', 'parent')),
  cursor_delivered_at INTEGER,
  cursor_id TEXT,
  generation INTEGER NOT NULL DEFAULT 0 CHECK (generation >= 0),
  updated_at INTEGER NOT NULL
);
INSERT OR IGNORE INTO loyalty_backfill_cursors (kind, cursor_delivered_at, cursor_id, generation, updated_at)
VALUES ('order', NULL, NULL, 0, 0), ('parent', NULL, NULL, 0, 0);
