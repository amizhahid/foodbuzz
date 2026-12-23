-- A random visit token is rotated after login or 24h. No cart contents, device
-- identifiers or coordinates. Only the authenticated handoff binds a customer.
CREATE TABLE guest_visits (
  id TEXT PRIMARY KEY, started INTEGER NOT NULL, stage INTEGER NOT NULL CHECK(stage BETWEEN 1 AND 4),
  customer TEXT, signed_in INTEGER, checkout TEXT, multi INTEGER
) WITHOUT ROWID;
CREATE INDEX guest_period ON guest_visits(started);
CREATE INDEX guest_pending ON guest_visits(customer,signed_in) WHERE checkout IS NULL AND customer IS NOT NULL;
CREATE TRIGGER guest_single AFTER INSERT ON orders
WHEN NEW.parent_order_id IS NULL AND NEW.status='placed' BEGIN
  UPDATE guest_visits SET checkout=NEW.id, multi=0, customer=NULL
    WHERE customer=NEW.user_id AND checkout IS NULL AND signed_in BETWEEN NEW.placed_at-86400000 AND NEW.placed_at;
END;
CREATE TRIGGER guest_multi AFTER INSERT ON parent_orders
WHEN NEW.status='placed' BEGIN
  UPDATE guest_visits SET checkout=NEW.id, multi=1, customer=NULL
    WHERE customer=NEW.user_id AND checkout IS NULL AND signed_in BETWEEN NEW.placed_at-86400000 AND NEW.placed_at;
END;
