import wallet from '../src/routes/wallet';
import { remindRiders } from "../src/routes/riderSettlement";
import notices from '../src/routes/notices';
import { eligibleCoupons, validatePromoEligibility } from '../src/routes/cart';
import { computePromo } from '../src/lib/pricing';
import { loyaltyPointsForDelivery } from '../src/lib/loyalty';

import { describe, expect, it, onTestFinished, vi } from "vitest";
import type { DatabaseSync } from "node:sqlite";
import { createRequire } from "node:module";
import { readdirSync, readFileSync } from "node:fs";
import { dirname, join } from "node:path";
import { fileURLToPath } from "node:url";
import type { Env } from "../src/env";
import { signAccessToken } from "../src/lib/jwt";
import supportApp from "../src/routes/support";
import social from "../src/routes/social";
import cart from "../src/routes/cart";
import admin from "../src/routes/admin";
import orders from "../src/routes/orders";
import discovery from "../src/routes/discovery";
import worker from "../src/index";
import partnerApp from "../src/routes/partner";
import riderApp from "../src/routes/rider";
import { cancelActiveOffer, createNextOffer, getAssignmentView, getAssignmentConfig, kickPendingAssignmentsForRider } from "../src/lib/assignment";
import {
  DEFAULT_ORDER_ROUTING, getOrderRoutingConfig, processRestaurantEscalations,
  responseStatements, responseWindowStatements, awaitingRestaurant,
} from "../src/lib/orderRouting";

const { DatabaseSync: NodeSqliteDatabaseSync } = createRequire(import.meta.url)("node:sqlite") as {
  DatabaseSync: new (path: string) => DatabaseSync;
};
const MIGRATIONS_DIR = join(dirname(fileURLToPath(import.meta.url)), "..", "migrations");
const SECRET = "support-test-secret";
const NOW = Date.now();

function normalizeBind(value: unknown): unknown {
  if (value === undefined) return null;
  if (typeof value === "boolean") return value ? 1 : 0;
  return value;
}

class SqliteStatement {
  constructor(
    private readonly db: DatabaseSync,
    private readonly sql: string,
    private readonly binds: unknown[] = [],
  ) {}
  bind(...binds: unknown[]): SqliteStatement {
    return new SqliteStatement(this.db, this.sql, binds);
  }
  private params(): unknown[] {
    return this.binds.map(normalizeBind);
  }
  runSync(): { success: true; results?: unknown[]; meta: { changes: number; last_row_id: number } } {
    if (/^\s*SELECT\b/i.test(this.sql)) {
      return { success:true, results:this.db.prepare(this.sql).all(...this.params()), meta:{changes:0,last_row_id:0} };
    }
    const res = this.db.prepare(this.sql).run(...this.params());
    return { success: true, meta: { changes: Number(res.changes ?? 0), last_row_id: Number(res.lastInsertRowid ?? 0) } };
  }
  async first<T = Record<string, unknown>>(): Promise<T | null> {
    const row = this.db.prepare(this.sql).get(...this.params()) as Record<string, unknown> | undefined;
    return (row ?? null) as T | null;
  }
  async all<T = Record<string, unknown>>(): Promise<{ results: T[]; success: true; meta: { changes: number } }> {
    const rows = this.db.prepare(this.sql).all(...this.params()) as T[];
    return { results: rows, success: true, meta: { changes: 0 } };
  }
  async run(): Promise<{ success: true; meta: { changes: number; last_row_id: number } }> {
    return this.runSync();
  }
}

function openSqlite(through = 38): { raw: DatabaseSync; db: D1Database } {
  const raw = new NodeSqliteDatabaseSync(":memory:");
  raw.exec("PRAGMA foreign_keys = ON");
  for (const file of readdirSync(MIGRATIONS_DIR).filter((name) => name.endsWith(".sql")).sort()) {
    if (parseInt(file, 10) <= through) raw.exec(readFileSync(join(MIGRATIONS_DIR, file), "utf8"));
  }
  const db = {
    prepare(sql: string) {
      return new SqliteStatement(raw, sql);
    },
    async batch(statements: SqliteStatement[]) {
      raw.exec("BEGIN IMMEDIATE");
      try {
        const results = statements.map((s) => s.runSync());
        raw.exec("COMMIT");
        return results;
      } catch (error) {
        try { raw.exec("ROLLBACK"); } catch { /* preserve */ }
        throw error;
      }
    },
  } as unknown as D1Database;
  return { raw, db };
}

function envFor(db: D1Database): Env {
  return { DB: db, JWT_SECRET: SECRET, ENVIRONMENT: "local" } as unknown as Env;
}

async function authHeaders(userId = "cust-1", role = "customer"): Promise<Record<string, string>> {
  const token = await signAccessToken(SECRET, { sub: userId, email: `${userId}@example.test`, role });
  return { Authorization: `Bearer ${token}`, "Content-Type": "application/json" };
}

function seed(raw: DatabaseSync): void {
  const now = Date.now();
  raw.prepare(
    "INSERT INTO users (id,email,display_name,role,is_active,created_at,updated_at) VALUES ('cust-1','c@example.test','C', 'customer',1,?,?)",
  ).run(now, now);
  raw.prepare(
    "INSERT INTO users (id,email,display_name,role,is_active,created_at,updated_at) VALUES ('admin-1','a@example.test','A','admin',1,?,?)",
  ).run(now, now);
  raw.prepare(
    "INSERT INTO restaurants (id,owner_user_id,name,slug,created_at,updated_at) VALUES ('r1',NULL,'K','k',?,?)",
  ).run(now, now);
  raw.prepare(
    "INSERT INTO orders (id,order_code,user_id,restaurant_id,delivery_type,status,placed_at,updated_at) VALUES ('o1','FB-O1','cust-1','r1','platform','placed',?,?)",
  ).run(now, now);
}

// Dhaka noon, after the early-morning orders in the report fixtures.
function freezeReportClock(): void {
  const clock = vi.spyOn(Date, "now").mockReturnValue(Date.parse("2026-12-22T12:00:00+06:00"));
  onTestFinished(() => { clock.mockRestore(); });
}

