-- Phase 2: indexes for partner/admin/rider queries. Live GPS stays in Durable Objects (not D1).

CREATE INDEX idx_orders_rider_status ON orders(rider_id, status);
CREATE INDEX idx_orders_payment_status ON orders(payment_status, placed_at);
CREATE INDEX idx_orders_tracking_token ON orders(tracking_token_hash);
CREATE INDEX idx_riders_online ON riders(is_online, is_verified, is_active);
CREATE INDEX idx_menu_items_restaurant_avail ON menu_items(restaurant_id, is_available);
