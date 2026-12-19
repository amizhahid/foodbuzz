-- Cart merge integrity: concurrent adds of the same line could both pass
-- the SELECT-then-INSERT merge check and create duplicate cart rows.
-- Merge historical duplicates (quantities summed, capped at the 20-per-line
-- limit the API enforces), keep the oldest row per merge key, then enforce
-- uniqueness so the INSERT path can conflict-and-retry into the atomic
-- increment path instead of creating a second row.
UPDATE cart_items
SET qty = MIN(qty + (
      SELECT COALESCE(SUM(qty), 0) FROM cart_items c2
      WHERE c2.cart_id = cart_items.cart_id
        AND c2.menu_item_id = cart_items.menu_item_id
        AND c2.modifiers_json IS cart_items.modifiers_json
        AND IFNULL(c2.note, '') = IFNULL(cart_items.note, '')
        AND c2.id != cart_items.id
    ), 20)
WHERE id = (
  SELECT MIN(id) FROM cart_items c4
  WHERE c4.cart_id = cart_items.cart_id
    AND c4.menu_item_id = cart_items.menu_item_id
    AND c4.modifiers_json IS cart_items.modifiers_json
    AND IFNULL(c4.note, '') = IFNULL(cart_items.note, '')
)
AND EXISTS (
  SELECT 1 FROM cart_items c3
  WHERE c3.cart_id = cart_items.cart_id
    AND c3.menu_item_id = cart_items.menu_item_id
    AND c3.modifiers_json IS cart_items.modifiers_json
    AND IFNULL(c3.note, '') = IFNULL(cart_items.note, '')
    AND c3.id != cart_items.id
);

DELETE FROM cart_items
WHERE EXISTS (
  SELECT 1 FROM cart_items c5
  WHERE c5.cart_id = cart_items.cart_id
    AND c5.menu_item_id = cart_items.menu_item_id
    AND c5.modifiers_json IS cart_items.modifiers_json
    AND IFNULL(c5.note, '') = IFNULL(cart_items.note, '')
    AND c5.id < cart_items.id
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_cart_items_merge_key
  ON cart_items(cart_id, menu_item_id, modifiers_json, IFNULL(note, ''));
