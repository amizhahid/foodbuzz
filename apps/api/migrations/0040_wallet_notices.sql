ALTER TABLE wallet_funding ADD COLUMN rejection_reason TEXT;

CREATE TABLE user_notices (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  kind TEXT NOT NULL,
  title TEXT NOT NULL,
  body TEXT NOT NULL,
  order_id TEXT,
  workspace TEXT,
  order_code TEXT,
  created_at INTEGER NOT NULL,
  read_at INTEGER
);
CREATE INDEX notices_recent ON user_notices(user_id, created_at DESC, id DESC);
