import { Hono } from "hono";
import type { Env } from "../env";

/**
 * The ONE global category registry (public read):
 *   GET /v1/categories -> active global categories in display order.
 *
 * Definitions live once in `global_categories`; every restaurant
 * references the same IDs (menu_items.global_category_id). Restaurant
 * custom categories remain separate rows in `categories` and are NOT
 * part of this registry. Management endpoints live under
 * /v1/admin/categories (admin-only); partners consume this read API.
 */

const app = new Hono<{ Bindings: Env }>();

export function slugifyCategory(title: string): string {
  const base = title.toLowerCase().replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 48);
  return base || "category";
}

export function serializeGlobalCategory(r: Record<string, unknown>) {
  return {
    id: r.id,
    name: r.name,
    description: r.description ?? null,
    imageUrl: r.image_url ?? null,
    sortOrder: r.sort_order,
    isActive: r.is_active === 1,
  };
}

app.get("/", async (c) => {
  const rows = await c.env.DB.prepare(
    "SELECT id, name, description, image_url, sort_order, is_active FROM global_categories WHERE is_active = 1 ORDER BY sort_order, name",
  ).all<Record<string, unknown>>();
  return c.json({ categories: (rows.results ?? []).map(serializeGlobalCategory) });
});

export default app;
