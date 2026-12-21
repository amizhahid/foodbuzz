import { Hono } from 'hono';
import type { Env } from '../env';
import { requireUser } from '../lib/auth';
import { pushInBackground, sendPushToUser } from '../lib/push';
import { randomId } from '../lib/crypto';
import { deliveryRate } from '../lib/loyalty';
import { isUniqueConstraintError, normalizeTrxId } from '../lib/paymentClaims';

type FundingEnv = { Bindings: Env; Variables: { actor: string } };
export const funding = new Hono<FundingEnv>();
export const fundingAdmin = new Hono<FundingEnv>();
for (const [router, role] of [[funding, 'customer'], [fundingAdmin, 'admin']] as const) {
  router.use('*', async (c, next) => {
    const user = await requireUser(c);
    if (!user) return c.json({ error: 'unauthorized' }, 401);
    if (user.role !== role) return c.json({ error: `${role}_only` }, 403);
    c.set('actor', user.id);
    await next();
  });
}

const fields = `f.id, f.method, f.amount_poisha AS amountPoisha, f.status, f.reference, f.created_at AS createdAt, f.rejection_reason AS reason`;
funding.get('/', async c => {
  const offset = Number(c.req.query('offset') ?? 0);
  if (!Number.isSafeInteger(offset) || offset < 0) return c.json({ error: 'invalid_offset' }, 400);
  const rows = await c.env.DB.prepare(`SELECT ${fields} FROM wallet_funding f WHERE user_id=? ORDER BY created_at DESC,id DESC LIMIT 30 OFFSET ?`)
    .bind(c.get('actor'),offset).all();
  return c.json({ requests: rows.results, bkash: c.env.BKASH_BUSINESS_NUMBER || null, nagad: c.env.NAGAD_BUSINESS_NUMBER || null });
});

funding.post('/', async c => {
  const body = await c.req.json().catch(() => null);
  const { method, amountPoisha, idempotencyKey: key } = body ?? {};
  const user = c.get('actor');
  const db = c.env.DB;
  if (!['bkash','nagad','office'].includes(method) || !Number.isSafeInteger(amountPoisha) || amountPoisha < 100 || amountPoisha > 5000000 ||
      typeof key !== 'string' || !/^[a-zA-Z0-9_-]{8,100}$/.test(key)) return c.json({ error: 'invalid_funding_request' }, 400);
  const reference = method === 'office' ? null : normalizeTrxId(body.trxId);
  const sender = method === 'office' ? null : typeof body.sender === 'string' ? body.sender.trim() : '';
  if (method !== 'office') {
    if (!(method === 'bkash' ? c.env.BKASH_BUSINESS_NUMBER : c.env.NAGAD_BUSINESS_NUMBER)?.trim()) return c.json({ error: 'payment_unavailable' }, 409);
    if (!/^[A-Z0-9]{6,20}$/.test(reference!) || !/^01[3-9]\d{8}$/.test(sender!)) return c.json({ error: 'invalid_payment_details' }, 400);
  }
  const id = randomId();
  try {
    const result = await db.prepare(`INSERT INTO wallet_funding(id,user_id,method,amount_poisha,reference,sender,request_key,created_at)
      SELECT ?,?,?,?,?,?,?,? WHERE (SELECT count(*) FROM wallet_funding WHERE user_id=? AND status='pending') < 5
      AND NOT EXISTS (SELECT 1 FROM wallet_funding WHERE method=? AND reference=? AND status='approved')
      AND NOT EXISTS (SELECT 1 FROM payment_claims WHERE method=? AND upper(trim(trx_id))=?)
      ON CONFLICT DO NOTHING`).bind(id,user,method,amountPoisha,reference,sender,key,Date.now(),user,method,reference,method,reference).run();
    if (result.meta.changes) return c.json({ id, status: 'pending' }, 201);
  } catch (e) {
    if (!isUniqueConstraintError(e)) throw e;
  }
  const prior = await db.prepare(`SELECT id,status FROM wallet_funding WHERE user_id=? AND request_key=? AND method=?
    AND amount_poisha=? AND reference IS ? AND sender IS ?`).bind(user,key,method,amountPoisha,reference,sender).first();
  return prior ? c.json(prior) : c.json({ error: 'funding_conflict' }, 409);
});

