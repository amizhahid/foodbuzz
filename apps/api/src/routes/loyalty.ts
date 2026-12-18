import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";
import {
  DAY_MS,
  MIN_REDEEM_POINTS,
  isValidIdempotencyKey,
  redeemValuePoisha,
  redeemablePoints,
} from "../lib/loyalty";
import { debitStatement, ensureWalletAccount, releaseReservation, reserveWalletFunds } from "../lib/wallet";

// Loyalty & subscriptions (Item 8, v1).
//   GET  /v1/loyalty/me     points balance (derived), active subscription, history, plans
//   GET  /v1/loyalty/plans  active subscription plan catalogue
//   POST /v1/loyalty/subscribe { planId, idempotencyKey } — paid from Wallet
//        via the existing reservation+debit ledger flow (atomic balance guard)
//   POST /v1/loyalty/redeem    { points, idempotencyKey } — points -> Wallet credit
// Redeem is ONE D1 batch: conditional points debit + wallet credit
// INSERT...SELECT tied to that redeem row (EXISTS guard), so the two legs
// commit or roll back together and losers of a race credit nothing.
// Idempotency keys are scoped per user; same key + different payload is a
// 409 conflict, same key + same payload replays the original result.
// Earn is credited exactly once on delivery (see lib/loyalty.ts call sites in
// rider/partner deliver handlers, plus the cron backfill sweep). The
// free_delivery_waived plan field is stored for a follow-up; checkout fees
// are unchanged in v1.

const app = new Hono<{ Bindings: Env }>();

interface PlanRow {
  id: string;
  name: string;
  price_poisha: number;
  duration_days: number;
  earn_multiplier_x100: number;
  free_delivery_waived: number;
}

function serializePlan(p: PlanRow) {
  return {
    id: p.id,
    name: p.name,
    pricePoisha: p.price_poisha,
    durationDays: p.duration_days,
    earnMultiplierX100: p.earn_multiplier_x100,
    freeDeliveryWaived: p.free_delivery_waived === 1,
  };
}

async function listPlans(db: D1Database): Promise<PlanRow[]> {
  const rows = await db
    .prepare(
      "SELECT id, name, price_poisha, duration_days, earn_multiplier_x100, free_delivery_waived FROM subscription_plans WHERE is_active = 1 ORDER BY sort_order ASC, price_poisha ASC",
    )
    .all<PlanRow>();
  return rows.results ?? [];
}

interface ActiveSubRow {
  id: string;
  plan_id: string;
  plan_name: string;
  starts_at: number;
  ends_at: number;
  earn_multiplier_x100: number;
  free_delivery_waived: number;
}

async function activeSubscription(db: D1Database, userId: string, now: number): Promise<ActiveSubRow | null> {
  return db
    .prepare(
      `SELECT s.id, s.plan_id, p.name AS plan_name, s.starts_at, s.ends_at, p.earn_multiplier_x100, p.free_delivery_waived
       FROM user_subscriptions s JOIN subscription_plans p ON p.id = s.plan_id
       WHERE s.user_id = ? AND s.status = 'active' AND s.starts_at <= ? AND s.ends_at > ?
       ORDER BY s.ends_at DESC LIMIT 1`,
    )
    .bind(userId, now, now)
    .first<ActiveSubRow>()
    .catch(() => null);
}

function serializeSubscription(s: ActiveSubRow) {
  return {
    id: s.id,
    planId: s.plan_id,
    planName: s.plan_name,
    startsAt: s.starts_at,
    endsAt: s.ends_at,
    earnMultiplierX100: s.earn_multiplier_x100,
    freeDeliveryWaived: s.free_delivery_waived === 1,
  };
}

app.get("/plans", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const plans = await listPlans(c.env.DB);
  return c.json({ plans: plans.map(serializePlan) });
});

app.get("/me", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const now = Date.now();
  const db = c.env.DB;
  const [balanceRow, sub, history, plans] = await Promise.all([
    db
      .prepare("SELECT COALESCE(SUM(points), 0) AS balance FROM loyalty_ledger WHERE user_id = ?")
      .bind(user.id)
      .first<{ balance: number }>(),
    activeSubscription(db, user.id, now),
    db
      .prepare(
        "SELECT id, kind, points, order_id, parent_order_id, reason, created_at FROM loyalty_ledger WHERE user_id = ? ORDER BY created_at DESC, id DESC LIMIT 20",
      )
      .bind(user.id)
      .all<Record<string, unknown>>(),
    listPlans(db),
  ]);
  const pointsBalance = balanceRow?.balance ?? 0;
  return c.json({
    pointsBalance,
    redeemablePoints: redeemablePoints(pointsBalance),
    redeemValuePoisha: redeemValuePoisha(pointsBalance),
    subscription: sub ? serializeSubscription(sub) : null,
    plans: plans.map(serializePlan),
    history: (history.results ?? []).map((h) => ({
      id: h.id,
      kind: h.kind,
      points: h.points,
      orderId: h.order_id ?? null,
      parentOrderId: h.parent_order_id ?? null,
      reason: h.reason ?? null,
      createdAt: h.created_at,
    })),
  });
});

