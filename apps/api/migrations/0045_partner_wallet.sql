-- A wallet starts at zero. Snapshot new orders only; the old orders may
-- already have been settled offline. Never reprice them into the balance.
ALTER TABLE restaurants ADD COLUMN partner_limit INTEGER NOT NULL DEFAULT 300000 CHECK(partner_limit>=0);
CREATE TABLE partner_terms (
  order_id TEXT PRIMARY KEY REFERENCES orders(id), rate REAL NOT NULL,
  partner_coupon INTEGER NOT NULL
);
CREATE TABLE partner_sales (
  order_id TEXT PRIMARY KEY REFERENCES orders(id), restaurant_id TEXT NOT NULL REFERENCES restaurants(id),
  code TEXT NOT NULL, subtotal INTEGER NOT NULL, commission INTEGER NOT NULL,
  discount INTEGER NOT NULL, delivery INTEGER NOT NULL, collected INTEGER NOT NULL,
  created_at INTEGER NOT NULL
);
CREATE INDEX partner_sale_history ON partner_sales(restaurant_id,created_at);
CREATE TABLE partner_requests (
  id TEXT PRIMARY KEY, restaurant_id TEXT NOT NULL REFERENCES restaurants(id),
  owner TEXT NOT NULL REFERENCES users(id), request_key TEXT NOT NULL,
  kind TEXT NOT NULL CHECK(kind IN ('payment','withdrawal')),
  method TEXT NOT NULL CHECK(method IN ('bkash','nagad','bank','cash')),
  amount INTEGER NOT NULL CHECK(typeof(amount)='integer' AND amount>0),
  account TEXT NOT NULL, reference TEXT, created_at INTEGER NOT NULL, due_at INTEGER NOT NULL,
  status TEXT NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','approved','rejected')),
  admin TEXT REFERENCES users(id), reviewed_at INTEGER, reason TEXT,
  UNIQUE(restaurant_id,request_key),
  CHECK(status!='approved' OR (reference IS NOT NULL AND admin IS NOT NULL))
);
CREATE UNIQUE INDEX partner_receipt ON partner_requests(method,reference) WHERE status='approved';
CREATE UNIQUE INDEX partner_pending_ref ON partner_requests(restaurant_id,method,reference) WHERE status='pending';
CREATE INDEX partner_queue ON partner_requests(status,due_at);
CREATE INDEX partner_request_history ON partner_requests(restaurant_id,created_at);

CREATE VIEW partner_balances AS
SELECT a.*, earnings-collected+payments-withdrawals AS balance FROM (
  SELECT r.id,r.name,r.business_type AS kind,r.commission_percent AS rate,r.partner_limit AS cap,
    COALESCE((SELECT SUM(subtotal) FROM partner_sales WHERE restaurant_id=r.id),0) AS sales,
    COALESCE((SELECT SUM(commission) FROM partner_sales WHERE restaurant_id=r.id),0) AS commission,
    COALESCE((SELECT SUM(subtotal-commission-discount+delivery) FROM partner_sales WHERE restaurant_id=r.id),0) AS earnings,
    COALESCE((SELECT SUM(collected) FROM partner_sales WHERE restaurant_id=r.id),0) AS collected,
    COALESCE((SELECT SUM(amount) FROM partner_requests WHERE restaurant_id=r.id AND kind='payment' AND status='approved'),0) AS payments,
    COALESCE((SELECT SUM(amount) FROM partner_requests WHERE restaurant_id=r.id AND kind='withdrawal' AND status='approved'),0) AS withdrawals,
    COALESCE((SELECT SUM(amount) FROM partner_requests WHERE restaurant_id=r.id AND kind='withdrawal' AND status='pending'),0) AS reserved,
    COALESCE((SELECT SUM(amount) FROM partner_requests WHERE restaurant_id=r.id AND kind='payment' AND status='pending'),0) AS pending
  FROM restaurants r
) a;
CREATE TRIGGER partner_checkout BEFORE INSERT ON orders WHEN NEW.status='placed'
BEGIN
  SELECT RAISE(ABORT,'partner_limit_reached') WHERE EXISTS (
    SELECT 1 FROM partner_balances WHERE id=NEW.restaurant_id AND cap>0 AND balance<=-cap
  );
