import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";
import { normalizeTrxId } from "../lib/paymentClaims";
import { pushInBackground, sendPushToAdmins, sendPushToUser } from "../lib/push";

type Context = { Bindings: Env; Variables: { actor: string; rider: string } };
export const riderSettlement = new Hono<Context>();
export const adminSettlement = new Hono<Context>();
adminSettlement.use("*", async (c, next) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  if (user.role !== "admin") return c.json({ error: "admin_only" }, 403);
  c.set("actor", user.id);
  await next();
});
riderSettlement.use("*", async (c, next) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rider = await c.env.DB.prepare("SELECT id FROM riders WHERE user_id=? AND is_active=1 AND is_verified=1")
    .bind(user.id).first<{id:string}>();
  if (!rider) return c.json({ error: "verified_rider_required" }, 403);
  c.set("rider", rider.id);
  await next();
});

const transferFields = `t.id,t.method,t.reference,t.amount AS amountPoisha,t.created_at AS createdAt,
  t.status,t.reason,t.reviewed_at AS reviewedAt`;

async function statement(db: D1Database, id: string) {
  const [account, transfers, entries] = await db.batch([
    db.prepare(`SELECT id,name,collected AS collectedPoisha,earned AS earnedPoisha,deposited AS depositedPoisha,
      paid AS paidPoisha,balance AS balancePoisha,cap AS limitPoisha FROM rider_net WHERE id=?`).bind(id),
    db.prepare(`SELECT ${transferFields} FROM rider_transfers t WHERE rider_id=?
      ORDER BY status='pending' DESC,created_at DESC LIMIT 50`).bind(id),
    db.prepare(`SELECT 'cod' AS kind,order_code AS reference,total_poisha AS amountPoisha,COALESCE(delivered_at,updated_at) AS createdAt
      FROM orders WHERE rider_id=? AND parent_order_id IS NULL AND status='delivered' AND COALESCE(tender_type,payment_method)='cod'
      UNION ALL SELECT 'cod',order_code,total_poisha,COALESCE(delivered_at,updated_at) FROM parent_orders
        WHERE rider_id=? AND status='delivered' AND COALESCE(tender_type,payment_method)='cod'
      UNION ALL SELECT 'fee',code,-amount,created_at FROM rider_fee_credits WHERE rider_id=?
      UNION ALL SELECT 'deposit',receipt,-amount_poisha,created_at FROM rider_cod_deposits WHERE rider_id=?
      UNION ALL SELECT 'payout',trx_id,amount_poisha,created_at FROM rider_payouts WHERE rider_id=? AND status='paid' AND settlement_admin IS NOT NULL
      ORDER BY createdAt DESC,kind,reference LIMIT 100`).bind(id,id,id,id,id),
  ]);
  return account.results[0] ? { ...account.results[0], transfers: transfers.results, entries: entries.results } : null;
}

riderSettlement.get("/", async c => {
  const data = await statement(c.env.DB,c.get("rider"));
  if (!data) return c.json({error:"rider_not_found"},404);
  return c.json({ ...data, bkash: c.env.BKASH_BUSINESS_NUMBER?.trim() || null, nagad: c.env.NAGAD_BUSINESS_NUMBER?.trim() || null });
});
adminSettlement.get("/riders/:id", async c => {
  const data = await statement(c.env.DB,c.req.param("id"));
  return data ? c.json(data) : c.json({error:"rider_not_found"},404);
});

