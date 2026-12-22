-- Pre-cutover fees may already have been paid separately. Only credit
-- transitions to delivered from now on, once per physical delivery.
CREATE TABLE rider_fee_credits (
  kind TEXT NOT NULL, order_id TEXT NOT NULL, rider_id TEXT NOT NULL REFERENCES riders(id),
  code TEXT NOT NULL, amount INTEGER NOT NULL CHECK(amount>=0), created_at INTEGER NOT NULL,
  PRIMARY KEY(kind,order_id)
);
CREATE INDEX rider_fee_history ON rider_fee_credits(rider_id,created_at);
CREATE TRIGGER rider_single_fee AFTER UPDATE OF status ON orders
WHEN NEW.status='delivered' AND OLD.status!='delivered' AND NEW.parent_order_id IS NULL
 AND NEW.rider_id IS NOT NULL AND NEW.delivery_type='platform'
BEGIN
  INSERT INTO rider_fee_credits VALUES('single',NEW.id,NEW.rider_id,NEW.order_code,
    COALESCE(NEW.delivery_fee_poisha,0),NEW.updated_at);
END;
CREATE TRIGGER rider_parent_fee AFTER UPDATE OF status ON parent_orders
WHEN NEW.status='delivered' AND OLD.status!='delivered' AND NEW.rider_id IS NOT NULL
BEGIN
  INSERT INTO rider_fee_credits VALUES('parent',NEW.id,NEW.rider_id,NEW.order_code,
    COALESCE(NEW.delivery_fee_poisha,0),NEW.updated_at);
END;

ALTER TABLE rider_payouts ADD COLUMN settlement_admin TEXT REFERENCES users(id);
CREATE UNIQUE INDEX rider_net_receipt ON rider_payouts(trx_id) WHERE settlement_admin IS NOT NULL;
CREATE INDEX rider_payout_history ON rider_payouts(rider_id,created_at);
CREATE TABLE rider_cash_policy (
  version INTEGER PRIMARY KEY, limit_poisha INTEGER NOT NULL CHECK(limit_poisha>=0),
  admin_id TEXT NOT NULL REFERENCES users(id), created_at INTEGER NOT NULL
);
CREATE TABLE rider_reminders (
  rider_id TEXT NOT NULL REFERENCES riders(id), day INTEGER NOT NULL, PRIMARY KEY(rider_id,day)
);
CREATE TABLE rider_transfers (
  id TEXT PRIMARY KEY, rider_id TEXT NOT NULL REFERENCES riders(id),
  method TEXT NOT NULL CHECK(method IN ('bkash','nagad')), reference TEXT NOT NULL,
  sender TEXT NOT NULL, destination TEXT NOT NULL, amount INTEGER NOT NULL CHECK(amount>0),
  created_at INTEGER NOT NULL, status TEXT NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','approved','rejected')),
  admin_id TEXT REFERENCES users(id), reviewed_at INTEGER, reason TEXT,
  UNIQUE(rider_id,method,reference)
);
CREATE INDEX rider_transfer_queue ON rider_transfers(status,created_at);
CREATE UNIQUE INDEX rider_transfer_active ON rider_transfers(reference) WHERE status!='rejected';

CREATE VIEW rider_net AS
SELECT b.*, b.collected-b.deposited-b.earned+b.paid AS balance,
  COALESCE((SELECT limit_poisha FROM rider_cash_policy ORDER BY version DESC LIMIT 1),0) AS cap
FROM (SELECT c.*,
  COALESCE((SELECT SUM(amount) FROM rider_fee_credits WHERE rider_id=c.id),0) AS earned,
  COALESCE((SELECT SUM(amount_poisha) FROM rider_payouts WHERE rider_id=c.id AND status='paid' AND settlement_admin IS NOT NULL),0) AS paid
  FROM rider_cod_balances c) b;
CREATE VIEW rider_cod_paused AS SELECT id FROM rider_net WHERE cap>0 AND balance>=cap;

-- Enforce at assignment time too: an offer can predate the cap or another delivery.
CREATE TRIGGER rider_single_cap BEFORE UPDATE OF rider_id ON orders
WHEN NEW.rider_id IS NOT NULL AND NEW.rider_id IS NOT OLD.rider_id AND NEW.parent_order_id IS NULL
 AND COALESCE(NEW.tender_type,NEW.payment_method)='cod'
 AND EXISTS(SELECT 1 FROM rider_cod_paused WHERE id=NEW.rider_id)
BEGIN SELECT RAISE(IGNORE); END;
CREATE TRIGGER rider_parent_cap BEFORE UPDATE OF rider_id ON parent_orders
WHEN NEW.rider_id IS NOT NULL AND NEW.rider_id IS NOT OLD.rider_id
 AND COALESCE(NEW.tender_type,NEW.payment_method)='cod'
 AND EXISTS(SELECT 1 FROM rider_cod_paused WHERE id=NEW.rider_id)
BEGIN SELECT RAISE(IGNORE); END;

-- Reserve provider references across customer payments, top-ups and COD.
CREATE TRIGGER rider_transfer_payment BEFORE INSERT ON payment_claims
WHEN EXISTS(SELECT 1 FROM rider_transfers WHERE method=NEW.method AND reference=upper(trim(NEW.trx_id)) AND status='approved')
BEGIN SELECT RAISE(ABORT,'UNIQUE constraint failed: payment_claims.method, payment_claims.trx_id'); END;
CREATE TRIGGER rider_transfer_funding BEFORE INSERT ON wallet_funding
WHEN EXISTS(SELECT 1 FROM rider_transfers WHERE method=NEW.method AND reference=NEW.reference AND status='approved')
BEGIN SELECT RAISE(ABORT,'UNIQUE constraint failed: wallet_funding.method, wallet_funding.reference'); END;
CREATE TRIGGER rider_transfer_post AFTER UPDATE OF status ON rider_transfers
WHEN OLD.status='pending' AND NEW.status='approved'
BEGIN
  INSERT INTO rider_cod_deposits(id,rider_id,amount_poisha,receipt,recorded_by,created_at)
    VALUES(NEW.id,NEW.rider_id,NEW.amount,NEW.reference,NEW.admin_id,NEW.reviewed_at);
END;
