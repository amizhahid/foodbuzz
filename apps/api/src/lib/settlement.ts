// Admin COD reconciliation & per-model settlement (read-only aggregation).
//
// Counting unit is the customer-facing delivery, counted exactly once:
//   - legacy single-vendor rows: orders WHERE parent_order_id IS NULL,
//     split by orders.delivery_type ('platform' | 'restaurant');
//   - multi-vendor rows: parent_orders (always platform delivery).
// Sub-orders (orders.parent_order_id IS NOT NULL) are never counted here:
// their totals/fees are already represented once on the parent row, which
// carries the single delivery fee (see /v1/admin/stats for the same rule).
//
// Metric definitions (money is integer poisha throughout):
//   - orderCount: counted deliveries in window, excluding cancelled/rejected.
//   - deliveredCount / gmvPoisha / deliveryFeePoisha: status='delivered' only.
//   - prepaidPaidPoisha: GROSS cash received for prepaid tenders
//     (bkash/nagad/wallet). For payment_status='paid' that is the order
//     total. For a 'refund_due' parent the customer actually paid the
//     VERIFIED CLAIM amount (which exceeds the adjusted total after a
//     vendor rejection — see admin refund-complete), so gross received
//     uses payment_claims.amount_poisha for that parent, falling back to
//     the total when no verified claim row exists. 'refunded' /
//     'partially_refunded' / unpaid / pending_verification contribute 0:
//     refunded money is returned, not retained prepaid revenue.
//   - refundDuePoisha: the still-outstanding refund obligation on
//     'refund_due' parents = verified claim amount - current total
//     (floored at 0). Identity: gross prepaid received - refundDue =
//     net retained prepaid (what the previous definition reported).
//   - codCollectedPoisha: tender='cod', delivered, payment_status='paid'
//     (the rider/partner flips cod_due -> paid at the door on delivery).
//   - codDuePoisha: tender='cod', payment_status='cod_due', excluding
//     cancelled/rejected (cash still owed to platform/restaurant).
// Effective tender is COALESCE(tender_type, payment_method) (migration 0024:
// wallet orders store legacy payment_method='cod' but tender_type='wallet').
// The tender_type column is selected when present and retried without it so
// older/minimal schemas (0001+0018 payment_method only) still work.

export interface ModelMetrics {
  orderCount: number;
  deliveredCount: number;
  gmvPoisha: number;
  deliveryFeePoisha: number;
  /** Gross prepaid cash received (refund_due parents at verified-claim amount). */
  prepaidPaidPoisha: number;
  /** Outstanding refund obligation on refund_due parents (claim - adjusted total, >= 0). */
  refundDuePoisha: number;
  codCollectedPoisha: number;
  codDuePoisha: number;
}

export interface RiderCodRow {
  riderId: string;
  riderName: string | null;
  phone: string | null;
  deliveredCodOrders: number;
  codCollectedPoisha: number;
  activeCodOrders: number;
  codDuePoisha: number;
}

export interface AdminSettlements {
  days: number | null;
  generatedAt: number;
  byDeliveryModel: { platform: ModelMetrics; restaurant: ModelMetrics };
  riderCod: RiderCodRow[];
}

interface SettlementRow {
  id?: string | null;
  delivery_type?: string | null;
  status?: string | null;
  payment_method?: string | null;
  tender_type?: string | null;
  payment_status?: string | null;
  total_poisha?: number | null;
  delivery_fee_poisha?: number | null;
  rider_id?: string | null;
  placed_at?: number | null;
}

interface RiderIdentityRow {
  rider_id: string;
  rider_name: string | null;
  phone: string | null;
}

const DAY_MS = 86_400_000;
const TERMINAL_EXCLUDED = new Set(["cancelled", "rejected"]);

function emptyMetrics(): ModelMetrics {
  return {
    orderCount: 0,
    deliveredCount: 0,
    gmvPoisha: 0,
    deliveryFeePoisha: 0,
    prepaidPaidPoisha: 0,
    refundDuePoisha: 0,
    codCollectedPoisha: 0,
    codDuePoisha: 0,
  };
}

function num(v: number | null | undefined): number {
  const n = Number(v ?? 0);
  return Number.isFinite(n) ? n : 0;
}

function tenderOf(row: SettlementRow): string {
  return String(row.tender_type ?? row.payment_method ?? "cod").toLowerCase();
}

