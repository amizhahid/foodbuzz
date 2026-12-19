-- Membership benefit entitlements (Test 25), additive only.
-- Benefit CONFIG lives on subscription_plans (admin-editable via
-- PATCH /v1/admin/subscription-plans/:id); USAGE is recorded in
-- membership_benefit_usage with atomic claim constraints:
--   * delivery discounts claim a per-subscription slot (unique), so
--     concurrent checkouts cannot exceed the period allowance;
--   * a voucher can be consumed at most once across all orders;
--   * birthday claims are unique per user per calendar year;
--   * client idempotency keys are unique per user.
-- Cancelled/refunded orders are excluded dynamically (parent_orders
-- join) when counting delivery uses and when re-validating vouchers,
-- so restoration works on every cancellation path without hooks.
-- Merchant participation is opt-in (member_discount_enabled, default 0)
-- to protect margins until an admin enables a business.

ALTER TABLE subscription_plans ADD COLUMN restaurant_discount_pct INTEGER NOT NULL DEFAULT 0
  CHECK (restaurant_discount_pct >= 0 AND restaurant_discount_pct <= 50);
ALTER TABLE subscription_plans ADD COLUMN restaurant_discount_cap_poisha INTEGER NOT NULL DEFAULT 0
  CHECK (restaurant_discount_cap_poisha >= 0);
ALTER TABLE subscription_plans ADD COLUMN restaurant_min_order_poisha INTEGER NOT NULL DEFAULT 0
  CHECK (restaurant_min_order_poisha >= 0);
ALTER TABLE subscription_plans ADD COLUMN grocery_discount_pct INTEGER NOT NULL DEFAULT 0
  CHECK (grocery_discount_pct >= 0 AND grocery_discount_pct <= 50);
ALTER TABLE subscription_plans ADD COLUMN grocery_discount_cap_poisha INTEGER NOT NULL DEFAULT 0
  CHECK (grocery_discount_cap_poisha >= 0);
ALTER TABLE subscription_plans ADD COLUMN delivery_discount_count INTEGER NOT NULL DEFAULT 0
  CHECK (delivery_discount_count >= 0 AND delivery_discount_count <= 100);
ALTER TABLE subscription_plans ADD COLUMN delivery_discount_cap_poisha INTEGER NOT NULL DEFAULT 0
  CHECK (delivery_discount_cap_poisha >= 0);
ALTER TABLE subscription_plans ADD COLUMN monthly_voucher_count INTEGER NOT NULL DEFAULT 0
  CHECK (monthly_voucher_count >= 0 AND monthly_voucher_count <= 20);
ALTER TABLE subscription_plans ADD COLUMN voucher_value_poisha INTEGER NOT NULL DEFAULT 0
  CHECK (voucher_value_poisha >= 0);
ALTER TABLE subscription_plans ADD COLUMN voucher_min_order_poisha INTEGER NOT NULL DEFAULT 0
  CHECK (voucher_min_order_poisha >= 0);
ALTER TABLE subscription_plans ADD COLUMN birthday_reward_points INTEGER NOT NULL DEFAULT 0
  CHECK (birthday_reward_points >= 0);
ALTER TABLE subscription_plans ADD COLUMN priority_support INTEGER NOT NULL DEFAULT 0
  CHECK (priority_support IN (0, 1));
ALTER TABLE subscription_plans ADD COLUMN member_deals_enabled INTEGER NOT NULL DEFAULT 0
  CHECK (member_deals_enabled IN (0, 1));
ALTER TABLE subscription_plans ADD COLUMN early_access_enabled INTEGER NOT NULL DEFAULT 0
  CHECK (early_access_enabled IN (0, 1));

-- Launch entitlements (admin-configurable thereafter; prices/multipliers untouched).
UPDATE subscription_plans SET
  restaurant_discount_pct = 5, restaurant_discount_cap_poisha = 5000, restaurant_min_order_poisha = 0,
  grocery_discount_pct = 3, grocery_discount_cap_poisha = 3000,
  delivery_discount_count = 3, delivery_discount_cap_poisha = 6000,
  monthly_voucher_count = 2, voucher_value_poisha = 5000, voucher_min_order_poisha = 30000,
  birthday_reward_points = 100, priority_support = 0, member_deals_enabled = 1, early_access_enabled = 1
WHERE id = 'plan-plus';

UPDATE subscription_plans SET
  restaurant_discount_pct = 10, restaurant_discount_cap_poisha = 15000, restaurant_min_order_poisha = 0,
  grocery_discount_pct = 7, grocery_discount_cap_poisha = 7500,
  delivery_discount_count = 10, delivery_discount_cap_poisha = 6000,
  monthly_voucher_count = 4, voucher_value_poisha = 7500, voucher_min_order_poisha = 30000,
  birthday_reward_points = 250, priority_support = 1, member_deals_enabled = 1, early_access_enabled = 1
WHERE id = 'plan-pro';

ALTER TABLE restaurants ADD COLUMN member_discount_enabled INTEGER NOT NULL DEFAULT 0
  CHECK (member_discount_enabled IN (0, 1));

CREATE TABLE membership_vouchers (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  subscription_id TEXT NOT NULL REFERENCES user_subscriptions(id) ON DELETE CASCADE,
  grant_index INTEGER NOT NULL,
  code TEXT NOT NULL UNIQUE,
  value_poisha INTEGER NOT NULL CHECK (value_poisha > 0),
  min_order_poisha INTEGER NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'available' CHECK (status IN ('available', 'used', 'expired')),
  expires_at INTEGER NOT NULL,
  used_order_id TEXT,
  created_at INTEGER NOT NULL,
  used_at INTEGER
);
CREATE UNIQUE INDEX idx_member_voucher_grant
  ON membership_vouchers(subscription_id, grant_index);
CREATE INDEX idx_member_voucher_user_status
  ON membership_vouchers(user_id, status, expires_at);

CREATE TABLE membership_benefit_usage (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  subscription_id TEXT NOT NULL REFERENCES user_subscriptions(id) ON DELETE CASCADE,
  plan_id TEXT NOT NULL,
  kind TEXT NOT NULL CHECK (kind IN ('delivery_discount', 'item_discount', 'voucher_use', 'birthday_claim')),
  status TEXT NOT NULL DEFAULT 'applied' CHECK (status IN ('applied', 'restored')),
  discount_poisha INTEGER NOT NULL DEFAULT 0,
  points INTEGER NOT NULL DEFAULT 0,
  order_id TEXT,
  parent_order_id TEXT,
  voucher_id TEXT,
  slot INTEGER,
  period_key TEXT,
  idempotency_key TEXT,
  created_at INTEGER NOT NULL
);
CREATE UNIQUE INDEX idx_benefit_delivery_slot
  ON membership_benefit_usage(subscription_id, kind, slot) WHERE slot IS NOT NULL;
CREATE UNIQUE INDEX idx_benefit_voucher
  ON membership_benefit_usage(voucher_id) WHERE voucher_id IS NOT NULL;
CREATE UNIQUE INDEX idx_benefit_period
  ON membership_benefit_usage(user_id, kind, period_key) WHERE period_key IS NOT NULL;
CREATE UNIQUE INDEX idx_benefit_idempotency
  ON membership_benefit_usage(user_id, idempotency_key) WHERE idempotency_key IS NOT NULL;
CREATE INDEX idx_benefit_user_created
  ON membership_benefit_usage(user_id, created_at DESC);
CREATE INDEX idx_benefit_subscription_kind
  ON membership_benefit_usage(subscription_id, kind, created_at);
