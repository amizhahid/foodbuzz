import { Hono } from "hono";
import type { Env } from "../env";
import { requireUser } from "../lib/auth";
import { randomId } from "../lib/crypto";
import { isValidLatLng } from "../lib/validate";

interface AddressRow {
  id: string;
  label: string | null;
  address_text: string;
  area: string | null;
  lat: number | null;
  lng: number | null;
  is_default: number;
}

const serialize = (a: AddressRow) => ({
  id: a.id,
  label: a.label,
  addressText: a.address_text,
  area: a.area,
  lat: a.lat,
  lng: a.lng,
  isDefault: a.is_default === 1,
});

const app = new Hono<{ Bindings: Env }>();

app.get("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const rows = await c.env.DB.prepare(
    "SELECT * FROM addresses WHERE user_id = ? ORDER BY is_default DESC, created_at DESC",
  )
    .bind(user.id)
    .all<AddressRow>();
  return c.json({ items: (rows.results ?? []).map(serialize) });
});

app.post("/", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const body = await c.req.json().catch(() => ({}));
  const b = body as Record<string, unknown>;
  const addressText = typeof b.addressText === "string" ? b.addressText.trim() : "";
  if (!addressText || addressText.length > 300) return c.json({ error: "address_text_required" }, 400);

  const hasLat = b.lat !== undefined && b.lat !== null;
  const hasLng = b.lng !== undefined && b.lng !== null;
  if ((hasLat || hasLng) && !isValidLatLng(b.lat, b.lng)) {
    return c.json({ error: "invalid_coordinates" }, 400);
  }
  const label = typeof b.label === "string" ? b.label.slice(0, 40) : null;
  const area = typeof b.area === "string" ? b.area.slice(0, 80) : null;

  const count = await c.env.DB.prepare("SELECT COUNT(*) AS n FROM addresses WHERE user_id = ?")
    .bind(user.id)
    .first<{ n: number }>();
  const isDefault = b.isDefault === true || (count?.n ?? 0) === 0;

  const id = randomId();
  const now = Date.now();
  if (isDefault) {
    await c.env.DB.prepare("UPDATE addresses SET is_default = 0 WHERE user_id = ?").bind(user.id).run();
  }
  await c.env.DB.prepare(
    "INSERT INTO addresses (id, user_id, label, address_text, area, lat, lng, is_default, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
  )
    .bind(id, user.id, label, addressText, area, hasLat ? (b.lat as number) : null, hasLng ? (b.lng as number) : null, isDefault ? 1 : 0, now)
    .run();

  const saved = await c.env.DB.prepare("SELECT * FROM addresses WHERE id = ?").bind(id).first<AddressRow>();
  return c.json({ address: saved ? serialize(saved) : null }, 201);
});

app.patch("/:id/default", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const id = c.req.param("id");
  const existing = await c.env.DB.prepare("SELECT * FROM addresses WHERE id = ? AND user_id = ?")
    .bind(id, user.id)
    .first<AddressRow>();
  if (!existing) return c.json({ error: "address_not_found" }, 404);
  await c.env.DB.batch([
    c.env.DB.prepare("UPDATE addresses SET is_default = 0 WHERE user_id = ?").bind(user.id),
    c.env.DB.prepare("UPDATE addresses SET is_default = 1 WHERE id = ? AND user_id = ?").bind(id, user.id),
  ]);
  const saved = await c.env.DB.prepare("SELECT * FROM addresses WHERE id = ?").bind(id).first<AddressRow>();
  return c.json({ address: saved ? serialize(saved) : null });
});

app.delete("/:id", async (c) => {
  const user = await requireUser(c);
  if (!user) return c.json({ error: "unauthorized" }, 401);
  const id = c.req.param("id");
  const existing = await c.env.DB.prepare("SELECT id FROM addresses WHERE id = ? AND user_id = ?")
    .bind(id, user.id)
    .first<{ id: string }>();
  if (!existing) return c.json({ error: "address_not_found" }, 404);
  await c.env.DB.batch([
    c.env.DB.prepare("UPDATE orders SET address_id = NULL WHERE address_id = ?").bind(id),
    c.env.DB.prepare("DELETE FROM addresses WHERE id = ?").bind(id),
  ]);
  return c.json({ ok: true });
});

export default app;