/**
 * Fold one counted delivery into a model's metrics. Cancelled/rejected never count.
 * [refundClaimByParentId] maps a refund_due parent id to its latest verified
 * claim amount (gross cash actually received for that parent).
 */
function addToMetrics(
  m: ModelMetrics,
  row: SettlementRow,
  refundClaimByParentId: ReadonlyMap<string, number> = new Map(),
): void {
  const status = String(row.status ?? "");
  if (TERMINAL_EXCLUDED.has(status)) return;
  m.orderCount += 1;
  const total = num(row.total_poisha);
  const tender = tenderOf(row);
  const paymentStatus = String(row.payment_status ?? "");
  if (status === "delivered") {
    m.deliveredCount += 1;
    m.gmvPoisha += total;
    m.deliveryFeePoisha += num(row.delivery_fee_poisha);
  }
  if (tender !== "cod") {
    if (paymentStatus === "paid") {
      m.prepaidPaidPoisha += total;
    } else if (paymentStatus === "refund_due") {
      // Gross received is the verified claim amount; the excess over the
      // adjusted total is still owed back to the customer (refundDuePoisha).
      const claim = row.id ? refundClaimByParentId.get(String(row.id)) : undefined;
      const gross = claim != null && Number.isFinite(claim) ? claim : total;
      m.prepaidPaidPoisha += gross;
      m.refundDuePoisha += Math.max(0, gross - total);
    }
    // refunded / partially_refunded / unpaid / pending_verification: not
    // retained prepaid revenue, contributes 0 here (see header definitions).
    return;
  }
  if (status === "delivered" && paymentStatus === "paid") {
    m.codCollectedPoisha += total;
  }
  if (paymentStatus === "cod_due") {
    m.codDuePoisha += total;
  }
}

async function selectAll<T>(db: D1Database, sql: string, binds: unknown[]): Promise<T[]> {
  const stmt = binds.length ? db.prepare(sql).bind(...binds) : db.prepare(sql);
  const res = await stmt.all<T>();
  return res.results ?? [];
}

/** Run a tender-aware query, retrying without tender_type on older schemas. */
async function selectSettlementRows(
  db: D1Database,
  columnsWithTender: string,
  columnsWithoutTender: string,
  fromWhere: string,
  since: number | null,
): Promise<SettlementRow[]> {
  const where = since == null ? fromWhere : `${fromWhere} AND placed_at >= ?`;
  const binds: unknown[] = since == null ? [] : [since];
  try {
    return await selectAll<SettlementRow>(db, `SELECT ${columnsWithTender} FROM ${where}`, binds);
  } catch {
    return selectAll<SettlementRow>(db, `SELECT ${columnsWithoutTender} FROM ${where}`, binds);
  }
}