END;
CREATE TRIGGER partner_snapshot AFTER INSERT ON orders WHEN NEW.status='placed'
BEGIN
  INSERT INTO partner_terms SELECT NEW.id,commission_percent,
    EXISTS(SELECT 1 FROM promos WHERE id=NEW.promo_id AND restaurant_id=NEW.restaurant_id AND type IN ('percent','flat'))
    FROM restaurants WHERE id=NEW.restaurant_id;
END;
CREATE TRIGGER partner_delivery AFTER UPDATE OF status ON orders
WHEN OLD.status!='delivered' AND NEW.status='delivered'
BEGIN
  INSERT INTO partner_sales
    SELECT NEW.id,NEW.restaurant_id,NEW.order_code,NEW.subtotal_poisha,
      CAST(ROUND(NEW.subtotal_poisha*rate/100.0) AS INTEGER),
      CASE WHEN partner_coupon=0 THEN 0 WHEN NEW.parent_order_id IS NOT NULL THEN NEW.discount_poisha
        ELSE MIN(NEW.discount_poisha,COALESCE((SELECT discount_poisha FROM promo_redemptions
          WHERE order_id=NEW.id AND promo_id=NEW.promo_id LIMIT 1),0)) END,
      CASE WHEN NEW.delivery_type='restaurant' THEN NEW.delivery_fee_poisha ELSE 0 END,
      CASE WHEN NEW.delivery_type='restaurant' AND COALESCE(NEW.tender_type,NEW.payment_method)='cod'
        THEN NEW.total_poisha ELSE 0 END,NEW.updated_at
    FROM partner_terms WHERE order_id=NEW.id;
END;

-- Only verified transfers consume external references. The reverse checks
-- prevent concurrent order, rider and wallet reviews from reusing them.
CREATE TRIGGER partner_verify BEFORE UPDATE ON partner_requests
BEGIN
  SELECT RAISE(ABORT,'partner_conflict') WHERE OLD.status!='pending' OR NEW.status='pending';
  SELECT RAISE(ABORT,'partner_conflict') WHERE NEW.status='approved' AND (
    EXISTS(SELECT 1 FROM payment_claims WHERE method=NEW.method AND upper(trim(trx_id))=NEW.reference)
    OR EXISTS(SELECT 1 FROM wallet_funding WHERE method=NEW.method AND reference=NEW.reference AND status='approved')
    OR EXISTS(SELECT 1 FROM rider_transfers WHERE method=NEW.method AND reference=NEW.reference AND status='approved')
  );
END;
CREATE TRIGGER partner_order_guard BEFORE INSERT ON payment_claims
WHEN EXISTS(SELECT 1 FROM partner_requests WHERE status='approved' AND method=NEW.method AND reference=upper(trim(NEW.trx_id)))
BEGIN SELECT RAISE(ABORT,'UNIQUE constraint failed: payment_claims.method, payment_claims.trx_id'); END;
CREATE TRIGGER partner_funding_guard BEFORE UPDATE ON wallet_funding
WHEN NEW.status='approved' AND EXISTS(SELECT 1 FROM partner_requests WHERE status='approved' AND method=NEW.method AND reference=NEW.reference)
BEGIN SELECT RAISE(ABORT,'funding_conflict'); END;
CREATE TRIGGER partner_rider_guard BEFORE UPDATE ON rider_transfers
WHEN NEW.status='approved' AND EXISTS(SELECT 1 FROM partner_requests WHERE status='approved' AND method=NEW.method AND reference=NEW.reference)
BEGIN SELECT RAISE(ABORT,'partner_conflict'); END;
