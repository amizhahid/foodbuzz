-- Street Foods global category, matching the new "Street Foods" chip in the
-- customer Home category grid. Additive only (INSERT OR IGNORE into the
-- existing registry seeded by 0011); no schema change, no backfill — items
-- match the chip via the existing keyword/text search today, and partners/
-- admins can assign this global category to items through the existing
-- category management thereafter.

INSERT OR IGNORE INTO global_categories (id, name, description, sort_order, is_active, created_at, updated_at) VALUES
  ('street-food', 'Street Foods', 'Street stalls, chaat, fuchka and grab-and-go bites', 145, 1, 1735689600000, 1735689600000);
