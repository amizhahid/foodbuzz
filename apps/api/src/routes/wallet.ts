import { funding } from "./funding";
import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import {
  expireStaleReservations,
  walletBalances,
  WALLET_EFFECT_SQL,
} from "../lib/wallet";

/**
 * Customer wallet API (authenticated owner only). Balances are derived
 * server-side from the immutable ledger on every read — clients never
 * supply or compute authoritative amounts. Refunds credit here; funds
 * are spendable only inside FoodBuzz (no withdrawals in this release).
 */
const app = new Hono<{ Bindings: Env }>();
app.route("/funding", funding);

export type WalletTxnRow = {
  id: string;
  kind: string;
  amount_poisha: number;
  source_key: string | null;
  order_id: string | null;
  order_code: string | null;
  parent_order_id: string | null;
  reservation_id: string | null;
  refund_id: string | null;
  admin_id: string | null;
  reason: string | null;
  idempotency_key: string | null;
  created_at: number;
  balance_after_poisha: number;
  has_debit: number;
  has_release: number;
};

export function walletTxnStatus(row: Pick<WalletTxnRow, "kind" | "amount_poisha" | "has_debit" | "has_release">): string {
  switch (row.kind) {
    case "refund_credit":
    case "reversal":
      return "credited";
    case "manual_adjustment":
      return row.amount_poisha > 0 ? "credited" : "spent";
    case "debit":
      return "spent";
    case "release":
      return "released";
    case "reservation":
      return row.has_debit ? "spent" : row.has_release ? "released" : "pending";
    default:
      return "pending";
  }
}

function serializeTxn(row: WalletTxnRow) {
  return {
    id: row.id,
    kind: row.kind,
    amountPoisha: row.amount_poisha,
    status: walletTxnStatus(row),
    orderId: row.order_id,
    orderCode: row.order_code,
    parentOrderId: row.parent_order_id,
    reservationId: row.reservation_id,
    refundId: row.refund_id,
    reason: row.reason,
    balanceAfterPoisha: row.balance_after_poisha,
    createdAt: row.created_at,
  };
}

const TXN_SELECT = `
  SELECT l.id, l.kind, l.amount_poisha, l.source_key, l.order_id, o.order_code,
         l.parent_order_id, l.reservation_id, l.refund_id, l.admin_id, l.reason,
         l.idempotency_key, l.created_at,
         COALESCE(SUM(${WALLET_EFFECT_SQL}) OVER (ORDER BY l.created_at ASC, l.id ASC), 0) AS balance_after_poisha,
         EXISTS (SELECT 1 FROM wallet_ledger d WHERE d.reservation_id = l.id AND d.kind = 'debit') AS has_debit,
         EXISTS (SELECT 1 FROM wallet_ledger r WHERE r.reservation_id = l.id AND r.kind = 'release') AS has_release
  FROM wallet_ledger l
  LEFT JOIN orders o ON o.id = l.order_id
  WHERE l.user_id = ?`;

app.get("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  await expireStaleReservations(c.env.DB, user.id);
  const balances = await walletBalances(c.env.DB, user.id);
  return c.json({
    availablePoisha: balances.availablePoisha,
    reservedPoisha: balances.reservedPoisha,
    pendingPoisha: balances.reservedPoisha,
  });
});

app.get("/transactions", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  await expireStaleReservations(c.env.DB, user.id);
  const limit = Math.min(100, Math.max(1, Number(c.req.query("limit") ?? 50) || 50));
  const offset = Math.max(0, Number(c.req.query("offset") ?? 0) || 0);
  const [rows, totalRow] = await Promise.all([
    c.env.DB.prepare(
      `SELECT * FROM (${TXN_SELECT}) ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?`,
    ).bind(user.id, limit, offset).all<WalletTxnRow>(),
    c.env.DB.prepare("SELECT COUNT(*) AS n FROM wallet_ledger WHERE user_id = ?")
      .bind(user.id).first<{ n: number }>(),
  ]);
  return c.json({
    transactions: (rows.results ?? []).map(serializeTxn),
    total: totalRow?.n ?? 0,
    limit,
    offset,
  });
});

app.get("/transactions/:id", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const row = await c.env.DB.prepare(
    `SELECT * FROM (${TXN_SELECT}) WHERE id = ? LIMIT 1`,
  ).bind(user.id, c.req.param("id")).first<WalletTxnRow>();
  if (!row) return c.json({ error: "transaction_not_found" }, 404);

  // Linked chain: the reservation and its debit/release siblings.
  const selfReservationId = row.kind === "reservation" ? row.id : row.reservation_id;
  let chain: WalletTxnRow[] = [];
  if (selfReservationId) {
    const rows = await c.env.DB.prepare(
      `SELECT * FROM (${TXN_SELECT}) WHERE id = ? OR reservation_id = ? ORDER BY created_at ASC, id ASC`,
    ).bind(user.id, selfReservationId, selfReservationId).all<WalletTxnRow>();
    chain = rows.results ?? [];
  }
  let refund: { id: string; method: string; amountPoisha: number; status: string } | null = null;
  if (row.refund_id) {
    const r = await c.env.DB.prepare(
      "SELECT id, method, amount_poisha, status FROM refunds WHERE id = ?",
    ).bind(row.refund_id).first<{ id: string; method: string; amount_poisha: number; status: string }>();
    if (r) refund = { id: r.id, method: r.method, amountPoisha: r.amount_poisha, status: r.status };
  }
  return c.json({
    transaction: serializeTxn(row),
    chain: chain.map(serializeTxn),
    refund,
  });
});

export default app;