describe("admin dashboard", () => {
  it("resets statistics only, with confirmation, access checks and replay protection", async () => {
    const {raw,db}=openSqlite(49);
    seed(raw);
    const env=envFor(db), headers=await authHeaders("admin-1","admin");
    const guest=await authHeaders();
    const read=async()=>await (await admin.request("/fresh-start",{headers},env)).json() as any;
    const save=(data:object,auth=headers)=>admin.request("/fresh-start",{
      headers:auth,method:"POST",body:JSON.stringify(data)},env);
    raw.exec("INSERT INTO support_tickets(id,created_at,updated_at) VALUES('open',1,1)");
    raw.exec("UPDATE orders SET placed_at=placed_at-1000");
    const request={...await read(),mode:"statistics",confirm:"RESET STATISTICS"};
    expect(request).toMatchObject({full:"unbound",summary:{orders:1,tickets:1,activeOrders:1}});
    expect((await admin.request("/fresh-start",{headers:guest},env)).status).toBe(403);
    expect((await save(request,guest)).status).toBe(403);
    expect((await save({...request,confirm:""})).status).toBe(422);
    expect((await save({...request,environment:"production"})).status).toBe(422);
    expect((await save({...request,now:0})).status).toBe(409);
    expect((await save({...request,mode:"full",confirm:"FULL FRESH START"})).status).toBe(409);
    const stats=async()=>await (await admin.request("/stats",{headers},env)).json();
    expect(await stats()).toMatchObject({launchAt:0,ordersToday:1});
    const saved=await (await save(request)).json() as any;
    expect(saved.launchAt).toBeGreaterThan(0);
    expect(await stats()).toMatchObject({launchAt:saved.launchAt,ordersToday:0,activeOrders:1});
    expect((await save(request)).status).toBe(409);
    expect((await read()).summary).toEqual(request.summary);
  });

  it("keeps test staging usable until explicit confirmation and rejects stale account copies", async () => {
    const source=openSqlite(49), next=openSqlite(49);
    seed(source.raw); seed(next.raw);
    next.raw.exec(`DELETE FROM partner_terms; DELETE FROM orders; UPDATE restaurants SET is_open=0;
      INSERT INTO audit_logs(id,action,entity_type,entity_id,created_at) VALUES('test','approve','fresh_candidate','staging',1)`);
    const env={...envFor(source.db),ENVIRONMENT:"staging",FRESH_TEST_DATA:"true",
      FRESH_DB:next.db,FRESH_START_ID:"test",FRESH_JWT_SECRET:"fresh-only"};
    const headers=await authHeaders("admin-1","admin");
    const call=(path:string,body?:object)=>worker.fetch(new Request("https://test/v1/admin/"+path,{
      headers,method:body?"POST":"GET",body:JSON.stringify(body)}),env);
    const preview=async()=>await (await call("fresh-start")).json() as any;
    const before=await preview();
    expect(before).toMatchObject({full:"test",summary:{orders:1,activeOrders:1}});
    expect((await call("fresh-start",{...before,mode:"full",confirm:""})).status).toBe(422);
    expect((await call("fresh-start",{...before,mode:"statistics",confirm:"RESET STATISTICS"})).status).toBe(200);
    expect(await (await call("stats")).json()).toMatchObject({activeOrders:1});
    expect((await call("fresh-start",{...before,mode:"full",confirm:"FULL FRESH START"})).status).toBe(409);
    source.raw.exec("UPDATE users SET password_hash='changed' WHERE id='cust-1'");
    expect((await preview()).full).toBe("invalid");
    expect(next.raw.prepare("SELECT 1 FROM audit_logs WHERE action='full'").get()).toBeUndefined();
    next.raw.exec("UPDATE audit_logs SET entity_id='production'");
    env.ENVIRONMENT="production";
    expect((await call("stats")).status).toBe(503);
    expect((await preview()).full).toBe("obligations");
  });

  it("activates a verified fresh database once, retaining the original and rejecting outstanding obligations", async () => {
    const source=openSqlite(49), next=openSqlite(49);
    seed(source.raw); seed(next.raw);
    source.raw.exec("INSERT INTO support_tickets(id,created_at,updated_at) VALUES('open',1,1)");
    next.raw.exec(`DELETE FROM partner_terms; DELETE FROM orders; UPDATE restaurants SET is_open=0;
      INSERT INTO audit_logs(id,action,entity_type,entity_id,created_at) VALUES('test','approve','fresh_candidate','local',1)`);
    const env={...envFor(source.db),FRESH_DB:next.db,FRESH_START_ID:"test",FRESH_JWT_SECRET:"next-secret"};
    const headers=await authHeaders("admin-1","admin");
    const call=async(path:string,data?:object,auth=headers)=>worker.fetch(new Request("https://test/v1/admin/"+path,{
      headers:auth,method:data?"POST":"GET",body:JSON.stringify(data)}),env);
    const review=async()=>({...await (await call("fresh-start")).json() as any,mode:"full",confirm:"FULL FRESH START"});
    expect((await call("stats")).status).toBe(503);
    const blocked=await review();
    expect(blocked.full).toBe("obligations");
    expect((await call("fresh-start",blocked)).status).toBe(409);
    source.raw.exec("UPDATE orders SET status='cancelled'; UPDATE support_tickets SET status='closed'");
    next.raw.exec("UPDATE users SET role='admin' WHERE id='cust-1'");
    expect((await review()).full).toBe("invalid");
    next.raw.exec("UPDATE users SET role='customer' WHERE id='cust-1'");
    const request=await review();
    expect(request.full).toBe("ready");
    next.raw.exec("INSERT INTO support_tickets(id,created_at,updated_at) VALUES('unexpected',1,1)");
    expect((await call("fresh-start",request)).status).toBe(409);
    next.raw.exec("DELETE FROM support_tickets");
    expect((await call("fresh-start",request)).status).toBe(200);
    expect((await call("fresh-start",request)).status).toBe(401);
    const token=await signAccessToken(env.FRESH_JWT_SECRET,{sub:"admin-1",email:"a@example.test",role:"admin"});
    const result=await call("fresh-start",undefined,{Authorization:`Bearer ${token}`});
    expect(await result.json()).toMatchObject({full:"completed",summary:{orders:0,tickets:0,users:2,businesses:1}});
    expect(source.raw.prepare("SELECT id FROM orders").get()).toMatchObject({id:"o1"});
    expect(source.raw.prepare("SELECT id FROM support_tickets").get()).toMatchObject({id:"open"});
  });
  it("keeps deleted accounts out of wallet lookup, adjustment and search", async () => {
    const {raw,db}=openSqlite(42);seed(raw);
    const env=envFor(db),headers=await authHeaders("admin-1","admin");
    const search=()=>admin.request("/users?q=c@example.test",{headers},env);
    expect(await (await search()).json()).toMatchObject({items:[{id:"cust-1"}]});
    raw.exec("UPDATE users SET deleted_at=1 WHERE id='cust-1'");
    expect(await (await search()).json()).toMatchObject({items:[]});
    expect((await admin.request("/wallet/cust-1",{headers},env)).status).toBe(404);
    expect((await admin.request("/wallet/cust-1/adjustments",{headers,method:"POST",body:"{}"},env)).status).toBe(404);
  });
  it("previews public items without an account and attributes only a verified guest checkout", async () => {
    freezeReportClock();
    const {raw,db}=openSqlite(49); seed(raw);
    const env=envFor(db), now=Date.now(), id=crypto.randomUUID();
    raw.exec(`UPDATE restaurants SET is_open=1 WHERE id='r1';
      INSERT INTO categories(id,restaurant_id,name,sort_order) VALUES('c','r1','Food',0);
      INSERT INTO menu_items(id,restaurant_id,category_id,name,price_poisha,created_at,updated_at)
        VALUES('m','r1','c','Rice',4200,1,1)`);
    const post=(path:string,body:object,headers={})=>cart.request(path,{method:"POST",headers,body:JSON.stringify(body)},env);
    const line={menuItemId:"m",qty:2,optionIds:[],unitPricePoisha:1};
    expect(await (await post("/guest-item",line)).json()).toMatchObject({unitPricePoisha:4200,restaurantId:"r1"});
    expect((await post("/items",line)).status).toBe(401);
    expect((await orders.request("/",{method:"POST",body:"{}"},env)).status).toBe(401);
    expect(raw.prepare("SELECT COUNT(*) AS n FROM carts").get()).toMatchObject({n:0});
    raw.exec("UPDATE menu_items SET is_hidden=1 WHERE id='m'");
    expect((await post("/guest-item",line)).status).toBe(404);
    const customer = await authHeaders();
    expect((await post("/items",line,customer)).status).toBe(404);
    raw.exec("UPDATE menu_items SET is_hidden=0 WHERE id='m'");
    expect((await post("/items",{...line,qty:1},customer)).status).toBe(200);
    raw.exec("UPDATE menu_items SET price_poisha=4500 WHERE id='m'");
    const mergeHeaders = new Headers(customer);
    mergeHeaders.set("Idempotency-Key",`guest:${id}`);
    for (let attempt=0;attempt<2;attempt++) {
      const merged = await post("/items",line,mergeHeaders);
      expect(await merged.json()).toMatchObject({itemCount:3,subtotalPoisha:13500});
    }
    for (const stage of [1,2,3,2]) expect((await post("/guest-visit",{id,stage})).status).toBe(200);
    expect((await post("/guest-visit",{id,stage:4})).status).toBe(401);
    expect((await post("/guest-visit",{id,stage:4},await authHeaders())).status).toBe(200);
    raw.exec(`INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,total_poisha,payment_status,status,placed_at,created_at,updated_at)
      VALUES('pg','PG','cust-1','town','cod',10000,'unpaid','placed',${now},${now},${now});
      UPDATE parent_orders SET status='delivered' WHERE id='pg'`);
    const res=await admin.request("/growth?days=1",{headers:await authHeaders("admin-1","admin")},env);
    expect(await res.json()).toMatchObject({guestFunnel:{visits:1,carts:1,checkoutStarts:1,signedIn:1,placed:1,delivered:1}});
  });
  it("growth analytics: revenue quality, business/rider boards, funnel and liabilities", async () => {
    freezeReportClock();
    const {raw,db}=openSqlite(49);seed(raw);
    const env=envFor(db),headers=await authHeaders("admin-1","admin");
    const DAY=86400000, today=Math.floor((Date.now()+21600000)/DAY)*DAY-21600000, yesterday=today-DAY;
    expect((await admin.request("/growth?days=1",{headers:await authHeaders()},env)).status).toBe(403);
    expect((await admin.request("/growth?days=5",{headers},env)).status).toBe(400);
    raw.prepare("INSERT INTO users (id,email,display_name,role,is_active,created_at,updated_at) VALUES ('driver','d@example.test','Driver','rider',1,1,1)").run();
    raw.exec(`UPDATE restaurants SET commission_percent=10, rating_avg=4.5, rating_count=12 WHERE id='r1';
      INSERT INTO riders(id,user_id,is_verified,is_online,created_at,updated_at) VALUES('rd','driver',1,1,1,1);
      UPDATE riders SET last_seen_at=${today} WHERE id='rd';
      INSERT INTO categories(id,restaurant_id,name,sort_order) VALUES('cat1','r1','Biryani',0);
      INSERT INTO menu_items(id,restaurant_id,category_id,name,price_poisha,created_at,updated_at) VALUES('m1','r1','cat1','Chicken Biryani',35000,1,1);
      INSERT INTO promos(id,code,type,value,max_discount_poisha,min_order_poisha,usage_limit,used_count,is_active,created_at) VALUES('pr1','GROWTH10','percent',10,5000,0,NULL,1,1,1)`);
    const order=(id:string,status:string,placed:number,subtotal:number,fee:number,tender:string,paymentStatus='paid')=>
      raw.prepare(`INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,payment_method,tender_type,payment_status,subtotal_poisha,discount_poisha,delivery_fee_poisha,total_poisha,rider_id,placed_at,updated_at)
        VALUES(?,?,?,?, 'platform',?,'cod',?,?,?,1000,?,?, 'rd',?,?)`).run(id,id.toUpperCase(),'cust-1','r1',status,tender,paymentStatus,subtotal,fee,subtotal-1000+fee,placed,placed);
    // Today: 2 delivered (one COD, one wallet), 1 rejected. Yesterday: 1 delivered.
    order('g1','delivered',today+3600000,100000,5000,'cod');
    order('g2','delivered',today+7200000,200000,5000,'wallet');
    order('g3','rejected',today+8000000,50000,5000,'cod','unpaid');
    order('g4','delivered',yesterday+3600000,50000,5000,'bkash');
    raw.exec(`INSERT INTO order_items(id,order_id,menu_item_id,name,unit_price_poisha,qty) VALUES('oi1','g1','m1','Chicken Biryani',35000,2);
      INSERT INTO order_events(id,order_id,status,created_at) VALUES('e1','g1','placed',${today+3600000}),('e2','g1','ready',${today+3600000+900000});
      INSERT INTO promo_redemptions(id,promo_id,user_id,order_id,discount_poisha,created_at) VALUES('prd1','pr1','cust-1','g1',5000,${today+3600000});
      INSERT INTO rider_assignment_offers(id,order_id,rider_id,status,offered_at,expires_at,created_at,updated_at) VALUES('off1','g1','rd','accepted',${today+1000},${today+61000},${today+1000},${today+1000});
      INSERT INTO wallet_ledger(id,user_id,kind,amount_poisha,source_key,created_at) VALUES('wl1','cust-1','manual_adjustment',25000,'adj-test',${today});
      INSERT INTO loyalty_ledger(id,user_id,kind,points,source_key,created_at) VALUES('ll1','cust-1','earn',1500,'test',${today});
      INSERT INTO payment_claims(id,order_id,method,amount_poisha,trx_id,sender_number,status,created_at) VALUES('pc1','g1','bkash',1000,'TRX1','01','pending',${Date.now()})`);
    const res=await admin.request("/growth?days=1",{headers},env);
    expect(res.status).toBe(200);
    const body=await res.json() as any;
    expect(body.revenue).toMatchObject({
      gmvPoisha: 308000, commissionPoisha: 30000, partnerEarningsPoisha: 270000,
      previous: { gmvPoisha: 54000, commissionPoisha: 5000, orders: 1 },
      deliveredOrders: 2,
    });
    expect(body.funnel).toMatchObject({ placed: 4, delivered: 2, rejected: 1 });
    expect(body.businesses).toEqual([expect.objectContaining({
      name: "K", salesPoisha: 308000, commissionPoisha: 30000, earningsPoisha: 270000,
      commissionPercent: 10, avgPrepMinutes: 15,
    })]);
    expect(body.riders).toEqual([expect.objectContaining({
      name: "Driver", deliveries: 2, feesPoisha: 10000, codOrders: 1, acceptanceRate: 100,
    })]);
    expect(body.promos).toEqual([expect.objectContaining({ code: "GROWTH10", discountGivenPoisha: 5000 })]);
    expect(body.customers.top).toEqual([expect.objectContaining({ email: "c@example.test" })]);
    expect(body.liabilities).toMatchObject({
      walletOutstandingPoisha: 25000, pointsOutstanding: 1500, pointsValuePoisha: 15,
      pendingClaimsAging: { lt1h: 1 },
    });
    expect(body.demand.byHour.length).toBeGreaterThan(0);
    raw.exec(`UPDATE orders SET tender_type='bkash',payment_status='paid' WHERE id='g3';
      INSERT INTO payment_claims(id,order_id,method,amount_poisha,trx_id,sender_number,status,created_at)
        VALUES('pc3','g3','bkash',54000,'TRX3','01','verified',1);
      INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,tender_type,payment_status,status,total_poisha,delivery_fee_poisha,placed_at,created_at,updated_at)
        VALUES('parent','P1','cust-1','town','bkash','bkash','refund_due','on_the_way',70000,7000,1,1,1);
      UPDATE orders SET parent_order_id='parent' WHERE id='g4';
      INSERT INTO payment_claims(id,order_id,parent_order_id,method,amount_poisha,trx_id,sender_number,status,created_at)
        VALUES('pc4','g4','parent','bkash',75000,'TRX4','01','verified',1)`);
    const growth=async()=>await (await admin.request("/growth?days=1",{headers},env)).json() as any;
    expect((await growth()).liabilities).toMatchObject({refundDueCount:2,refundDuePoisha:59000});
    const browse=()=>discovery.request("/home",{headers:customer},env);
    const customer=await authHeaders();
    await browse(); await browse();
    raw.exec(`INSERT INTO carts(id,user_id,created_at,updated_at) VALUES('cart','cust-1',1,1);
      INSERT INTO cart_items(id,cart_id,menu_item_id,qty,created_at) VALUES('line','cart','m1',1,${Date.now()})`);
    order("converted","placed",Date.now(),100000,5000,"cod");
    expect((await growth()).funnel).toMatchObject({browseDays:1,cartsCreated:1,browseToCartPercent:100,cartToOrderPercent:100});
    // Delivered multi-store parent: its single delivery fee lands in fees
    // and GMV, and the checkout counts once (not per suborder).
    const beforeGrowth = await growth();
    raw.exec(`INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,tender_type,payment_status,status,total_poisha,delivery_fee_poisha,placed_at,created_at,updated_at)
        VALUES('pg','PG1','cust-1','town','cod','cod','paid','delivered',100700,700,${today + 9000000},${today + 9000000},${today + 9000000});
      INSERT INTO orders(id,order_code,user_id,restaurant_id,parent_order_id,delivery_type,status,payment_method,tender_type,payment_status,subtotal_poisha,discount_poisha,delivery_fee_poisha,total_poisha,placed_at,updated_at)
        VALUES('ps1','PG1-1','cust-1','r1','pg','platform','delivered','cod','cod','paid',50000,0,0,50000,${today + 9000000},${today + 9000000}),
               ('ps2','PG1-2','cust-1','r1','pg','platform','delivered','cod','cod','paid',50000,0,0,50000,${today + 9000000},${today + 9000000})`);
    const afterGrowth = await growth();
    expect(afterGrowth.revenue.deliveryFeesPoisha).toBe(beforeGrowth.revenue.deliveryFeesPoisha + 700);
    expect(afterGrowth.revenue.gmvPoisha).toBe(beforeGrowth.revenue.gmvPoisha + 100700);
    expect(afterGrowth.revenue.deliveredOrders).toBe(beforeGrowth.revenue.deliveredOrders + 1);
    // Across the Dhaka boundary, count the checkout once but retain both store commissions.
    raw.exec(`UPDATE parent_orders SET placed_at=${today - 1} WHERE id='pg';
      UPDATE orders SET placed_at=${today - 1} WHERE parent_order_id='pg'`);
    const shifted = await growth();
    expect(shifted.revenue.deliveredOrders).toBe(beforeGrowth.revenue.deliveredOrders);
    expect(shifted.revenue.previous).toMatchObject({
      orders: 1, // g4 belongs to an undelivered parent.
      gmvPoisha: beforeGrowth.revenue.previous.gmvPoisha + 100700,
      commissionPoisha: beforeGrowth.revenue.previous.commissionPoisha + 10000,
    });
  });
  it("protects operational data and counts a parent checkout once across Dhaka day boundaries", async () => {
    const {raw,db}=openSqlite(42);seed(raw);
    const env=envFor(db),headers=await authHeaders("admin-1","admin");
    for (const path of ["/dashboard","/map"]) {
      expect((await admin.request(path,{headers:await authHeaders()},env)).status).toBe(403);
    }
    expect((await admin.request("/map",{headers},env)).status).toBe(200);
    expect((await admin.request("/dashboard?days=0",{headers},env)).status).toBe(400);
    const today=Math.floor((Date.now()+21600000)/86400000)*86400000-21600000;
    raw.prepare(`INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,total_poisha,payment_status,status,placed_at,created_at,updated_at)
      VALUES('p','P1','cust-1','town','cod',54000,'paid','delivered',?,1,1)`).run(today);
    raw.prepare("UPDATE orders SET parent_order_id='p',total_poisha=50000,payment_status='paid',status='delivered',placed_at=?").run(today);
    raw.prepare(`INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,total_poisha,payment_status,placed_at,updated_at)
      VALUES('old','OLD','cust-1','r1','platform','delivered',35000,'paid',?,1)`).run(today-86400000);
    const report=await admin.request("/dashboard?days=1",{headers},env);
    expect(await report.json()).toMatchObject({start:today,totals:[
      {currentPeriod:0,orders:1,customers:1,revenue:35000},
      {currentPeriod:1,orders:1,customers:1,revenue:54000}
    ]});
    const get=async(query:string)=>(await admin.request(`/orders?limit=1&${query}`,{headers},env)).json();
    expect(await get("page=0")).toMatchObject({more:true,items:[{id:"o1"}]});
    expect(await get("page=1")).toMatchObject({more:false,items:[{id:"old"}]});
    expect(await get("q=OLD")).toMatchObject({more:false,items:[{id:"old"}]});
    raw.exec("UPDATE orders SET tender_type='wallet', payment_method='cod' WHERE id='o1'");
    expect(await get("payment=wallet")).toMatchObject({items:[{id:"o1",paymentMethod:"wallet"}]});
    expect(await get("q=o1&payment=cod")).toMatchObject({items:[]});
  });
});

