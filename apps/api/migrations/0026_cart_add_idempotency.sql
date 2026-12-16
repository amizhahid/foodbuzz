-- Idempotent cart adds: POST /v1/cart/items accepts an Idempotency-Key
-- header. The key row commits atomically with the cart write (same D1
-- batch), so a client retry after a lost response -- server applied the
-- add but the client never saw the reply -- replays as a no-op success
-- instead of double-applying the quantity. Keys are per-user; rows are
-- tiny and can be pruned by created_at once well past any retry window.
CREATE TABLE IF NOT EXISTS cart_add_requests (
  user_id TEXT NOT NULL,
  idempotency_key TEXT NOT NULL,
  menu_item_id TEXT,
  qty INTEGER,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, idempotency_key)
);
CREATE INDEX IF NOT EXISTS idx_cart_add_requests_created ON cart_add_requests(created_at);
