-- Grocery stock tracking: per-item sale unit + quantity on hand, and
-- category visibility for grocery shops. Additive only; restaurant items
-- keep stock_quantity/unit NULL (untracked) and behave exactly as before.

ALTER TABLE menu_items ADD COLUMN unit TEXT;
ALTER TABLE menu_items ADD COLUMN stock_quantity REAL;
ALTER TABLE categories ADD COLUMN is_hidden INTEGER NOT NULL DEFAULT 0;
