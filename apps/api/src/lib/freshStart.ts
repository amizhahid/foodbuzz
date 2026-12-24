import type { Env, UserRow } from "../env";
import { WALLET_EFFECT_SQL } from "./wallet";

// A full start switches to a separately prepared database. Neither database is erased.
// The operator stamps the approved candidate before binding it. The switch marker is
// permanent even after later statistics resets. Never fall back after a read failure.
export async function resolveFreshStart(env: Env): Promise<Env> {
  if (!env.FRESH_DB && !env.FRESH_START_ID) return env;
  const {FRESH_DB: candidate, FRESH_START_ID: id, FRESH_JWT_SECRET: secret} = env;
  if (!candidate || !id || !secret || secret === env.JWT_SECRET || !env.ENVIRONMENT)
    throw new Error("Incomplete fresh start bindings");
  const marker = await candidate.prepare(`SELECT
    EXISTS(SELECT 1 FROM audit_logs WHERE id=? AND entity_type='fresh_candidate' AND entity_id=?) AS approved,
    EXISTS(SELECT 1 FROM audit_logs WHERE id=? AND entity_type='report_reset' AND action='full' AND entity_id=?) AS active`)
    .bind(id,env.ENVIRONMENT,`full:${id}`,env.ENVIRONMENT).first<{approved:number;active:number}>();
  if (!marker?.approved) throw new Error("Unexpected fresh start database");
  const rehearsal = env.ENVIRONMENT === "staging" && env.FRESH_TEST_DATA === "true";
  if (!marker.active) return {...env, freshState:rehearsal ? "prepared" : "maintenance"};
  // Staging account hashes remain in the same environment. Preserve their original
  // pepper fallback while rotating only the session identity on the confirmed switch.
  const credentials = rehearsal ? { PASSWORD_PEPPER: env.PASSWORD_PEPPER || env.OTP_PEPPER || env.JWT_SECRET } : {};
  return {...env, ...credentials, DB:candidate, JWT_SECRET:secret, freshState:"active"};
}

// Check individual accounts; e.g. two opposite wallet balances must not cancel out.
export async function openingSummary(db: D1Database, now: number) {
  const result = await db.prepare(`SELECT
    (SELECT COUNT(*) FROM users WHERE deleted_at IS NULL) AS users,
    (SELECT COUNT(*) FROM restaurants) AS businesses,
    (SELECT COUNT(*) FROM menu_items) AS products,
    (SELECT COUNT(*) FROM riders) AS riders,
    (SELECT COUNT(*) FROM orders WHERE parent_order_id IS NULL)+(SELECT COUNT(*) FROM parent_orders) AS orders,
    (SELECT COUNT(*) FROM support_tickets) AS tickets,
    (SELECT COUNT(*) FROM partner_requests WHERE kind='withdrawal' AND status='pending') AS withdrawals,
    (SELECT COALESCE(SUM(amount),0) FROM partner_requests WHERE kind='withdrawal' AND status='pending') AS reserved,
    (SELECT COUNT(*) FROM (SELECT user_id FROM wallet_ledger GROUP BY user_id
      HAVING SUM(${WALLET_EFFECT_SQL})<>0 OR SUM(CASE WHEN kind='reservation' THEN amount_poisha
        WHEN kind IN ('debit','release') THEN -amount_poisha ELSE 0 END)<>0)) AS walletBalances,
    (SELECT COUNT(*) FROM partner_balances WHERE balance<>0 OR pending<>0 OR reserved<>0) AS partnerBalances,
    (SELECT COUNT(*) FROM rider_net WHERE balance<>0) AS riderBalances,
    (SELECT COUNT(*) FROM support_tickets WHERE status NOT IN ('closed','resolved','rejected')
      OR refund_status IN ('requested','approved','manual_pending')) AS openTickets,
    (SELECT COUNT(*) FROM orders WHERE status NOT IN ('delivered','cancelled','rejected')) +
    (SELECT COUNT(*) FROM parent_orders WHERE status NOT IN ('delivered','cancelled','rejected')
      OR payment_status='refund_due') AS activeOrders,
    (SELECT COUNT(*) FROM payment_claims WHERE status='pending')+
    (SELECT COUNT(*) FROM refunds WHERE status='pending')+
    (SELECT COUNT(*) FROM wallet_funding WHERE status='pending')+
    (SELECT COUNT(*) FROM partner_requests WHERE status='pending' AND kind='payment')+
    (SELECT COUNT(*) FROM restaurant_payouts WHERE status='pending')+
    (SELECT COUNT(*) FROM rider_payouts WHERE status='pending') AS pendingPayments,
    (SELECT COUNT(*) FROM user_subscriptions WHERE status='active' AND ends_at>?) +
    (SELECT COUNT(*) FROM (SELECT user_id FROM loyalty_ledger GROUP BY user_id HAVING SUM(points)<>0)) AS benefits`)
    .bind(now).first<Record<string,number>>();
  if (!result) throw new Error("Missing opening checks");
  return result;
}