async function adminRates(db: D1Database) {
  const rate = await deliveryRate(db);
  if (rate.proPointsPer100 != null && rate.plusPointsPer100 != null) return { ...rate, tierRatesSet: true };
  const plans = await db.prepare("SELECT id, earn_multiplier_x100 AS mult FROM subscription_plans WHERE id IN ('plan-pro','plan-plus')")
    .all<{id:string;mult:number}>();
  const legacy = (id:string) => Math.floor(rate.pointsPer100 * (plans.results.find(p=>p.id===id)?.mult ?? 100) / 100);
  return { ...rate, tierRatesSet: false, proPointsPer100: rate.proPointsPer100 ?? legacy('plan-pro'),
    plusPointsPer100: rate.plusPointsPer100 ?? legacy('plan-plus') };
}

fundingAdmin.get('/rate', async c => c.json(await adminRates(c.env.DB)));
fundingAdmin.get('/', async c => {
  const pending = await c.env.DB.prepare(`SELECT ${fields}, f.sender, u.email FROM wallet_funding f JOIN users u ON u.id=f.user_id
    WHERE f.status='pending' ORDER BY f.created_at LIMIT 100`).all();
  return c.json({ ...await adminRates(c.env.DB), requests: pending.results });
});

fundingAdmin.post('/rate', async c => {
  const { version, pointsPer100, proPointsPer100, plusPointsPer100 } = await c.req.json().catch(() => null) ?? {};
  const valid = (n:number) => Number.isSafeInteger(n) && n >= 0 && n <= 1000;
  const legacy = proPointsPer100 === undefined && plusPointsPer100 === undefined;
  if (!Number.isSafeInteger(version) || version < 0 || !valid(pointsPer100) ||
      (!legacy && (!valid(proPointsPer100) || !valid(plusPointsPer100))))
    return c.json({ error: 'invalid_reward_rate' }, 400);
  // A base-only save from an older client must not erase the two member rates.
  const result = await c.env.DB.prepare(`INSERT INTO delivery_reward_rates(version,points_per_100,pro_points_per_100,plus_points_per_100,admin_id,created_at)
    SELECT ?,?,coalesce(?,(SELECT pro_points_per_100 FROM delivery_reward_rates WHERE version=?)),
      coalesce(?,(SELECT plus_points_per_100 FROM delivery_reward_rates WHERE version=?)),?,?
    WHERE (SELECT coalesce(max(version),0) FROM delivery_reward_rates)=?`)
    .bind(version+1,pointsPer100,proPointsPer100 ?? null,version,plusPointsPer100 ?? null,version,c.get('actor'),Date.now(),version).run();
  return result.meta.changes ? c.json(await adminRates(c.env.DB)) : c.json({ error: 'rate_changed' }, 409);
});

fundingAdmin.post('/:id/review', async c => {
  const body = await c.req.json().catch(() => null);
  const status = body?.status;
  if (!['approved','rejected'].includes(status)) return c.json({ error: 'invalid_decision' }, 400);
  const reason = status === 'rejected' && typeof body.reason === 'string' ? body.reason.trim() : null;
  if (status === 'rejected' && (!reason || reason.length > 300)) return c.json({ error: 'reason_required' }, 400);
  const id = c.req.param('id');
  const db = c.env.DB;
  const row = await db.prepare('SELECT method,user_id FROM wallet_funding WHERE id=?').bind(id).first<{method:string;user_id:string}>();
  if (!row) return c.json({ error: 'not_found' }, 404);
  const receipt = normalizeTrxId(body.receipt);
  if (status === 'approved' && row.method === 'office' && !/^[A-Z0-9-]{4,40}$/.test(receipt)) return c.json({ error: 'receipt_required' }, 400);
  try {
    const result = await db.prepare(`UPDATE wallet_funding SET status=?,admin_id=?,reviewed_at=?,rejection_reason=?,
      reference=CASE WHEN method='office' AND ?='approved' THEN ? ELSE reference END
      WHERE id=? AND status='pending' AND (?='rejected' OR EXISTS (SELECT 1 FROM users WHERE id=? AND is_active=1 AND role='customer'))`)
      .bind(status,c.get('actor'),Date.now(),reason,status,receipt,id,status,row.user_id).run();
    if (result.meta.changes) {
      pushInBackground(c,sendPushToUser(db,c.env,row.user_id,"Wallet update",
        status === 'approved' ? "Your wallet has been credited." : "Request rejected. Open your wallet for details.",
        { type: `funding_${status}` }));
      return c.json({ id, status });
    }
  } catch (e) {
    if (!isUniqueConstraintError(e) && !String(e).includes('funding_conflict')) throw e;
  }
  return c.json({ error: 'funding_conflict' }, 409);
});
