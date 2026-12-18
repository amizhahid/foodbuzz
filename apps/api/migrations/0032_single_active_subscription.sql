-- Enforce one active subscription per customer. Expired rows are marked
-- expired lazily by the wallet-funded subscribe endpoint before a new purchase.
CREATE UNIQUE INDEX IF NOT EXISTS idx_user_one_active_subscription
  ON user_subscriptions(user_id) WHERE status = 'active';