describe("support tickets (real SQLite chain incl. 0034)", () => {
  it("creates a ticket, lists mine, rejects invalid input and unknown orders", async () => {
    const { raw, db } = openSqlite();
    seed(raw);
    const headers = await authHeaders();
    const bad = await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "other", subject: "ab", description: "too short" }),
    }, envFor(db));
    expect(bad.status).toBe(400);

    const unknownOrder = await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "other", subject: "Broken item", description: "My rice arrived damaged", orderId: "o-nope" }),
    }, envFor(db));
    expect(unknownOrder.status).toBe(404);

    const created = await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "damaged_food", subject: "Broken item", description: "My rice arrived damaged", orderId: "o1", idempotencyKey: "ticket-key-0001" }),
    }, envFor(db));
    expect(created.status).toBe(201);
    const createdJson = (await created.json()) as { ticket: { ticketCode: string; status: string; refundStatus: string } };
    expect(createdJson.ticket.status).toBe("submitted");
    expect(createdJson.ticket.refundStatus).toBe("not_requested");

    const replay = await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "damaged_food", subject: "Broken item", description: "My rice arrived damaged", orderId: "o1", idempotencyKey: "ticket-key-0001" }),
    }, envFor(db));
    expect(replay.status).toBe(200);
    expect((await replay.json()) as { reused: boolean }).toMatchObject({ reused: true });

    const mine = await supportApp.request("/mine", { headers }, envFor(db));
    expect(mine.status).toBe(200);
    const mineJson = (await mine.json()) as { tickets: { ticket_code: string }[] };
    expect(mineJson.tickets.length).toBe(1);
    expect(mineJson.tickets[0].ticket_code).toBe(createdJson.ticket.ticketCode);

    const messages = await supportApp.request(`/${(mineJson.tickets[0] as unknown as { id: string }).id}/messages`, { headers }, envFor(db));
    expect(messages.status).toBe(200);
  });

  it("admin list/patch flow and customer 403", async () => {
    const { raw, db } = openSqlite();
    seed(raw);
    const headers = await authHeaders();
    await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "refund", subject: "Refund please", description: "Order never arrived and I want my money back", requestedRefundPoisha: 50000, idempotencyKey: "ticket-key-0002" }),
    }, envFor(db));
    const adminHeaders = await authHeaders("admin-1", "admin");
    const list = await supportApp.request("/admin/tickets", { headers: adminHeaders }, envFor(db));
    expect(list.status).toBe(200);
    const listJson = (await list.json()) as { tickets: { refund_status: string }[] };
    expect(listJson.tickets.length).toBe(1);
    expect(listJson.tickets[0].refund_status).toBe("requested");

    const patched = await supportApp.request(`/admin/tickets/${(listJson.tickets[0] as unknown as { id: string }).id}`, {
      method: "PATCH", headers: adminHeaders,
      body: JSON.stringify({ status: "under_review", version:(listJson.tickets[0] as any).updated_at }),
    }, envFor(db));
    expect(patched.status).toBe(200);

    const forbidden = await supportApp.request("/admin/tickets", { headers }, envFor(db));
    expect(forbidden.status).toBe(403);
  });

  it("upgrades a populated 0033 database with no FK violations or lost quantities", () => {
    const { raw } = openSqlite(33);
    seed(raw);
    raw.exec(`
      INSERT INTO support_tickets(id,user_id,body,created_at,updated_at)
        VALUES ('legacy-ticket-a','cust-1','first',1,1),('legacy-ticket-b','cust-1','second',1,1);
      INSERT INTO menu_items(id,restaurant_id,name,created_at,updated_at) VALUES ('food','r1','Rice',1,1);
      INSERT INTO carts(id,user_id,created_at,updated_at) VALUES ('cart','cust-1',1,1);
      INSERT INTO cart_items(id,cart_id,menu_item_id,qty,modifiers_json,created_at)
        VALUES ('line1','cart','food',3,NULL,1),('line2','cart','food',5,'[]',2);
    `);
    const applied = new Set<string>();
    function upgrade() {
      for (const file of readdirSync(MIGRATIONS_DIR).filter(f => f.endsWith(".sql") && parseInt(f,10)>33).sort()) {
        if (applied.has(file)) continue;
        raw.exec(readFileSync(join(MIGRATIONS_DIR, file), "utf8"));
        applied.add(file);
      }
    }
    upgrade();
    expect(applied.size).toBe(16);
    const changes = raw.prepare("SELECT total_changes() AS n").get();
    upgrade();
    expect(raw.prepare("SELECT total_changes() AS n").get()).toEqual(changes);
    expect(raw.prepare("SELECT description,status,ticket_code FROM support_tickets ORDER BY id").all()).toEqual([
      {description:"first",status:"submitted",ticket_code:"FB-LEGACY-legacy-ticket-a"},
      {description:"second",status:"submitted",ticket_code:"FB-LEGACY-legacy-ticket-b"},
    ]);
    expect(raw.prepare("SELECT qty FROM cart_items").all()).toEqual([{qty:8}]);
    expect(raw.prepare("SELECT COUNT(*) AS n FROM cart_identity_legacy").get()).toEqual({n:2});
    expect(() => raw.exec("INSERT INTO cart_items(id,cart_id,menu_item_id,qty,modifiers_json,created_at) VALUES ('line3','cart','food',1,'[]',1)")).toThrow(/UNIQUE/);
    expect(raw.prepare("PRAGMA foreign_key_check").all()).toEqual([]);
  });

  it("stops 0036 before touching either original line when a duplicate sum exceeds 20", () => {
    const { raw } = openSqlite(35);
    catalog(raw);
    raw.exec(`INSERT INTO carts(id,user_id,created_at,updated_at) VALUES ('c','cust-1',1,1);
      INSERT INTO cart_items(id,cart_id,menu_item_id,qty,modifiers_json,created_at)
      VALUES ('a','c','food',14,NULL,1),('b','c','food',7,'[]',2);`);
    const rows = () => raw.prepare("SELECT * FROM cart_items ORDER BY id").all();
    const before = rows();
    const sql = readFileSync(join(MIGRATIONS_DIR, "0036_atomic_cart_item_identity.sql"), "utf8");
    expect(() => raw.exec(sql)).toThrow(/CHECK constraint failed/);
    expect(rows()).toEqual(before);
    expect(raw.prepare("SELECT * FROM cart_identity_legacy").all()).toHaveLength(0);
  });

  it("rejects fake completion, isolates messages and credits an approved parent refund exactly once", async () => {
    const { raw, db } = openSqlite();
    seed(raw);
    raw.exec(`INSERT INTO users(id,email,role,created_at,updated_at) VALUES ('other','other@example.test','customer',1,1);
      INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,placed_at,created_at,updated_at)
      VALUES ('parent','FB-P','cust-1','Test','cod',1,1,1)`);
    const headers = await authHeaders();
    const badAmount = await supportApp.request("/", {
      method: "POST", headers,
      body: JSON.stringify({ category: "refund", subject: "Refund please", description: "Order never arrived", requestedRefundPoisha: 0, idempotencyKey: "ticket-key-0003" }),
    }, envFor(db));
    expect(badAmount.status).toBe(400);
    const body = JSON.stringify({category:"refund", orderId:"parent", subject:"Please refund",description:"Wrong item",requestedRefundPoisha:115,idempotencyKey:"same"});
    const other = await authHeaders("other");
    expect((await supportApp.request("/",{method:"POST",headers:other,body},envFor(db))).status).toBe(404);
    const attempts = await Promise.all([1,2].map(() => supportApp.request("/",{method:"POST",headers,body},envFor(db))));
    expect(attempts.map(r=>r.status).sort()).toEqual([200,201]);
    const id = (await attempts[0].json() as {ticket:{id:string}}).ticket.id;
    raw.prepare("INSERT INTO support_messages VALUES ('private',?,'admin-1','admin','Internal only',1,1,NULL)").run(id);
    const messages = (h:Record<string,string>) => supportApp.request(`/${id}/messages`,{headers:h},envFor(db));
    const staff = await authHeaders("admin-1","admin");
    expect((await messages(other)).status).toBe(404);
    expect(await (await messages(headers)).text()).not.toContain("Internal only");
    expect(await (await messages(staff)).text()).toContain("Internal only");
    const version=()=> (raw.prepare("SELECT updated_at FROM support_tickets WHERE id=?").get(id) as {updated_at:number}).updated_at;
    const update = (refundAmountPoisha:number,refundReference?:string) => supportApp.request(`/admin/tickets/${id}`,{
      method:"PATCH",headers:staff,body:JSON.stringify({status:"closed",version:version(),refundStatus:"completed",refundAmountPoisha,refundReference}),
    },envFor(db));
    expect((await update(115)).status).toBe(400);
    expect((await update(116,"manual")).status).toBe(400);
    expect((await update(115,"manual")).status).toBe(400);
    const patch=(fields:object)=>supportApp.request(`/admin/tickets/${id}`,{method:"PATCH",headers:staff,
      body:JSON.stringify({status:"closed",version:version(),...fields})},envFor(db));
    const approval={refundStatus:"approved",refundAmountPoisha:115};
    expect((await patch(approval)).status).toBe(409);
    raw.exec(`UPDATE orders SET parent_order_id='parent',total_poisha=120,status='delivered',payment_status='paid';
      UPDATE parent_orders SET total_poisha=120,status='delivered',payment_status='paid'`);
    expect((await patch({...approval,refundAmountPoisha:116})).status).toBe(400);
    expect((await patch(approval)).status).toBe(200);
    expect(raw.prepare("SELECT * FROM wallet_ledger").all()).toHaveLength(0);
    const credit={refundStatus:"completed",creditWallet:true};
    expect((await Promise.all([patch(credit),patch(credit)])).map(r=>r.status).sort()).toEqual([200,409]);
    expect((await patch(credit)).status).toBe(409);
    expect(raw.prepare("SELECT amount_poisha FROM wallet_ledger").all()).toEqual([{amount_poisha:115}]);
    expect(raw.prepare("SELECT admin_user_id FROM support_audit").all()).toEqual([{admin_user_id:"admin-1"},{admin_user_id:"admin-1"}]);
    expect((await supportApp.request(`/${id}/messages`,{method:"POST",headers,body:'{"body":"closed"}'},envFor(db))).status).toBe(409);
  });
});

