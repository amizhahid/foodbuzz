-- ONE global category registry shared by every restaurant (additive).
--
-- global_categories holds the single platform-level definition per
-- category (permanent id, name, description, image, display order,
-- active flag). menu_items reference it via global_category_id;
-- restaurant-specific rows in `categories` remain ONLY for custom
-- categories that have no global equivalent (clearly separated, see
-- routes/categories.ts). No per-restaurant copies are ever created.
--
-- Existing-data mapping (explicit, conservative): a restaurant
-- category maps to a global category ONLY on exact normalized-name
-- match (lower(trim(name))) or one of the documented synonyms below.
-- Ambiguous names observed in production/staging inventories
-- ('biriyani' typo variant, 'tea & drinks') and non-global names
-- ('Sides', 'Cafe', 'Bowls', 'Fast Food', 'Fries', 'Specials') stay
-- custom and are NEVER merged by similarity. Items keep their
-- original category_id untouched; global_category_id is additive.
-- Rollback: UPDATE menu_items SET global_category_id = NULL; the new
-- table/column are then inert (old clients never read them).

CREATE TABLE IF NOT EXISTS global_categories (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  description TEXT,
  image_url TEXT,
  sort_order INTEGER NOT NULL DEFAULT 0,
  is_active INTEGER NOT NULL DEFAULT 1,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

INSERT OR IGNORE INTO global_categories (id, name, description, sort_order, is_active, created_at, updated_at) VALUES
  ('biryani',     'Biryani',       'Kacchi, tehari and layered rice specials', 10,  1, 1735689600000, 1735689600000),
  ('grill-kebab', 'Grill & Kebab', 'Charcoal grills, kebabs and tikka',        20,  1, 1735689600000, 1735689600000),
  ('burgers',     'Burgers',       'Burgers and smashed patties',              30,  1, 1735689600000, 1735689600000),
  ('pizza',       'Pizza',         'Wood-fired and pan pizzas',                40,  1, 1735689600000, 1735689600000),
  ('bengali',     'Bengali',       'Homestyle Bengali thalis and curries',     50,  1, 1735689600000, 1735689600000),
  ('haleem',      'Haleem',        'Slow-cooked haleem specials',              60,  1, 1735689600000, 1735689600000),
  ('tea-coffee',  'Tea & Coffee',  'Tea, coffee and cafe drinks',              70,  1, 1735689600000, 1735689600000),
  ('healthy',     'Healthy',       'Salads, bowls and lighter meals',          80,  1, 1735689600000, 1735689600000),
  ('drinks',      'Drinks',        'Juices, borhani and cold drinks',          90,  1, 1735689600000, 1735689600000),
  ('desserts',    'Desserts',      'Sweets, cakes and desserts',               100, 1, 1735689600000, 1735689600000),
  ('chicken',     'Chicken',       'Chicken specials',                         110, 1, 1735689600000, 1735689600000),
  ('beef',        'Beef',          'Beef specials',                            120, 1, 1735689600000, 1735689600000),
  ('fish',        'Fish',          'Fish and seafood specials',                130, 1, 1735689600000, 1735689600000),
  ('snacks',      'Snacks',        'Snacks and light bites',                   140, 1, 1735689600000, 1735689600000),
  ('other',       'Other',         'Everything else',                          999, 1, 1735689600000, 1735689600000);

ALTER TABLE menu_items ADD COLUMN global_category_id TEXT REFERENCES global_categories(id);

-- Explicit mapping of existing restaurant categories (exact normalized
-- names + documented synonyms only). Everything else stays custom.
UPDATE menu_items SET global_category_id = 'biryani'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('biryani', 'kacchi'));
UPDATE menu_items SET global_category_id = 'grill-kebab'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('grill & kebab', 'grill and kebab', 'kebab', 'kabab', 'grill'));
UPDATE menu_items SET global_category_id = 'burgers'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('burgers', 'burger'));
UPDATE menu_items SET global_category_id = 'pizza'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('pizza'));
UPDATE menu_items SET global_category_id = 'bengali'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('bengali', 'thali'));
UPDATE menu_items SET global_category_id = 'haleem'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('haleem'));
UPDATE menu_items SET global_category_id = 'tea-coffee'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('tea & coffee', 'tea and coffee', 'tea', 'coffee'));
UPDATE menu_items SET global_category_id = 'healthy'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('healthy', 'salad'));
UPDATE menu_items SET global_category_id = 'drinks'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('drinks', 'drink', 'beverages', 'beverage', 'juice'));
UPDATE menu_items SET global_category_id = 'desserts'
  WHERE global_category_id IS NULL AND category_iD IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('desserts', 'dessert', 'sweet', 'sweets', 'cake'));
UPDATE menu_items SET global_category_id = 'chicken'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('chicken'));
UPDATE menu_items SET global_category_id = 'beef'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('beef'));
UPDATE menu_items SET global_category_id = 'fish'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('fish', 'seafood'));
UPDATE menu_items SET global_category_id = 'snacks'
  WHERE global_category_id IS NULL AND category_id IN (
    SELECT id FROM categories WHERE lower(trim(name)) IN ('snacks', 'snack'));

CREATE INDEX idx_menu_items_global_category ON menu_items(global_category_id);
CREATE INDEX idx_global_categories_active ON global_categories(is_active, sort_order);

-- Collections can target global categories (cuisine matching by ID,
-- never by name text).
ALTER TABLE discovery_collections ADD COLUMN cuisine_ids TEXT NOT NULL DEFAULT '[]';
