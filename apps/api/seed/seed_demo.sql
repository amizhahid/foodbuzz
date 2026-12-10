-- Demo seed (idempotent-ish: safe to run once on a fresh DB).
-- Prices in poisha: 35000 = ৳350. One restaurant per delivery model.

INSERT OR IGNORE INTO delivery_zones (id, name, polygon_json, fee_base_poisha, fee_per_km_poisha, avg_speed_kmh, is_active, created_at)
VALUES ('zone-mirpur', 'Mirpur demo zone', '[[90.35,23.78],[90.40,23.78],[90.40,23.83],[90.35,23.83]]', 4000, 1500, 20, 1, 1700000000000);

INSERT OR IGNORE INTO restaurants (id, name, slug, description, address_text, lat, lng, zone_id, delivery_mode, commission_percent, rating_avg, rating_count, min_order_poisha, created_at, updated_at)
VALUES
  ('rest-1', 'Sultan Biryani House', 'sultan-biryani-house', 'Kacchi & tehari classics', 'Mirpur 10, Dhaka', 23.8069, 90.3687, 'zone-mirpur', 'both', 15, 4.8, 1204, 15000, 1700000000000, 1700000000000),
  ('rest-2', 'Burger Barn', 'burger-barn', 'Smash burgers & fries (platform riders only)', 'Mirpur 11, Dhaka', 23.8280, 90.3650, 'zone-mirpur', 'platform', 18, 4.6, 842, 20000, 1700000000000, 1700000000000),
  ('rest-3', 'Green Bowl', 'green-bowl', 'Salads & healthy bowls (restaurant delivery)', 'Pallabi, Dhaka', 23.8350, 90.3550, 'zone-mirpur', 'restaurant', 10, 4.7, 517, 25000, 1700000000000, 1700000000000);

INSERT OR IGNORE INTO categories (id, restaurant_id, name, sort_order) VALUES
  ('cat-1a', 'rest-1', 'Biryani', 1), ('cat-1b', 'rest-1', 'Sides', 2),
  ('cat-2a', 'rest-2', 'Burgers', 1), ('cat-2b', 'rest-2', 'Fries', 2),
  ('cat-3a', 'rest-3', 'Bowls', 1);

INSERT OR IGNORE INTO menu_items (id, restaurant_id, category_id, name, description, price_poisha, is_veg, is_available, sort_order, created_at, updated_at)
VALUES
  ('item-1', 'rest-1', 'cat-1a', 'Kacchi Biryani (Beef)', 'With aloo and salad', 35000, 0, 1, 1, 1700000000000, 1700000000000),
  ('item-2', 'rest-1', 'cat-1a', 'Tehari (Chicken)', 'Old Dhaka style', 30000, 0, 1, 2, 1700000000000, 1700000000000),
  ('item-3', 'rest-1', 'cat-1b', 'Borhani', 'Sweet spicy yogurt drink', 8000, 1, 1, 3, 1700000000000, 1700000000000),
  ('item-4', 'rest-2', 'cat-2a', 'Double Smash Burger', 'Two patties, cheddar, house sauce', 42000, 0, 1, 1, 1700000000000, 1700000000000),
  ('item-5', 'rest-2', 'cat-2b', 'Loaded Fries', 'Cheese sauce & jalapeño', 18000, 1, 1, 2, 1700000000000, 1700000000000),
  ('item-6', 'rest-3', 'cat-3a', 'Grilled Chicken Buddha Bowl', 'Quinoa, veggies, tahini', 45000, 0, 1, 1, 1700000000000, 1700000000000);

-- Demo modifier: extra cheese on the smash burger (+৳50, pick at most 1... used by menu/cart tests)
INSERT OR IGNORE INTO modifier_groups (id, menu_item_id, name, min_select, max_select, sort_order)
VALUES ('mg-1', 'item-4', 'Add extras', 0, 3, 1);
INSERT OR IGNORE INTO modifier_options (id, group_id, name, price_delta_poisha, is_available)
VALUES ('mo-1', 'mg-1', 'Extra cheese slice', 5000, 1),
       ('mo-2', 'mg-1', 'Caramelised onions', 2500, 1);

