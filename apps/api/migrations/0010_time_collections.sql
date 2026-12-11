-- Dynamic time-based promotional collections (generalizes Late-Night).
-- One shared merchandising model: discovery_collections holds the
-- schedule (Asia/Dhaka HH:MM + day-of-week + campaign window), and
-- home_placements rows with section_key='collection' + collection_id
-- pin specific restaurants/products into a collection. Existing
-- late_night placements migrate into the seeded Late-Night collection.

CREATE TABLE IF NOT EXISTS discovery_collections (
  id TEXT PRIMARY KEY,
  slug TEXT NOT NULL UNIQUE,
  title TEXT NOT NULL,
  description TEXT,
  banner_image_id TEXT REFERENCES menu_images(id) ON DELETE SET NULL,
  start_time TEXT NOT NULL,
  end_time TEXT NOT NULL,
  days_of_week TEXT NOT NULL DEFAULT '[]',
  campaign_starts_at INTEGER,
  campaign_ends_at INTEGER,
  display_order INTEGER NOT NULL DEFAULT 0,
  is_active INTEGER NOT NULL DEFAULT 1,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

INSERT OR IGNORE INTO discovery_collections
  (id, slug, title, description, start_time, end_time, days_of_week, display_order, is_active, created_at, updated_at)
VALUES
  ('coll-morning',    'morning-deals',    'Morning Deals',     'Breakfast, paratha, eggs, sandwiches, tea & coffee', '06:00', '11:00', '[]', 1, 1, 1735689600000, 1735689600000),
  ('coll-lunch',      'lunch-specials',   'Lunch Specials',    'Biryani, rice meals and lunch combos',               '11:00', '15:00', '[]', 2, 1, 1735689600000, 1735689600000),
  ('coll-afternoon',  'afternoon-treats', 'Afternoon Treats',  'Snacks, desserts, tea, coffee and burgers',          '15:00', '18:00', '[]', 3, 1, 1735689600000, 1735689600000),
  ('coll-evening',    'evening-cravings', 'Evening Cravings',  'Pizza, burgers, kebabs, grilled chicken, family meals','18:00', '22:00', '[]', 4, 1, 1735689600000, 1735689600000),
  ('coll-late-night', 'late-night',       'Late Night',        'Open now while the city sleeps',                       '22:00', '06:00', '[]', 5, 1, 1735689600000, 1735689600000);

-- Rebuild home_placements with the expanded section CHECK + collection FK
-- (SQLite cannot alter a CHECK constraint in place).
CREATE TABLE home_placements_new (
  id TEXT PRIMARY KEY,
  section_key TEXT NOT NULL CHECK (section_key IN (
    'popular_restaurants', 'featured_products', 'try_something_new', 'fast_delivery', 'late_night', 'collection'
  )),
  restaurant_id TEXT REFERENCES restaurants(id) ON DELETE CASCADE,
  menu_item_id TEXT REFERENCES menu_items(id) ON DELETE CASCADE,
  collection_id TEXT REFERENCES discovery_collections(id) ON DELETE CASCADE,
  sort_order INTEGER NOT NULL DEFAULT 0,
  is_active INTEGER NOT NULL DEFAULT 1,
  starts_at INTEGER,
  ends_at INTEGER,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
INSERT INTO home_placements_new
  (id, section_key, restaurant_id, menu_item_id, collection_id, sort_order, is_active, starts_at, ends_at, created_at, updated_at)
SELECT id, section_key, restaurant_id, menu_item_id, NULL, sort_order, is_active, starts_at, ends_at, created_at, updated_at
FROM home_placements;
DROP TABLE home_placements;
ALTER TABLE home_placements_new RENAME TO home_placements;
CREATE INDEX idx_home_placements_section ON home_placements(section_key, is_active, sort_order);
CREATE INDEX idx_home_placements_collection ON home_placements(collection_id, is_active, sort_order);

-- Migrate existing Late-Night pins into the generalized collection.
UPDATE home_placements SET section_key = 'collection', collection_id = 'coll-late-night'
WHERE section_key = 'late_night';
