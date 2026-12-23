import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";
import { normalizeTrxId, isUniqueConstraintError } from "../lib/paymentClaims";
import { pushInBackground, sendPushToAdmins, sendPushToUser } from "../lib/push";

type WalletEnv = { Bindings: Env; Variables: { actor: string; store: string } };
export const partnerWallet = new Hono<WalletEnv>();
export const adminPartnerWallet = new Hono<WalletEnv>();

for (const router of [partnerWallet, adminPartnerWallet]) {
  router.use("*", async (c, next) => {
    const user = await requireUser(c);
    if (!user) return c.json({ error: "unauthorized" }, 401);
    c.set("actor", user.id);
    if (router === adminPartnerWallet) {
      if (user.role !== "admin") return c.json({ error: "admin_only" }, 403);
    } else {
      const store = await c.env.DB.prepare("SELECT id FROM restaurants WHERE owner_user_id=? ORDER BY created_at LIMIT 1")
        .bind(user.id).first<{id:string}>();
      if (!store) return c.json({ error: "not_a_partner" }, 403);
      c.set("store", store.id);
    }
    await next();
  });
}

const fields = `p.id,p.restaurant_id AS storeId,p.kind,p.method,p.amount,p.account,p.reference,
  p.status,p.reason,p.created_at AS createdAt,p.due_at AS dueAt,p.reviewed_at AS reviewedAt`;
const visible = `FROM partner_balances b JOIN restaurants r ON r.id=b.id
  LEFT JOIN users u ON u.id=r.owner_user_id WHERE u.deleted_at IS NULL`;

async function statement(db: D1Database, store: string, owner: string | null, page:number) {
  const [account, requests, entries] = await db.batch([
    db.prepare(`SELECT b.* ${visible} AND b.id=? AND (? IS NULL OR r.owner_user_id=?)`).bind(store,owner,owner),
    db.prepare(`SELECT ${fields} FROM partner_requests p WHERE restaurant_id=? AND (? IS NULL OR owner=?)
      ORDER BY status='pending' DESC,created_at DESC,id LIMIT 101 OFFSET ?`).bind(store,owner,owner,page*100),
    db.prepare(`SELECT order_id AS entryId,code AS reference,created_at AS createdAt,'sale' AS kind,subtotal,commission,discount,delivery,collected,
        subtotal-commission-discount+delivery-collected AS change FROM partner_sales WHERE restaurant_id=?
      UNION ALL SELECT id,reference,reviewed_at,kind,0,0,0,0,0,CASE WHEN kind='payment' THEN amount ELSE -amount END
        FROM partner_requests WHERE restaurant_id=? AND status='approved'
      ORDER BY createdAt DESC,kind,entryId LIMIT 101 OFFSET ?`).bind(store,store,page*100),
  ]);
  return account.results[0] ? { account:account.results[0], page, more:requests.results.length>100 || entries.results.length>100,
    requests:requests.results.slice(0,100), entries:entries.results.slice(0,100) } : null;
}

partnerWallet.get("/", async c => {
  const page=Number(c.req.query("page")??0);
  if(!Number.isSafeInteger(page)||page<0||page>10000) return c.json({error:"invalid_page"},400);
  const result = await statement(c.env.DB,c.get("store"),c.get("actor"),page);
  if (!result) return c.json({error:"not_a_partner"},403);
  return c.json({ ...result, bkash:c.env.BKASH_BUSINESS_NUMBER?.trim() || null, nagad:c.env.NAGAD_BUSINESS_NUMBER?.trim() || null });
});
adminPartnerWallet.get("/", async c => {
  const [accounts,queue] = await c.env.DB.batch([
    c.env.DB.prepare(`SELECT b.* ${visible} ORDER BY b.name,b.id`),
    c.env.DB.prepare(`SELECT ${fields},r.name,p.owner=? AS selfReview,
      CASE WHEN p.owner!=? AND u.is_active=1 AND r.owner_user_id=p.owner AND
        (CASE p.kind WHEN 'withdrawal' THEN b.balance ELSE -b.balance END)>=p.amount THEN 1 ELSE 0 END AS eligible
      FROM partner_requests p JOIN restaurants r ON r.id=p.restaurant_id
      JOIN partner_balances b ON b.id=p.restaurant_id
      JOIN users u ON u.id=p.owner WHERE p.status='pending' AND u.deleted_at IS NULL
      ORDER BY selfReview,p.due_at,p.created_at LIMIT 100`).bind(c.get("actor"),c.get("actor")),
  ]);
  return c.json({ accounts:accounts.results, requests:queue.results });
});
adminPartnerWallet.get("/:id", async c => {
  const page=Number(c.req.query("page")??0);
  if(!Number.isSafeInteger(page)||page<0||page>10000) return c.json({error:"invalid_page"},400);
  const result = await statement(c.env.DB,c.req.param("id"),null,page);
  return result ? c.json(result) : c.json({error:"business_not_found"},404);
});

