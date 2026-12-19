-- Make cart item identity unique so concurrent add requests can use an atomic
-- UPSERT instead of a read-then-write quantity update.
--
-- 0025 already protects non-null snapshots. Preserve original rows for
-- recovery if a legacy NULL snapshot collides with [] on a local upgrade.
-- Never silently truncate a quantity above 20. Staging preflight additionally
-- requires zero duplicate groups before application.
CREATE TABLE IF NOT EXISTS cart_identity_legacy (
  id TEXT PRIMARY KEY, cart_id TEXT, menu_item_id TEXT, qty INTEGER, note TEXT,
  modifiers_json TEXT, unit_price_poisha INTEGER, created_at INTEGER,
  merged_qty INTEGER NOT NULL CHECK (merged_qty BETWEEN 1 AND 20)
);
INSERT INTO cart_identity_legacy
SELECT c.id,c.cart_id,c.menu_item_id,c.qty,c.note,c.modifiers_json,c.unit_price_poisha,c.created_at,g.total
FROM cart_items c JOIN (
  SELECT cart_id, menu_item_id, IFNULL(modifiers_json,'[]') AS mods, IFNULL(note,'') AS normalized_note,
         SUM(qty) AS total FROM cart_items
  GROUP BY cart_id, menu_item_id, IFNULL(modifiers_json,'[]'), IFNULL(note,'') HAVING COUNT(*) > 1
) g ON g.cart_id=c.cart_id AND g.menu_item_id=c.menu_item_id
  AND g.mods=IFNULL(c.modifiers_json,'[]') AND g.normalized_note=IFNULL(c.note,'');

UPDATE cart_items AS keeper
SET qty = (
  SELECT SUM(duplicate.qty)
  FROM cart_items AS duplicate
  WHERE duplicate.cart_id = keeper.cart_id
    AND duplicate.menu_item_id = keeper.menu_item_id
    AND IFNULL(duplicate.modifiers_json, '[]') = IFNULL(keeper.modifiers_json, '[]')
    AND IFNULL(duplicate.note, '') = IFNULL(keeper.note, '')
)
WHERE keeper.id IN (SELECT id FROM cart_identity_legacy) AND keeper.id IN (
  SELECT MIN(id)
  FROM cart_items
  GROUP BY cart_id, menu_item_id,
           IFNULL(modifiers_json, '[]'), IFNULL(note, '')
);

DELETE FROM cart_items
WHERE id IN (SELECT id FROM cart_identity_legacy) AND id NOT IN (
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