app.post("/subscribe", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const planId = typeof body.planId === "string" ? body.planId : "";
  const idempotencyKey = body.idempotencyKey;
  if (!isValidIdempotencyKey(idempotencyKey)) return c.json({ error: "valid_idempotency_key_required" }, 400);
  const db = c.env.DB;

  // Purchase keys are scoped per user (AI1 M1): another user's identical key
  // is their own intent, never a replay of this user's subscription.
  const existing = await db
    .prepare(
      `SELECT s.id, s.plan_id, p.name AS plan_name, s.starts_at, s.ends_at, p.earn_multiplier_x100, p.free_delivery_waived
       FROM user_subscriptions s JOIN subscription_plans p ON p.id = s.plan_id
       WHERE s.user_id = ? AND s.purchase_key = ?`,
    )
    .bind(user.id, idempotencyKey)
    .first<ActiveSubRow>()
    .catch(() => null);
  if (existing) {
    if (existing.plan_id !== planId) {
      return c.json({ error: "purchase_key_conflict" }, 409);
    }
    return c.json({ subscription: serializeSubscription(existing), replayed: true });
  }

  const plan = await db
    .prepare(
      "SELECT id, name, price_poisha, duration_days, earn_multiplier_x100, free_delivery_waived FROM subscription_plans WHERE id = ? AND is_active = 1",
    )
    .bind(planId)
    .first<PlanRow>();
  if (!plan) return c.json({ error: "plan_not_found" }, 404);

  const now = Date.now();
  // Expiry is lazy but purchase concurrency is serialized by the partial
  // unique index: at most one row may be status='active' per customer.
  await db.prepare(
    "UPDATE user_subscriptions SET status = 'expired', updated_at = ? WHERE user_id = ? AND status = 'active' AND ends_at <= ?",
  ).bind(now, user.id, now).run();
  const active = await activeSubscription(db, user.id, now);
  if (active) return c.json({ error: "active_subscription_exists", subscription: serializeSubscription(active) }, 409);

  const reservation = await reserveWalletFunds(db, user.id, plan.price_poisha, {
    idempotencyKey: `subscription:${idempotencyKey}`,
  });
  if (!reservation.ok) return c.json({ error: reservation.error }, reservation.status as 400 | 409);

  const subscriptionId = randomId();
  const endsAt = now + plan.duration_days * DAY_MS;
  try {
    await db.batch([
      debitStatement(db, user.id, reservation.reservationId, plan.price_poisha, {}),
      db
        .prepare(
          "INSERT INTO user_subscriptions (id, user_id, plan_id, status, starts_at, ends_at, purchase_key, created_at, updated_at) VALUES (?, ?, ?, 'active', ?, ?, ?, ?, ?)",
        )
        .bind(subscriptionId, user.id, plan.id, now, endsAt, idempotencyKey, now, now),
    ]);
  } catch (e) {
    // Same-key concurrent winner: report its original purchase as a replay.
    const winner = await db
      .prepare(
        `SELECT s.id, s.plan_id, p.name AS plan_name, s.starts_at, s.ends_at, p.earn_multiplier_x100, p.free_delivery_waived
         FROM user_subscriptions s JOIN subscription_plans p ON p.id = s.plan_id
         WHERE s.user_id = ? AND s.purchase_key = ?`,
      )
      .bind(user.id, idempotencyKey)
      .first<ActiveSubRow>()
      .catch(() => null);
    if (winner) {
      if (winner.plan_id !== planId) return c.json({ error: "purchase_key_conflict" }, 409);
      return c.json({ subscription: serializeSubscription(winner), replayed: true });
    }

    // A different-key concurrent purchase can win the single-active index.
    // Release our still-unspent hold; the debit/release triggers arbitrate
    // safely if the batch outcome is ambiguous.
    await releaseReservation(db, user.id, reservation.reservationId, "Subscription purchase failed").catch(() => false);
    const current = await activeSubscription(db, user.id, Date.now()).catch(() => null);
    if (current) return c.json({ error: "active_subscription_exists", subscription: serializeSubscription(current) }, 409);
    throw e;
  }
  return c.json({
    subscription: {
      id: subscriptionId,
      planId: plan.id,
      planName: plan.name,
      startsAt: now,
      endsAt,
      earnMultiplierX100: plan.earn_multiplier_x100,
      freeDeliveryWaived: plan.free_delivery_waived === 1,
    },
    replayed: reservation.alreadyExisted,
  }, 201);
});

