-- Idempotency store for POST /v1/orders/:id/reorder ("Buy again").
-- One row per (user, client-generated key): a repeated call with the same
-- key replays the stored per-item result instead of adding twice.
CREATE TABLE IF NOT EXISTS reorder_requests (
  user_id TEXT NOT NULL REFERENCES users(id),
  idempotency_key TEXT NOT NULL,
  order_id TEXT NOT NULL,
  result_json TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, idempotency_key)
);
