-- In-app order chat (Item 7), additive only.
-- A conversation is keyed to exactly one customer-facing delivery: a single
-- order (order_id) or a multi-vendor parent order (parent_order_id).
-- Participants are resolved server-side per order (customer, assigned
-- rider, owning restaurant(s), admin); there is no free-form addressing.
CREATE TABLE order_messages (
  id TEXT PRIMARY KEY,
  order_id TEXT REFERENCES orders(id) ON DELETE CASCADE,
  parent_order_id TEXT REFERENCES parent_orders(id) ON DELETE CASCADE,
  sender_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  sender_role TEXT NOT NULL CHECK (sender_role IN ('customer','rider','restaurant','admin')),
  body TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  CHECK ((order_id IS NOT NULL) XOR (parent_order_id IS NOT NULL))
);
CREATE INDEX idx_order_messages_order ON order_messages(order_id, created_at, id);
CREATE INDEX idx_order_messages_parent ON order_messages(parent_order_id, created_at, id);
