import { randomId } from "./crypto";

/**
 * Centralized membership entitlement engine (Test 25).
 *
 * ALL financial eligibility is decided server-side from the plan row on
 * subscription_plans (admin-configurable) — Android never computes a
 * discount it can be trusted for; it only renders what /quote and order
 * creation return. Anti-stacking rules (deterministic, auditable):
 *   - Item tier is exclusive: an applied promo code suppresses the
 *     membership % discount; a membership voucher suppresses both promo
 *     (rejected with voucher_promo_conflict if both are sent) and the
 *     membership %.
 *   - Delivery tier is a separate component, suppressed only when a
 *     promo already waived the delivery fee.
 *   - Delivery uses claim a per-subscription slot (unique index), so
 *     concurrent checkouts cannot exceed the period allowance; voucher
 *     consumption claims a unique usage row in the order batch.
 *   - Cancelled/refunded parents are excluded dynamically when counting
 *     delivery uses and re-validating vouchers, so benefit usage is
 *     restored on every cancellation/refund path without extra hooks.
 * Future family sharing can add members as additional user_ids on the
 * same subscription without changing these primitives (usage is keyed by
 * subscription, with user_id recorded for audit).
 */

export interface MembershipPlanBenefits {
  restaurantDiscountPct: number;
  restaurantDiscountCapPoisha: number;
  restaurantMinOrderPoisha: number;
  groceryDiscountPct: number;
  groceryDiscountCapPoisha: number;
  deliveryDiscountCount: number;
  deliveryDiscountCapPoisha: number;
  monthlyVoucherCount: number;
  voucherValuePoisha: number;
  voucherMinOrderPoisha: number;
  birthdayRewardPoints: number;
  prioritySupport: boolean;
  memberDealsEnabled: boolean;
  earlyAccessEnabled: boolean;
}

export interface MembershipPlanRow extends MembershipPlanBenefits {
  id: string;
  name: string;
  pricePoisha: number;
  durationDays: number;
  earnMultiplierX100: number;
  freeDeliveryWaived: boolean;
}

export interface ActiveMembership {
  subscriptionId: string;
  userId: string;
  startsAt: number;
  endsAt: number;
  plan: MembershipPlanRow;
}

export interface MembershipBusinessInput {
  restaurantId: string;
  businessType: string;
  subtotalPoisha: number;
  memberDiscountEnabled: boolean;
}

export interface MembershipApplication {
  restaurantDiscountPoisha: number;
  groceryDiscountPoisha: number;
  voucherDiscountPoisha: number;
  deliveryDiscountPoisha: number;
  /** Item-tier total (membership % XOR voucher), before delivery tier. */
  itemDiscountTotalPoisha: number;
  perBusiness: Map<string, number>;
  deliverySlot: number | null;
  deliveryUsesRemaining: number;
}

export type MembershipComputation =
  | { ok: true; application: MembershipApplication }
  | { ok: false; error: string; status: 400 | 404 | 409 | 422 };

export interface VoucherCandidate {
  id: string;
  valuePoisha: number;
  minOrderPoisha: number;
}

export interface PlanRowDb {
  id: string;
  name: string;
  price_poisha: number;
  duration_days: number;
  earn_multiplier_x100: number;
  free_delivery_waived: number;
  restaurant_discount_pct: number;
  restaurant_discount_cap_poisha: number;
  restaurant_min_order_poisha: number;
  grocery_discount_pct: number;
  grocery_discount_cap_poisha: number;
  delivery_discount_count: number;
  delivery_discount_cap_poisha: number;
  monthly_voucher_count: number;
  voucher_value_poisha: number;
  voucher_min_order_poisha: number;
  birthday_reward_points: number;
  priority_support: number;
  member_deals_enabled: number;
  early_access_enabled: number;
}

export const MEMBERSHIP_PLAN_COLUMNS =
  "id, name, price_poisha, duration_days, earn_multiplier_x100, free_delivery_waived, " +
  "restaurant_discount_pct, restaurant_discount_cap_poisha, restaurant_min_order_poisha, " +
  "grocery_discount_pct, grocery_discount_cap_poisha, delivery_discount_count, " +
  "delivery_discount_cap_poisha, monthly_voucher_count, voucher_value_poisha, " +
  "voucher_min_order_poisha, birthday_reward_points, priority_support, " +
  "member_deals_enabled, early_access_enabled";