// The next Monday 00:00 in Bangladesh is the scheduled review date.
function nextSettlement(now:number) {
  const day = 86400000, offset = 21600000;
  const today = Math.floor((now+offset)/day);
  return (today + 7 - (today+3)%7)*day-offset;
}

partnerWallet.post("/requests", async c => {
  const body = await c.req.json().catch(()=>null);
  const { kind, method, amount, requestKey } = body ?? {};
  const withdrawal = kind === "withdrawal";
  const mobile = method==="bkash" || method==="nagad";
  const account = typeof body?.account==="string" ? body.account.trim() : "";
  const ref = withdrawal || method==="cash" ? null : normalizeTrxId(body?.reference);
  if ((!withdrawal && kind!=="payment") || !["cash","bkash","nagad","bank"].includes(method)
    || !Number.isSafeInteger(amount) || amount<(withdrawal?50000:1) || amount>100000000
    || typeof requestKey!=="string" || !/^[a-zA-Z0-9_-]{8,80}$/.test(requestKey)
    || (mobile && !/^01[3-9]\d{8}$/.test(account))
    || (method==="bank" && (account.length<5 || account.length>120))
    || (ref!==null && !/^[A-Z0-9][A-Z0-9/-]{5,63}$/.test(ref)))
    return c.json({error:"invalid_request"},400);
  if (!withdrawal && mobile) {
    const destination = (method==="bkash"?c.env.BKASH_BUSINESS_NUMBER:c.env.NAGAD_BUSINESS_NUMBER)?.trim();
    if (!destination || body.destination!==destination) return c.json({error:"payment_unavailable"},409);
  }
  const db=c.env.DB, id=randomId(), now=Date.now(), store=c.get("store"), owner=c.get("actor");
  const details = method==="cash" ? "" : mobile && !withdrawal ? `${account} → ${body.destination}` : account;
  // Reserve available credit or unreported debt atomically. Pending requests
  // never reduce verified debt or unlock ordering.
  await db.prepare(`INSERT INTO partner_requests(id,restaurant_id,owner,request_key,kind,method,amount,account,reference,created_at,due_at)
    SELECT ?,b.id,?,?,?,?,?,?,?,?,? ${visible} AND b.id=? AND r.owner_user_id=?
    AND ${withdrawal?"balance-reserved":"-balance-pending"}>=?
    AND (SELECT COUNT(*) FROM partner_requests WHERE restaurant_id=b.id AND status='pending')<5
    AND NOT EXISTS(SELECT 1 FROM partner_requests WHERE status='approved' AND method=? AND reference=?)
    ON CONFLICT DO NOTHING`).bind(id,owner,requestKey,kind,method,amount,details,ref,now,
      withdrawal?nextSettlement(now):now,store,owner,amount,method,ref).run();
  const saved=await db.prepare(`SELECT id,status FROM partner_requests WHERE restaurant_id=? AND owner=? AND request_key=?
    AND kind=? AND method=? AND amount=? AND account=? AND (reference IS ? OR ? IS NULL)`)
    .bind(store,owner,requestKey,kind,method,amount,details,ref,ref).first();
  if (saved && saved.id===id) {
    const who=await db.prepare("SELECT name FROM restaurants WHERE id=?").bind(store).first<{name:string}>();
    pushInBackground(c,sendPushToAdmins(db,c.env,
      withdrawal?"Withdrawal awaiting review":"Partner payment awaiting verification",
      `${who?.name ?? "A partner"} · ${kind} ৳${amount/100} via ${method}. Review it in the partner wallet.`,
      {type:"partner_wallet",workspace:"admin"}));
  }
  return saved ? c.json(saved,saved.id===id?201:200) : c.json({error:"balance_or_reference_conflict"},409);
});

