-- Multi-vendor checkout: one parent delivery order with vendor sub-orders.
-- Additive for existing data: single-vendor orders keep parent_order_id NULL
-- and behave exactly as before. rider_assignment_offers is rebuilt so an
-- offer can target a parent delivery instead of a single order.

CREATE TABLE parent_orders (
  id TEXT PRIMARY KEY,
  order_code TEXT NOT NULL UNIQUE,
  user_id TEXT NOT NULL REFERENCES users(id),
  customer_name TEXT,
  customer_phone TEXT,
  address_id TEXT,
  address_text TEXT NOT NULL,
  lat REAL,
  lng REAL,
  delivery_instructions TEXT,
  subtotal_poisha INTEGER NOT NULL DEFAULT 0,
  discount_poisha INTEGER NOT NULL DEFAULT 0,
  delivery_fee_poisha INTEGER NOT NULL DEFAULT 0,
  total_poisha INTEGER NOT NULL DEFAULT 0,
  promo_id TEXT,
  promo_code TEXT,
  payment_method TEXT NOT NULL,
  payment_status TEXT NOT NULL DEFAULT 'unpaid',
  status TEXT NOT NULL DEFAULT 'placed',
  rider_id TEXT,
  route_distance_km REAL,
  scheduled_at INTEGER,
  placed_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  created_at INTEGER NOT NULL
);

ALTER TABLE orders ADD COLUMN parent_order_id TEXT REFERENCES parent_orders(id);
ALTER TABLE orders ADD COLUMN pickup_sequence INTEGER;
ALTER TABLE payment_claims ADD COLUMN parent_order_id TEXT;

CREATE INDEX idx_orders_parent ON orders(parent_order_id, pickup_sequence);
CREATE INDEX idx_parent_orders_user ON parent_orders(user_id, placed_at DESC);
CREATE INDEX idx_parent_orders_rider ON parent_orders(rider_id, status);

-- Rebuild offers with a nullable order target + parent target.
CREATE TABLE rider_assignment_offers_new (
  id TEXT PRIMARY KEY,
  order_id TEXT REFERENCES orders(id),
  parent_order_id TEXT REFERENCES parent_orders(id),
  rider_id TEXT NOT NULL REFERENCES riders(id),
  status TEXT NOT NULL DEFAULT 'offered'
    CHECK (status IN ('offered', 'accepted', 'declined', 'expired', 'cancelled')),
  offered_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL,
  responded_at INTEGER,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

INSERT INTO rider_assignment_offers_new
  (id, order_id, parent_order_id, rider_id, status, offered_at, expires_at, responded_at, created_at, updated_at)
SELECT id, order_id, NULL, rider_id, status, offered_at, expires_at, responded_at, created_at, updated_at
FROM rider_assignment_offers;

DROP TABLE rider_assignment_offers;
ALTER TABLE rider_assignment_offers_new RENAME TO rider_assignment_offers;

CREATE UNIQUE INDEX idx_assignment_offer_active
  ON rider_assignment_offers(order_id) WHERE status = 'offered' AND order_id IS NOT NULL;
CREATE UNIQUE INDEX idx_assignment_offer_parent_active
  ON rider_assignment_offers(parent_order_id) WHERE status = 'offered' AND parent_order_id IS NOT NULL;
CREATE INDEX idx_assignment_rider_status
  ON rider_assignment_offers(rider_id, status, expires_at);
CREATE INDEX idx_assignment_order_created
  ON rider_assignment_offers(order_id, created_at);
CREATE INDEX idx_assignment_parent_created
  ON rider_assignment_offers(parent_order_id, created_at);
