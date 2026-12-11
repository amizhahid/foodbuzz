-- Partner menu management + restaurant-scoped coupons.
-- Additive only: existing columns/APIs keep working.

-- Menu item merchandising fields
ALTER TABLE menu_items ADD COLUMN stock_status TEXT NOT NULL DEFAULT 'in_stock'
  CHECK (stock_status IN ('in_stock', 'out_of_stock'));
ALTER TABLE menu_items ADD COLUMN is_hidden INTEGER NOT NULL DEFAULT 0;
ALTER TABLE menu_items ADD COLUMN compare_at_poisha INTEGER;
ALTER TABLE menu_items ADD COLUMN prep_time_min INTEGER;
ALTER TABLE menu_items ADD COLUMN ingredients TEXT;
ALTER TABLE menu_items ADD COLUMN dietary_info TEXT;
ALTER TABLE menu_items ADD COLUMN is_featured INTEGER NOT NULL DEFAULT 0;

-- Restaurant-scoped coupons: restaurant_id NULL = platform-wide (admin) coupon.
ALTER TABLE promos ADD COLUMN restaurant_id TEXT REFERENCES restaurants(id);
ALTER TABLE promos ADD COLUMN campaign_name TEXT;
ALTER TABLE promos ADD COLUMN max_per_customer INTEGER;
CREATE INDEX idx_promos_restaurant ON promos(restaurant_id, is_active);

-- Redemption ledger: one row per order that consumed a coupon.
CREATE TABLE IF NOT EXISTS promo_redemptions (
  id TEXT PRIMARY KEY,
  promo_id TEXT NOT NULL REFERENCES promos(id) ON DELETE CASCADE,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  order_id TEXT REFERENCES orders(id) ON DELETE SET NULL,
  discount_poisha INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_redemptions_promo_user ON promo_redemptions(promo_id, user_id);
CREATE INDEX idx_redemptions_promo ON promo_redemptions(promo_id);

-- Uploaded menu images (bytes in D1 BLOB; served publicly by id).
CREATE TABLE IF NOT EXISTS menu_images (
  id TEXT PRIMARY KEY,
  mime_type TEXT NOT NULL,
  data BLOB NOT NULL,
  created_at INTEGER NOT NULL
);