describe("admin operations",()=>{
  it("isolates private notes, deduplicates replies, enforces revisions and audits rejection reasons",async()=>{
    const {db,raw}=openSqlite(); seed(raw);
    const env=envFor(db),customer=await authHeaders(),staff=await authHeaders("admin-1","admin");
    const created=await supportApp.request("/",{method:"POST",headers:customer,body:JSON.stringify({
      category:"refund",subject:"Missing item",description:"Missing rice",orderId:"o1",requestedRefundPoisha:50,
    })},env);
    const {ticket:{id}}=await created.json() as {ticket:{id:string}};
    const send=(headers:Record<string,string>,internal:boolean)=>supportApp.request(`/${id}/messages`,{
      headers,method:"POST",body:JSON.stringify({body:internal?"private":"reply",internal,clientKey:internal?"private-key":"public-key"}),
    },env);
    expect((await send(customer,true)).status).toBe(403);
    expect((await send(staff,true)).status).toBe(201);
    expect((await send(staff,false)).status).toBe(201);
    expect((await send(staff,false)).status).toBe(200);
    const visible=await (await supportApp.request(`/${id}/messages`,{headers:customer},env)).json() as {messages:{body:string}[]};
    expect(visible.messages.map(m=>m.body)).toEqual(["Missing rice","reply"]);
    const detail=()=>supportApp.request(`/admin/tickets/${id}`,{headers:staff},env);
    const data=await (await detail()).json() as {ticket:{updated_at:number};messages:object[]};
    expect(data.messages).toHaveLength(3);
    const patch=(fields:object)=>supportApp.request(`/admin/tickets/${id}`,{method:"PATCH",headers:staff,
      body:JSON.stringify({status:"resolved",priority:"urgent",assignedAdminId:"admin-1",version:data.ticket.updated_at,refundStatus:"rejected",...fields})},env);
    expect((await patch({})).status).toBe(400);
    expect((await patch({rejectionReason:"Duplicate request"})).status).toBe(200);
    expect((await patch({rejectionReason:"Duplicate request"})).status).toBe(409);
    const list=await supportApp.request("/admin/tickets?q=FB-O1&priority=urgent&refunds=1&page=0",{headers:staff},env);
    expect(await list.json()).toMatchObject({stats:{total:1,resolved:1,refunds:0},tickets:[{assigned_admin_id:"admin-1",refund_status:"rejected"}]});
    expect(await (await detail()).text()).toContain("Duplicate request");
  });

  it("protects admins, blocks active riders, revokes tokens and preserves order history",async()=>{
    const {db,raw}=openSqlite();seed(raw);
    const env=envFor(db),headers=await authHeaders("admin-1","admin"),customer=await authHeaders();
    raw.exec(`INSERT INTO users(id,email,role,created_at,updated_at) VALUES('driver','r@example.test','rider',1,1);
      INSERT INTO riders(id,user_id,is_verified,is_online,created_at,updated_at) VALUES('rd','driver',1,1,1,1);
      UPDATE orders SET rider_id='rd';
      INSERT INTO refresh_tokens(id,user_id,token_hash,expires_at,created_at) VALUES('rt','driver','hash',999,1)`);
    const patch=(id:string,action="delete",version=0,reason="Account request")=>admin.request(`/operations/accounts/${id}`,{
      method:"PATCH",headers,body:JSON.stringify({action,version,reason})},env);
    expect((await admin.request("/operations/accounts?kind=rider",{headers:customer},env)).status).toBe(403);
    expect((await admin.request("/operations/accounts/driver",{},env)).status).toBe(401);
    expect((await admin.request("/operations/accounts/driver",{headers},env)).status).toBe(200);
    expect((await patch("admin-1")).status).toBe(409);
    expect((await patch("driver")).status).toBe(409);
    expect((await patch("cust-1")).status).toBe(409);
    raw.exec("UPDATE orders SET status='delivered',payment_status='pending_verification'");
    expect((await patch("cust-1")).status).toBe(409);
    raw.exec("UPDATE orders SET status='delivered',payment_status='paid'");
    expect((await patch("driver","delete",0,"")).status).toBe(400);
    expect((await patch("driver")).status).toBe(200);
    expect((await supportApp.request("/mine",{headers:await authHeaders("driver","rider")},env)).status).toBe(401);
    expect(()=>raw.exec(`INSERT INTO rider_assignment_offers(id,rider_id,order_id,status,offered_at,expires_at,created_at,updated_at)
      VALUES('bad','rd','o1','offered',1,100,1,1)`)).toThrow(/inactive_rider/);
    expect((await patch("driver","reactivate",1)).status).toBe(409);
    expect((await admin.request("/riders/rd",{headers,method:"PATCH",body:'{"isActive":true}'},env)).status).toBe(409);
    expect(raw.prepare("SELECT is_active,is_online FROM riders").get()).toEqual({is_active:0,is_online:0});
    expect(raw.prepare("SELECT id FROM refresh_tokens WHERE revoked_at IS NULL").all()).toHaveLength(0);
    expect((await patch("cust-1","suspend")).status).toBe(200);
    const people=async(query:string)=>(await admin.request(`/operations/accounts?${query}`,{headers},env)).json();
    expect(await people("kind=customer&filter=suspended&q=cust-1")).toMatchObject({items:[{id:"cust-1",state:"suspended"}]});
    expect((await patch("cust-1","reactivate",1)).status).toBe(200);
    expect((await supportApp.request("/mine",{headers:customer},env)).status).toBe(401);
    raw.exec(`INSERT INTO support_tickets(id,user_id,subject,status,refund_status,created_at,updated_at)
      VALUES('t','cust-1','refund','submitted','requested',1,1)`);
    expect((await patch("cust-1","delete",2)).status).toBe(409);
    raw.exec(`UPDATE support_tickets SET refund_status='rejected';
      INSERT INTO wallet_ledger(id,user_id,kind,amount_poisha,created_at) VALUES('w','cust-1','manual_adjustment',50,1)`);
    expect((await patch("cust-1","delete",2)).status).toBe(409);
    raw.exec(`INSERT INTO wallet_ledger(id,user_id,kind,amount_poisha,created_at) VALUES('w2','cust-1','manual_adjustment',-50,2)`);
    expect((await Promise.all([patch("cust-1","delete",2),patch("cust-1","delete",2)])).map(r=>r.status).sort()).toEqual([200,409]);
    for (const [kind,id] of [["customer","cust-1"],["rider","driver"]]) {
      for (const suffix of ["",`&q=${id}`,"&filter=deleted"]) {
        expect(await people(`kind=${kind}${suffix}`)).toEqual({items:[],more:false});
      }
      expect((await admin.request(`/operations/accounts/${id}`,{headers},env)).status).toBe(404);
    }
    expect(await (await admin.request("/riders",{headers},env)).json()).toEqual({items:[]});
    expect(raw.prepare("SELECT id FROM orders").all()).toEqual([{id:"o1"}]);
    expect(raw.prepare("SELECT action FROM audit_logs WHERE action='delete'").all()).toHaveLength(2);
    expect(raw.prepare("PRAGMA foreign_key_check").all()).toEqual([]);
  });

  it("persists intervention controls, rejects stale writes and exposes only authorized decision history",async()=>{
    const {db,raw}=openSqlite();seed(raw);
    const env=envFor(db),headers=await authHeaders("admin-1","admin");
    const set=()=>admin.request("/order-routing",{headers,method:"PATCH",body:JSON.stringify({
      version:0,assignmentPaused:true,enabled:false,autoEscalation:false,interventionAfterSec:600,
      offerTimeoutSec:60,offerDistanceKm:12.5,offerRetries:4,
    })},env);
    expect((await set()).status).toBe(200);
    expect((await set()).status).toBe(409);
    const cfg=await getOrderRoutingConfig(db,env);
    expect(cfg).toMatchObject({assignmentPaused:true,enabled:false,autoEscalation:false,interventionAfterSec:600});
    expect(responseWindowStatements(db,"o1",cfg,NOW)).toHaveLength(0);
    expect((await createNextOffer(db,env,{},"o1")).status).toBe("disabled");
    expect(await getAssignmentConfig(db,env)).toEqual({enabled:false,timeoutSec:60,maxDistanceKm:12.5,maxRetries:4});
    expect(raw.prepare("SELECT * FROM audit_logs WHERE entity_type='order_routing'").all()).toHaveLength(1);
    expect((await admin.request("/operations/routing/o1",{headers:await authHeaders()},env)).status).toBe(403);
    expect(await (await admin.request("/operations/routing?filter=unassigned",{headers},env)).json()).toMatchObject({items:[{id:"o1"}]});
    expect(await (await admin.request("/operations/routing/o1",{headers},env)).json()).toMatchObject({order:{restaurant:"K"}});
  });
});

function catalog(raw: DatabaseSync) {
  seed(raw);
  raw.exec(`INSERT INTO restaurants(id,name,slug,business_type,created_at,updated_at) VALUES ('r2','Market','market','grocery',1,1);
    INSERT INTO menu_items(id,restaurant_id,name,price_poisha,created_at,updated_at)
      VALUES ('food','r1','Rice',5000,1,1),('grocery','r2','Carrots',1000,1,1);
    INSERT INTO modifier_groups(id,menu_item_id,name) VALUES ('g','food','Size');
    INSERT INTO modifier_options(id,group_id,name,price_delta_poisha) VALUES ('x','g','Medium',50),('y','g','Large',100);`);
}

describe("authenticated favourites and cart", () => {
  it("requires every mandatory option group, including on reorder, and replays only committed lines", async () => {
    const {raw,db} = openSqlite();
    catalog(raw);
    raw.exec(`UPDATE modifier_groups SET min_select=1 WHERE id='g';
      INSERT INTO modifier_groups(id,menu_item_id,name,min_select) VALUES ('s','food','Side',1);
      INSERT INTO modifier_options(id,group_id,name) VALUES ('z','s','Salad');
      UPDATE orders SET status='delivered' WHERE id='o1';
      INSERT INTO order_items(id,order_id,menu_item_id,name,qty,unit_price_poisha)
        VALUES ('old','o1','food','Rice',2,5000);`);
    const headers = await authHeaders();
    const add = (optionIds:string[]) => cart.request("/items",{
      method:"POST",headers,body:JSON.stringify({menuItemId:"food",optionIds}),
    },envFor(db));
    for (const options of [[], ["x"], ["x","y","z"]]) {
      expect((await add(options)).status).toBe(422);
    }
    const reorder = async (idempotencyKey:string) => (await orders.request("/o1/reorder",{
      method:"POST",headers,body:JSON.stringify({idempotencyKey}),
    },envFor(db))).json();
    expect(await reorder("missing-option")).toMatchObject({added:[],skipped:[{reason:"modifier_unavailable"}]});
    expect(await (await add(["z","x"])).json()).toMatchObject({items:[{qty:1,unitPricePoisha:5050}]});
    raw.exec("UPDATE order_items SET modifiers_json=(SELECT modifiers_json FROM cart_items)");
    expect(await reorder("with-options")).toMatchObject({cart:{itemCount:3},skipped:[]});
    expect(await reorder("with-options")).toMatchObject({cart:{itemCount:3},replayed:true});
    expect(raw.prepare("SELECT idempotency_key FROM reorder_line_progress").all()).toEqual([{idempotency_key:"with-options"}]);
  });

  it("shares legacy saves, returns live prices and availability, enforces type and ownership", async () => {
    const {raw,db} = openSqlite();
    catalog(raw);
    const headers = await authHeaders();
    const save = (type:string,id:string) => social.request("/favorites",{method:"POST",headers,body:JSON.stringify({type,id})},envFor(db));
    expect((await social.request("/favorites",{},envFor(db))).status).toBe(401);
    expect((await save("food","grocery")).status).toBe(422);
    for (const [type,id] of [["restaurant","r1"],["food","food"],["grocery","grocery"],["grocery","grocery"]]) {
      expect((await save(type,id)).status).toBe(201);
    }
    expect(await (await social.request("/favourites",{headers},envFor(db))).json()).toMatchObject({items:[{id:"r1"}]});
    raw.exec(`UPDATE menu_items SET price_poisha=1120,stock_quantity=0 WHERE id='grocery';
      UPDATE restaurants SET is_open=0 WHERE id='r1'`);
    const read = async (h=headers) => (await social.request("/favorites",{headers:h},envFor(db))).json();
    expect(await read()).toMatchObject({restaurants:[{id:"r1"}],food:[{id:"food",hasModifiers:true,storeOpen:false}],
      grocery:[{pricePoisha:1120,isAvailable:false}]});
    expect(await read(await authHeaders("admin-1","admin"))).toEqual({restaurants:[],food:[],grocery:[]});
    for (const path of ["food/food","grocery/grocery","restaurant/r1"]) {
      expect((await social.request(`/favorites/${path}`,{method:"DELETE",headers},envFor(db))).status).toBe(200);
    }
    expect(await read()).toEqual({restaurants:[],food:[],grocery:[]});
  });

  it("merges concurrent adds, keeps option and note identities, and enforces the limit and replay", async () => {
    const {raw,db} = openSqlite();
    catalog(raw);
    const headers = await authHeaders();
    const add = (key:string,menuItemId="food",optionIds:string[]=[],note?:string) => cart.request("/items",{
      method:"POST",headers:{...headers,"Idempotency-Key":key},body:JSON.stringify({menuItemId,qty:1,optionIds,note}),
    },envFor(db));
    const responses = await Promise.all(Array.from({length:22},(_,i)=>add("op-"+i)));
    expect(responses.filter(r=>r.status===200)).toHaveLength(20);
    expect(responses.filter(r=>r.status===422)).toHaveLength(2);
    expect(raw.prepare("SELECT COUNT(*) AS n FROM cart_add_requests").get()).toEqual({n:20});
    expect((await add("op-"+responses.findIndex(r=>r.status===200))).status).toBe(200);
    await Promise.all([add("x","food",["x"]),add("y","food",["y"]),add("custom","food",[],"mild"),
      add("grocery","grocery"),add("grocery","grocery")]);
    const snapshot = await (await cart.request("/",{headers},envFor(db))).json() as {itemCount:number;items:{qty:number;id:string}[]};
    expect(snapshot.itemCount).toBe(24);
    expect(snapshot.items).toHaveLength(5);
    const line = snapshot.items.find(i=>i.qty===20)!;
    const patch = (qty:number) => cart.request(`/items/${line.id}`,{method:"PATCH",headers,body:JSON.stringify({qty})},envFor(db));
    expect((await patch(21)).status).toBe(400);
    expect(await (await patch(3)).json()).toMatchObject({itemCount:7});
    expect(await (await patch(0)).json()).toMatchObject({itemCount:4});
    expect(raw.prepare("PRAGMA foreign_key_check").all()).toEqual([]);
  });
});

