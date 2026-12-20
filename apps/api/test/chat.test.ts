import { describe, expect, it, vi } from "vitest";
import { signAccessToken } from "../src/lib/jwt";
import chatApp from "../src/routes/chat";

const SECRET = "chat-test-secret";
const NOW = Date.now();
const DAY = 86_400_000;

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
      user("partner-2", "restaurant"),
      user("admin-1", "admin"),
    ],
    orders: [
      { id: "o1", order_code: "FB-O1", user_id: "cust-1", restaurant_id: "r1", rider_id: "rider-1", status: "on_the_way", parent_order_id: null },
      { id: "sub-1", order_code: "FB-P1-1", user_id: "cust-1", restaurant_id: "r1", rider_id: null, status: "preparing", parent_order_id: "p1" },
      { id: "sub-2", order_code: "FB-P1-2", user_id: "cust-1", restaurant_id: "r2", rider_id: null, status: "preparing", parent_order_id: "p1" },
    ],
    parentOrders: [
      { id: "p1", order_code: "FB-P1", user_id: "cust-1", rider_id: "rider-1", status: "preparing", payment_status: "cod_due" },
    ],
    riders: [{ id: "rider-1", user_id: "rider-user" }],
    restaurants: [
      { id: "r1", owner_user_id: "partner-1", name: "Kitchen" },
      { id: "r2", owner_user_id: "partner-2", name: "Bakery" },
    ],
    messages: [],
  };
}

class FakeStmt {
  constructor(private readonly fx: FixtureData, private readonly sql: string, private readonly binds: unknown[] = []) {}
  bind(...binds: unknown[]): FakeStmt { return new FakeStmt(this.fx, this.sql, binds); }