riderSettlement.post("/transfers", async c => {
  const {method,amountPoisha: amount,sender,trxId,destination} = await c.req.json().catch(()=>null) ?? {};
  const ref = normalizeTrxId(trxId);
  if (!["bkash","nagad"].includes(method) || !Number.isSafeInteger(amount) || amount<100 || amount>5000000 ||
      typeof sender!=="string" || !/^01[3-9]\d{8}$/.test(sender) || !/^[A-Z0-9]{6,20}$/.test(ref))
    return c.json({error:"invalid_payment_details"},400);
  const number = (method==="bkash" ? c.env.BKASH_BUSINESS_NUMBER : c.env.NAGAD_BUSINESS_NUMBER)?.trim();
  if (!number || destination!==number) return c.json({error:"payment_unavailable"},409);
  const db=c.env.DB, rider=c.get("rider"), id=randomId();
  await db.prepare(`INSERT INTO rider_transfers(id,rider_id,method,amount,reference,sender,destination,created_at)
    SELECT ?,id,?,?,?,?,?,? FROM rider_net n WHERE id=?
    AND balance >= ? + (SELECT COALESCE(SUM(amount),0) FROM rider_transfers WHERE rider_id=n.id AND status='pending')
    AND (SELECT COUNT(*) FROM rider_transfers WHERE rider_id=n.id AND status='pending')<5
    AND NOT EXISTS(SELECT 1 FROM rider_cod_deposits WHERE receipt=?)
    AND NOT EXISTS(SELECT 1 FROM payment_claims WHERE method=? AND upper(trim(trx_id))=?)
    AND NOT EXISTS(SELECT 1 FROM wallet_funding WHERE method=? AND reference=? AND status!='rejected')
    ON CONFLICT DO NOTHING`).bind(id,method,amount,ref,sender,number,Date.now(),rider,amount,ref,method,ref,method,ref).run();
  const saved=await db.prepare(`SELECT id,status FROM rider_transfers WHERE rider_id=? AND method=? AND reference=?
    AND sender=? AND amount=? AND destination=?`).bind(rider,method,ref,sender,amount,number).first();
  if (saved && saved.id===id) {
    const who=await db.prepare("SELECT name FROM rider_net WHERE id=?").bind(rider).first<{name:string}>();
    pushInBackground(c,sendPushToAdmins(db,c.env,"Deposit awaiting verification",
      `${who?.name ?? "A rider"} submitted ${method} ${ref} · ৳${amount/100}. Verify the receipt in Rider settlements.`,
      {type:"rider_settlement",workspace:"admin"}));
  }
  return saved ? c.json(saved,saved.id===id?201:200) : c.json({error:"transfer_conflict"},409);
});

adminSettlement.get("/", async c => {
  const db=c.env.DB;
  const policy=await db.prepare("SELECT version,limit_poisha AS limitPoisha FROM rider_cash_policy ORDER BY version DESC LIMIT 1").first();
  const rows=await db.prepare(`SELECT ${transferFields},t.sender,t.destination,t.rider_id AS riderId,n.name
    FROM rider_transfers t JOIN rider_net n ON n.id=t.rider_id WHERE t.status='pending' ORDER BY t.created_at LIMIT 100`).all();
  // Keep the all-time account picker independent of period-based Growth reports.
  const accounts = c.req.query("accounts")==="1" ? (await db.prepare(`
    SELECT id,name,deposited AS codDepositedPoisha,MAX(0,balance) AS codOutstandingPoisha,
      MAX(0,-balance) AS riderCreditPoisha FROM rider_net ORDER BY ABS(balance) DESC,name,id
  `).all()).results : undefined;
  return c.json({ ...(policy ?? {version:0, limitPoisha:0}), pending:rows.results, accounts });
});
adminSettlement.post("/limit", async c => {
  const {version,limitPoisha} = await c.req.json().catch(()=>null) ?? {};
  if (!Number.isSafeInteger(version) || version<0 || !Number.isSafeInteger(limitPoisha) || limitPoisha<0 || limitPoisha>100000000)
    return c.json({error:"invalid_limit"},400);
  const result=await c.env.DB.prepare(`INSERT INTO rider_cash_policy SELECT ?,?,?,?
    WHERE COALESCE((SELECT MAX(version) FROM rider_cash_policy),0)=?`)
    .bind(version+1,limitPoisha,c.get("actor"),Date.now(),version).run();
  return result.meta.changes ? c.json({version:version+1,limitPoisha}) : c.json({error:"refresh_policy"},409);
});
adminSettlement.post("/transfers/:id", async c => {
  const {status,reason,verifiedReference} = await c.req.json().catch(()=>null) ?? {};
  const approved=status==="approved";
  if (approved ? !verifiedReference : status!=="rejected" || typeof reason!=="string" || !reason.trim())
    return c.json({error:"verification_required"},400);
  const note=approved?null:reason.trim().slice(0,200), ref=approved?normalizeTrxId(verifiedReference):null;
  const db=c.env.DB, id=c.req.param("id"), actor=c.get("actor");
  // The transfer was bounded at submission. A later prepaid delivery can turn
  // verified cash into a rider credit; never discard money actually received.
  const update=await db.prepare(`UPDATE rider_transfers SET status=?,admin_id=?,reviewed_at=?,reason=?
    WHERE id=? AND status='pending' AND rider_id IN (SELECT id FROM rider_net)
    AND (?='rejected' OR (reference=?
      AND NOT EXISTS(SELECT 1 FROM payment_claims p WHERE p.method=rider_transfers.method AND upper(trim(p.trx_id))=rider_transfers.reference)
      AND NOT EXISTS(SELECT 1 FROM wallet_funding f WHERE f.method=rider_transfers.method AND f.reference=rider_transfers.reference AND f.status!='rejected')
      AND NOT EXISTS(SELECT 1 FROM partner_requests p WHERE p.method=rider_transfers.method AND p.reference=rider_transfers.reference AND p.status='approved')
      AND NOT EXISTS(SELECT 1 FROM rider_cod_deposits WHERE receipt=rider_transfers.reference)))`)
    .bind(status,actor,Date.now(),note,id,status,ref).run();
  const saved=await db.prepare(`SELECT r.user_id FROM rider_transfers t JOIN riders r ON r.id=t.rider_id
    WHERE t.id=? AND t.status=? AND t.admin_id=? AND t.reason IS ? AND (? IS NULL OR t.reference=?)`)
    .bind(id,status,actor,note,ref,ref).first<{user_id:string}>();
  if (!saved) return c.json({error:"review_conflict"},409);
  if (update.meta.changes) pushInBackground(c,sendPushToUser(db,c.env,saved.user_id,`Deposit ${status}`,
    note ?? "Your rider statement has been updated.",{type:"rider_settlement",workspace:"rider"}));
  return c.json({id,status});
});

