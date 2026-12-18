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
//   - prepaidPaidPoisha: GROSS external cash receipts (bKash/Nagad) from the
//     latest verified claim; legacy paid rows without a claim fall back to
//     total_poisha. Wallet tender is internal value and is reported separately.
//   - prepaidRefundedPoisha: completed Wallet credits against external prepaid
//     claims (refunds.method='wallet', status='completed').
//   - refundDuePoisha: remaining obligation. For refund_due parents this is
//     max(verified claim - adjusted total - completed credits, 0); for a
//     cancelled/rejected prepaid order it is max(gross - completed credits,0).
//   - prepaidNetRetainedPoisha: gross - completed credits - outstanding due.
//   - walletPaidPoisha / walletReversedPoisha: internal Wallet debits/reversals,
//     never counted as new external cash receipts.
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
  /** Gross external bKash/Nagad receipts from verified claims (or legacy paid total). */
  prepaidPaidPoisha: number;
  /** Completed customer Wallet refund credits against external prepaid receipts. */
  prepaidRefundedPoisha: number;
  /** External prepaid amount still owed back to the customer. */
  refundDuePoisha: number;
  /** External gross minus completed refunds and outstanding liability. */
  prepaidNetRetainedPoisha: number;
  /** Internal Wallet tender debits; not external cash receipts. */
  walletPaidPoisha: number;
  /** Wallet tender reversals/refunds. */
  walletReversedPoisha: number;
  /** Wallet funds retained after reversals. */
  walletNetRetainedPoisha: number;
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
    prepaidRefundedPoisha: 0,
    refundDuePoisha: 0,
    prepaidNetRetainedPoisha: 0,
    walletPaidPoisha: 0,
    walletReversedPoisha: 0,
    walletNetRetainedPoisha: 0,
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

interface FinancialFlows {
  claimsByDelivery: Map<string, number>;
  refundsByDelivery: Map<string, number>;
  walletDebitsByDelivery: Map<string, number>;
  walletReversalsByDelivery: Map<string, number>;
}

const deliveryFlowKey = (kind: "order" | "parent", id: string): string => `${kind}:${id}`;

/**
 * Fold a customer-facing delivery into settlement metrics. Sales counts/GMV
 * exclude terminal orders, but financial flows remain visible so cancelled
 * prepaid receipts and their refund obligations are not silently dropped.
 */
