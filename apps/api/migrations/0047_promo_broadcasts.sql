-- Admin promotional broadcasts: one row per campaign. Recipients receive
-- an in-app notice (plus push where registered); sending is idempotent by
-- request_key so a retried submit never double-notifies customers.
CREATE TABLE promo_broadcasts (
  id TEXT PRIMARY KEY,
  admin_id TEXT NOT NULL REFERENCES users(id),
  title TEXT NOT NULL,
  body TEXT NOT NULL,
  audience TEXT NOT NULL CHECK(audience IN ('offers','all')),
  promo_id TEXT REFERENCES promos(id),
  request_key TEXT NOT NULL UNIQUE,
  recipients INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);
CREATE INDEX promo_broadcast_history ON promo_broadcasts(created_at DESC);
