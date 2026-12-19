-- Loyalty points + subscription plans (Item 8), additive only.
-- loyalty_ledger is append-only; the balance is DERIVED (SUM(points)),
-- never stored. Earn entries are exactly-once per delivery via the
-- (user_id, kind, source_key) unique index. Redeem debits are negative
-- points converted to FoodBuzz Wallet credit (see routes/loyalty.ts).
-- Subscription purchase is paid from the wallet via the existing
-- reservation+debit ledger flow; purchase_key makes retries idempotent.
CREATE TABLE loyalty_ledger (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  kind TEXT NOT NULL CHECK (kind IN ('earn', 'redeem', 'adjust')),
  points INTEGER NOT NULL CHECK (points != 0 AND (kind = 'adjust' OR (kind = 'earn' AND points > 0) OR (kind = 'redeem' AND points < 0))),
  source_key TEXT,
  order_id TEXT REFERENCES orders(id) ON DELETE SET NULL,
  parent_order_id TEXT REFERENCES parent_orders(id) ON DELETE SET NULL,
  subscription_id TEXT,
  admin_id TEXT REFERENCES users(id),
  reason TEXT,
  created_at INTEGER NOT NULL
);
CREATE UNIQUE INDEX idx_loyalty_source
  ON loyalty_ledger(user_id, kind, source_key) WHERE source_key IS NOT NULL;
CREATE INDEX idx_loyalty_user_created
  ON loyalty_ledger(user_id, created_at DESC, id DESC);
CREATE INDEX idx_loyalty_order ON loyalty_ledger(order_id);
CREATE INDEX idx_loyalty_parent ON loyalty_ledger(parent_order_id);

CREATE TABLE subscription_plans (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  price_poisha INTEGER NOT NULL CHECK (price_poisha >= 0),
  duration_days INTEGER NOT NULL CHECK (duration_days > 0),
  -- Earn multiplier in hundredths: 100 = 1x, 150 = 1.5x, 200 = 2x.
  earn_multiplier_x100 INTEGER NOT NULL DEFAULT 100 CHECK (earn_multiplier_x100 >= 100 AND earn_multiplier_x100 <= 1000),
  -- Reserved for the delivery-fee-waiver follow-up; not yet applied at checkout.
  free_delivery_waived INTEGER NOT NULL DEFAULT 0 CHECK (free_delivery_waived IN (0, 1)),
  is_active INTEGER NOT NULL DEFAULT 1,
  sort_order INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

INSERT INTO subscription_plans
  (id, name, price_poisha, duration_days, earn_multiplier_x100, free_delivery_waived, is_active, sort_order, created_at, updated_at)
VALUES
  ('plan-plus', 'FoodBuzz Plus', 19900, 30, 150, 0, 1, 1, 0, 0),
  ('plan-pro', 'FoodBuzz Pro', 49900, 30, 200, 0, 1, 2, 0, 0);

CREATE TABLE user_subscriptions (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  plan_id TEXT NOT NULL REFERENCES subscription_plans(id),
  status TEXT NOT NULL DEFAULT 'active' CHECK (status IN ('active', 'expired', 'cancelled')),
  starts_at INTEGER NOT NULL,
  ends_at INTEGER NOT NULL,
  purchase_key TEXT,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
-- Purchase keys are scoped per user: the same key string from two users is
-- two independent intents, never a cross-user replay (AI1 M1).
CREATE UNIQUE INDEX idx_subscription_purchase_key
  ON user_subscriptions(user_id, purchase_key) WHERE purchase_key IS NOT NULL;
CREATE INDEX idx_user_subscriptions_user_status
  ON user_subscriptions(user_id, status, ends_at);
