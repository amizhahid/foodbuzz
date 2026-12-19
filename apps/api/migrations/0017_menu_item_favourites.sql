-- Unified favourites for food and grocery products. Existing restaurant favourites
-- remain in the legacy favourites table and are exposed by the unified API.
CREATE TABLE IF NOT EXISTS menu_item_favourites (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  menu_item_id TEXT NOT NULL REFERENCES menu_items(id) ON DELETE CASCADE,
  created_at INTEGER NOT NULL,
  UNIQUE(user_id, menu_item_id)
);
CREATE INDEX IF NOT EXISTS idx_menu_item_favourites_user_created
  ON menu_item_favourites(user_id, created_at DESC);
