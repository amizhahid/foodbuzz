-- Make cart item identity unique so concurrent add requests can use an atomic
-- UPSERT instead of a read-then-write quantity update.
--
-- Older clients/requests may already have produced duplicate rows. Merge those
-- rows first, retaining the earliest row id and summing quantities. This keeps
-- existing cart contents rather than silently dropping duplicate lines.

UPDATE cart_items AS keeper
SET qty = (
  SELECT SUM(duplicate.qty)
  FROM cart_items AS duplicate
  WHERE duplicate.cart_id = keeper.cart_id
    AND duplicate.menu_item_id = keeper.menu_item_id
    AND IFNULL(duplicate.modifiers_json, '[]') = IFNULL(keeper.modifiers_json, '[]')
    AND IFNULL(duplicate.note, '') = IFNULL(keeper.note, '')
)
WHERE keeper.id IN (
  SELECT MIN(id)
  FROM cart_items
  GROUP BY cart_id, menu_item_id,
           IFNULL(modifiers_json, '[]'), IFNULL(note, '')
);

DELETE FROM cart_items
WHERE id NOT IN (
  SELECT MIN(id)
  FROM cart_items
  GROUP BY cart_id, menu_item_id,
           IFNULL(modifiers_json, '[]'), IFNULL(note, '')
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_cart_items_identity
ON cart_items (
  cart_id,
  menu_item_id,
  IFNULL(modifiers_json, '[]'),
  IFNULL(note, '')
);
