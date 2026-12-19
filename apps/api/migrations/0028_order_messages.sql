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
  -- Client-generated send key (AI1 M3): scoped per sender+thread for
  -- exactly-once chat sends under response-loss retries.
  client_message_id TEXT,
  CHECK ((order_id IS NOT NULL) != (parent_order_id IS NOT NULL))
);
CREATE INDEX idx_order_messages_order ON order_messages(order_id, created_at, id);
CREATE INDEX idx_order_messages_parent ON order_messages(parent_order_id, created_at, id);
CREATE UNIQUE INDEX idx_order_messages_client_order
  ON order_messages(sender_user_id, order_id, client_message_id)
  WHERE client_message_id IS NOT NULL AND order_id IS NOT NULL;
CREATE UNIQUE INDEX idx_order_messages_client_parent
  ON order_messages(sender_user_id, parent_order_id, client_message_id)
  WHERE client_message_id IS NOT NULL AND parent_order_id IS NOT NULL;
