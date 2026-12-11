-- Dynamic homepage discovery + merchandising (additive only).
-- eta/opening-hours are real, owner/admin-maintained data used by the
-- Fast Delivery and Late-Night discovery sections (never fabricated).
-- home_placements is the ONE shared merchandising table for manually
-- curated homepage placements (popular pins, platform-wide featured
-- products, try-something-new pins, late-night pins).

ALTER TABLE restaurants ADD COLUMN eta_minutes INTEGER;
ALTER TABLE restaurants ADD COLUMN opens_at TEXT;
ALTER TABLE restaurants ADD COLUMN closes_at TEXT;

CREATE TABLE IF NOT EXISTS home_placements (
  id TEXT PRIMARY KEY,
  section_key TEXT NOT NULL CHECK (section_key IN (
    'popular_restaurants', 'featured_products', 'try_something_new', 'fast_delivery', 'late_night'
  )),
  restaurant_id TEXT REFERENCES restaurants(id) ON DELETE CASCADE,
  menu_item_id TEXT REFERENCES menu_items(id) ON DELETE CASCADE,
  sort_order INTEGER NOT NULL DEFAULT 0,
  is_active INTEGER NOT NULL DEFAULT 1,
  starts_at INTEGER,
  ends_at INTEGER,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX idx_home_placements_section ON home_placements(section_key, is_active, sort_order);
CREATE INDEX idx_menu_items_featured ON menu_items(restaurant_id, is_featured);
