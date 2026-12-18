-- Enforce that wallet reservations have exactly one terminal outcome.
-- A stale reservation may be released, but a release must never coexist
-- with a later debit (or let a subscription/order consume a released hold).
-- These triggers are a DB-level backstop for races between the reservation
-- TTL sweep and a checkout/subscription D1 batch.

CREATE TRIGGER IF NOT EXISTS wallet_ledger_debit_requires_active_reservation
BEFORE INSERT ON wallet_ledger
WHEN NEW.kind = 'debit'
  AND NOT EXISTS (
    SELECT 1 FROM wallet_ledger prior
    WHERE prior.user_id = NEW.user_id
      AND prior.kind = 'debit'
      AND prior.source_key = NEW.source_key
  )
BEGIN
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1
    FROM wallet_ledger reservation
    WHERE reservation.id = NEW.reservation_id
      AND reservation.user_id = NEW.user_id
      AND reservation.kind = 'reservation'
      AND reservation.amount_poisha = NEW.amount_poisha
      AND NOT EXISTS (
        SELECT 1 FROM wallet_ledger settled
        WHERE settled.reservation_id = reservation.id
          AND settled.kind IN ('debit', 'release')
      )
  ) THEN RAISE(ABORT, 'wallet_reservation_not_active') END;
END;

CREATE TRIGGER IF NOT EXISTS wallet_ledger_release_requires_open_reservation
BEFORE INSERT ON wallet_ledger
WHEN NEW.kind = 'release'
BEGIN
  -- A committed debit wins a concurrent expiry/release attempt; make that
  -- release an idempotent no-op instead of corrupting reserved balance.
  SELECT CASE WHEN EXISTS (
    SELECT 1 FROM wallet_ledger debit
    WHERE debit.reservation_id = NEW.reservation_id
      AND debit.user_id = NEW.user_id
      AND debit.kind = 'debit'
  ) THEN RAISE(IGNORE) END;
  SELECT CASE WHEN EXISTS (
    SELECT 1 FROM wallet_ledger prior_release
    WHERE prior_release.reservation_id = NEW.reservation_id
      AND prior_release.user_id = NEW.user_id
      AND prior_release.kind = 'release'
  ) THEN RAISE(IGNORE) END;

  SELECT CASE WHEN NOT EXISTS (
    SELECT 1 FROM wallet_ledger reservation
    WHERE reservation.id = NEW.reservation_id
      AND reservation.user_id = NEW.user_id
      AND reservation.kind = 'reservation'
  ) THEN RAISE(ABORT, 'wallet_reservation_not_found') END;

  SELECT CASE WHEN NEW.amount_poisha != (
    SELECT reservation.amount_poisha FROM wallet_ledger reservation
    WHERE reservation.id = NEW.reservation_id
      AND reservation.user_id = NEW.user_id
      AND reservation.kind = 'reservation'
  ) THEN RAISE(ABORT, 'wallet_release_amount_mismatch') END;
END;

-- A subscription insert is valid only when its matching wallet debit is
-- present in the same transaction. This prevents an unconditional subscription
-- INSERT from succeeding when an ignored/stale reservation debit wrote 0 rows.
CREATE TRIGGER IF NOT EXISTS user_subscription_requires_wallet_debit
BEFORE INSERT ON user_subscriptions
WHEN NEW.status = 'active'
BEGIN
  SELECT CASE WHEN NOT EXISTS (
    SELECT 1
    FROM wallet_ledger reservation
    JOIN wallet_ledger debit
      ON debit.reservation_id = reservation.id
     AND debit.user_id = reservation.user_id
     AND debit.kind = 'debit'
    JOIN subscription_plans plan ON plan.id = NEW.plan_id
    WHERE reservation.user_id = NEW.user_id
      AND reservation.kind = 'reservation'
      AND reservation.source_key = 'wallet-reservation:subscription:' || NEW.purchase_key
      AND debit.amount_poisha = plan.price_poisha
      AND NOT EXISTS (
        SELECT 1 FROM wallet_ledger released
        WHERE released.reservation_id = reservation.id
          AND released.user_id = reservation.user_id
          AND released.kind = 'release'
      )
  ) THEN RAISE(ABORT, 'subscription_wallet_debit_required') END;
END;
