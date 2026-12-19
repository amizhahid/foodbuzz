-- Repair rider assignments mistakenly placed on individual sub-orders.
-- Admin assign/auto-dispatch could previously target a sub-order id directly,
-- setting orders.rider_id on ONE sub instead of parent_orders.rider_id. The
-- rider then saw a standalone sub card whose tap opened the parent detail
-- with the sub id -> 404 "Order not found".
-- Repair (additive, idempotent):
--  1) parents with no rider inherit the first assigned sub's rider;
--  2) still-open offers targeted at subs are cancelled (the parent engine
--     re-offers the whole delivery on next touchpoint);
--  3) subs never carry rider_id (parent owns the single rider; legacy
--     earnings already exclude parented subs, so no payment impact).

UPDATE parent_orders SET rider_id = (
  SELECT o.rider_id FROM orders o
  WHERE o.parent_order_id = parent_orders.id AND o.rider_id IS NOT NULL
  ORDER BY o.pickup_sequence ASC, o.placed_at ASC LIMIT 1
)
WHERE rider_id IS NULL
  AND EXISTS (
    SELECT 1 FROM orders o
    WHERE o.parent_order_id = parent_orders.id
      AND o.rider_id IS NOT NULL
      AND o.status NOT IN ('delivered', 'cancelled', 'rejected')
  );

UPDATE rider_assignment_offers
SET status = 'cancelled', updated_at = CAST(strftime('%s', 'now') AS INTEGER) * 1000
WHERE status = 'offered'
  AND order_id IN (SELECT id FROM orders WHERE parent_order_id IS NOT NULL);

UPDATE orders SET rider_id = NULL
WHERE parent_order_id IS NOT NULL AND rider_id IS NOT NULL;