app.post("/redeem", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = (await c.req.json().catch(() => ({}))) as Record<string, unknown>;
  const points = body.points;
  const idempotencyKey = body.idempotencyKey;
  if (!isValidIdempotencyKey(idempotencyKey)) return c.json({ error: "valid_idempotency_key_required" }, 400);
  if (typeof points !== "number" || !Number.isInteger(points) || points < MIN_REDEEM_POINTS || points % 100 !== 0) {
    return c.json({ error: "valid_redeem_points_required", minRedeemPoints: MIN_REDEEM_POINTS }, 400);
  }
  const db = c.env.DB;
  const now = Date.now();
  const sourceKey = `redeem:${idempotencyKey}`;
  const walletSourceKey = `loyalty-redeem:${idempotencyKey}`;
  const creditedPoisha = redeemValuePoisha(points);

  const findExistingRedeem = async () =>
    db
      .prepare("SELECT id, points FROM loyalty_ledger WHERE user_id = ? AND kind = 'redeem' AND source_key = ?")
      .bind(user.id, sourceKey)
      .first<{ id: string; points: number }>()
      .catch(() => null);

  // Replay/conflict pre-check (the batch below re-guards against races).
  const prior = await findExistingRedeem();
  if (prior) {
    if (-prior.points !== points) return c.json({ error: "idempotency_conflict" }, 409);
    return c.json({ redeemedPoints: -prior.points, creditedPoisha: redeemValuePoisha(-prior.points), replayed: true });
  }

  await ensureWalletAccount(db, user.id);

  // ONE atomic batch (AI1 H3): the points debit is a conditional
  // INSERT...SELECT on the derived balance; the wallet credit is an
  // INSERT...SELECT that only lands when THIS redeem row exists (same
  // transaction visibility) and no wallet entry for the key exists yet.
  // Insufficient balance => debit inserts 0 rows => wallet credit inserts
  // 0 rows. Crash/failure mid-batch rolls both back. A concurrent winner
  // with the same key makes our debit hit the unique index, aborting the
  // batch; we then answer as a replay of the winner.
  const loyaltyDebitStmt = db.prepare(
    `INSERT INTO loyalty_ledger (id, user_id, kind, points, source_key, reason, created_at)
     SELECT ?, ?, 'redeem', ?, ?, 'Loyalty points redeemed', ?
     WHERE (SELECT COALESCE(SUM(points), 0) FROM loyalty_ledger WHERE user_id = ?) >= ?`,
  ).bind(randomId(), user.id, -points, sourceKey, now, user.id, points);
  const walletCreditStmt = db.prepare(
    `INSERT INTO wallet_ledger
       (id, user_id, kind, amount_poisha, source_key, order_id, parent_order_id, refund_id, admin_id, reason, idempotency_key, created_at)
     SELECT ?, ?, 'manual_adjustment', ?, ?, NULL, NULL, NULL, NULL, 'Loyalty points redeemed', ?, ?
     WHERE EXISTS (SELECT 1 FROM loyalty_ledger WHERE user_id = ? AND kind = 'redeem' AND source_key = ?)
       AND NOT EXISTS (SELECT 1 FROM wallet_ledger WHERE user_id = ? AND kind = 'manual_adjustment' AND source_key = ?)`,
  ).bind(
    randomId(), user.id, creditedPoisha, walletSourceKey, walletSourceKey, now,
    user.id, sourceKey, user.id, walletSourceKey,
  );

  let results: Array<{ meta?: { changes?: number } }>;
  try {
    results = await db.batch([loyaltyDebitStmt, walletCreditStmt]);
  } catch (e) {
    const winner = await findExistingRedeem();
    if (winner) {
      if (-winner.points !== points) return c.json({ error: "idempotency_conflict" }, 409);
      return c.json({ redeemedPoints: -winner.points, creditedPoisha: redeemValuePoisha(-winner.points), replayed: true });
    }
    throw e;
  }

  if ((results[0]?.meta?.changes ?? 0) === 0) {
    const winner = await findExistingRedeem();
    if (winner) {
      if (-winner.points !== points) return c.json({ error: "idempotency_conflict" }, 409);
      return c.json({ redeemedPoints: -winner.points, creditedPoisha: redeemValuePoisha(-winner.points), replayed: true });
    }
    return c.json({ error: "insufficient_points" }, 409);
  }

  const balanceRow = await db
    .prepare("SELECT COALESCE(SUM(points), 0) AS balance FROM loyalty_ledger WHERE user_id = ?")
    .bind(user.id)
    .first<{ balance: number }>();
  return c.json({ redeemedPoints: points, creditedPoisha, pointsBalance: balanceRow?.balance ?? 0, replayed: false }, 201);
});

export default app;
