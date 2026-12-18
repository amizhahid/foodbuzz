import { describe, expect, it } from "vitest";
import { signAccessToken } from "../src/lib/jwt";
import chatApp from "../src/routes/chat";

const SECRET = "chat-test-secret";
const NOW = Date.now();

type Row = Record<string, unknown>;

interface FixtureData {
  users: Row[];
  orders: Row[];
  parentOrders: Row[];
  riders: Row[];
  restaurants: Row[];
  messages: Row[];
}

function user(id: string, role: string): Row {
  return { id, email: `${id}@example.com`, display_name: id, phone: null, role, is_active: 1, created_at: NOW, updated_at: NOW };
}

function baseFixture(): FixtureData {
  return {
    users: [
      user("cust-1", "customer"),
      user("cust-2", "customer"),
      user("rider-user", "rider"),
      user("partner-1", "restaurant"),
      user("admin-1", "admin"),
    ],
    orders: [
      { id: "o1", order_code: "FB-O1", user_id: "cust-1", restaurant_id: "r1", rider_id: "rider-1", status: "on_the_way", parent_order_id: null },
      { id: "sub-1", order_code: "FB-P1-1", user_id: "cust-1", restaurant_id: "r1", rider_id: null, status: "preparing", parent_order_id: "p1" },
    ],
    parentOrders: [
      { id: "p1", order_code: "FB-P1", user_id: "cust-1", rider_id: "rider-1", status: "preparing", payment_status: "cod_due" },
    ],
    riders: [{ id: "rider-1", user_id: "rider-user" }],
    restaurants: [{ id: "r1", owner_user_id: "partner-1", name: "Kitchen" }],
    messages: [],
  };
}

class FakeStmt {
  constructor(private readonly fx: FixtureData, private readonly sql: string, private readonly binds: unknown[] = []) {}
  bind(...binds: unknown[]): FakeStmt { return new FakeStmt(this.fx, this.sql, binds); }

  async first<T>(): Promise<T | null> {
    const sql = this.sql;
    const b = this.binds;
    if (sql.includes("FROM users WHERE id")) return (this.fx.users.find((u) => u.id === b[0]) ?? null) as T | null;
    if (sql.includes("FROM parent_orders WHERE id")) return (this.fx.parentOrders.find((p) => p.id === b[0]) ?? null) as T | null;
    if (sql.includes("FROM orders WHERE id")) return (this.fx.orders.find((o) => o.id === b[0]) ?? null) as T | null;
    if (sql.includes("FROM riders WHERE user_id")) return (this.fx.riders.find((r) => r.user_id === b[0]) ?? null) as T | null;
    if (sql.includes("FROM riders WHERE id")) return (this.fx.riders.find((r) => r.id === b[0]) ?? null) as T | null;
    if (sql.includes("FROM restaurants WHERE owner_user_id")) return (this.fx.restaurants.find((r) => r.owner_user_id === b[0]) ?? null) as T | null;
    if (sql.includes("FROM restaurants WHERE id")) return (this.fx.restaurants.find((r) => r.id === b[0]) ?? null) as T | null;
    return null;
  }

  async all<T>(): Promise<{ results: T[] }> {
    const sql = this.sql;
    const b = this.binds;
    if (sql.includes("FROM orders WHERE parent_order_id")) {
      return { results: this.fx.orders.filter((o) => o.parent_order_id === b[0]).map((o) => ({ restaurant_id: o.restaurant_id })) as T[] };
    }
    if (sql.includes("FROM order_messages")) {
      const byParent = sql.includes("parent_order_id = ?");
      const after = Number(b[1] ?? 0);
      const limit = Number(b[2] ?? 100);
      const rows = this.fx.messages
        .filter((m) => (byParent ? m.parent_order_id === b[0] : m.order_id === b[0]) && Number(m.created_at) > after)
        .sort((x, y) => Number(x.created_at) - Number(y.created_at) || String(x.id).localeCompare(String(y.id)))
        .slice(0, limit)
        .map((m) => ({
          id: m.id, sender_user_id: m.sender_user_id, sender_role: m.sender_role,
          body: m.body, created_at: m.created_at,
        }));
      return { results: rows as T[] };
    }
    return { results: [] };
  }

  async run(): Promise<{ success: true; meta: { changes: number } }> {
    if (this.sql.includes("INSERT INTO order_messages")) {
      const b = this.binds;
      const isParent = this.sql.includes("VALUES (?, NULL, ?");
      this.fx.messages.push({
        id: b[0],
        order_id: isParent ? null : b[1],
        parent_order_id: isParent ? b[1] : null,
        sender_user_id: b[2],
        sender_role: b[3],
        body: b[4],
        created_at: b[5],
      });
    }
    return { success: true, meta: { changes: 1 } };
  }
}

function makeDb(fx: FixtureData) {
  return {
    prepare: (sql: string) => new FakeStmt(fx, sql),
    batch: async () => [],
  } as unknown as D1Database;
}

async function token(sub: string, role: string): Promise<string> {
  return signAccessToken(SECRET, { sub, email: `${sub}@example.com`, role });
}

