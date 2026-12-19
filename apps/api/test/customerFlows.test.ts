import { describe, expect, it } from "vitest";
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
import { cancelActiveOffer, createNextOffer, getAssignmentView, kickPendingAssignmentsForRider } from "../src/lib/assignment";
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
  runSync(): { success: true; meta: { changes: number; last_row_id: number } } {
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

function openSqlite(through = 37): { raw: DatabaseSync; db: D1Database } {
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
  raw.prepare(
    "INSERT INTO users (id,email,display_name,role,is_active,created_at,updated_at) VALUES ('cust-1','c@example.test','C', 'customer',1,?,?)",
  ).run(NOW, NOW);
  raw.prepare(
    "INSERT INTO users (id,email,display_name,role,is_active,created_at,updated_at) VALUES ('admin-1','a@example.test','A','admin',1,?,?)",
  ).run(NOW, NOW);
  raw.prepare(
    "INSERT INTO restaurants (id,owner_user_id,name,slug,created_at,updated_at) VALUES ('r1',NULL,'K','k',?,?)",
  ).run(NOW, NOW);
  raw.prepare(
    "INSERT INTO orders (id,order_code,user_id,restaurant_id,delivery_type,status,placed_at,updated_at) VALUES ('o1','FB-O1','cust-1','r1','platform','placed',?,?)",
  ).run(NOW, NOW);
}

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
      body: JSON.stringify({ status: "under_review", refundStatus: "approved", refundReference: "manual-ref-1" }),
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
    expect(applied.size).toBe(4);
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

  it("rejects invalid amounts, isolates messages and audits manual refunds exactly once", async () => {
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
    raw.prepare("INSERT INTO support_messages VALUES ('private',?,'admin-1','admin','Internal only',1,1)").run(id);
    const messages = (h:Record<string,string>) => supportApp.request(`/${id}/messages`,{headers:h},envFor(db));
    const staff = await authHeaders("admin-1","admin");
    expect((await messages(other)).status).toBe(404);
    expect(await (await messages(headers)).text()).not.toContain("Internal only");
    expect(await (await messages(staff)).text()).toContain("Internal only");
    const update = (refundAmountPoisha:number,refundReference?:string) => supportApp.request(`/admin/tickets/${id}`,{
      method:"PATCH",headers:staff,body:JSON.stringify({status:"closed",refundStatus:"completed",refundAmountPoisha,refundReference}),
    },envFor(db));
    expect((await update(115)).status).toBe(400);
    expect((await update(116,"manual")).status).toBe(400);
    expect((await update(115,"manual")).status).toBe(200);
    expect((await update(115,"again")).status).toBe(409);
    expect(raw.prepare("SELECT admin_user_id FROM support_audit").all()).toEqual([{admin_user_id:"admin-1"}]);
    expect((await supportApp.request(`/${id}/messages`,{method:"POST",headers,body:'{"body":"closed"}'},envFor(db))).status).toBe(409);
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
    const {raw,db} = openSqlite();
    catalog(raw);
    const env = envFor(db);
    const staff = await authHeaders("admin-1","admin");
    expect(await getOrderRoutingConfig(db,env)).toEqual(DEFAULT_ORDER_ROUTING);
    expect((await admin.request("/order-routing",{headers:await authHeaders()},env)).status).toBe(403);
    const set = (config:object) => admin.request("/order-routing",{method:"PATCH",headers:staff,body:JSON.stringify(config)},env);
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
    const resolve = () => admin.request("/orders/o2/routing/resolve",{method:"POST",headers:staff,body:"{}"},env);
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