function addToMetrics(
  m: ModelMetrics,
  row: SettlementRow,
  kind: "order" | "parent",
  flows: FinancialFlows,
): void {
  const status = String(row.status ?? "");
  const terminal = TERMINAL_EXCLUDED.has(status);
  if (!terminal) m.orderCount += 1;
  const total = num(row.total_poisha);
  const tender = tenderOf(row);
  const paymentStatus = String(row.payment_status ?? "");
  const flowKey = row.id ? deliveryFlowKey(kind, String(row.id)) : "";

  if (status === "delivered") {
    m.deliveredCount += 1;
    m.gmvPoisha += total;
    m.deliveryFeePoisha += num(row.delivery_fee_poisha);
  }

  if (tender === "bkash" || tender === "nagad") {
    const receivedState = ["paid", "refund_due", "refunded", "partially_refunded"].includes(paymentStatus);
    const claim = flows.claimsByDelivery.get(flowKey);
    const gross = receivedState ? (claim != null ? claim : total) : 0;
    const refunded = receivedState ? (flows.refundsByDelivery.get(flowKey) ?? 0) : 0;
    let due = 0;
    if (gross > 0) {
      if (terminal) {
        // A cancelled/rejected prepaid order was never fulfilled: the full
        // remaining receipt is still owed back until a completed refund row.
        due = Math.max(0, gross - refunded);
      } else if (paymentStatus === "refund_due") {
        // A vendor rejection reduced a still-live parent total; only the
        // excess over that adjusted total is the pending refund.
        due = Math.max(0, gross - total - refunded);
      } else if (paymentStatus === "partially_refunded") {
        due = Math.max(0, gross - total - refunded);
      }
    }
    m.prepaidPaidPoisha += gross;
    m.prepaidRefundedPoisha += refunded;
    m.refundDuePoisha += due;
    m.prepaidNetRetainedPoisha += Math.max(0, gross - refunded - due);
    return;
  }

  if (tender === "wallet") {
    const debit = flows.walletDebitsByDelivery.get(flowKey) ?? 0;
    const reversal = flows.walletReversalsByDelivery.get(flowKey) ?? 0;
    m.walletPaidPoisha += debit;
    m.walletReversedPoisha += reversal;
    m.walletNetRetainedPoisha += Math.max(0, debit - reversal);
    return;
  }

  if (tender !== "cod" || terminal) return;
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

// Each flow query expands its IN list twice (parent + order ids), so 40 ids
// = 80 bound parameters — safely below D1's 100-bound-parameter statement
// limit while keeping all-time reports to a small number of queries.
const FLOW_BIND_CHUNK = 40;
function chunks<T>(values: T[], size: number): T[][] {
  const out: T[][] = [];
  for (let i = 0; i < values.length; i += size) out.push(values.slice(i, i + size));
  return out;
}

async function loadFinancialFlows(db: D1Database, deliveryIds: string[]): Promise<FinancialFlows> {
  const flows: FinancialFlows = {
    claimsByDelivery: new Map(),
    refundsByDelivery: new Map(),
    walletDebitsByDelivery: new Map(),
    walletReversalsByDelivery: new Map(),
  };
  const ids = [...new Set(deliveryIds.filter(Boolean))];
  for (const batchIds of chunks(ids, FLOW_BIND_CHUNK)) {
    const slots = batchIds.map(() => "?").join(", ");
    const binds = [...batchIds, ...batchIds];
    const claims = await selectAll<{
      order_id: string | null;
      parent_order_id: string | null;
      amount_poisha: number;
    }>(
      db,
      `SELECT order_id, parent_order_id, amount_poisha FROM payment_claims
       WHERE status = 'verified' AND (
         (parent_order_id IS NOT NULL AND parent_order_id IN (${slots})) OR
         (parent_order_id IS NULL AND order_id IN (${slots}))
       ) ORDER BY created_at DESC, id DESC`,
      binds,
    );
    // Ordered newest-first; retain exactly the same latest verified claim
    // used by refund-complete for each single/parent delivery.
    for (const claim of claims) {
      const kind = claim.parent_order_id ? "parent" : "order";
      const id = claim.parent_order_id ?? claim.order_id;
      if (!id) continue;
      const key = deliveryFlowKey(kind, String(id));
      if (!flows.claimsByDelivery.has(key)) flows.claimsByDelivery.set(key, num(claim.amount_poisha));
    }

    const refunds = await selectAll<{
      order_id: string;
      parent_order_id: string | null;
      amount_poisha: number;
    }>(
      db,
      `SELECT rf.order_id, o.parent_order_id, rf.amount_poisha
       FROM refunds rf JOIN orders o ON o.id = rf.order_id
       WHERE rf.status = 'completed' AND (
         (o.parent_order_id IS NOT NULL AND o.parent_order_id IN (${slots})) OR
         (o.parent_order_id IS NULL AND o.id IN (${slots}))
       )`,
      binds,
    );
    for (const refund of refunds) {
      const key = deliveryFlowKey(refund.parent_order_id ? "parent" : "order", String(refund.parent_order_id ?? refund.order_id));
      flows.refundsByDelivery.set(key, (flows.refundsByDelivery.get(key) ?? 0) + num(refund.amount_poisha));
    }

    const walletRows = await selectAll<{
      order_id: string | null;
      parent_order_id: string | null;
      kind: string;
      amount_poisha: number;
    }>(
      db,
      `SELECT order_id, parent_order_id, kind, amount_poisha FROM wallet_ledger
       WHERE kind IN ('debit','reversal') AND (
         (parent_order_id IS NOT NULL AND parent_order_id IN (${slots})) OR
         (parent_order_id IS NULL AND order_id IN (${slots}))
       )`,
      binds,
    );
    for (const entry of walletRows) {
      const key = deliveryFlowKey(entry.parent_order_id ? "parent" : "order", String(entry.parent_order_id ?? entry.order_id ?? ""));
      if (entry.kind === "debit") flows.walletDebitsByDelivery.set(key, (flows.walletDebitsByDelivery.get(key) ?? 0) + num(entry.amount_poisha));
      if (entry.kind === "reversal") flows.walletReversalsByDelivery.set(key, (flows.walletReversalsByDelivery.get(key) ?? 0) + num(entry.amount_poisha));
    }
  }
  return flows;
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

  // Load financial flows by delivery in bounded key chunks so all-time reports
  // do not exceed SQLite/D1 bind-parameter limits. Claim/refund failures are
  // surfaced rather than silently converted into zero refund liabilities.
  const flows = await loadFinancialFlows(db, [...legacy, ...parents].map((row) => String(row.id ?? "")));

  const platform = emptyMetrics();
  const restaurant = emptyMetrics();
  for (const row of legacy) {
    if (String(row.delivery_type ?? "") === "restaurant") addToMetrics(restaurant, row, "order", flows);
    else addToMetrics(platform, row, "order", flows);
  }
  for (const row of parents) addToMetrics(platform, row, "parent", flows);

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