-- Demo accounts (log in with these emails via OTP in local dev):
-- partner@foodbuzz.demo (owns rest-1), rider@foodbuzz.demo (seed rider), admin@foodbuzz.demo (admin)
INSERT OR IGNORE INTO users (id, email, display_name, role, is_active, created_at, updated_at) VALUES
  ('user-partner', 'partner@foodbuzz.demo', 'Demo Restaurant Partner', 'restaurant', 1, 1700000000000, 1700000000000),
  ('user-rider', 'rider@foodbuzz.demo', 'Demo Rider', 'rider', 1, 1700000000000, 1700000000000),
  ('user-admin', 'admin@foodbuzz.demo', 'Demo Admin', 'admin', 1, 1700000000000, 1700000000000);
UPDATE restaurants SET owner_user_id = 'user-partner' WHERE id = 'rest-1';
INSERT OR IGNORE INTO riders (id, user_id, vehicle_type, vehicle_number, is_online, is_verified, is_active, current_lat, current_lng, last_seen_at, created_at, updated_at)
VALUES ('seed-rider', 'user-rider', 'Motorbike', 'DHAKA-M-1234', 1, 1, 1, 23.8100, 90.3700, 1700000000000, 1700000000000, 1700000000000);

INSERT OR IGNORE INTO promos (id, code, description, type, value, max_discount_poisha, min_order_poisha, is_active, created_at)
VALUES
  ('promo-1', 'WELCOME10', '10% off up to ৳100 on orders ৳300+', 'percent', 10, 10000, 30000, 1, 1700000000000),
  ('promo-2', 'FREEDEL', 'Free delivery on orders ৳500+', 'free_delivery', 0, NULL, 50000, 1, 1700000000000);

-- Chandpur launch zone + kitchen (added Phase 5: app currently serving Chandpur)
INSERT OR IGNORE INTO delivery_zones (id, name, polygon_json, fee_base_poisha, fee_per_km_poisha, avg_speed_kmh, is_active, created_at)
VALUES ('zone-chandpur', 'Chandpur town', '[[90.62,23.20],[90.72,23.20],[90.72,23.28],[90.62,23.28]]', 4000, 1500, 18, 1, 1700000000000);

INSERT OR IGNORE INTO restaurants (id, name, slug, description, address_text, lat, lng, zone_id, delivery_mode, commission_percent, rating_avg, rating_count, min_order_poisha, created_at, updated_at)
VALUES ('rest-4', 'Chandpur Kitchen', 'chandpur-kitchen', 'Home-style Bangladeshi favourites in Chandpur', 'Chandpur Sadar, Chandpur', 23.239157, 90.680671, 'zone-chandpur', 'both', 15, 0, 0, 15000, 1700000000000, 1700000000000);

INSERT OR IGNORE INTO categories (id, restaurant_id, name, sort_order) VALUES
  ('cat-4a', 'rest-4', 'Biryani', 1), ('cat-4b', 'rest-4', 'Sides', 2);

INSERT OR IGNORE INTO menu_items (id, restaurant_id, category_id, name, description, price_poisha, is_veg, is_available, sort_order, created_at, updated_at)
VALUES
  ('item-7', 'rest-4', 'cat-4a', 'Kacchi Biryani (Beef)', 'With aloo and salad', 35000, 0, 1, 1, 1700000000000, 1700000000000),
  ('item-8', 'rest-4', 'cat-4a', 'Chicken Biryani', 'Aromatic, with boiled egg', 28000, 0, 1, 2, 1700000000000, 1700000000000),
  ('item-9', 'rest-4', 'cat-4b', 'Mixed Vegetables', 'Seasonal vegetables, home style', 18000, 1, 1, 3, 1700000000000, 1700000000000);