describe("restaurant response routing", () => {
  it("snapshots each kitchen, gates recovery and deduplicates all stages and interventions", async () => {
    const {raw,db} = openSqlite(44);
    catalog(raw);
    const env = envFor(db);
    const staff = await authHeaders("admin-1","admin");
    expect(await getOrderRoutingConfig(db,env)).toEqual(DEFAULT_ORDER_ROUTING);
    expect((await admin.request("/order-routing",{headers:await authHeaders()},env)).status).toBe(403);
    const set = async (config:object) => admin.request("/order-routing",{method:"PATCH",headers:staff,
      body:JSON.stringify({version:(await getOrderRoutingConfig(db,env)).version,...config})},env);
    expect((await set({offerTimeoutSec:9})).status).toBe(422);
    expect((await set({reminderAfterSec:180})).status).toBe(422);
    expect((await set({autoCancelUnresponsiveOrders:true})).status).toBe(422);
    expect((await set({strategy:"restaurant_first"})).status).toBe(200);
    raw.exec(`INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,placed_at,created_at,updated_at)
      VALUES ('parent','FB-P','cust-1','Test','cod',1,1,1);
      UPDATE orders SET parent_order_id='parent' WHERE id='o1';
      UPDATE restaurants SET owner_user_id='admin-1';
      INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,parent_order_id,placed_at,updated_at)
      VALUES ('o2','FB-O2','cust-1','r2','platform','placed','parent',1,1)`);
    const cfg = await getOrderRoutingConfig(db,env);
    raw.prepare(`INSERT INTO riders(id,user_id,is_verified,is_online,current_lat,current_lng,last_seen_at,created_at,updated_at)
      VALUES ('local-rider','admin-1',1,1,23.81,90.41,?,1,1)`).run(Date.now());
    await db.batch(responseWindowStatements(db,"parent",cfg,NOW));
    await db.batch(responseWindowStatements(db,"parent",cfg,NOW+1));
    expect((await set({strategy:"rider_first",reminderAfterSec:60})).status).toBe(200);
    expect((await createNextOffer(db,env,{},"o1",{allowPlaced:true})).status).toBe("not_ready");
    expect(await kickPendingAssignmentsForRider(db,env,{},"local-rider")).toBe(0);
    const tick = (sec:number) => processRestaurantEscalations(db,env,{},NOW+sec*1000);
    expect((await tick(119)).reminders).toBe(0);
    expect((await tick(120)).reminders).toBe(2);
    await db.batch([db.prepare("UPDATE orders SET status='accepted' WHERE id='o1'"),...responseStatements(db,"o1","admin-1","accept",NOW+130000)]);
    expect(await awaitingRestaurant(db,"parent")).toBe(true);
    expect(await tick(300)).toEqual({reminders:0,alerts:1,interventions:0});
    expect((await tick(420)).interventions).toBe(1);
    expect(await tick(421)).toEqual({reminders:0,alerts:0,interventions:0});
    const resolve = () => admin.request("/orders/o2/routing/resolve",{method:"POST",headers:staff,body:JSON.stringify({note:"Contacted kitchen"})},env);
    expect((await resolve()).status).toBe(200);
    expect((await resolve()).status).toBe(409);
    expect(await awaitingRestaurant(db,"parent")).toBe(true);
    raw.exec("UPDATE orders SET status='accepted' WHERE id='o2'");
    expect(await awaitingRestaurant(db,"parent")).toBe(false);
    const offer = await createNextOffer(db,env,{},"o2");
    expect(offer).toMatchObject({status:"offered",offer:{parent_order_id:"parent",order_id:null}});
    expect((await createNextOffer(db,env,{},"parent")).offer?.id).toBe(offer.offer?.id);
    expect(await getAssignmentView(db,"o1")).toMatchObject({orderId:"parent",status:"offered",history:[{id:offer.offer?.id}]});
    expect(await cancelActiveOffer(db,env,{},"o2",false)).toBe(true);
    expect(raw.prepare("SELECT COUNT(*) n FROM order_routing_events WHERE event_type='admin_intervention_resolved'").get()).toEqual({n:1});
    expect(raw.prepare("PRAGMA foreign_key_check").all()).toEqual([]);
  });
});

