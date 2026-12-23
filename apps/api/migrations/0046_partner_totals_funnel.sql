-- Seed from the existing ledger, never from estimated historical orders.
CREATE TABLE partner_totals (
  restaurant_id TEXT PRIMARY KEY REFERENCES restaurants(id),
  sales INTEGER NOT NULL DEFAULT 0, commission INTEGER NOT NULL DEFAULT 0,
  earnings INTEGER NOT NULL DEFAULT 0, collected INTEGER NOT NULL DEFAULT 0,
  payments INTEGER NOT NULL DEFAULT 0, withdrawals INTEGER NOT NULL DEFAULT 0,
  reserved INTEGER NOT NULL DEFAULT 0, pending INTEGER NOT NULL DEFAULT 0
);
INSERT INTO partner_totals
  SELECT id,sales,commission,earnings,collected,payments,withdrawals,reserved,pending FROM partner_balances;
CREATE TRIGGER partner_open AFTER INSERT ON restaurants BEGIN
  INSERT INTO partner_totals(restaurant_id) VALUES(NEW.id);
END;
CREATE TRIGGER partner_sale_total AFTER INSERT ON partner_sales BEGIN
  UPDATE partner_totals SET sales=sales+NEW.subtotal,commission=commission+NEW.commission,
    earnings=earnings+NEW.subtotal-NEW.commission-NEW.discount+NEW.delivery,
    collected=collected+NEW.collected WHERE restaurant_id=NEW.restaurant_id;
END;
CREATE TRIGGER partner_reserve AFTER INSERT ON partner_requests BEGIN
  SELECT RAISE(ABORT,'partner_conflict') WHERE NEW.status!='pending';
  UPDATE partner_totals SET
    reserved=reserved+CASE WHEN NEW.kind='withdrawal' THEN NEW.amount ELSE 0 END,
    pending=pending+CASE WHEN NEW.kind='payment' THEN NEW.amount ELSE 0 END
    WHERE restaurant_id=NEW.restaurant_id;
END;
CREATE TRIGGER partner_close AFTER UPDATE ON partner_requests BEGIN
  SELECT RAISE(ABORT,'partner_conflict') WHERE OLD.restaurant_id!=NEW.restaurant_id
    OR OLD.kind!=NEW.kind OR OLD.amount!=NEW.amount OR OLD.owner!=NEW.owner;
  UPDATE partner_totals SET
    reserved=reserved-CASE WHEN OLD.kind='withdrawal' THEN OLD.amount ELSE 0 END,
    pending=pending-CASE WHEN OLD.kind='payment' THEN OLD.amount ELSE 0 END,
    withdrawals=withdrawals+CASE WHEN NEW.status='approved' AND OLD.kind='withdrawal' THEN OLD.amount ELSE 0 END,
    payments=payments+CASE WHEN NEW.status='approved' AND OLD.kind='payment' THEN OLD.amount ELSE 0 END
    WHERE restaurant_id=OLD.restaurant_id;
END;
DROP VIEW partner_balances;
CREATE VIEW partner_balances AS
  SELECT r.id,r.name,r.business_type AS kind,r.commission_percent AS rate,r.partner_limit AS cap,
    t.sales,t.commission,t.earnings,t.collected,t.payments,t.withdrawals,t.reserved,t.pending,
    t.earnings-t.collected+t.payments-t.withdrawals AS balance
  FROM restaurants r JOIN partner_totals t ON t.restaurant_id=r.id;
CREATE INDEX partner_statement ON partner_requests(restaurant_id,reviewed_at DESC,kind,id) WHERE status='approved';
CREATE INDEX partner_history_order ON partner_sales(restaurant_id,created_at DESC,order_id);

-- One authenticated browse per customer per Dhaka day. Count only subsequent
-- cart additions and placements on that day, even when a cart is reused.
CREATE TABLE browse_days (
  day INTEGER NOT NULL, customer TEXT NOT NULL, viewed INTEGER NOT NULL,
  added INTEGER, ordered INTEGER, PRIMARY KEY(day,customer)
) WITHOUT ROWID;
CREATE TRIGGER browse_cart AFTER INSERT ON cart_items BEGIN
  UPDATE browse_days SET added=NEW.created_at
    WHERE day=(NEW.created_at+21600000)/86400000 AND customer=(SELECT user_id FROM carts WHERE id=NEW.cart_id)
      AND added IS NULL AND viewed<=NEW.created_at;
END;
CREATE TRIGGER browse_quantity AFTER UPDATE OF qty ON cart_items WHEN NEW.qty>OLD.qty BEGIN
  UPDATE browse_days SET added=unixepoch()*1000+999
    WHERE day=(unixepoch()+21600)/86400 AND customer=(SELECT user_id FROM carts WHERE id=NEW.cart_id)
      AND added IS NULL;
END;
CREATE TRIGGER browse_order AFTER INSERT ON orders WHEN NEW.status='placed' BEGIN
  UPDATE browse_days SET ordered=NEW.placed_at
    WHERE day=(NEW.placed_at+21600000)/86400000 AND customer=NEW.user_id
      AND added IS NOT NULL AND ordered IS NULL;
END;
