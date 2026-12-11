-- Unified Business Partner model (additive): every existing restaurant
-- row becomes business_type='restaurant' via the column default; orders
-- snapshot the business type at placement time so history stays correct
-- even if a business is later re-typed or soft-deleted. No destructive
-- changes; FK relationships untouched (business rows are soft-deleted
-- only — see routes/admin.ts business deletion).

ALTER TABLE restaurants ADD COLUMN business_type TEXT NOT NULL DEFAULT 'restaurant'
  CHECK (business_type IN ('restaurant', 'grocery'));
ALTER TABLE orders ADD COLUMN business_type TEXT NOT NULL DEFAULT 'restaurant'
  CHECK (business_type IN ('restaurant', 'grocery'));

CREATE INDEX idx_restaurants_type_active ON restaurants(business_type, is_active, rating_avg DESC);
CREATE INDEX idx_orders_restaurant_type ON orders(restaurant_id, business_type);

CREATE TABLE business_deletion_audit (
  id TEXT PRIMARY KEY,
  business_id TEXT NOT NULL,
  business_type TEXT NOT NULL,
  admin_id TEXT NOT NULL,
  products_deleted INTEGER NOT NULL DEFAULT 0,
  products_hidden INTEGER NOT NULL DEFAULT 0,
  placements_removed INTEGER NOT NULL DEFAULT 0,
  categories_removed INTEGER NOT NULL DEFAULT 0,
  outcome TEXT NOT NULL,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_business_deletion_business ON business_deletion_audit(business_id, created_at);