describe("partner and rider reports", () => {
  const DAY = 86_400_000;
  const dhakaStart = (daysAgo: number) =>
    Math.floor((Date.now() + 21600000) / DAY) * DAY - 21600000 - daysAgo * DAY;

  function setupReports(version=46) {
    const { raw, db } = openSqlite(version);
    seed(raw);
    // Partner owns r1 at 10% commission; a rider user 'driver' exists.
    raw.prepare("INSERT INTO users (id,email,display_name,role,is_active,created_at,updated_at) VALUES ('owner-1','o@example.test','O','restaurant',1,1,1)").run();
    raw.prepare("INSERT INTO users (id,email,display_name,role,is_active,created_at,updated_at) VALUES ('driver','d@example.test','D','rider',1,1,1)").run();
    raw.exec(`UPDATE restaurants SET owner_user_id='owner-1', commission_percent=10 WHERE id='r1';
      INSERT INTO riders(id,user_id,is_verified,is_online,created_at,updated_at) VALUES('rd','driver',1,1,1,1);
      INSERT INTO categories(id,restaurant_id,name,sort_order) VALUES('cat1','r1','Biryani',0);
      INSERT INTO menu_items(id,restaurant_id,category_id,name,price_poisha,created_at,updated_at) VALUES('m1','r1','cat1','Chicken Biryani',35000,1,1)`);
    const env = envFor(db);
    return { raw, env };
  }

  it("cuts analytics at the exact Dhaka launch minute without resetting history or balances", async () => {
    freezeReportClock();
    const {raw,env}=setupReports(49);
    const staff=await authHeaders("admin-1","admin"), owner=await authHeaders("owner-1","restaurant");
    const driver=await authHeaders("driver","rider");
    const launch=Date.parse("2026-12-22T09:35:00+06:00");
    const dashboard=async()=> (await admin.request("/dashboard?days=1",{headers:staff},env)).json();
    const wallet=async()=> (await partnerApp.request("/wallet",{headers:owner},env)).json();
    const settlement=async()=> (await riderApp.request("/settlement",{headers:driver},env)).json();
    raw.exec(`UPDATE orders SET placed_at=${launch-1}, payment_status='cod_due',total_poisha=8000 WHERE id='o1'`);
    for(const [id,at] of [["before", launch-1],["after",launch]] as const) {
      raw.prepare(`INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,rider_id,payment_method,
        payment_status,subtotal_poisha,delivery_fee_poisha,total_poisha,placed_at,updated_at)
        VALUES(?,?,'cust-1','r1','platform','placed','rd','cod','paid',100000,4000,104000,?,?)`).run(id,id,at,at);
      raw.prepare("UPDATE orders SET status='delivered' WHERE id=?").run(id);
      raw.prepare("INSERT INTO guest_visits(id,started,stage) VALUES(?,?,1)").run(id,at);
    }
    const reserve=await partnerApp.request("/wallet/requests",{headers:owner,method:"POST",
      body:JSON.stringify({kind:"withdrawal",method:"cash",amount:50000,requestKey:"launch-test"})},env);
    expect(reserve.status).toBe(201);
    const beforeWallet=await wallet(),beforeSettlement=await settlement();
    expect(beforeWallet).toMatchObject({account:{reserved:50000}});
    expect(await dashboard()).toMatchObject({totals:[{orders:3}]});
    env.REPORTING_START_BD="2026-12-23T09:35";
    expect(await dashboard()).toMatchObject({launchAt:0,totals:[{orders:3}]});
    env.REPORTING_START_BD="2026-12-22T09:35";
    expect(await dashboard()).toMatchObject({launchAt:launch,reportStart:launch,comparable:false,
      totals:[{orders:1,revenue:104000}],series:[{bucket:0,orders:1}]});
    expect(await (await admin.request("/stats",{headers:staff},env)).json()).toMatchObject({
      ordersToday:1,paidRevenuePoisha:104000,activeOrders:1,codDuePoisha:8000});
    expect(await (await admin.request("/growth?days=30",{headers:staff},env)).json()).toMatchObject({
      start:launch,guestFunnel:{visits:1},funnel:{placed:1},revenue:{gmvPoisha:104000,previous:{gmvPoisha:0}},
      businesses:[{orders:1}],riders:[{deliveries:1}]});
    expect(await (await partnerApp.request("/reports?days=7",{headers:owner},env)).json()).toMatchObject({
      completedOrders:1,previous:{completedOrders:0},daily:[{orders:1}]});
    for(const path of ["/earnings","/reports?days=0","/reports?days=7"]) {
      expect(await (await riderApp.request(path,{headers:driver},env)).json()).toMatchObject({
        launchAt:launch,deliveredCount:1,deliveryFeePoisha:4000,codCollectedPoisha:104000});
    }
    expect(await wallet()).toEqual(beforeWallet);
    expect(await settlement()).toEqual(beforeSettlement);
    delete env.REPORTING_START_BD;
    expect(await dashboard()).toMatchObject({totals:[{orders:3}]});
  });

  it("allows only idle offline riders to change vehicles and requires fresh verification", async () => {
    const {raw,env}=setupReports();
    const driver=await authHeaders("driver","rider");
    const change=(headers=driver)=>riderApp.request("/vehicle",{method:"POST",headers,
      body:JSON.stringify({vehicleType:"Motorbike",vehicleNumber:"DHAKA-123",isVerified:true,riderId:"other"})},env);
    expect((await change(await authHeaders())).status).toBe(403);
    expect((await change()).status).toBe(409);
    raw.exec(`UPDATE riders SET is_online=0 WHERE id='rd';
      INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,payment_method,payment_status,total_poisha,rider_id,placed_at,updated_at)
      VALUES('trip','TRIP','cust-1','r1','platform','accepted','cod','cod_due',80000,'rd',1,1)`);
    expect((await change()).status).toBe(409);
    raw.exec("UPDATE orders SET status='cancelled' WHERE id='trip'");
    expect(await (await change()).json()).toMatchObject({rider:{id:"rd",isVerified:false,vehicleNumber:"DHAKA-123"}});
    expect((await riderApp.request("/status",{method:"POST",headers:driver,body:'{"online":true}'},env)).status).toBe(403);
    raw.exec("UPDATE riders SET is_verified=1 WHERE id='rd'");
    expect(await (await change()).json()).toMatchObject({rider:{isVerified:true}});
  });
  it("partner wallet snapshots commissions, separates self-collected COD, reserves withdrawals and gates orders", async () => {
    const {raw,env}=setupReports(45);
    env.BKASH_BUSINESS_NUMBER="01700000000";
    const owner=await authHeaders("owner-1","restaurant"), staff=await authHeaders("admin-1","admin");
    const get=async()=>await (await partnerApp.request("/wallet",{headers:owner},env)).json() as any;
    const post=(body:object)=>partnerApp.request("/wallet/requests",{method:"POST",headers:owner,body:JSON.stringify(body)},env);
    const review=(id:string,body:object,headers=staff)=>admin.request(`/partner-wallet/requests/${id}/review`,{
      method:"POST",headers,body:JSON.stringify(body)},env);
    const place=(id:string,type="platform",tender="cod")=>raw.prepare(`INSERT INTO orders
      (id,order_code,user_id,restaurant_id,delivery_type,status,payment_method,tender_type,payment_status,subtotal_poisha,delivery_fee_poisha,total_poisha,placed_at,updated_at)
      VALUES(?,?,'cust-1','r1',?,'placed','cod',?,'paid',100000,6000,106000,?,?)`).run(id,id,type,tender,NOW,NOW);
    expect((await partnerApp.request("/wallet",{headers:await authHeaders()},env)).status).toBe(403);
    expect((await admin.request("/partner-wallet",{headers:owner},env)).status).toBe(403);
    place("own","restaurant");
    const change=()=>admin.request("/partner-wallet/r1/limit",{method:"POST",headers:staff,
      body:JSON.stringify({cap:10000,previous:300000,commissionPercent:15,previousRate:10})},env);
    expect((await change()).status).toBe(200);
    expect((await change()).status).toBe(409);
    raw.exec("UPDATE orders SET status='delivered' WHERE id='own'");
    expect((await get()).account).toMatchObject({balance:-10000,commission:10000,collected:106000});
    expect(()=>place("deny")).toThrow(/partner_limit_reached/);
    const payment={kind:"payment",method:"bkash",amount:10000,reference:"REFABC123",account:"01800000000",
      destination:"01700000000",requestKey:"request-1"};
    const paymentRes=await post(payment);
    expect(paymentRes.status).toBe(201);
    const {id}=await paymentRes.json() as any;
    expect((await post(payment)).status).toBe(200);
    await vi.waitFor(()=>expect(raw.prepare("SELECT count(*) AS n FROM user_notices WHERE user_id='admin-1' AND kind='partner_wallet' AND workspace='admin'").get()).toMatchObject({n:1}));
    expect((await get()).account.balance).toBe(-10000);
    const approval={status:"approved",reference:"REFABC123"};
    const original=raw.prepare("SELECT * FROM partner_balances").all();
    raw.exec(readFileSync(join(MIGRATIONS_DIR,"0046_partner_totals_funnel.sql"),"utf8"));
    expect(raw.prepare("SELECT * FROM partner_balances").all()).toEqual(original);
    raw.exec("SAVEPOINT changed_debt; UPDATE restaurants SET partner_limit=0 WHERE id='r1'");
    place("offset");
    raw.exec("UPDATE orders SET status='delivered' WHERE id='offset'");
    expect((await review(id,approval)).status).toBe(409);
    raw.exec("ROLLBACK TO changed_debt; RELEASE changed_debt");
    expect((await review(id,approval,owner)).status).toBe(403);
    expect(await (await review(id,{...approval,reference:"WRONGID"})).json()).toMatchObject({error:"reference_mismatch"});
    expect((await review(id,approval)).status).toBe(200);
    expect((await review(id,approval)).status).toBe(200);
    expect((await get()).account.balance).toBe(0);
    expect(()=>raw.exec(`INSERT INTO payment_claims(id,order_id,method,trx_id,sender_number,amount_poisha,status,created_at)
      VALUES('dup','own','bkash','refabc123','01800000000',10000,'pending',1)`)).toThrow(/UNIQUE/);
    place("platform");
    place("cancel");
    place("reject");
    raw.exec(`UPDATE orders SET status='delivered' WHERE id='platform';
      UPDATE orders SET status='rejected' WHERE id='reject';
      UPDATE orders SET status='cancelled' WHERE id='cancel'`);
    expect((await get()).account).toMatchObject({balance:85000,commission:25000,sales:200000});
    const withdrawal={kind:"withdrawal",method:"bank",account:"Example bank 12345",requestKey:"request-2",amount:85000};
    expect((await post({...withdrawal,amount:49999})).status).toBe(400);
    const payout=await (await post(withdrawal)).json() as any;
    expect((await post({...withdrawal,requestKey:"request-3"})).status).toBe(409);
    expect((await get()).account.reserved).toBe(85000);
    raw.exec("UPDATE users SET role='admin' WHERE id='owner-1'");
    const sameAdmin=await authHeaders("owner-1","admin");
    const queue=async(headers:typeof staff)=>(await (await admin.request("/partner-wallet",{headers},env)).json() as any).requests;
    expect(await queue(sameAdmin)).toMatchObject([{id:payout.id,selfReview:1,eligible:0}]);
    expect(await queue(staff)).toMatchObject([{id:payout.id,selfReview:0,eligible:1}]);
    for (const body of [{status:"approved",reference:"7990"},{status:"rejected",reason:"Cancel"}]) {
      const blocked=await review(payout.id,body,sameAdmin);
      expect(blocked.status).toBe(403);
      expect(await blocked.json()).toMatchObject({error:"self_review_forbidden"});
    }
    expect(raw.prepare("SELECT reserved,withdrawals FROM partner_balances WHERE id='r1'").get())
      .toMatchObject({reserved:85000,withdrawals:0});
    raw.exec("UPDATE users SET role='restaurant' WHERE id='owner-1'");
    raw.exec("SAVEPOINT changed_balance");
    place("extra-cod","restaurant");
    raw.exec("UPDATE orders SET status='delivered' WHERE id='extra-cod'");
    expect((await review(payout.id,{status:"approved",reference:"BANK-OVERDRAW"})).status).toBe(409);
    expect(raw.prepare("SELECT balance,reserved,withdrawals FROM partner_balances WHERE id='r1'").get())
      .toMatchObject({balance:70000,reserved:85000,withdrawals:0});
    raw.exec("ROLLBACK TO changed_balance; RELEASE changed_balance");
    for (const sql of ["UPDATE restaurants SET owner_user_id='cust-1' WHERE id='r1'",
      "UPDATE users SET deleted_at=1 WHERE id='owner-1'", "UPDATE users SET is_active=0 WHERE id='owner-1'"]) {
      raw.exec(`SAVEPOINT changed_owner; ${sql}`);
      expect((await review(payout.id,{status:"approved",reference:"BANK-STALE"})).status).toBe(409);
      raw.exec("ROLLBACK TO changed_owner; RELEASE changed_owner");
    }
    expect((await review(payout.id,{status:"rejected",reason:"Check details"})).status).toBe(200);
    expect((await get()).account.reserved).toBe(0);
    const retry=await (await post({...withdrawal,requestKey:"request-4"})).json() as any;
    expect((await review(retry.id,{status:"approved",reference:"BANK-ABC"})).status).toBe(200);
    expect((await get()).account).toMatchObject({balance:0,withdrawals:85000});
    place("cash-payout");
    raw.exec("UPDATE orders SET status='delivered' WHERE id='cash-payout'");
    const cash=await (await post({...withdrawal,method:"cash",account:"",requestKey:"cash-request"})).json() as any;
    const receipt={status:"approved",reference:"CASH-1001"};
    expect((await review(cash.id,receipt)).status).toBe(200);
    expect((await review(cash.id,receipt)).status).toBe(200);
    expect((await get()).account).toMatchObject({balance:0,reserved:0,withdrawals:170000});
    place("wallet","restaurant","wallet");
    raw.exec("UPDATE orders SET status='delivered' WHERE id='wallet'");
    expect((await get()).account.balance).toBe(91000);
    const summary=await (await admin.request("/partner-wallet",{headers:staff},env)).json() as any;
    expect(summary.accounts).toEqual(expect.arrayContaining([expect.objectContaining({id:"r1",commission:55000})]));
    const report=await (await partnerApp.request("/reports?days=7",{headers:owner},env)).json() as any;
    expect(report.commissionPoisha).toBe(55000);
    raw.exec(`UPDATE restaurants SET business_type='grocery' WHERE id='r1';
      INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,tender_type,payment_status,status,total_poisha,delivery_fee_poisha,placed_at,created_at,updated_at)
      VALUES('parent','P1','cust-1','town','cod','cod','paid','on_the_way',200000,7000,1,1,1);
      INSERT INTO promos(id,code,type,value,restaurant_id,created_at) VALUES('promo','STORE','flat',5000,'r1',1);
      INSERT INTO orders(id,order_code,user_id,restaurant_id,parent_order_id,delivery_type,status,payment_method,tender_type,payment_status,
        subtotal_poisha,delivery_fee_poisha,total_poisha,discount_poisha,promo_id,placed_at,updated_at)
      VALUES('sub','S1','cust-1','r1','parent','platform','placed','cod','cod','paid',100000,0,95000,5000,'promo',1,1);
      UPDATE orders SET status='delivered' WHERE id='sub'`);
    expect((await get()).account).toMatchObject({kind:"grocery",balance:171000,commission:70000});
    for(let i=0;i<100;i++) {
      place(`page-${i}`);
      raw.prepare("UPDATE orders SET status='delivered' WHERE id=?").run(`page-${i}`);
    }
    const first=await get();
    const second=await (await partnerApp.request("/wallet?page=1",{headers:owner},env)).json() as any;
    expect(first.more).toBe(true);
    expect(second.more).toBe(false);
    expect(new Set([...first.entries,...second.entries].map(e=>e.entryId)).size).toBe(108);
    expect((await partnerApp.request("/wallet?page=-1",{headers:owner},env)).status).toBe(400);
  });
  it("shows the parent rider on multi-store suborders in admin and customer views", async () => {
    const { raw, env } = setupReports();
    const staff = await authHeaders("admin-1", "admin");
    const customer = await authHeaders("cust-1", "customer");
    raw.exec(`INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,tender_type,payment_status,status,total_poisha,delivery_fee_poisha,rider_id,placed_at,created_at,updated_at)
        VALUES('parent','FB-P1','cust-1','town','cod','cod','paid','delivered',106000,6000,'rd',1,1,1);
      INSERT INTO orders(id,order_code,user_id,restaurant_id,parent_order_id,delivery_type,status,payment_method,tender_type,payment_status,subtotal_poisha,delivery_fee_poisha,total_poisha,placed_at,updated_at)
        VALUES('sub','FB-P1-1','cust-1','r1','parent','platform','delivered','cod','cod','paid',100000,0,100000,1,1)`);
    const list = await (await admin.request("/orders", { headers: staff }, env)).json() as any;
    expect(list.items.find((o: any) => o.id === "sub"))
      .toMatchObject({ riderId: "rd", riderName: "D", assignmentStatus: "assigned" });
    const single = await (await orders.request("/sub", { headers: customer }, env)).json() as any;
    expect(single.order ?? single).toMatchObject({ riderId: "rd", riderName: "D" });
  });
  it("partner reports: period totals, previous period, funnel, payment split, prep time", async () => {
    freezeReportClock();
    const { raw, env } = setupReports();
    const today = dhakaStart(0);
    const yesterday = dhakaStart(1);
    const insert = (id: string, status: string, placed: number, tender: string, subtotal: number, total: number) =>
      raw.prepare(`INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,payment_method,tender_type,payment_status,promo_id,subtotal_poisha,discount_poisha,delivery_fee_poisha,total_poisha,placed_at,updated_at)
        VALUES(?,?,?,?, 'platform',?,'cod',?,'paid',NULL,?,1000,5000,?,?,?)`)
        .run(id, id.toUpperCase(), "cust-1", "r1", status, tender, subtotal, total, placed, placed);
    // Today: 2 delivered (COD ¥1000 subtotal, wallet ¥2000), 1 rejected.
    insert("t1", "delivered", today + 3600000, "cod", 100000, 96000);
    insert("t2", "delivered", today + 7200000, "wallet", 200000, 196000);
    insert("t3", "rejected", today + 8000000, "cod", 50000, 46000);
    // Yesterday (previous period for days=1): 1 delivered.
    insert("y1", "delivered", yesterday + 3600000, "bkash", 50000, 46000);
    // Items + prep events for t1.
    raw.exec(`INSERT INTO order_items(id,order_id,menu_item_id,name,unit_price_poisha,qty) VALUES('oi1','t1','m1','Chicken Biryani',35000,2),('oi2','t2','m1','Chicken Biryani',35000,1);
      INSERT INTO order_events(id,order_id,status,created_at) VALUES('e1','t1','placed',${today + 3600000}),('e2','t1','ready',${today + 3600000 + 20 * 60000})`);
    const headers = await authHeaders("owner-1", "restaurant");
    const res = await partnerApp.request("/reports?days=1", { headers }, env);
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body).toMatchObject({
      days: 1,
      start: today,
      totalSalesPoisha: 292000,
      completedOrders: 2,
      earningsPoisha: 270000,
      commissionPoisha: 30000,
      avgOrderValuePoisha: 146000,
      previous: { totalSalesPoisha: 46000, completedOrders: 1, earningsPoisha: 45000 },
      // Funnel includes the seeded placed order 'o1' still in progress.
      funnel: { total: 4, delivered: 2, rejected: 1, cancelled: 0, inProgress: 1 },
      avgPrepMinutes: 20,
    });
    expect(body.paymentSplit).toEqual(expect.arrayContaining([
      { tender: "cod", orders: 1, salesPoisha: 96000 },
      { tender: "wallet", orders: 1, salesPoisha: 196000 },
    ]));
    expect(body.topProducts).toEqual([expect.objectContaining({ name: "Chicken Biryani", qtySold: 3, revenuePoisha: 105000 })]);
    expect(body.topCategories).toEqual([expect.objectContaining({ name: "Biryani", revenuePoisha: 105000 })]);
    expect(body.daily).toHaveLength(1);
    expect(body.daily[0]).toMatchObject({ orders: 2, salesPoisha: 292000, earningsPoisha: 270000 });
    // Anonymous / non-partner callers stay rejected.
    expect((await partnerApp.request("/reports?days=1", { headers: await authHeaders() }, env)).status).toBe(404);
  });

  it("nets new delivery fees, pauses COD only and reconciles verified transfers and payouts once", async () => {
    const {raw,env}=setupReports();
    env.BKASH_BUSINESS_NUMBER="01700000000";
    const driver=await authHeaders("driver","rider"), manager=await authHeaders("admin-1","admin");
    const request=(path:string, body?:unknown, headers=manager)=>admin.request("/rider-settlement"+path,
      {headers,method:body?"POST":"GET",body:JSON.stringify(body)},env);
    const transfer=(trxId:string, amountPoisha=74000)=>riderApp.request("/settlement/transfers",{
      method:"POST",headers:driver,body:JSON.stringify({trxId,amountPoisha,method:"bkash",sender:"01800000000",destination:"01700000000"})
    },env);
    const statement=async()=>await (await riderApp.request("/settlement",{headers:driver},env)).json() as any;
    raw.exec(`INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,payment_method,tender_type,payment_status,total_poisha,delivery_fee_poisha,rider_id,placed_at,updated_at)
      VALUES ('one','C1','cust-1','r1','platform','picked_up','cod','cod','paid',80000,6000,'rd',1,2),
             ('two','C2','cust-1','r1','platform','accepted','cod','cod','cod_due',50000,4000,NULL,1,2),
             ('three','C3','cust-1','r1','platform','accepted','cod','wallet','paid',50000,4000,NULL,1,2);
      UPDATE orders SET status='delivered' WHERE id='one'`);
    expect(await statement()).toMatchObject({collectedPoisha:80000,balancePoisha:74000,earnedPoisha:6000});
    expect((await request("?accounts=1",undefined,driver)).status).toBe(403);
    expect(await (await request("?accounts=1")).json()).toMatchObject({
      accounts:expect.arrayContaining([expect.objectContaining({id:"rd",codOutstandingPoisha:74000,riderCreditPoisha:0})])
    });
    const evening = Date.UTC(2026,11,22,14);
    await remindRiders(env,evening);
    await remindRiders(env,evening+300000);
    expect(raw.prepare("SELECT count(*) AS n FROM user_notices WHERE user_id='driver' AND kind='rider_settlement'").get()).toMatchObject({n:1});
    expect((await request("/limit",{version:0,limitPoisha:74000},driver)).status).toBe(403);
    expect((await request("/limit",{version:0,limitPoisha:74000})).status).toBe(200);
    expect((await request("/limit",{version:0,limitPoisha:0})).status).toBe(409);
    raw.exec("UPDATE orders SET rider_id='rd' WHERE id IN ('two','three')");
    expect(raw.prepare("SELECT rider_id FROM orders WHERE id='two'").get()).toMatchObject({rider_id:null});
    expect(raw.prepare("SELECT rider_id FROM orders WHERE id='three'").get()).toMatchObject({rider_id:"rd"});
    expect((await transfer("TX123456",74001)).status).toBe(409);
    const rejected=await (await transfer("BAD123456")).json() as any;
    expect((await request("/transfers/"+rejected.id,{status:"rejected",reason:"Missing payment"})).status).toBe(200);
    expect((await request("/transfers/"+rejected.id,{status:"approved",verifiedReference:"BAD123456"})).status).toBe(409);
    expect((await statement()).balancePoisha).toBe(74000);
    const first=await transfer("TX123456");
    expect(first.status).toBe(201);
    const {id}=await first.json() as any;
    expect((await transfer("tx123456")).status).toBe(200);
    await vi.waitFor(()=>expect(raw.prepare("SELECT count(*) AS n FROM user_notices WHERE user_id='admin-1' AND kind='rider_settlement' AND workspace='admin'").get()).toMatchObject({n:2}));
    expect((await transfer("TX123457",100)).status).toBe(409);
    expect((await statement()).balancePoisha).toBe(74000);
    const review=(verifiedReference:string)=>request("/transfers/"+id,{status:"approved",verifiedReference});
    expect((await review("BADREF")).status).toBe(409);
    expect((await review("TX123456")).status).toBe(200);
    expect((await review("TX123456")).status).toBe(200);
    expect(await statement()).toMatchObject({balancePoisha:0,depositedPoisha:74000});
    expect(()=>raw.exec(`INSERT INTO payment_claims(id,order_id,method,trx_id,sender_number,amount_poisha,status,created_at)
        VALUES('dup','two','bkash','tx123456','01800000000',74000,'pending',1)`)).toThrow(/UNIQUE/);
    raw.exec("UPDATE orders SET rider_id='rd' WHERE id='two'; UPDATE orders SET status='delivered' WHERE id='three'");
    expect(raw.prepare("SELECT rider_id FROM orders WHERE id='two'").get()).toMatchObject({rider_id:"rd"});
    expect((await statement()).balancePoisha).toBe(-4000);
    const pay=(amountPoisha:number)=>request("/riders/rd/payout",{amountPoisha,receipt:"OUT-1"});
    expect((await pay(4001)).status).toBe(409);
    expect((await pay(4000)).status).toBe(200);
    expect((await pay(4000)).status).toBe(200);
    expect(await statement()).toMatchObject({balancePoisha:0,paidPoisha:4000});
    raw.exec(`INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,tender_type,payment_status,status,total_poisha,delivery_fee_poisha,rider_id,placed_at,created_at,updated_at)
      VALUES('bundle','B1','cust-1','town','cod','cod','paid','on_the_way',150000,7000,'rd',1,1,1);
      UPDATE orders SET parent_order_id='bundle',status='delivered' WHERE id='two';
      UPDATE parent_orders SET status='delivered' WHERE id='bundle'`);
    expect(await statement()).toMatchObject({balancePoisha:143000,earnedPoisha:17000});
  });
  it("rider COD deposits, online minutes and customer cancel reasons", async () => {
    const { raw, env } = setupReports(49);
    const today = dhakaStart(1);
    const adminHeaders = await authHeaders("admin-1", "admin");
    const customer = await authHeaders();
    // One delivered COD order today (৳800 total), placed order to cancel.
    raw.prepare(`INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,payment_method,tender_type,payment_status,total_poisha,delivery_fee_poisha,rider_id,placed_at,updated_at)
      VALUES('cd1','CD1','cust-1','r1','platform','delivered','cod','cod','paid',80000,6000,'rd',?,?)`).run(today + 3600000, today + 3600000);
    raw.prepare(`INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,payment_method,payment_status,total_poisha,placed_at,updated_at)
      VALUES('cx1','CX1','cust-1','r1','platform','placed','cod','unpaid',50000,?,?)`).run(today + 3600000, today + 3600000);
    raw.exec(`UPDATE riders SET is_online=0, updated_at=${today} WHERE id='rd';
      UPDATE riders SET is_online=1, updated_at=${today + 10 * 3600000} WHERE id='rd';
      UPDATE riders SET is_online=1, updated_at=${today + 11 * 3600000} WHERE id='rd';
      UPDATE riders SET is_online=0, updated_at=${today + 12.5 * 3600000} WHERE id='rd'`);
    expect(raw.prepare("SELECT COUNT(*) n FROM rider_online_events").get()).toMatchObject({ n: 3 });
    // Admin records a ৳500 deposit; ৳300 COD remains outstanding.
    const deposit = (receipt: string, amountPoisha: number, headers = adminHeaders) =>
      admin.request("/riders/rd/cod-deposits", { method: "POST", headers, body: JSON.stringify({ receipt, amountPoisha, note: "cash handover" }) }, env);
    expect((await deposit("R-1", 50000, customer)).status).toBe(403);
    expect((await deposit("R-1", 50000)).status).toBe(201);
    expect((await deposit("r-1", 50000)).status).toBe(200);
    expect((await deposit("R-1", 100)).status).toBe(409);
    expect((await deposit("R-2", 30001)).status).toBe(409);
    expect((await admin.request("/riders/rd/cod-deposits", { method: "POST", headers: adminHeaders, body: JSON.stringify({ amountPoisha: -5 }) }, env)).status).toBe(400);
    expect((await admin.request("/riders/nope/cod-deposits", { method: "POST", headers: adminHeaders, body: JSON.stringify({ amountPoisha: 100 }) }, env)).status).toBe(404);
    const riderHeaders = await authHeaders("driver", "rider");
    const body = (await (await riderApp.request("/reports?days=7", { headers: riderHeaders }, env)).json()) as any;
    expect(body).toMatchObject({
      codCollectedPoisha: 80000,
      codDepositedPoisha: 50000,
      codOutstandingPoisha: 30000,
      onlineMinutes: 150,
    });
    const mine = (await (await riderApp.request("/cod-deposits", { headers: riderHeaders }, env)).json()) as any;
    expect(mine.items).toEqual([expect.objectContaining({ amountPoisha: 50000, note: "cash handover" })]);
    // Customer cancels with a reason; stored and surfaced in admin growth funnel.
    const cancelRes = await orders.request("/cx1/cancel", { method: "POST", headers: customer, body: JSON.stringify({ reason: "Changed my mind" }) }, env);
    expect(cancelRes.status).toBe(200);
    expect(raw.prepare("SELECT cancel_reason FROM orders WHERE id='cx1'").get()).toMatchObject({ cancel_reason: "Changed my mind" });
    const growth = (await (await admin.request("/growth?days=7", { headers: adminHeaders }, env)).json()) as any;
    expect(growth.funnel.cancellationReasons).toEqual(expect.arrayContaining([{ reason: "Changed my mind", count: 1 }]));
    expect(growth.riders).toEqual([expect.objectContaining({ codOutstandingPoisha: 30000, codDepositedPoisha: 50000 })]);
  });
  it("rider reports: period totals count a multi-store parent once, with offers and deltas", async () => {
    freezeReportClock();
    const { raw, env } = setupReports();
    const today = dhakaStart(0);
    const yesterday = dhakaStart(1);
    const insertLegacy = (id: string, placed: number, tender: string) =>
      raw.prepare(`INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,payment_method,tender_type,payment_status,total_poisha,delivery_fee_poisha,rider_id,placed_at,updated_at)
        VALUES(?,?,?,?, 'platform','delivered','cod',?,'paid',80000,6000,'rd',?,?)`)
        .run(id, id.toUpperCase(), "cust-1", "r1", tender, placed, placed);
    insertLegacy("r1o", today + 3600000, "cod");
    insertLegacy("r2o", yesterday + 3600000, "bkash");
    // Multi-store parent delivered today: fee counted once, COD collected.
    raw.prepare(`INSERT INTO parent_orders(id,order_code,user_id,address_text,payment_method,tender_type,payment_status,status,total_poisha,delivery_fee_poisha,rider_id,placed_at,created_at,updated_at)
      VALUES('rp','RP1','cust-1','town','cod','cod','paid','delivered',150000,7000,'rd',?1,1,1)`).run(today + 7200000);
    raw.prepare(`INSERT INTO orders(id,order_code,user_id,restaurant_id,parent_order_id,delivery_type,status,payment_method,payment_status,total_poisha,delivery_fee_poisha,placed_at,updated_at)
      VALUES('rps','RPS','cust-1','r1','rp','platform','delivered','cod','paid',70000,0,?1,?1)`).run(today + 7200000);
    // Legacy delivery timing: picked up then delivered 30 minutes later.
    raw.exec(`INSERT INTO order_events(id,order_id,status,created_at) VALUES('pe1','r1o','picked_up',${today + 3600000 + 600000}),('pe2','r1o','delivered',${today + 3600000 + 2400000})`);
    raw.exec(`INSERT INTO rider_assignment_offers(id,order_id,rider_id,status,offered_at,expires_at,created_at,updated_at) VALUES
      ('off1','r1o','rd','accepted',${today + 1000},${today + 61000},${today + 1000},${today + 1000}),
      ('off2','r2o','rd','declined',${today + 2000},${today + 62000},${today + 2000},${today + 2000})`);
    const headers = await authHeaders("driver", "rider");
    const res = await riderApp.request("/reports?days=1", { headers }, env);
    expect(res.status).toBe(200);
    const body = (await res.json()) as any;
    expect(body).toMatchObject({
      days: 1,
      deliveredCount: 2,
      deliveryFeePoisha: 13000,
      codCollectedPoisha: 230000,
      codOrders: 2,
      avgFeePerDeliveryPoisha: 6500,
      previous: { deliveredCount: 1, deliveryFeePoisha: 6000, codCollectedPoisha: 0 },
      offers: { accepted: 1, declined: 1, acceptanceRate: 50 },
      avgDeliveryMinutes: 30,
    });
    expect(body.daily).toHaveLength(1);
    expect(body.daily[0]).toMatchObject({ deliveries: 2, feesPoisha: 13000, codPoisha: 230000 });
    // Invalid days fall back to 30; non-riders rejected.
    expect(await (await riderApp.request("/reports?days=999", { headers }, env)).json()).toMatchObject({ days: 30 });
    expect((await riderApp.request("/reports?days=1", { headers: await authHeaders() }, env)).status).toBe(404);
    // 7-day view includes yesterday's delivery too.
    expect(await (await riderApp.request("/reports?days=7", { headers }, env)).json()).toMatchObject({ deliveredCount: 3 });
  });
});