const emptyTables = [
  "orders","parent_orders","order_events","order_items","order_messages","reviews","browse_days","guest_visits",
  "payment_claims","refunds","wallet_ledger","wallet_funding","wallet_accounts","partner_requests","partner_sales",
  "partner_terms","restaurant_payouts","rider_cod_deposits","rider_fee_credits","rider_payouts","rider_transfers",
  "rider_online_events","rider_assignment_offers","rider_reminders","support_tickets","support_messages","support_audit",
  "loyalty_ledger","user_subscriptions","membership_vouchers","membership_benefit_usage","promo_redemptions",
  "refresh_tokens","otp_codes","devices","carts","cart_items","notifications","user_notices","promo_broadcasts",
  "order_routing_events","order_routing_state","idempotency_keys","reorder_requests","reorder_line_progress",
];
const clean = `${emptyTables.map(t => `NOT EXISTS(SELECT 1 FROM ${t})`).join(" AND ")}
  AND NOT EXISTS(SELECT 1 FROM partner_totals WHERE sales<>0 OR commission<>0 OR earnings<>0 OR collected<>0
    OR payments<>0 OR withdrawals<>0 OR reserved<>0 OR pending<>0)
  AND NOT EXISTS(SELECT 1 FROM restaurants WHERE rating_count<>0 OR rating_avg<>0 OR is_open<>0)
  AND NOT EXISTS(SELECT 1 FROM riders WHERE is_online<>0)
  AND NOT EXISTS(SELECT 1 FROM promos WHERE used_count<>0)
  AND NOT EXISTS(SELECT 1 FROM audit_logs WHERE entity_type='report_reset')
  AND (SELECT COUNT(*) FROM restaurants)=(SELECT COUNT(*) FROM partner_totals)
  AND EXISTS(SELECT 1 FROM users WHERE id=? AND email=? AND role='admin' AND is_active=1 AND deleted_at IS NULL)`;

// Equal row counts alone would accept a different shop, owner, admin or product price.
// Compare ordered setup data inside the Worker only, never return identities to the browser.
async function setupMatches(source: D1Database, candidate: D1Database, rehearsal: boolean) {
  for (const query of [
    rehearsal
      ? "SELECT id,email,role,is_active,settings_json,access_version,password_hash,deleted_at FROM users"
      : "SELECT id,email,role,is_active,settings_json FROM users WHERE deleted_at IS NULL",
    "SELECT id,owner_user_id,slug,business_type,commission_percent,partner_limit FROM restaurants",
    "SELECT id,user_id,is_verified,is_active FROM riders",
    "SELECT id,restaurant_id,name FROM categories",
    "SELECT id,restaurant_id,category_id,name,price_poisha,stock_quantity FROM menu_items",
    "SELECT id,menu_item_id,name,min_select,max_select FROM modifier_groups",
    "SELECT id,group_id,name,price_delta_poisha FROM modifier_options",
  ]) {
    const sql = `${query} ORDER BY id`;
    const [before,after] = await Promise.all([source.prepare(sql).all(),candidate.prepare(sql).all()]);
    if (JSON.stringify(before.results) !== JSON.stringify(after.results)) return false;
  }
  return true;
}

export async function fullStatus(env: Env, user: UserRow, summary: Record<string,number>) {
  if (env.freshState === "active") return "completed";
  if (!env.FRESH_DB || !["maintenance","prepared"].includes(env.freshState ?? "")) return "unbound";
  if (await env.DB.prepare("SELECT 1 FROM audit_logs WHERE id=?").bind(env.FRESH_START_ID).first())
    return "invalid";
  const testOnly = ["staging","local"].includes(env.ENVIRONMENT ?? "") && env.FRESH_TEST_DATA === "true";
  if (!testOnly && ["withdrawals","walletBalances","partnerBalances","riderBalances","openTickets",
      "activeOrders","pendingPayments","benefits"].some(k => summary[k] !== 0)) return "obligations";
  const target = await env.FRESH_DB.prepare(`SELECT ${clean} AS ready,
    (SELECT COUNT(*) FROM users WHERE deleted_at IS NULL) AS users,
    (SELECT COUNT(*) FROM restaurants) AS businesses, (SELECT COUNT(*) FROM riders) AS riders,
    (SELECT COUNT(*) FROM menu_items) AS products`).bind(user.id,user.email).first<Record<string,number>>();
  if (!target?.ready || ["users","businesses","riders","products"].some(k => target[k] !== summary[k]) ||
      await env.FRESH_DB.prepare("PRAGMA foreign_key_check").first() ||
      !await setupMatches(env.DB,env.FRESH_DB,env.freshState === "prepared")) return "invalid";
  return testOnly ? "test" : "ready";
}

export async function activateFresh(env: Env, user: UserRow, now: number) {
  if (!env.FRESH_DB || (env.freshState !== "maintenance" &&
      !(env.freshState === "prepared" && env.ENVIRONMENT === "staging" && env.FRESH_TEST_DATA === "true"))) return false;
  // Candidate has no traffic during maintenance. Recheck zero state atomically with activation.
  const result = await env.FRESH_DB.prepare(`INSERT INTO audit_logs
    (id,actor_type,actor_id,action,entity_type,entity_id,metadata_json,created_at)
    SELECT ?,'admin',?,'full','report_reset',?,'{}',?
    WHERE ${clean} AND EXISTS(SELECT 1 FROM audit_logs WHERE id=? AND entity_type='fresh_candidate' AND entity_id=?)`)
    .bind(`full:${env.FRESH_START_ID}`,user.id,env.ENVIRONMENT,now,user.id,user.email,
      env.FRESH_START_ID,env.ENVIRONMENT).run();
  return result.meta.changes === 1;
}
