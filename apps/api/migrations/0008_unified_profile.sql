-- Unified profile system (one shared architecture for all roles):
-- per-user avatar bytes, per-user settings JSON, and restaurant branding
-- references (logo / cover / gallery) pointing at the shared menu_images
-- store. Ownership is always enforced server-side (see services/profile.ts).

CREATE TABLE IF NOT EXISTS user_avatars (
  user_id TEXT PRIMARY KEY REFERENCES users(id) ON DELETE CASCADE,
  mime_type TEXT NOT NULL,
  data BLOB NOT NULL,
  updated_at INTEGER NOT NULL
);

ALTER TABLE users ADD COLUMN settings_json TEXT NOT NULL DEFAULT '{}';

ALTER TABLE restaurants ADD COLUMN logo_image_id TEXT;
ALTER TABLE restaurants ADD COLUMN cover_image_id TEXT;
ALTER TABLE restaurants ADD COLUMN gallery_image_ids TEXT NOT NULL DEFAULT '[]';
