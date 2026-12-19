-- Atomic, resumable reorder execution (POST /v1/orders/:id/reorder).
-- reorder_requests rows now carry a lifecycle status: 'pending' rows store
-- {pending:true, plan:{adds,skipped}} (the claim), 'complete' rows store
-- the final {added,skipped} result for replay.
ALTER TABLE reorder_requests ADD COLUMN status TEXT NOT NULL DEFAULT 'complete';
-- One row per plan line whose cart mutation has committed. Written in the
-- SAME D1 batch as the cart mutation itself, so a line is applied at most
-- once even across crashes/retries/concurrent duplicate calls: the
-- primary-key conflict aborts the whole batch if another executor won.
CREATE TABLE IF NOT EXISTS reorder_line_progress (
  user_id TEXT NOT NULL REFERENCES users(id),
  idempotency_key TEXT NOT NULL,
  line_key TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  PRIMARY KEY (user_id, idempotency_key, line_key)
);
