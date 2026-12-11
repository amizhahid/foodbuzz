import { Hono } from "hono";
import type { Env } from "../env";
import { isPromoCurrentlyValid, type PromoRow } from "./cart";
import { requireUser } from "../lib/auth";

const app = new Hono<{ Bindings: Env }>();

interface BannerRow {
  id: string;
  title: string;
  subtitle: string | null;
  image_url: string | null;
  cta_label: string | null;
  target_type: string;
  target_value: string | null;
  sort_order: number;
}

/** Public homepage slider banners (active only, ordered for display). */
app.get("/banners", async (c) => {
  try {
    const rows = await c.env.DB.prepare(
      `SELECT id, title, subtitle, image_url, cta_label, target_type, target_value, sort_order
       FROM home_banners WHERE is_active = 1 ORDER BY sort_order ASC, created_at ASC LIMIT 20`,
    ).all<BannerRow>();
    const items = (rows.results ?? []).map((b) => ({
      id: b.id,
      title: b.title,
      subtitle: b.subtitle,
      imageUrl: b.image_url,
      ctaLabel: b.cta_label,
      targetType: b.target_type,
      targetValue: b.target_value,
      sortOrder: b.sort_order,
    }));
    return c.json({ items });
  } catch {
    // Table not migrated yet (e.g. fresh production DB) — degrade to no slider.
    return c.json({ items: [] });
  }
});

/** Public coupons: currently-valid promos the homepage can advertise.
 * Customer-only eligibility: a valid session for a non-customer account
 * (rider / partner / admin) receives no customer promotions. Anonymous
 * public homepage use is unchanged. Role comes from the verified token's
 * user row server-side, never from a client-supplied field. */
app.get("/coupons", async (c) => {
  try {
    const caller = await requireUser(c);
    if (caller && caller.role !== "customer") return c.json({ items: [] });
    const rows = await c.env.DB.prepare(
      "SELECT * FROM promos WHERE is_active = 1 AND restaurant_id IS NULL ORDER BY created_at DESC LIMIT 20",
    ).all<PromoRow & { description: string | null }>();
    const now = Date.now();
    const items = (rows.results ?? [])
      .filter((p) => isPromoCurrentlyValid(p, now))
      .map((p) => ({
        code: p.code,
        description: p.description,
        type: p.type,
        value: p.value,
        maxDiscountPoisha: p.max_discount_poisha,
        minOrderPoisha: p.min_order_poisha,
        endsAt: p.ends_at,
      }));
    return c.json({ items });
  } catch {
    return c.json({ items: [] });
  }
});

export default app;
