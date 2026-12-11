-- Homepage slider banners (admin-managed from the admin panel).
-- target_type: none | category | restaurant | promo
-- target_value: category keyword, restaurant id, or promo code (nullable).

CREATE TABLE IF NOT EXISTS home_banners (
  id TEXT PRIMARY KEY,
  title TEXT NOT NULL,
  subtitle TEXT,
  image_url TEXT,
  cta_label TEXT,
  target_type TEXT NOT NULL DEFAULT 'none' CHECK (target_type IN ('none','category','restaurant','promo')),
  target_value TEXT,
  sort_order INTEGER NOT NULL DEFAULT 0,
  is_active INTEGER NOT NULL DEFAULT 1,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX idx_home_banners_active ON home_banners(is_active, sort_order, created_at);
