-- Additive only. Historical identities, payments, messages and assignments remain intact.
ALTER TABLE users ADD COLUMN deleted_at INTEGER;
ALTER TABLE users ADD COLUMN access_version INTEGER NOT NULL DEFAULT 0;
ALTER TABLE support_tickets ADD COLUMN priority TEXT NOT NULL DEFAULT 'normal'
  CHECK(priority IN ('low','normal','high','urgent'));
ALTER TABLE support_tickets ADD COLUMN assigned_admin_id TEXT REFERENCES users(id);
ALTER TABLE support_tickets ADD COLUMN rejection_reason TEXT;
ALTER TABLE support_messages ADD COLUMN client_key TEXT;
CREATE UNIQUE INDEX support_message_retry ON support_messages(ticket_id,sender_user_id,client_key)
  WHERE client_key IS NOT NULL;
CREATE INDEX support_queue ON support_tickets(priority,status,updated_at);
ALTER TABLE order_routing_settings ADD COLUMN enabled INTEGER NOT NULL DEFAULT 1 CHECK(enabled IN (0,1));
ALTER TABLE order_routing_settings ADD COLUMN assignment_paused INTEGER NOT NULL DEFAULT 0 CHECK(assignment_paused IN (0,1));
-- NULL inherits the published assignment policy. These are the same three
-- numeric limits consumed by rankCandidates and createNextOffer.
ALTER TABLE order_routing_settings ADD COLUMN offer_timeout_sec INTEGER CHECK(offer_timeout_sec BETWEEN 10 AND 300);
ALTER TABLE order_routing_settings ADD COLUMN offer_distance_km REAL CHECK(offer_distance_km BETWEEN 1 AND 100);
ALTER TABLE order_routing_settings ADD COLUMN offer_retries INTEGER CHECK(offer_retries BETWEEN 0 AND 10);
ALTER TABLE rider_assignment_offers ADD COLUMN decision TEXT;
CREATE INDEX admin_entity_history ON audit_logs(entity_type,entity_id,created_at);

-- Close races between dispatch/checkout and a concurrent account suspension.
CREATE TRIGGER inactive_rider_order BEFORE UPDATE OF rider_id ON orders
WHEN NEW.rider_id IS NOT NULL AND NEW.rider_id IS NOT OLD.rider_id AND
  NOT EXISTS(SELECT 1 FROM riders WHERE id=NEW.rider_id AND is_active=1)
BEGIN SELECT RAISE(ABORT,'inactive_rider'); END;
CREATE TRIGGER inactive_rider_parent BEFORE UPDATE OF rider_id ON parent_orders
WHEN NEW.rider_id IS NOT NULL AND NEW.rider_id IS NOT OLD.rider_id AND
  NOT EXISTS(SELECT 1 FROM riders WHERE id=NEW.rider_id AND is_active=1)
BEGIN SELECT RAISE(ABORT,'inactive_rider'); END;
CREATE TRIGGER inactive_rider_offer BEFORE INSERT ON rider_assignment_offers
WHEN NEW.status='offered' AND NOT EXISTS(SELECT 1 FROM riders WHERE id=NEW.rider_id AND is_active=1)
BEGIN SELECT RAISE(ABORT,'inactive_rider'); END;
CREATE TRIGGER inactive_customer_order BEFORE INSERT ON orders
WHEN EXISTS(SELECT 1 FROM users WHERE id=NEW.user_id AND is_active=0)
BEGIN SELECT RAISE(ABORT,'inactive_customer'); END;
CREATE TRIGGER inactive_customer_parent BEFORE INSERT ON parent_orders
WHEN EXISTS(SELECT 1 FROM users WHERE id=NEW.user_id AND is_active=0)
BEGIN SELECT RAISE(ABORT,'inactive_customer'); END;
CREATE TRIGGER inactive_customer_ticket BEFORE INSERT ON support_tickets
WHEN EXISTS(SELECT 1 FROM users WHERE id=NEW.user_id AND is_active=0)
BEGIN SELECT RAISE(ABORT,'inactive_customer'); END;
CREATE TRIGGER deleted_wallet_guard BEFORE INSERT ON wallet_ledger
WHEN EXISTS(SELECT 1 FROM users WHERE id=NEW.user_id AND deleted_at IS NOT NULL)
BEGIN SELECT RAISE(ABORT,'account_deleted'); END;
CREATE TRIGGER deleted_account_guard BEFORE UPDATE OF is_active ON users
WHEN OLD.deleted_at IS NOT NULL AND NEW.is_active=1
BEGIN SELECT RAISE(ABORT,'account_deleted'); END;
CREATE TRIGGER inactive_rider_guard BEFORE UPDATE OF is_active,is_online ON riders
WHEN (NEW.is_active=1 OR NEW.is_online=1) AND EXISTS(SELECT 1 FROM users WHERE id=NEW.user_id AND is_active=0)
BEGIN SELECT RAISE(ABORT,'account_disabled'); END;
