-- Append-only delivery rates; past order snapshots and redemptions are untouched.
CREATE TABLE delivery_reward_rates (
  version INTEGER PRIMARY KEY,
  points_per_100 INTEGER NOT NULL CHECK(points_per_100 BETWEEN 0 AND 1000),
  admin_id TEXT NOT NULL REFERENCES users(id), created_at INTEGER NOT NULL
);
CREATE TABLE wallet_funding (
  id TEXT PRIMARY KEY, user_id TEXT NOT NULL REFERENCES users(id),
  method TEXT NOT NULL CHECK(method IN ('bkash','nagad','office')),
  amount_poisha INTEGER NOT NULL CHECK(amount_poisha BETWEEN 100 AND 5000000 AND typeof(amount_poisha)='integer'),
  reference TEXT, sender TEXT, request_key TEXT NOT NULL,
  status TEXT NOT NULL DEFAULT 'pending' CHECK(status IN ('pending','approved','rejected')),
  created_at INTEGER NOT NULL, reviewed_at INTEGER, admin_id TEXT REFERENCES users(id),
  UNIQUE(user_id,request_key),
  CHECK(method='office' OR (reference IS NOT NULL AND sender IS NOT NULL)),
  CHECK(status!='approved' OR (reference IS NOT NULL AND admin_id IS NOT NULL))
);
CREATE INDEX order_funding_reference ON payment_claims(method,upper(trim(trx_id)));
CREATE INDEX funding_queue ON wallet_funding(status,created_at);
CREATE INDEX funding_history ON wallet_funding(user_id,created_at DESC);
CREATE UNIQUE INDEX funding_receipt ON wallet_funding(method,reference) WHERE status='approved';
CREATE UNIQUE INDEX funding_pending ON wallet_funding(user_id,method,coalesce(reference,'')) WHERE status='pending';
-- A pending request cannot block another customer's real payment. Only a
-- verified top-up consumes a TrxID; an existing order claim takes precedence.
CREATE TRIGGER funding_order_guard BEFORE INSERT ON payment_claims
WHEN EXISTS (SELECT 1 FROM wallet_funding WHERE method=NEW.method AND reference=upper(trim(NEW.trx_id)) AND status='approved')
BEGIN SELECT RAISE(ABORT,'UNIQUE constraint failed: payment_claims.method, payment_claims.trx_id'); END;
CREATE TRIGGER funding_review_guard BEFORE UPDATE ON wallet_funding
WHEN OLD.status!='pending' OR NEW.status='pending' OR (NEW.status='approved' AND NEW.method!='office' AND EXISTS (
 SELECT 1 FROM payment_claims WHERE method=NEW.method AND upper(trim(trx_id))=NEW.reference))
BEGIN SELECT RAISE(ABORT,'funding_conflict'); END;
-- Review and credit commit or fail as a single statement.
CREATE TRIGGER funding_credit AFTER UPDATE OF status ON wallet_funding WHEN NEW.status='approved'
BEGIN
 INSERT OR IGNORE INTO wallet_accounts(user_id,created_at,updated_at) VALUES(NEW.user_id,NEW.reviewed_at,NEW.reviewed_at);
 INSERT INTO wallet_ledger(id,user_id,kind,amount_poisha,source_key,admin_id,reason,created_at)
 VALUES('fund-'||NEW.id,NEW.user_id,'manual_adjustment',NEW.amount_poisha,'funding:'||NEW.id,NEW.admin_id,
   'Add funds: '||NEW.method||' · '||NEW.id,NEW.reviewed_at);
END;