adminSettlement.post("/riders/:id/payout", async c => {
  const body=await c.req.json().catch(()=>null);
  const receipt=typeof body?.receipt==="string"?body.receipt.trim().toUpperCase():"";
  const amount=body?.amountPoisha;
  if (!/^[A-Z0-9][A-Z0-9/-]{2,63}$/.test(receipt) || !Number.isSafeInteger(amount) || amount<=0 || amount>100000000)
    return c.json({error:"invalid_payout"},400);
  const db=c.env.DB, rider=c.req.param("id"), admin=c.get("actor");
  const now=Date.now();
  await db.prepare(`INSERT INTO rider_payouts(id,rider_id,period_start,period_end,amount_poisha,status,trx_id,created_at,settlement_admin)
    SELECT ?,id,?,?,?,'paid',?,?,? FROM rider_net WHERE id=? AND balance<=?
    ON CONFLICT DO NOTHING`).bind(randomId(),now,now,amount,receipt,now,admin,rider,-amount).run();
  const row=await db.prepare("SELECT trx_id AS receipt FROM rider_payouts WHERE trx_id=? AND amount_poisha=? AND rider_id=? AND settlement_admin=?")
    .bind(receipt,amount,rider,admin).first();
  return row ? c.json(row) : c.json({error:"payout_conflict"},409);
});

export async function remindRiders(env: Env, now: number) {
  const local = now+21600000, day=Math.floor(local/86400000);
  if (new Date(local).getUTCHours()<20 || Math.floor(now/60000)%5!==0) return;
  const rows=await env.DB.prepare(`SELECT r.id,r.user_id FROM riders r JOIN rider_net n ON r.id=n.id
    JOIN users u ON u.id=r.user_id WHERE u.is_active=1 AND r.is_active=1 AND r.is_verified=1
    AND n.balance>(SELECT COALESCE(SUM(amount),0) FROM rider_transfers WHERE rider_id=r.id AND status='pending')
    AND NOT EXISTS(SELECT 1 FROM rider_reminders WHERE rider_id=r.id AND day=?) ORDER BY r.id LIMIT 5`)
    .bind(day).all<{id:string;user_id:string}>();
  for (const r of rows.results) {
    const claim=await env.DB.prepare("INSERT OR IGNORE INTO rider_reminders VALUES(?,?)").bind(r.id,day).run();
    if (claim.meta.changes) await sendPushToUser(env.DB,env,r.user_id,"Daily COD settlement",
      "Check your net balance under Earnings and settle any unpaid cash.",{type:"rider_settlement",workspace:"rider"});
  }
}