export function planRowToMembershipPlan(row: PlanRowDb): MembershipPlanRow {
  return {
    id: row.id,
    name: row.name,
    pricePoisha: row.price_poisha,
    durationDays: row.duration_days,
    earnMultiplierX100: row.earn_multiplier_x100,
    freeDeliveryWaived: row.free_delivery_waived === 1,
    restaurantDiscountPct: row.restaurant_discount_pct,
    restaurantDiscountCapPoisha: row.restaurant_discount_cap_poisha,
    restaurantMinOrderPoisha: row.restaurant_min_order_poisha,
    groceryDiscountPct: row.grocery_discount_pct,
    groceryDiscountCapPoisha: row.grocery_discount_cap_poisha,
    deliveryDiscountCount: row.delivery_discount_count,
    deliveryDiscountCapPoisha: row.delivery_discount_cap_poisha,
    monthlyVoucherCount: row.monthly_voucher_count,
    voucherValuePoisha: row.voucher_value_poisha,
    voucherMinOrderPoisha: row.voucher_min_order_poisha,
    birthdayRewardPoints: row.birthday_reward_points,
    prioritySupport: row.priority_support === 1,
    memberDealsEnabled: row.member_deals_enabled === 1,
    earlyAccessEnabled: row.early_access_enabled === 1,
  };
}

/** Camel-case benefit block returned by the API (plans + active membership). */
export function serializeMembershipBenefits(plan: MembershipPlanRow) {
  return {
    restaurantDiscountPct: plan.restaurantDiscountPct,
    restaurantDiscountCapPoisha: plan.restaurantDiscountCapPoisha,
    restaurantMinOrderPoisha: plan.restaurantMinOrderPoisha,
    groceryDiscountPct: plan.groceryDiscountPct,
    groceryDiscountCapPoisha: plan.groceryDiscountCapPoisha,
    deliveryDiscountCount: plan.deliveryDiscountCount,
    deliveryDiscountCapPoisha: plan.deliveryDiscountCapPoisha,
    monthlyVoucherCount: plan.monthlyVoucherCount,
    voucherValuePoisha: plan.voucherValuePoisha,
    voucherMinOrderPoisha: plan.voucherMinOrderPoisha,
    birthdayRewardPoints: plan.birthdayRewardPoints,
    prioritySupport: plan.prioritySupport,
    memberDealsEnabled: plan.memberDealsEnabled,
    earlyAccessEnabled: plan.earlyAccessEnabled,
  };
}

export async function getActiveMembership(
  db: D1Database,
  userId: string,
  now: number = Date.now(),
): Promise<ActiveMembership | null> {
  const row = await db
    .prepare(
      `SELECT s.id AS subscription_id, s.user_id, s.starts_at, s.ends_at,
              ${MEMBERSHIP_PLAN_COLUMNS.replace(/\b(id|name)\b/g, (m) => `p.${m}`)}
       FROM user_subscriptions s JOIN subscription_plans p ON p.id = s.plan_id
       WHERE s.user_id = ? AND s.status = 'active' AND s.starts_at <= ? AND s.ends_at > ?
       ORDER BY s.ends_at DESC LIMIT 1`,
    )
    .bind(userId, now, now)
    .first<PlanRowDb & { subscription_id: string; user_id: string; starts_at: number; ends_at: number }>()
    .catch(() => null);
  if (!row) return null;
  return {
    subscriptionId: row.subscription_id,
    userId: row.user_id,
    startsAt: row.starts_at,
    endsAt: row.ends_at,
    plan: planRowToMembershipPlan(row),
  };
}

/** Applied delivery-discount uses for a subscription, excluding orders
 *  that were cancelled or refunded (usage restores dynamically). */
export async function countDeliveryDiscountUses(
  db: D1Database,
  subscriptionId: string,
): Promise<number> {
  const row = await db
    .prepare(
      `SELECT COUNT(*) AS n FROM membership_benefit_usage u
       LEFT JOIN parent_orders p ON p.id = u.parent_order_id
       LEFT JOIN orders o ON o.id = u.parent_order_id
       WHERE u.subscription_id = ? AND u.kind = 'delivery_discount' AND u.status = 'applied'
         AND (p.id IS NULL OR (p.status <> 'cancelled' AND p.payment_status <> 'refunded'))
         AND (o.id IS NULL OR (o.status <> 'cancelled' AND o.payment_status <> 'refunded'))`,
    )
    .bind(subscriptionId)
    .first<{ n: number }>()
    .catch(() => null);
  return row?.n ?? 0;
}