async function send(fx: FixtureData, sub: string, role: string, target: string, body: unknown) {
  const tok = await token(sub, role);
  return chatApp.request(
    `/${target}/messages`,
    { method: "POST", headers: { Authorization: `Bearer ${tok}`, "Content-Type": "application/json" }, body: JSON.stringify(body) },
    { DB: makeDb(fx), JWT_SECRET: SECRET },
  );
}

async function list(fx: FixtureData, sub: string, role: string, target: string, query = "") {
  const tok = await token(sub, role);
  return chatApp.request(
    `/${target}/messages${query}`,
    { headers: { Authorization: `Bearer ${tok}` } },
    { DB: makeDb(fx), JWT_SECRET: SECRET },
  );
}

describe("order chat (Item 7)", () => {
  it("401 without a token; 404 for non-participants (existence not leaked)", async () => {
    const fx = baseFixture();
    const anon = await chatApp.request("/o1/messages", {}, { DB: makeDb(fx), JWT_SECRET: SECRET });
    expect(anon.status).toBe(401);

    const outsider = await list(fx, "cust-2", "customer", "o1");
    expect(outsider.status).toBe(404);
    expect(await outsider.json()).toEqual({ error: "order_not_found" });

    const missing = await list(fx, "cust-1", "customer", "nope");
    expect(missing.status).toBe(404);
  });

  it("customer, restaurant and rider can post and read a single-order conversation with roles + isMine", async () => {
    const fx = baseFixture();

    const fromCustomer = await send(fx, "cust-1", "customer", "o1", { body: "  Please ring the bell twice  " });
    expect(fromCustomer.status).toBe(201);
    const mc = (await fromCustomer.json()) as { message: Row };
    expect(mc.message).toMatchObject({ senderRole: "customer", body: "Please ring the bell twice", isMine: true });

    const fromPartner = await send(fx, "partner-1", "restaurant", "o1", { body: "Rice is ready now" });
    expect(fromPartner.status).toBe(201);
    expect(((await fromPartner.json()) as { message: Row }).message.senderRole).toBe("restaurant");

    const fromRider = await send(fx, "rider-user", "rider", "o1", { body: "Picked up, on the way" });
    expect(fromRider.status).toBe(201);

    const asCustomer = await list(fx, "cust-1", "customer", "o1");
    expect(asCustomer.status).toBe(200);
    const body = (await asCustomer.json()) as { kind: string; orderCode: string; messages: Row[] };
    expect(body.kind).toBe("single");
    expect(body.orderCode).toBe("FB-O1");
    expect(body.messages.map((m) => [m.senderRole, m.isMine])).toEqual([
      ["customer", true],
      ["restaurant", false],
      ["rider", false],
    ]);
  });

  it("parent conversations key on the parent id and include vendor restaurants", async () => {
    const fx = baseFixture();
    expect((await send(fx, "partner-1", "restaurant", "p1", { body: "Sub order ready" })).status).toBe(201);
    expect((await send(fx, "rider-user", "rider", "p1", { body: "Departing after pickup" })).status).toBe(201);
    expect(fx.messages.every((m) => m.order_id === null && m.parent_order_id === "p1")).toBe(true);

    const asCustomer = await list(fx, "cust-1", "customer", "p1");
    const body = (await asCustomer.json()) as { kind: string; messages: Row[] };
    expect(body.kind).toBe("parent");
    expect(body.messages.map((m) => m.senderRole)).toEqual(["restaurant", "rider"]);
  });

  it("validates message bodies (empty / whitespace / >1000 chars) and supports ?after= polling", async () => {
    const fx = baseFixture();
    fx.messages.push(
      { id: "m1", order_id: "o1", parent_order_id: null, sender_user_id: "cust-1", sender_role: "customer", body: "one", created_at: NOW - 3000 },
      { id: "m2", order_id: "o1", parent_order_id: null, sender_user_id: "partner-1", sender_role: "restaurant", body: "two", created_at: NOW - 2000 },
      { id: "m3", order_id: "o1", parent_order_id: null, sender_user_id: "rider-user", sender_role: "rider", body: "three", created_at: NOW - 1000 },
    );

    expect((await send(fx, "cust-1", "customer", "o1", { body: "   " })).status).toBe(400);
    expect((await send(fx, "cust-1", "customer", "o1", { body: "x".repeat(1001) })).status).toBe(400);
    expect((await send(fx, "cust-1", "customer", "o1", {})).status).toBe(400);
    expect(fx.messages).toHaveLength(3);

    const res = await list(fx, "cust-1", "customer", "o1", `?after=${NOW - 3000}`);
    const body = (await res.json()) as { messages: Row[] };
    expect(body.messages.map((m) => m.body)).toEqual(["two", "three"]);
  });

  it("admins can read/post as support with senderRole admin", async () => {
    const fx = baseFixture();
    const res = await send(fx, "admin-1", "admin", "o1", { body: "Support here, how can we help?" });
    expect(res.status).toBe(201);
    expect(((await res.json()) as { message: Row }).message.senderRole).toBe("admin");
  });
});
