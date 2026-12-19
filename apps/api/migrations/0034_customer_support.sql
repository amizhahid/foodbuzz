-- Extend the legacy support_tickets table from 0001_init.sql in place.
-- Existing tickets are retained and backfilled; no support history is dropped.
ALTER TABLE support_tickets ADD COLUMN ticket_code TEXT;
ALTER TABLE support_tickets ADD COLUMN parent_order_id TEXT REFERENCES parent_orders(id);
ALTER TABLE support_tickets ADD COLUMN category TEXT NOT NULL DEFAULT 'other';
ALTER TABLE support_tickets ADD COLUMN description TEXT NOT NULL DEFAULT '';
ALTER TABLE support_tickets ADD COLUMN requested_refund_poisha INTEGER;
ALTER TABLE support_tickets ADD COLUMN refund_status TEXT NOT NULL DEFAULT 'not_requested'
  CHECK (refund_status IN ('not_requested','requested','approved','rejected','manual_pending','completed'));
ALTER TABLE support_tickets ADD COLUMN refund_reference TEXT;
ALTER TABLE support_tickets ADD COLUMN refund_amount_poisha INTEGER;
ALTER TABLE support_tickets ADD COLUMN idempotency_key TEXT;

UPDATE support_tickets
SET ticket_code = 'FB-LEGACY-' || id,
    description = COALESCE(NULLIF(body, ''), COALESCE(subject, 'Existing support request')),
    status = CASE WHEN status = 'open' THEN 'submitted' ELSE status END
WHERE ticket_code IS NULL;

CREATE UNIQUE INDEX IF NOT EXISTS idx_support_ticket_code ON support_tickets(ticket_code);
CREATE UNIQUE INDEX IF NOT EXISTS idx_support_ticket_user_idempotency
  ON support_tickets(user_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_support_tickets_user_created
  ON support_tickets(user_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_support_tickets_status_created
  ON support_tickets(status, created_at DESC);

CREATE TABLE IF NOT EXISTS support_messages (
  id TEXT PRIMARY KEY,
  ticket_id TEXT NOT NULL REFERENCES support_tickets(id) ON DELETE CASCADE,
  sender_user_id TEXT NOT NULL REFERENCES users(id),
  sender_role TEXT NOT NULL CHECK (sender_role IN ('customer','admin')),
  body TEXT NOT NULL,
  internal INTEGER NOT NULL DEFAULT 0 CHECK (internal IN (0,1)),
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_support_messages_ticket_created
  ON support_messages(ticket_id, created_at ASC);

CREATE TABLE IF NOT EXISTS support_audit (
  id TEXT PRIMARY KEY,
  ticket_id TEXT NOT NULL REFERENCES support_tickets(id) ON DELETE CASCADE,
  admin_user_id TEXT NOT NULL REFERENCES users(id),
  action TEXT NOT NULL,
  detail TEXT,
  created_at INTEGER NOT NULL
);