export interface MembershipVoucherRow {
  id: string;
  code: string;
  value_poisha: number;
  min_order_poisha: number;
  status: string;
  expires_at: number;
  used_order_id: string | null;
  parent_status: string | null;
  parent_payment_status: string | null;
}

/** Effective voucher status: a voucher consumed by a cancelled/refunded
 *  order becomes available again (unless it has since expired). */
export function effectiveVoucherStatus(row: MembershipVoucherRow, now: number): "available" | "used" | "expired" {
  const restored =
    row.status === "used" &&
    (row.parent_status === "cancelled" || row.parent_payment_status === "refunded");
  if (row.status === "expired" || row.expires_at <= now) return "expired";
  if (row.status === "used" && !restored) return "used";
  return "available";
}

export async function loadMembershipVoucher(
  db: D1Database,
  userId: string,
  code: string,
): Promise<MembershipVoucherRow | null> {
  return db
    .prepare(
      `SELECT v.id, v.code, v.value_poisha, v.min_order_poisha, v.status, v.expires_at,
              v.used_order_id,
              COALESCE(p.status, o.status) AS parent_status,
              COALESCE(p.payment_status, o.payment_status) AS parent_payment_status
       FROM membership_vouchers v
       LEFT JOIN parent_orders p ON p.id = v.used_order_id
       LEFT JOIN orders o ON o.id = v.used_order_id
       WHERE v.code = ? AND v.user_id = ?`,
    )
    .bind(code, userId)
    .first<MembershipVoucherRow>()
    .catch(() => null);
}

/** Pure benefit computation. `voucher` must already be ownership/status
 *  validated by the caller; min-order/participation are enforced here. */