adminPartnerWallet.post("/:id/limit",async c=>{
  const {cap,previous,commissionPercent,previousRate}=await c.req.json().catch(()=>null) ?? {};
  if (!Number.isSafeInteger(cap) || cap<0 || cap>100000000 || !Number.isSafeInteger(previous)
    || !Number.isFinite(commissionPercent) || commissionPercent<0 || commissionPercent>50 || !Number.isFinite(previousRate))
    return c.json({error:"invalid_limit"},400);
  const result=await c.env.DB.prepare(`UPDATE restaurants SET partner_limit=?,commission_percent=?,updated_at=? WHERE id=? AND partner_limit=? AND commission_percent=?
    AND NOT EXISTS(SELECT 1 FROM users WHERE id=restaurants.owner_user_id AND deleted_at IS NOT NULL)`)
    .bind(cap,commissionPercent,Date.now(),c.req.param("id"),previous,previousRate).run();
  return result.meta.changes ? c.json({cap}) : c.json({error:"refresh_required"},409);
});

adminPartnerWallet.post("/requests/:id/review",async c=>{
  const {status,reference,reason}=await c.req.json().catch(()=>null) ?? {};
  const approved=status==="approved";
  const ref=approved?normalizeTrxId(reference):null;
  const note=!approved && typeof reason==="string"?reason.trim().slice(0,200):null;
  if (approved ? !/^[A-Z0-9][A-Z0-9/-]{2,63}$/.test(ref!) : status!=="rejected" || !note)
    return c.json({error:"evidence_required"},400);
  const db=c.env.DB,id=c.req.param("id"),admin=c.get("actor");
  let changed=false;
  try {
    const result=await db.prepare(`UPDATE partner_requests SET status=?,admin=?,reviewed_at=?,reason=?,reference=COALESCE(?,reference)
      WHERE id=? AND status='pending' AND owner!=?
      AND (?='rejected' OR ((reference IS NULL OR reference=?) AND EXISTS (
        SELECT 1 FROM restaurants r JOIN users u ON u.id=r.owner_user_id WHERE r.id=partner_requests.restaurant_id
          AND r.owner_user_id=partner_requests.owner AND u.deleted_at IS NULL AND u.is_active=1)
        AND EXISTS (SELECT 1 FROM partner_balances b WHERE b.id=partner_requests.restaurant_id
          AND CASE partner_requests.kind WHEN 'withdrawal' THEN b.balance ELSE -b.balance END >= partner_requests.amount)))`)
      .bind(status,admin,Date.now(),note,ref,id,admin,status,ref).run();
    changed=!!result.meta.changes;
  } catch (err) {
    if (isUniqueConstraintError(err) || String(err).includes("partner_conflict")) return c.json({error:"reference_conflict"},409);
    throw err;
  }
  const saved=await db.prepare(`SELECT owner,kind FROM partner_requests WHERE id=? AND status=? AND admin=?
    AND reason IS ? AND (? IS NULL OR reference=?)`).bind(id,status,admin,note,ref,ref).first<{owner:string;kind:string}>();
  if (!saved) {
    const pending = await db.prepare(`SELECT owner,reference FROM partner_requests WHERE id=? AND status='pending'`)
      .bind(id).first<{owner:string;reference:string|null}>();
    if (pending?.owner === admin) return c.json({error:"self_review_forbidden"},403);
    if (approved && pending?.reference && pending.reference !== ref) return c.json({error:"reference_mismatch"},409);
    return c.json({error:"review_conflict"},409);
  }
  if (changed) pushInBackground(c,sendPushToUser(db,c.env,saved.owner,`Partner ${saved.kind} ${status}`,
    note ?? "Your partner wallet statement has been updated.",{type:"partner_wallet",workspace:"partner"}));
  return c.json({id,status});
});