describe('wallet funding and delivery rates', () => {
  it("broadcasts promotions only to opted-in customers and replays idempotently", async () => {
    const { raw, db } = openSqlite(47); seed(raw);
    const env = envFor(db), staff = await authHeaders('admin-1','admin'), customer = await authHeaders();
    raw.exec(`INSERT INTO users(id,email,display_name,role,is_active,settings_json,created_at,updated_at) VALUES
        ('cust-2','c2@example.test','C2','customer',1,'{"offersEnabled":false,"notificationsEnabled":true}',1,1),
        ('cust-3','c3@example.test','C3','customer',1,'{"offersEnabled":true,"notificationsEnabled":false}',1,1),
        ('cust-4','c4@example.test','C4','customer',1,'{}',1,1);
      UPDATE users SET settings_json='{"offersEnabled":true,"notificationsEnabled":true}' WHERE id='cust-1';
      INSERT INTO promos(id,code,type,value,is_active,created_at) VALUES('pr1','EID20','percent',20,1,1)`);
    const preview = async (audience: string, headers = staff) =>
      admin.request(`/broadcasts/preview?audience=${audience}`, { headers }, env);
    expect((await preview("offers", customer)).status).toBe(403);
    expect(await (await preview("offers")).json()).toMatchObject({ audience: "offers", recipients: 2 });
    expect(await (await preview("all")).json()).toMatchObject({ audience: "all", recipients: 3 });
    expect(await (await preview("bogus")).json()).toMatchObject({ audience: "offers" });
    const send = (body: object, headers = staff) =>
      admin.request("/broadcasts", { method: "POST", headers, body: JSON.stringify(body) }, env);
    expect((await send({ title: "Hi", body: "Sale", audience: "offers", requestKey: "bc-test-0001" })).status).toBe(400);
    expect((await send({ title: "Eid offer", body: "20% off today", audience: "offers", promoId: "missing", requestKey: "bc-test-0001" })).status).toBe(404);
    const sent = await send({ title: "Eid offer", body: "20% off today", audience: "offers", promoId: "pr1", requestKey: "bc-test-0001" });
    expect(sent.status).toBe(201);
    expect(await sent.json()).toMatchObject({ recipients: 2, replayed: false });
    await vi.waitFor(() => expect(raw.prepare("SELECT count(*) AS n FROM user_notices WHERE user_id='cust-1' AND kind='promotion'").get()).toMatchObject({ n: 1 }));
    expect(raw.prepare("SELECT count(*) AS n FROM user_notices WHERE kind='promotion'").get()).toMatchObject({ n: 2 });
    const replay = await send({ title: "Eid offer", body: "20% off today", audience: "offers", promoId: "pr1", requestKey: "bc-test-0001" });
    expect(replay.status).toBe(200);
    expect(await replay.json()).toMatchObject({ recipients: 2, replayed: true });
    expect(raw.prepare("SELECT count(*) AS n FROM user_notices WHERE kind='promotion'").get()).toMatchObject({ n: 2 });
    expect(raw.prepare("SELECT count(*) AS n FROM promo_broadcasts").get()).toMatchObject({ n: 1 });
    // Migration 0048 (already in this chain at 47): explicit opt-outs survive.
    expect(raw.prepare("SELECT json_extract(settings_json,'$.offersEnabled') AS v FROM users WHERE id='cust-2'").get()).toMatchObject({ v: 0 });
  });
  async function setup() {
    const { raw, db } = openSqlite(47);
    seed(raw);
    const env = { ...envFor(db), BKASH_BUSINESS_NUMBER:'01700000000', NAGAD_BUSINESS_NUMBER:'01800000000' };
    const customer = await authHeaders();
    const staff = await authHeaders('admin-1','admin');
    const post = (path:string, data:object, headers=staff) => admin.request('/funding/'+path, {method:'POST',headers,body:JSON.stringify(data)},env);
    const submit = (data:object) => wallet.request('/funding',{method:'POST',headers:customer,body:JSON.stringify(data)},env);
    const balance = () => (raw.prepare('SELECT coalesce(sum(amount_poisha),0) AS amount FROM wallet_ledger').get() as {amount: number}).amount;
    return {raw,db,env,post,submit,customer,staff,balance};
  }
  it("bypasses guest restaurant badges and filters for a customer who exhausted the offer",async()=>{
    const {raw,env,customer}=await setup();
    raw.exec(`INSERT INTO promos(id,restaurant_id,code,type,created_at,max_per_customer,is_active)
      VALUES('badge','r1','GUESTONLY','free_delivery',1,1,1);
      INSERT INTO promo_redemptions(id,promo_id,user_id,created_at) VALUES('taken','badge','cust-1',1)`);
    const match=vi.fn(async ():Promise<Response|undefined>=>undefined);
    vi.stubGlobal("caches",{default:{match,put:async()=>{}}});
    onTestFinished(()=>{vi.unstubAllGlobals();});
    const cards=(query:string,headers?:Record<string,string>)=>worker.fetch(
      new Request(`https://test/v1/restaurants${query}`,{headers}),env,{waitUntil:()=>{}} as unknown as ExecutionContext);
    const guest=await cards("?offersOnly=1");
    expect(await guest.text()).toContain("GUESTONLY");
    match.mockResolvedValue(new Response("guest cache"));
    for(const query of ["","?offersOnly=1","?freeDelivery=1"]){
      const response=await cards(query,customer);
      expect(response.headers.get("Cache-Control")).toBe("private, no-store");
      const body=await response.json() as any;
      expect(body.items).toHaveLength(query?0:1);
      expect(JSON.stringify(body)).not.toContain("GUESTONLY");
    }
    expect(match).toHaveBeenCalledTimes(1);
  });
  it('only advertises active coupons with remaining redemptions for this customer',async () => {
    const {raw,db} = await setup();
    raw.exec(`INSERT INTO promos(id,code,type,created_at,ends_at,max_per_customer,is_active) VALUES
      ('current','LIVE','free_delivery',1,NULL,NULL,1),
      ('old','OLD','free_delivery',2,1,NULL,1),
      ('used','USED','free_delivery',3,NULL,1,1),
      ('disabled','OFF','free_delivery',4,NULL,NULL,0);
      INSERT INTO promo_redemptions(id,promo_id,user_id,created_at) VALUES('pr','used','cust-1',1)`);
    expect((await eligibleCoupons(db,null,'cust-1')).map(p=>p.code)).toEqual(['LIVE']);
    expect((await eligibleCoupons(db,null,null)).map(p=>p.code)).toEqual(['USED','LIVE']);
  });
  it('caps free-delivery waivers at the coupon fee limit', async () => {
    const base = { type:'free_delivery', value:0, min_order_poisha:0 } as const;
    // Delivery fee ৳80, coupon covers up to ৳60: customer pays the ৳20 remainder.
    expect(computePromo({...base,max_discount_poisha:6000},100000,8000)).toMatchObject({applicable:true,itemDiscountPoisha:0,feeWaivedPoisha:6000});
    // Cheaper delivery than the cap: fully waived.
    expect(computePromo({...base,max_discount_poisha:6000},100000,5000)).toMatchObject({feeWaivedPoisha:5000});
    // No cap: full waiver (unchanged legacy behavior).
    expect(computePromo({...base,max_discount_poisha:null},100000,8000)).toMatchObject({feeWaivedPoisha:8000});
  });
  it('limits coupons per customer, hides exhausted offers and returns the slot after cancel',async () => {
    const {raw,db,env,customer,staff} = await setup();
    // Admin creates a platform coupon limited to one use per customer.
    const created = await admin.request('/promos',{method:'POST',headers:staff,body:JSON.stringify({code:'PERCUST',type:'percent',value:10,usageLimit:50,maxPerCustomer:1})},env);
    expect(created.status).toBe(201);
    expect(await created.json()).toMatchObject({promo:{code:'PERCUST',maxPerCustomer:1}});
    const promo = raw.prepare("SELECT * FROM promos WHERE code='PERCUST'").get() as {id:string};
    const row = () => raw.prepare('SELECT * FROM promos WHERE id=?').get(promo.id) as any;
    // Eligibility counts this customer's redemptions, not the global count.
    expect(await validatePromoEligibility(db,row() as never,'cust-1',[])).toBeNull();
    raw.prepare("INSERT INTO promo_redemptions(id,promo_id,user_id,created_at) VALUES('pr1',?,'cust-1',1)").run(promo.id);
    expect(await validatePromoEligibility(db,row() as never,'cust-1',[])).toBe('promo_limit_reached_for_you');
    // Another customer is unaffected; the admin can clear the limit.
    expect(await validatePromoEligibility(db,row() as never,'cust-2',[])).toBeNull();
    expect((await admin.request(`/promos/${promo.id}`,{method:'PATCH',headers:staff,body:JSON.stringify({maxPerCustomer:null})},env)).status).toBe(200);
    expect(await validatePromoEligibility(db,row() as never,'cust-1',[])).toBeNull();
    // Discovery home hides exhausted coupons from the owner, shows others to anonymous visitors.
    raw.prepare("UPDATE promos SET max_per_customer=1 WHERE id=?").run(promo.id);
    const home = async (headers?:Record<string,string>) => JSON.stringify(await (await discovery.request('/home',{headers},env)).json());
    expect(await home()).toContain('PERCUST');
    expect(await home(customer)).not.toContain('PERCUST');
    // Cancelling a placed order that used the coupon frees the customer's slot.
    raw.prepare("INSERT INTO orders(id,order_code,user_id,restaurant_id,delivery_type,status,payment_method,payment_status,promo_id,total_poisha,placed_at,updated_at) VALUES('oc','OC1','cust-1','r1','platform','placed','cod','unpaid',?,10000,1,1)").run(promo.id);
    raw.prepare("INSERT INTO promo_redemptions(id,promo_id,user_id,order_id,discount_poisha,created_at) VALUES('prc',?,'cust-1','oc',1000,1)").run(promo.id);
    raw.prepare("UPDATE promos SET used_count=1 WHERE id=?").run(promo.id);
    expect((await orders.request('/oc/cancel',{method:'POST',headers:customer},env)).status).toBe(200);
    expect(raw.prepare("SELECT COUNT(*) AS n FROM promo_redemptions WHERE order_id='oc'").get()).toMatchObject({n:0});
    expect(raw.prepare('SELECT used_count FROM promos WHERE id=?').get(promo.id)).toMatchObject({used_count:0});
    // The unrelated historical redemption ('pr1') still counts; remove it to confirm the slot is fully free.
    raw.prepare("DELETE FROM promo_redemptions WHERE id='pr1'").run();
    expect(await validatePromoEligibility(db,row() as never,'cust-1',[])).toBeNull();
  });
  it('delivers private funding decisions without Firebase and scopes read receipts to the recipient',async () => {
    const {submit,post,customer,staff,env} = await setup();
    const {id} = await (await submit({method:'office',amountPoisha:500,idempotencyKey:'inbox-test'})).json() as {id:string};
    expect((await post(id+'/review',{status:'rejected',reason:'Receipt missing'})).status).toBe(200);
    const list = async () => (await (await notices.request('/',{headers:customer},env)).json() as
      {notices:Array<{id:string;readAt:number|null}>}).notices;
    const items = await list();
    expect(items).toMatchObject([{kind:'funding_rejected',readAt:null}]);
    expect(JSON.stringify(items)).not.toContain('Receipt missing');
    const path = `/${items[0].id}/read`;
    expect((await notices.request(path,{method:'POST',headers:staff},env)).status).toBe(404);
    expect((await list())[0].readAt).toBeNull();
    expect((await notices.request(path,{method:'POST',headers:customer},env)).status).toBe(200);
    expect((await list())[0].readAt).toBeGreaterThan(0);
    const second = await (await submit({method:'office',amountPoisha:700,idempotencyKey:'inbox-test-2'})).json() as {id:string};
    expect((await post(second.id+'/review',{status:'rejected',reason:'Wrong amount'})).status).toBe(200);
    expect((await list()).filter(n=>n.readAt===null)).toHaveLength(1);
    expect((await notices.request('/read-all',{method:'POST',headers:staff},env)).status).toBe(200);
    expect((await list()).filter(n=>n.readAt===null)).toHaveLength(1);
    const marked = await (await notices.request('/read-all',{method:'POST',headers:customer},env)).json() as {updated:number};
    expect(marked.updated).toBe(1);
    expect((await list()).every(n=>n.readAt!==null)).toBe(true);
    const again = await (await notices.request('/read-all',{method:'POST',headers:customer},env)).json() as {updated:number};
    expect(again.updated).toBe(0);
    expect(await (await wallet.request('/funding',{headers:customer},env)).json())
      .toMatchObject({requests:[{reason:'Wrong amount'},{reason:'Receipt missing'}]});
  });
  it('applies only admin versions, including pause, at delivery time',async () => {
    const {db,post,customer,env} = await setup();
    const points = () => loyaltyPointsForDelivery(db,{userId:'cust-1',totalPoisha:25599});
    expect(await points()).toBe(255);
    const rate = {version:0,pointsPer100:25};
    expect((await post('rate',rate,customer)).status).toBe(403);
    expect((await post('rate',{...rate,pointsPer100:1.2})).status).toBe(400);
    expect((await post('rate',rate)).status).toBe(200);
    expect((await post('rate',rate)).status).toBe(409);
    expect(await points()).toBe(63);
    expect((await admin.request('/funding',{headers:customer},env)).status).toBe(403);
    expect((await post('rate',{version:1,pointsPer100:0})).status).toBe(200);
    expect(await points()).toBe(0);
  });
  it('uses final tier rates once, including zero, expiry and old-client saves',async()=>{
    const {db,raw,post,staff,customer,env}=await setup();
    const points=(now=10)=>loyaltyPointsForDelivery(db,{userId:'cust-1',totalPoisha:10000,now});
    const rates={version:1,pointsPer100:50,proPointsPer100:80,plusPointsPer100:0};
    expect((await post('rate',{version:0,pointsPer100:50})).status).toBe(200);
    raw.exec(`INSERT INTO wallet_ledger(id,user_id,kind,amount_poisha,source_key,created_at)
      VALUES('res','cust-1','reservation',49900,'wallet-reservation:subscription:test-tier',1);
      INSERT INTO wallet_ledger(id,user_id,kind,amount_poisha,source_key,reservation_id,created_at)
      VALUES('deb','cust-1','debit',49900,'debit:res','res',2);
      INSERT INTO user_subscriptions(id,user_id,plan_id,status,starts_at,ends_at,purchase_key,created_at,updated_at)
      VALUES('s','cust-1','plan-pro','active',3,20,'test-tier',3,3)`);
    expect(await points()).toBe(100);
    expect((await post('rate',rates,customer)).status).toBe(403);
    for (const plusPointsPer100 of [null,undefined,-1,1.5,1001]) {
      expect((await post('rate',{...rates,plusPointsPer100})).status).toBe(400);
    }
    expect((await post('rate',rates)).status).toBe(200);
    expect((await post('rate',rates)).status).toBe(409);
    expect(await points()).toBe(80);
    expect(await points(20)).toBe(50);
    raw.exec("UPDATE user_subscriptions SET plan_id='plan-plus'");
    expect(await points()).toBe(0);
    expect((await post('rate',{version:2,pointsPer100:0})).status).toBe(200);
    const read=await admin.request('/funding/rate',{headers:staff},env);
    expect(await read.json()).toMatchObject({...rates,version:3,pointsPer100:0,tierRatesSet:true});
    expect((await post('rate',{...rates,version:3,pointsPer100:0,plusPointsPer100:65})).status).toBe(200);
    expect(await points()).toBe(65);
    expect(await points(20)).toBe(0);
  });
  it.each(['bkash','nagad','office'])('requires review, deduplicates %s and credits once',async method => {
    const {submit,customer,staff,env,post,balance,raw} = await setup();
    const body = {method,amountPoisha:12345,sender:'01700000001',trxId:'trans123',idempotencyKey:'funding-key'};
    expect((await submit({...body,amountPoisha:-1})).status).toBe(400);
    const res = await submit(body);
    expect(res.status).toBe(201);
    const {id} = await res.json() as {id:string};
    expect(await (await submit(body)).json()).toMatchObject({id});
    expect((await submit({...body,amountPoisha:200})).status).toBe(409);
    expect(await (await admin.request('/funding',{headers:staff},env)).json()).toMatchObject({requests:[{id}]});
    expect(await (await wallet.request('/funding',{headers:customer},env)).json()).toMatchObject({requests:[{id,status:'pending'}]});
    const decision = {status:'approved',receipt:'CASH-001'};
    const path = id+'/review';
    expect((await post(path,decision,customer)).status).toBe(403);
    if(method==='office') expect((await post(path,{status:'approved'})).status).toBe(400);
    expect(balance()).toBe(0);
    expect((await post(path,decision)).status).toBe(200);
    expect((await post(path,decision)).status).toBe(409);
    const duplicate = await submit({...body,idempotencyKey:'funding-key2'});
    if(method==='office') {
      const second = await duplicate.json() as {id:string};
      expect((await post(second.id+'/review',decision)).status).toBe(409);
      expect((await post(second.id+'/review',{status:'rejected',reason:'  '})).status).toBe(400);
      expect((await post(second.id+'/review',{status:'rejected',reason:'Receipt mismatch'})).status).toBe(200);
      expect(raw.prepare("SELECT rejection_reason FROM wallet_funding WHERE id=?").get(second.id))
        .toMatchObject({rejection_reason:"Receipt mismatch"});
    } else {
      expect(duplicate.status).toBe(409);
      expect(() => raw.prepare(`INSERT INTO payment_claims(id,order_id,method,trx_id,sender_number,amount_poisha,status,created_at) VALUES('test','o1',?,'TRANS123','01700000001',12345,'pending',?)`).run(method,NOW)).toThrow(/UNIQUE/);
    }
    expect(balance()).toBe(12345);
  });
  it('blocks an order claim submitted between funding request and approval',async () => {
    const {raw,submit,post,balance} = await setup();
    const request = await submit({method:'bkash',sender:'01700000001',trxId:'trans123',amountPoisha:200,idempotencyKey:'funding-key'});
    const {id} = await request.json() as {id:string};
    raw.prepare(`INSERT INTO payment_claims(id,order_id,method,trx_id,sender_number,amount_poisha,status,created_at) VALUES('test','o1','bkash','TRANS123','01700000001',200,'pending',?)`).run(NOW);
    expect((await post(id+'/review',{status:'approved'})).status).toBe(409);
    expect(balance()).toBe(0);
  });
});
