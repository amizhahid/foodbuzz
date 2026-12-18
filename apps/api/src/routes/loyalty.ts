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
import { creditWalletEntry, debitStatement, reserveWalletFunds } from "../lib/wallet";

// Loyalty & subscriptions (Item 8, v1).
//   GET  /v1/loyalty/me     points balance (derived), active subscription, history, plans
//   GET  /v1/loyalty/plans  active subscription plan catalogue
//   POST /v1/loyalty/subscribe { planId, idempotencyKey } — paid from Wallet
//        via the existing reservation+debit ledger flow (atomic balance guard)
//   POST /v1/loyalty/redeem    { points, idempotencyKey } — points -> Wallet credit
// Earn is credited exactly once on delivery (see lib/loyalty.ts call sites in
// rider/partner deliver handlers). The free_delivery_waived plan field is
// stored for a follow-up; checkout fees are unchanged in v1.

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

  const existing = await db
    .prepare(
      `SELECT s.id, s.plan_id, p.name AS plan_name, s.starts_at, s.ends_at, p.earn_multiplier_x100, p.free_delivery_waived
       FROM user_subscriptions s JOIN subscription_plans p ON p.id = s.plan_id
       WHERE s.purchase_key = ?`,
    )
    .bind(idempotencyKey)
    .first<ActiveSubRow>()
    .catch(() => null);
  if (existing) {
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
  const reservation = await reserveWalletFunds(db, user.id, plan.price_poisha, {
    idempotencyKey: `subscription:${idempotencyKey}`,
  });
  if (!reservation.ok) return c.json({ error: reservation.error }, reservation.status as 400 | 409);

  const subscriptionId = randomId();
  const endsAt = now + plan.duration_days * DAY_MS;
  await db.batch([
    debitStatement(db, user.id, reservation.reservationId, plan.price_poisha, {}),
    db
      .prepare(
        "INSERT INTO user_subscriptions (id, user_id, plan_id, status, starts_at, ends_at, purchase_key, created_at, updated_at) VALUES (?, ?, ?, 'active', ?, ?, ?, ?, ?)",
      )
      .bind(subscriptionId, user.id, plan.id, now, endsAt, idempotencyKey, now, now),
  ]);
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

  // Atomic balance guard: the debit row only lands when the derived points
  // balance covers it (single conditional INSERT...SELECT, like wallet).
  const debit = await db
    .prepare(
      `INSERT INTO loyalty_ledger (id, user_id, kind, points, source_key, reason, created_at)
       SELECT ?, ?, 'redeem', ?, ?, 'Loyalty points redeemed', ?
       WHERE (SELECT COALESCE(SUM(points), 0) FROM loyalty_ledger WHERE user_id = ?) >= ?`,
    )
    .bind(randomId(), user.id, -points, sourceKey, now, user.id, points)
    .run()
    .catch(() => ({ meta: { changes: 0 } }));

  if ((debit.meta?.changes ?? 0) === 0) {
    const existing = await db
      .prepare("SELECT id, points FROM loyalty_ledger WHERE user_id = ? AND kind = 'redeem' AND source_key = ?")
      .bind(user.id, sourceKey)
      .first<{ id: string; points: number }>()
      .catch(() => null);
    if (existing) {
      const credited = redeemValuePoisha(-existing.points);
      return c.json({ redeemedPoints: -existing.points, creditedPoisha: credited, replayed: true });
    }
    return c.json({ error: "insufficient_points" }, 409);
  }

  const creditedPoisha = redeemValuePoisha(points);
  await creditWalletEntry(db, user.id, {
    kind: "manual_adjustment",
    amountPoisha: creditedPoisha,
    sourceKey: `loyalty-redeem:${idempotencyKey}`,
    reason: "Loyalty points redeemed",
  });
  const balanceRow = await db
    .prepare("SELECT COALESCE(SUM(points), 0) AS balance FROM loyalty_ledger WHERE user_id = ?")
    .bind(user.id)
    .first<{ balance: number }>();
  return c.json({ redeemedPoints: points, creditedPoisha, pointsBalance: balanceRow?.balance ?? 0, replayed: false }, 201);
});

export default app;