  async first<T>(): Promise<T | null> {
    const sql = this.sql;
    const b = this.binds;
    if (sql.includes("client_message_id")) {
      return (this.fx.messages.find((m) =>
        m.sender_user_id === b[0] &&
        (m.order_id === b[1] || m.parent_order_id === b[1]) &&
        m.client_message_id === b[2],
      ) ?? null) as T | null;
    }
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
      return { results: this.fx.orders.filter((o) => o.parent_order_id === b[0]).map((o) => ({ id: o.id, restaurant_id: o.restaurant_id, status: o.status })) as T[] };
    }
    if (sql.includes("FROM order_messages")) {
      // Binds end with [after, after, afterId, limit] (composite cursor).
      const limit = Number(b[b.length - 1] ?? 100);
      const afterId = String(b[b.length - 2] ?? "");
      const after = Number(b[b.length - 3] ?? 0);
      const inThread = (m: Row): boolean => {
        if (sql.includes("OR order_id IN")) {
          const subIds = this.fx.orders.filter((o) => o.parent_order_id === b[0]).map((o) => o.id);
          return m.parent_order_id === b[0] || subIds.includes(String(m.order_id));
        }
        if (sql.includes("parent_order_id = ?")) return m.parent_order_id === b[0];
        return m.order_id === b[0];
      };
      const pastCursor = (m: Row) =>
        Number(m.created_at) > after || (Number(m.created_at) === after && String(m.id) > afterId);
      const rows = this.fx.messages
        .filter((m) => inThread(m) && pastCursor(m))
        .sort((x, y) => Number(x.created_at) - Number(y.created_at) || String(x.id).localeCompare(String(y.id)))
        .slice(0, limit)
        .map((m) => ({
          id: m.id, sender_user_id: m.sender_user_id, sender_role: m.sender_role,
          body: m.body, created_at: m.created_at,
          order_id: m.order_id ?? null, parent_order_id: m.parent_order_id ?? null,
        }));
      return { results: rows as T[] };
    }
    return { results: [] };
  }

  async run(): Promise<{ success: true; meta: { changes: number } }> {
    if (this.sql.includes("INSERT INTO order_messages")) {
      const b = this.binds;
      const isParent = this.sql.includes("VALUES (?, NULL, ?");
      const clientMessageId = (b[6] ?? null) as string | null;
      if (clientMessageId) {
        const duplicate = this.fx.messages.some(
          (m) => m.sender_user_id === b[2] && (m.order_id === b[1] || m.parent_order_id === b[1]) && m.client_message_id === clientMessageId,
        );
        if (duplicate) throw new Error("D1_ERROR: UNIQUE constraint failed: order_messages.sender_user_id, order_messages.order_id, order_messages.client_message_id");
      }
      this.fx.messages.push({
        id: b[0],
        order_id: isParent ? null : b[1],
        parent_order_id: isParent ? b[1] : null,
        sender_user_id: b[2],
        sender_role: b[3],
        body: b[4],
        created_at: b[5],
        client_message_id: clientMessageId,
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

  it("keeps both sides of a shared-account conversation distinct and rejects impersonation", async () => {
    const fx = baseFixture();
    for (const workspace of ["rider", "restaurant", "admin"]) {
      expect((await send(fx, "cust-1", "customer", "o1", { body: "hi", workspace })).status).toBe(403);
    }
    fx.riders[0].user_id = "cust-1";
    fx.restaurants[0].owner_user_id = "cust-1";
    for (const target of ["o1", "p1"]) {
      for (const workspace of ["customer", "rider"]) {
        const res = await send(fx, "cust-1", "customer", target, { body: "hi", workspace, clientMessageId: `msg-${workspace}` });
        expect(res.status).toBe(201);
        expect(await res.json()).toMatchObject({ message: { senderRole: workspace, isMine: true } });
      }
      const conflict = await send(fx, "cust-1", "customer", target, { body: "hi", workspace: "customer", clientMessageId: "msg-rider" });
      expect(conflict.status).toBe(409);
      const history = await (await list(fx, "cust-1", "customer", target)).json() as { messages: Row[] };
      expect(history.messages.map(m => m.senderRole).sort()).toEqual(["customer", "rider"]);
    }
    const shop = { workspace: "restaurant", body: "ready" };
    expect((await send(fx, "cust-1", "customer", "p1", shop)).status).toBe(403);
    expect(await (await send(fx, "cust-1", "customer", "o1", shop)).json())
      .toMatchObject({ message: { senderRole: "restaurant", vendorName: "Kitchen" } });
  });

  it("customer, restaurant and rider can post and read a single-order conversation with roles + isMine", async ({ onTestFinished }) => {
    // Distinct timestamps: same-millisecond posts are sorted by random id.
    let time = NOW;
    const clock = vi.spyOn(Date, "now").mockImplementation(() => time++);
    onTestFinished(() => { clock.mockRestore(); });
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

  it("P5: vendor threads are sub-order scoped; parent id is the delivery thread (restaurants denied)", async ({ onTestFinished }) => {
    let time = NOW;
    const clock = vi.spyOn(Date, "now").mockImplementation(() => time++);
    onTestFinished(() => { clock.mockRestore(); });
    const fx = baseFixture();
    // Restaurant posts via ITS sub-order thread, not the parent id.
    expect((await send(fx, "partner-1", "restaurant", "sub-1", { body: "Sub order ready" })).status).toBe(201);
    // Rider posts to the parent delivery thread.
    expect((await send(fx, "rider-user", "rider", "p1", { body: "Departing after pickup" })).status).toBe(201);
    expect(fx.messages.find((m) => m.sender_role === "restaurant")).toMatchObject({ order_id: "sub-1", parent_order_id: null });
    expect(fx.messages.find((m) => m.sender_role === "rider")).toMatchObject({ order_id: null, parent_order_id: "p1" });

    // Customer reading the parent id gets the merged timeline (party to all threads).
    const asCustomer = await list(fx, "cust-1", "customer", "p1");
    const body = (await asCustomer.json()) as { kind: string; messages: Row[] };
    expect(body.kind).toBe("parent");
    expect(body.messages.map((m) => m.senderRole)).toEqual(["restaurant", "rider"]);
  });

  it("P5 cross-vendor denial: vendor B cannot read or post in vendor A's thread or the parent thread", async () => {
    const fx = baseFixture();
    expect((await send(fx, "partner-1", "restaurant", "sub-1", { body: "Private for kitchen one" })).status).toBe(201);
    expect((await send(fx, "partner-2", "restaurant", "sub-2", { body: "Private for bakery" })).status).toBe(201);

    // Parent delivery thread: denied to BOTH vendors (404, no existence leak).
    expect((await list(fx, "partner-1", "restaurant", "p1")).status).toBe(404);
    expect((await list(fx, "partner-2", "restaurant", "p1")).status).toBe(404);
    expect((await send(fx, "partner-1", "restaurant", "p1", { body: "hello?" })).status).toBe(404);
    // Each vendor's thread: only its own messages, cross-reads denied.
    expect((await list(fx, "partner-2", "restaurant", "sub-1")).status).toBe(404);
    expect((await list(fx, "partner-1", "restaurant", "sub-2")).status).toBe(404);
    const ownB = await list(fx, "partner-2", "restaurant", "sub-2");
    expect(ownB.status).toBe(200);
    expect(((await ownB.json()) as { messages: Row[] }).messages.map((m) => m.body)).toEqual(["Private for bakery"]);
    const ownA = await list(fx, "partner-1", "restaurant", "sub-1");
    expect(((await ownA.json()) as { messages: Row[] }).messages.map((m) => m.body)).toEqual(["Private for kitchen one"]);
  });

  it("P5 vendor routing: customer post with vendorOrderId lands only in that vendor's thread", async () => {
    const fx = baseFixture();
    const res = await send(fx, "cust-1", "customer", "p1", { body: "Extra spicy please", vendorOrderId: "sub-2" });
    expect(res.status).toBe(201);
    expect(fx.messages[0]).toMatchObject({ order_id: "sub-2", parent_order_id: null, sender_role: "customer" });

    const bThread = await list(fx, "partner-2", "restaurant", "sub-2");
    expect(((await bThread.json()) as { messages: Row[] }).messages.map((m) => m.body)).toEqual(["Extra spicy please"]);
    const aThread = await list(fx, "partner-1", "restaurant", "sub-1");
    expect(((await aThread.json()) as { messages: Row[] }).messages).toEqual([]);
    // Customer merged parent view still sees it.
    const merged = await list(fx, "cust-1", "customer", "p1");
    expect(((await merged.json()) as { messages: Row[] }).messages.map((m) => m.body)).toEqual(["Extra spicy please"]);
    // Unknown vendorOrderId is a plain 404.
    expect((await send(fx, "cust-1", "customer", "p1", { body: "hi", vendorOrderId: "nope" })).status).toBe(404);
  });

  it("P3 metadata: merged parent reads tag vendor/delivery threads and expose replyable vendor list", async () => {
    const fx = baseFixture();
    // Distinct timestamps keep merged-timeline ordering deterministic instead
    // of relying on random UUID tie-breaks within the same millisecond.
    let tick = NOW + 100_000;
    const nowSpy = vi.spyOn(Date, "now").mockImplementation(() => (tick += 1_000));
    let fromVendor, fromRider, reply;
    try {
      fromVendor = await send(fx, "partner-2", "restaurant", "sub-2", { body: "Bakery packing now", clientMessageId: "vendor-msg-0001" });
      expect(fromVendor.status).toBe(201);
      const vendorBody = (await fromVendor.json()) as { message: Row };
      expect(vendorBody.message).toMatchObject({
        threadKind: "vendor",
        threadId: "sub-2",
        vendorOrderId: "sub-2",
        vendorName: "Bakery",
      });
      fromRider = await send(fx, "rider-user", "rider", "p1", { body: "On my way", clientMessageId: "rider-msg-0001" });
      expect(fromRider.status).toBe(201);
      expect(((await fromRider.json()) as { message: Row }).message).toMatchObject({
        threadKind: "delivery",
        threadId: "p1",
        vendorOrderId: null,
        vendorName: null,
      });
      reply = await send(fx, "cust-1", "customer", "p1", {
        body: "Please add extra napkins",
        vendorOrderId: "sub-2",
        clientMessageId: "cust-reply-0001",
      });
      expect(reply.status).toBe(201);
      expect(((await reply.json()) as { message: Row }).message).toMatchObject({
        threadKind: "vendor",
        threadId: "sub-2",
        vendorOrderId: "sub-2",
        vendorName: "Bakery",
      });
    } finally {
      nowSpy.mockRestore();
    }

    const merged = await list(fx, "cust-1", "customer", "p1");
    expect(merged.status).toBe(200);
    const body = (await merged.json()) as {
      messages: Row[];
      vendors: Array<{ vendorOrderId: string; restaurantId: string; restaurantName: string; status: string }>;
    };
    expect(body.vendors).toEqual([
      { vendorOrderId: "sub-1", restaurantId: "r1", restaurantName: "Kitchen", status: "preparing" },
      { vendorOrderId: "sub-2", restaurantId: "r2", restaurantName: "Bakery", status: "preparing" },
    ]);
    expect(body.messages.map((m) => [m.body, m.threadKind, m.vendorOrderId, m.vendorName])).toEqual([
      ["Bakery packing now", "vendor", "sub-2", "Bakery"],
      ["On my way", "delivery", null, null],
      ["Please add extra napkins", "vendor", "sub-2", "Bakery"],
    ]);
    // The private reply is delivered only to the bakery's own sub thread.
    const bakery = await list(fx, "partner-2", "restaurant", "sub-2");
    expect(((await bakery.json()) as { messages: Row[] }).messages.map((m) => m.body)).toEqual([
      "Bakery packing now",
      "Please add extra napkins",
    ]);
    const kitchen = await list(fx, "partner-1", "restaurant", "sub-1");
    expect(((await kitchen.json()) as { messages: Row[] }).messages).toEqual([]);
  });

  it("terminal policy: cancelled orders are read-only for sends (409 chat_closed), history stays readable", async () => {
    const fx = baseFixture();
    fx.orders.push({ id: "o-cancelled", order_code: "FB-C1", user_id: "cust-1", restaurant_id: "r1", rider_id: null, status: "cancelled", parent_order_id: null });
    fx.messages.push({ id: "m-old", order_id: "o-cancelled", parent_order_id: null, sender_user_id: "cust-1", sender_role: "customer", body: "before cancel", created_at: NOW - DAY });
    const sendRes = await send(fx, "cust-1", "customer", "o-cancelled", { body: "still there?" });
    expect(sendRes.status).toBe(409);
    expect(await sendRes.json()).toEqual({ error: "chat_closed" });
    const read = await list(fx, "cust-1", "customer", "o-cancelled");
    expect(read.status).toBe(200);
    expect(((await read.json()) as { messages: Row[] }).messages).toHaveLength(1);
  });

  it("send idempotency: same clientMessageId replays without duplicating; different body conflicts", async () => {
    const fx = baseFixture();
    const first = await send(fx, "cust-1", "customer", "o1", { body: "gate code 1234", clientMessageId: "client-msg-0001" });
    expect(first.status).toBe(201);
    const firstBody = (await first.json()) as { message: Row };
    const replay = await send(fx, "cust-1", "customer", "o1", { body: "gate code 1234", clientMessageId: "client-msg-0001" });
    expect(replay.status).toBe(200);
    const replayBody = (await replay.json()) as { message: Row; replayed: boolean };
    expect(replayBody.replayed).toBe(true);
    expect(replayBody.message.id).toBe(firstBody.message.id);
    expect(fx.messages).toHaveLength(1);

    const conflict = await send(fx, "cust-1", "customer", "o1", { body: "different text", clientMessageId: "client-msg-0001" });
    expect(conflict.status).toBe(409);
    expect(await conflict.json()).toEqual({ error: "client_message_id_conflict" });
    expect(fx.messages).toHaveLength(1);
  });

  it("composite cursor: same-millisecond neighbours are never skipped (M4)", async () => {
    const fx = baseFixture();
    const ts = NOW - 1000;
    fx.messages.push(
      { id: "m-a", order_id: "o1", parent_order_id: null, sender_user_id: "cust-1", sender_role: "customer", body: "a", created_at: ts },
      { id: "m-b", order_id: "o1", parent_order_id: null, sender_user_id: "partner-1", sender_role: "restaurant", body: "b", created_at: ts },
      { id: "m-c", order_id: "o1", parent_order_id: null, sender_user_id: "rider-user", sender_role: "rider", body: "c", created_at: ts },
    );
    const res = await list(fx, "cust-1", "customer", "o1", `?after=${ts}&afterId=m-a`);
    expect(((await res.json()) as { messages: Row[] }).messages.map((m) => m.body)).toEqual(["b", "c"]);
    const next = await list(fx, "cust-1", "customer", "o1", `?after=${ts}&afterId=m-b`);
    expect(((await next.json()) as { messages: Row[] }).messages.map((m) => m.body)).toEqual(["c"]);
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

    const res = await list(fx, "cust-1", "customer", "o1", `?after=${NOW - 3000}&afterId=m1`);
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