export function computeMembershipApplication(input: {
  plan: MembershipPlanRow;
  businesses: MembershipBusinessInput[];
  deliveryFeePoisha: number;
  feeWaivedPoisha: number;
  hasPromo: boolean;
  deliveryUsedCount: number;
  voucher: VoucherCandidate | null;
}): MembershipComputation {
  const { plan, businesses, deliveryFeePoisha, feeWaivedPoisha, hasPromo, voucher } = input;
  const eligible = businesses.filter((b) => b.memberDiscountEnabled);
  const eligibleSubtotal = eligible.reduce((s, b) => s + b.subtotalPoisha, 0);
  const perBusiness = new Map<string, number>();
  let restaurantDiscount = 0;
  let groceryDiscount = 0;
  let voucherDiscount = 0;

  if (voucher) {
    if (hasPromo) return { ok: false, error: "voucher_promo_conflict", status: 400 };
    if (eligibleSubtotal <= 0) return { ok: false, error: "voucher_no_eligible_items", status: 422 };
    if (eligibleSubtotal < voucher.minOrderPoisha) {
      return { ok: false, error: "voucher_min_order_not_met", status: 422 };
    }
    voucherDiscount = Math.min(voucher.valuePoisha, eligibleSubtotal);
    // Proportional allocation across eligible businesses (floor + remainder).
    let assigned = 0;
    for (const biz of eligible) {
      const share = Math.min(
        biz.subtotalPoisha,
        Math.floor((voucherDiscount * biz.subtotalPoisha) / eligibleSubtotal),
      );
      perBusiness.set(biz.restaurantId, share);
      assigned += share;
    }
    let remainder = voucherDiscount - assigned;
    const bySize = [...eligible].sort((a, b) => b.subtotalPoisha - a.subtotalPoisha);
    let guard = 0;
    while (remainder > 0 && guard++ < 10000) {
      let progressed = false;
      for (const biz of bySize) {
        if (remainder <= 0) break;
        const cur = perBusiness.get(biz.restaurantId) ?? 0;
        if (cur < biz.subtotalPoisha) {
          perBusiness.set(biz.restaurantId, cur + 1);
          remainder--;
          progressed = true;
        }
      }
      if (!progressed) break;
    }
  } else if (!hasPromo) {
    // Membership % tier (exclusive with promo). Caps apply per tier total.
    let remainingRestaurantCap = plan.restaurantDiscountCapPoisha;
    let remainingGroceryCap = plan.groceryDiscountCapPoisha;
    const restaurantEligibleSubtotal = eligible
      .filter((b) => b.businessType !== "grocery")
      .reduce((s, b) => s + b.subtotalPoisha, 0);
    const restaurantTierOpen = restaurantEligibleSubtotal >= plan.restaurantMinOrderPoisha;
    for (const biz of eligible) {
      const isGrocery = biz.businessType === "grocery";
      const pct = isGrocery ? plan.groceryDiscountPct : plan.restaurantDiscountPct;
      if (pct <= 0 || (!isGrocery && !restaurantTierOpen)) {
        perBusiness.set(biz.restaurantId, 0);
        continue;
      }
      const raw = Math.floor((biz.subtotalPoisha * pct) / 100);
      const remainingCap = isGrocery ? remainingGroceryCap : remainingRestaurantCap;
      const amount = Math.max(0, Math.min(raw, remainingCap, biz.subtotalPoisha));
      perBusiness.set(biz.restaurantId, amount);
      if (isGrocery) {
        groceryDiscount += amount;
        remainingGroceryCap -= amount;
      } else {
        restaurantDiscount += amount;
        remainingRestaurantCap -= amount;
      }
    }
  }

  // Delivery tier: separate component, suppressed when a promo already
  // waived the fee; hard period cap via slot claim at insertion time.
  const chargeableFee = Math.max(0, deliveryFeePoisha - feeWaivedPoisha);
  let deliveryDiscount = 0;
  let deliverySlot: number | null = null;
  if (
    chargeableFee > 0 &&
    plan.deliveryDiscountCount > 0 &&
    plan.deliveryDiscountCapPoisha > 0 &&
    input.deliveryUsedCount < plan.deliveryDiscountCount
  ) {
    deliveryDiscount = Math.min(chargeableFee, plan.deliveryDiscountCapPoisha);
    deliverySlot = input.deliveryUsedCount + 1;
  }

  return {
    ok: true,
    application: {
      restaurantDiscountPoisha: restaurantDiscount,
      groceryDiscountPoisha: groceryDiscount,
      voucherDiscountPoisha: voucherDiscount,
      deliveryDiscountPoisha: deliveryDiscount,
      itemDiscountTotalPoisha: restaurantDiscount + groceryDiscount + voucherDiscount,
      perBusiness,
      deliverySlot,
      deliveryUsesRemaining: Math.max(
        0,
        plan.deliveryDiscountCount - input.deliveryUsedCount - (deliverySlot != null ? 1 : 0),
      ),
    },
  };
}

export interface ResolvedMembershipApplication extends MembershipApplication {
  membership: ActiveMembership;
  voucherId: string | null;
}

/**
 * DB-backed resolution shared by /quote (preview) and order creation:
 * loads the active membership, delivery usage, participating flags, and
 * (optionally) validates a membership voucher. Returns null membership
 * when the user has no active plan and sent no voucher code.
 */
export async function resolveMembershipApplication(
  db: D1Database,
  input: {
    userId: string;
    businesses: MembershipBusinessInput[];
    deliveryFeePoisha: number;
    feeWaivedPoisha: number;
    hasPromo: boolean;
    voucherCode?: string | null;
    now?: number;
  },
): Promise<
  | { ok: true; membership: ActiveMembership | null; application: MembershipApplication | null; voucherId: string | null }
  | { ok: false; error: string; status: number }
> {
  const now = input.now ?? Date.now();
  const membership = await getActiveMembership(db, input.userId, now);
  let voucher: VoucherCandidate | null = null;
  let voucherId: string | null = null;
  if (input.voucherCode) {
    if (!membership) return { ok: false, error: "no_active_membership", status: 409 };
    const row = await loadMembershipVoucher(db, input.userId, input.voucherCode);
    if (!row) return { ok: false, error: "voucher_not_found", status: 404 };
    const effective = effectiveVoucherStatus(row, now);
    if (effective === "used") return { ok: false, error: "voucher_already_used", status: 409 };
    if (effective === "expired") return { ok: false, error: "voucher_expired", status: 422 };
    voucher = { id: row.id, valuePoisha: row.value_poisha, minOrderPoisha: row.min_order_poisha };
    voucherId = row.id;
  }
  if (!membership) return { ok: true, membership: null, application: null, voucherId: null };
  const used = await countDeliveryDiscountUses(db, membership.subscriptionId);
  const computed = computeMembershipApplication({
    plan: membership.plan,
    businesses: input.businesses,
    deliveryFeePoisha: input.deliveryFeePoisha,
    feeWaivedPoisha: input.feeWaivedPoisha,
    hasPromo: input.hasPromo,
    deliveryUsedCount: used,
    voucher,
  });
  if (!computed.ok) return computed;
  return { ok: true, membership, application: computed.application, voucherId };
}

