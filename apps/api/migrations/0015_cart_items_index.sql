-- Cart loading used a full table scan: loadCartState filters cart_items
-- by cart_id (ORDER BY created_at) on every cart load, cart add, and
-- checkout, but cart_items had no index on cart_id. Cost grows with the
-- total number of cart rows ever created. Additive index only.

CREATE INDEX idx_cart_items_cart ON cart_items(cart_id, created_at);