export async function getAdminSettlements(
  db: D1Database,
  days: number | null,
  now: number = Date.now(),
): Promise<AdminSettlements> {
  const effectiveDays =
    days == null ? null : Math.min(365, Math.max(1, Math.trunc(days) || 30));
  const since = effectiveDays == null ? null : now - effectiveDays * DAY_MS;

  const legacyCols =
    "id, delivery_type, status, payment_method, tender_type, payment_status, total_poisha, delivery_fee_poisha, rider_id, placed_at";
  const legacyColsNoTender =
    "id, delivery_type, status, payment_method, payment_status, total_poisha, delivery_fee_poisha, rider_id, placed_at";
  const parentCols =
    "id, status, payment_method, tender_type, payment_status, total_poisha, delivery_fee_poisha, rider_id, placed_at";
  const parentColsNoTender =
    "id, status, payment_method, payment_status, total_poisha, delivery_fee_poisha, rider_id, placed_at";

  const [legacy, parents, riderIdentities] = await Promise.all([
    selectSettlementRows(db, legacyCols, legacyColsNoTender, "orders WHERE parent_order_id IS NULL", since),
    selectSettlementRows(db, parentCols, parentColsNoTender, "parent_orders WHERE 1 = 1", since),
    selectAll<RiderIdentityRow>(
      db,
      "SELECT rd.id AS rider_id, u.display_name AS rider_name, u.phone AS phone FROM riders rd JOIN users u ON u.id = rd.user_id",
      [],
    ).catch(() => [] as RiderIdentityRow[]),
  ]);

  // Gross received for refund_due parents comes from the VERIFIED claim
  // amount (admin refund-complete computes the delta the same way). Fetch
  // the latest verified claim per refund_due parent in the window.
  const refundDueParentIds = parents
    .filter(
      (p) =>
        p.id &&
        String(p.payment_status ?? "") === "refund_due" &&
        tenderOf(p) !== "cod" &&
        !TERMINAL_EXCLUDED.has(String(p.status ?? "")),
    )
    .map((p) => String(p.id));
  const refundClaimByParentId = new Map<string, number>();
  if (refundDueParentIds.length > 0) {
    const placeholders = refundDueParentIds.map(() => "?").join(", ");
    const claimRows = await selectAll<{ parent_order_id: string; amount_poisha: number }>(
      db,
      `SELECT parent_order_id, amount_poisha FROM payment_claims WHERE status = 'verified' AND parent_order_id IN (${placeholders}) ORDER BY created_at DESC, id DESC`,
      refundDueParentIds,
    ).catch(() => [] as Array<{ parent_order_id: string; amount_poisha: number }>);
    for (const claim of claimRows) {
      const pid = String(claim.parent_order_id ?? "");
      if (pid && !refundClaimByParentId.has(pid)) refundClaimByParentId.set(pid, num(claim.amount_poisha));
    }
  }

  const platform = emptyMetrics();
  const restaurant = emptyMetrics();
  for (const row of legacy) {
    if (String(row.delivery_type ?? "") === "restaurant") addToMetrics(restaurant, row);
    else addToMetrics(platform, row);
  }
  for (const row of parents) addToMetrics(platform, row, refundClaimByParentId);

  const nameByRider = new Map<string, RiderIdentityRow>();
  for (const r of riderIdentities) {
    if (r?.rider_id) nameByRider.set(String(r.rider_id), r);
  }

  const byRider = new Map<string, RiderCodRow>();
  const entryFor = (riderId: string): RiderCodRow => {
    let e = byRider.get(riderId);
    if (!e) {
      const ident = nameByRider.get(riderId);
      e = {
        riderId,
        riderName: ident?.rider_name ?? null,
        phone: ident?.phone ?? null,
        deliveredCodOrders: 0,
        codCollectedPoisha: 0,
        activeCodOrders: 0,
        codDuePoisha: 0,
      };
      byRider.set(riderId, e);
    }
    return e;
  };
  const addRiderCod = (row: SettlementRow): void => {
    const riderId = row.rider_id ? String(row.rider_id) : "";
    if (!riderId) return;
    if (tenderOf(row) !== "cod") return;
    const status = String(row.status ?? "");
    if (TERMINAL_EXCLUDED.has(status)) return;
    const paymentStatus = String(row.payment_status ?? "");
    const isDelivered = status === "delivered";
    const isDue = paymentStatus === "cod_due";
    const isCollected = isDelivered && paymentStatus === "paid";
    if (!isDelivered && !isDue && !isCollected) return;
    const e = entryFor(riderId);
    if (isDelivered) e.deliveredCodOrders += 1;
    if (isCollected) e.codCollectedPoisha += num(row.total_poisha);
    if (isDue) {
      e.codDuePoisha += num(row.total_poisha);
      // Delivered-but-still-cod_due is an anomaly surfaced in codDuePoisha
      // only; active means assigned, not yet delivered, cash still due.
      if (!isDelivered) e.activeCodOrders += 1;
    }
  };
  for (const row of legacy) addRiderCod(row);
  for (const row of parents) addRiderCod(row);

  const riderCod = [...byRider.values()]
    .filter(
      (e) =>
        e.deliveredCodOrders > 0 || e.activeCodOrders > 0 || e.codCollectedPoisha > 0 || e.codDuePoisha > 0,
    )
    .sort((a, b) => {
      const diff = b.codCollectedPoisha + b.codDuePoisha - (a.codCollectedPoisha + a.codDuePoisha);
      if (diff !== 0) return diff;
      const byName = String(a.riderName ?? "").localeCompare(String(b.riderName ?? ""));
      return byName !== 0 ? byName : a.riderId.localeCompare(b.riderId);
    });

  return {
    days: effectiveDays,
    generatedAt: now,
    byDeliveryModel: { platform, restaurant },
    riderCod,
  };
}