/** Server-generated member voucher code (unguessable suffix, plan-tagged). */
export function generateMembershipVoucherCode(planId: string): string {
  const prefix = planId === "plan-pro" ? "FBPRO" : "FBPLUS";
  return `${prefix}-${randomId().replace(/-/g, "").slice(0, 10).toUpperCase()}`;
}

/** Idempotent grant inserts for one subscription's monthly vouchers. */
export function voucherGrantStatements(
  db: D1Database,
  input: { userId: string; subscriptionId: string; plan: MembershipPlanRow; endsAt: number; now: number },
): D1PreparedStatement[] {
  const out: D1PreparedStatement[] = [];
  for (let i = 0; i < input.plan.monthlyVoucherCount; i++) {
    if (input.plan.voucherValuePoisha <= 0) break;
    out.push(
      db
        .prepare(
          `INSERT OR IGNORE INTO membership_vouchers
             (id, user_id, subscription_id, grant_index, code, value_poisha, min_order_poisha, status, expires_at, created_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, 'available', ?, ?)`,
        )
        .bind(
          randomId(), input.userId, input.subscriptionId, i,
          generateMembershipVoucherCode(input.plan.id),
          input.plan.voucherValuePoisha, input.plan.voucherMinOrderPoisha,
          input.endsAt, input.now,
        ),
    );
  }
  return out;
}

/** Usage rows to insert inside the order-creation batch (atomic claims:
 *  delivery slot + voucher uniqueness are enforced by DB indexes). */
export function membershipUsageStatements(
  db: D1Database,
  input: {
    membership: ActiveMembership;
    application: MembershipApplication;
    voucherId: string | null;
    parentOrderId: string;
    now: number;
  },
): D1PreparedStatement[] {
  const out: D1PreparedStatement[] = [];
  const { membership, application } = input;
  if (application.deliveryDiscountPoisha > 0 && application.deliverySlot != null) {
    out.push(
      db
        .prepare(
          `INSERT INTO membership_benefit_usage
             (id, user_id, subscription_id, plan_id, kind, discount_poisha, parent_order_id, slot, created_at)
           VALUES (?, ?, ?, ?, 'delivery_discount', ?, ?, ?, ?)`,
        )
        .bind(
          randomId(), membership.userId, membership.subscriptionId, membership.plan.id,
          application.deliveryDiscountPoisha, input.parentOrderId, application.deliverySlot, input.now,
        ),
    );
  }
  if (application.itemDiscountTotalPoisha > 0 && !input.voucherId) {
    out.push(
      db
        .prepare(
          `INSERT INTO membership_benefit_usage
             (id, user_id, subscription_id, plan_id, kind, discount_poisha, parent_order_id, created_at)
           VALUES (?, ?, ?, ?, 'item_discount', ?, ?, ?)`,
        )
        .bind(
          randomId(), membership.userId, membership.subscriptionId, membership.plan.id,
          application.itemDiscountTotalPoisha, input.parentOrderId, input.now,
        ),
    );
  }
  if (input.voucherId && application.voucherDiscountPoisha > 0) {
    out.push(
      db
        .prepare(
          `INSERT INTO membership_benefit_usage
             (id, user_id, subscription_id, plan_id, kind, discount_poisha, parent_order_id, voucher_id, created_at)
           VALUES (?, ?, ?, ?, 'voucher_use', ?, ?, ?, ?)`,
        )
        .bind(
          randomId(), membership.userId, membership.subscriptionId, membership.plan.id,
          application.voucherDiscountPoisha, input.parentOrderId, input.voucherId, input.now,
        ),
      db
        .prepare(
          "UPDATE membership_vouchers SET status = 'used', used_order_id = ?, used_at = ? WHERE id = ? AND status = 'available'",
        )
        .bind(input.parentOrderId, input.now, input.voucherId),
    );
  }
  return out;
}
