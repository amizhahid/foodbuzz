-- Demo seed (idempotent-ish: safe to run once on a fresh DB).
-- Prices in poisha: 35000 = ৳350. Prices are demo values for staging.
-- Restaurants are real Chandpur listings (Google Maps places data, Dec 2026):
-- names, addresses, coordinates and ratings are sourced from listings;
-- photos are Wikimedia Commons images loaded by URL (see image_url).

INSERT OR IGNORE INTO delivery_zones (id, name, polygon_json, fee_base_poisha, fee_per_km_poisha, avg_speed_kmh, is_active, created_at)
VALUES ('zone-mirpur', 'Mirpur demo zone', '[[90.35,23.78],[90.40,23.78],[90.40,23.83],[90.35,23.83]]', 4000, 1500, 20, 1, 1700000000000);

INSERT OR IGNORE INTO delivery_zones (id, name, polygon_json, fee_base_poisha, fee_per_km_poisha, avg_speed_kmh, is_active, created_at)
VALUES ('zone-chandpur', 'Chandpur town', '[[90.62,23.20],[90.72,23.20],[90.72,23.28],[90.62,23.28]]', 4000, 1500, 18, 1, 1700000000000);

INSERT OR IGNORE INTO restaurants (id, name, slug, description, image_url, address_text, lat, lng, zone_id, delivery_mode, commission_percent, rating_avg, rating_count, min_order_poisha, created_at, updated_at)
VALUES
  ('rest-kacchi-lovers', 'Kacchi Lovers', 'kacchi-lovers', 'Best kacchi in town — fluffy basmati rice and tender meat', 'https://thumb.wikimedia.org/wikipedia/commons/thumb/3/38/Dum_Biryani_Plate.jpg/960px-Dum_Biryani_Plate.jpg', 'Govt. College, Shaheed Raju Chatwar West Gate, Chandpur 3600', 23.229042, 90.658923, 'zone-chandpur', 'both', 15, 4.3, 48, 15000, 1700000000000, 1700000000000),
  ('rest-kacchi-dine', 'Kacchi Dine - Chandpur', 'kacchi-dine-chandpur', 'Kacchi with chicken roast, jali kabab and borhani', 'https://thumb.wikimedia.org/wikipedia/commons/thumb/3/35/Biryani_Home.jpg/960px-Biryani_Home.jpg', 'Chandpur 3600', 23.225284, 90.654412, 'zone-chandpur', 'both', 15, 4.7, 9, 15000, 1700000000000, 1700000000000),
  ('rest-taj', 'Taj Hotel & Restaurant', 'taj-hotel-restaurant', 'Bengali breakfast, lunch and dinner — famous Hari Biriyani and milk tea', 'https://thumb.wikimedia.org/wikipedia/commons/thumb/4/46/Darjeeling%2C_India%2C_Indian_Thali_meal.jpg/960px-Darjeeling%2C_India%2C_Indian_Thali_meal.jpg', 'Chandpur 3600 (Shahid Muktijoddha Rd area)', 23.226437, 90.656477, 'zone-chandpur', 'both', 15, 3.8, 692, 10000, 1700000000000, 1700000000000),
  ('rest-bangaliana', 'Bangaliana Restaurant & Catering', 'bangaliana-restaurant', 'Authentic Bengali food — grill kebab, tandoori, haleem and chicken grill', 'https://thumb.wikimedia.org/wikipedia/commons/thumb/5/5b/Lula_kebab_2.jpg/960px-Lula_kebab_2.jpg', '6MG4+GP2, Shahid Muktijoddha Rd, Chandpur', 23.22625, 90.656771, 'zone-chandpur', 'both', 15, 4.0, 24, 15000, 1700000000000, 1700000000000),
  ('rest-kalam', 'Kalam Biryani House', 'kalam-biryani-house', 'Pakistani-style biryani house in Chandpur', 'https://thumb.wikimedia.org/wikipedia/commons/thumb/2/23/A_home_made_plate_of_mutton_biryani_served_with_chicken_kassa_cooked_in_the_bengali_style.jpg/960px-A_home_made_plate_of_mutton_biryani_served_with_chicken_kassa_cooked_in_the_bengali_style.jpg', 'Chandpur', 23.232811, 90.663192, 'zone-chandpur', 'both', 15, 3.7, 75, 15000, 1700000000000, 1700000000000),
  ('rest-cafe-corner', 'Cafe Corner', 'cafe-corner-chandpur', 'Cafe restaurant at Corner Plaza on Shahid Muktijoddha Road', 'https://thumb.wikimedia.org/wikipedia/commons/thumb/2/2f/Tea_in_action.jpg/960px-Tea_in_action.jpg', 'Corner Plaza, Shahid Muktijoddha Rd, Chandpur 3600', 23.252116, 90.684359, 'zone-chandpur', 'both', 15, 4.0, 262, 10000, 1700000000000, 1700000000000);

INSERT OR IGNORE INTO categories (id, restaurant_id, name, sort_order) VALUES
  ('cat-kl-a', 'rest-kacchi-lovers', 'Biryani', 1), ('cat-kl-b', 'rest-kacchi-lovers', 'Sides', 2),
  ('cat-kd-a', 'rest-kacchi-dine', 'Biryani', 1), ('cat-kd-b', 'rest-kacchi-dine', 'Sides', 2),
  ('cat-taj-a', 'rest-taj', 'Bengali', 1), ('cat-taj-b', 'rest-taj', 'Tea & Drinks', 2),
  ('cat-ban-a', 'rest-bangaliana', 'Grill & Kebab', 1), ('cat-ban-b', 'rest-bangaliana', 'Specials', 2),
  ('cat-kal-a', 'rest-kalam', 'Biryani', 1),
  ('cat-cafe-a', 'rest-cafe-corner', 'Fast Food', 1), ('cat-cafe-b', 'rest-cafe-corner', 'Cafe', 2);

INSERT OR IGNORE INTO menu_items (id, restaurant_id, category_id, name, description, price_poisha, image_url, is_veg, is_available, sort_order, created_at, updated_at)
VALUES
  ('item-kl1', 'rest-kacchi-lovers', 'cat-kl-a', 'Kacchi Biryani (Beef)', 'Fluffy basmati rice, tender beef and aloo', 35000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/3/38/Dum_Biryani_Plate.jpg/960px-Dum_Biryani_Plate.jpg', 0, 1, 1, 1700000000000, 1700000000000),
  ('item-kl2', 'rest-kacchi-lovers', 'cat-kl-a', 'Chicken Biryani', 'Aromatic, with boiled egg', 30000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/3/35/Biryani_Home.jpg/960px-Biryani_Home.jpg', 0, 1, 2, 1700000000000, 1700000000000),
  ('item-kl3', 'rest-kacchi-lovers', 'cat-kl-b', 'Borhani', 'Sweet spicy yogurt drink', 8000, NULL, 1, 1, 3, 1700000000000, 1700000000000),
  ('item-kd1', 'rest-kacchi-dine', 'cat-kd-a', 'Kacchi Biryani (Chicken)', 'Spicy kacchi, family favourite', 32000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/2/23/A_home_made_plate_of_mutton_biryani_served_with_chicken_kassa_cooked_in_the_bengali_style.jpg/960px-A_home_made_plate_of_mutton_biryani_served_with_chicken_kassa_cooked_in_the_bengali_style.jpg', 0, 1, 1, 1700000000000, 1700000000000),
  ('item-kd2', 'rest-kacchi-dine', 'cat-kd-b', 'Chicken Roast', 'Rich roast gravy, wedding style', 38000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/2/2b/Chicken_Curry_9.jpg/960px-Chicken_Curry_9.jpg', 0, 1, 2, 1700000000000, 1700000000000),
  ('item-kd3', 'rest-kacchi-dine', 'cat-kd-b', 'Jali Kabab', 'Signature jali kabab', 18000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/5/5b/Lula_kebab_2.jpg/960px-Lula_kebab_2.jpg', 0, 1, 3, 1700000000000, 1700000000000),
  ('item-kd4', 'rest-kacchi-dine', 'cat-kd-b', 'Borhani', 'Sweet spicy yogurt drink', 8000, NULL, 1, 1, 4, 1700000000000, 1700000000000),
  ('item-taj1', 'rest-taj', 'cat-taj-a', 'Hari Biriyani', 'Chandpur special, served since ages', 30000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/5/5f/Shrimp_Biriyani.JPG/960px-Shrimp_Biriyani.JPG', 0, 1, 1, 1700000000000, 1700000000000),
  ('item-taj2', 'rest-taj', 'cat-taj-a', 'Bengali Thali', 'Rice, fish, vegetables and dal', 28000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/9/92/Thali_2.jpg/960px-Thali_2.jpg', 0, 1, 2, 1700000000000, 1700000000000),
  ('item-taj3', 'rest-taj', 'cat-taj-b', 'Special Milk Tea', 'Fresh milk tea, a Taj highlight', 6000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/1/1a/Lipton-mug-tea.jpg/960px-Lipton-mug-tea.jpg', 1, 1, 1, 1700000000000, 1700000000000),
  ('item-ban1', 'rest-bangaliana', 'cat-ban-a', 'Chicken Grill', 'Char-grilled, juicy and smoky', 42000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/f/ff/Kebab_Gerashi.jpg/960px-Kebab_Gerashi.jpg', 0, 1, 1, 1700000000000, 1700000000000),
  ('item-ban2', 'rest-bangaliana', 'cat-ban-a', 'Tandoori Platter', 'Mixed grill and kebab', 55000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/0/0a/Sultan_Kebab%2C_Sultan_Turkish_Restaurant%2C_Bussorah_Street_%28201928%29.jpg/960px-Sultan_Kebab%2C_Sultan_Turkish_Restaurant%2C_Bussorah_Street_%28201928%29.jpg', 0, 1, 2, 1700000000000, 1700000000000),
  ('item-ban3', 'rest-bangaliana', 'cat-ban-b', 'Haleem', 'Slow-cooked beef haleem', 22000, 'https://upload.wikimedia.org/wikipedia/commons/8/83/Haleem_02.jpg', 0, 1, 1, 1700000000000, 1700000000000),
  ('item-kal1', 'rest-kalam', 'cat-kal-a', 'Beef Biryani', 'Pakistani style, our speciality', 34000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/3/35/Biryani_Home.jpg/960px-Biryani_Home.jpg', 0, 1, 1, 1700000000000, 1700000000000),
  ('item-kal2', 'rest-kalam', 'cat-kal-a', 'Chicken Biryani', 'Aromatic and mildly spicy', 30000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/3/38/Dum_Biryani_Plate.jpg/960px-Dum_Biryani_Plate.jpg', 0, 1, 2, 1700000000000, 1700000000000),
  ('item-kal3', 'rest-kalam', 'cat-kal-a', 'Kacchi Biryani (Mutton)', 'Tender mutton, basmati rice', 38000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/2/23/A_home_made_plate_of_mutton_biryani_served_with_chicken_kassa_cooked_in_the_bengali_style.jpg/960px-A_home_made_plate_of_mutton_biryani_served_with_chicken_kassa_cooked_in_the_bengali_style.jpg', 0, 1, 3, 1700000000000, 1700000000000),
  ('item-caf1', 'rest-cafe-corner', 'cat-cafe-a', 'Chicken Burger', 'Crispy chicken, house sauce', 25000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/6/62/NCI_Visuals_Food_Hamburger.jpg/960px-NCI_Visuals_Food_Hamburger.jpg', 0, 1, 1, 1700000000000, 1700000000000),
  ('item-caf2', 'rest-cafe-corner', 'cat-cafe-b', 'Coffee', 'Freshly brewed cup', 12000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/4/45/A_small_cup_of_coffee.JPG/960px-A_small_cup_of_coffee.JPG', 1, 1, 1, 1700000000000, 1700000000000),
  ('item-caf3', 'rest-cafe-corner', 'cat-cafe-b', 'Milk Tea', 'Classic cafe milk tea', 6000, 'https://thumb.wikimedia.org/wikipedia/commons/thumb/2/2f/Tea_in_action.jpg/960px-Tea_in_action.jpg', 1, 1, 2, 1700000000000, 1700000000000);

-- Demo modifier: add extra meat / egg to the Kacchi Lovers kacchi (used by menu/cart tests)
INSERT OR IGNORE INTO modifier_groups (id, menu_item_id, name, min_select, max_select, sort_order)
VALUES ('mg-1', 'item-kl1', 'Add extras', 0, 3, 1);
INSERT OR IGNORE INTO modifier_options (id, group_id, name, price_delta_poisha, is_available)
VALUES ('mo-1', 'mg-1', 'Extra meat', 5000, 1),
       ('mo-2', 'mg-1', 'Boiled egg', 2000, 1);

-- Demo accounts (log in with these emails via OTP in local dev):
-- partner@foodbuzz.demo (owns rest-1), rider@foodbuzz.demo (seed rider), admin@foodbuzz.demo (admin)
INSERT OR IGNORE INTO users (id, email, display_name, role, is_active, created_at, updated_at) VALUES
  ('user-partner', 'partner@foodbuzz.demo', 'Demo Restaurant Partner', 'restaurant', 1, 1700000000000, 1700000000000),
  ('user-rider', 'rider@foodbuzz.demo', 'Demo Rider', 'rider', 1, 1700000000000, 1700000000000),
  ('user-admin', 'admin@foodbuzz.demo', 'Demo Admin', 'admin', 1, 1700000000000, 1700000000000);
UPDATE restaurants SET owner_user_id = 'user-partner' WHERE id = 'rest-kacchi-lovers';
INSERT OR IGNORE INTO riders (id, user_id, vehicle_type, vehicle_number, is_online, is_verified, is_active, current_lat, current_lng, last_seen_at, created_at, updated_at)
VALUES ('seed-rider', 'user-rider', 'Motorbike', 'DHAKA-M-1234', 1, 1, 1, 23.8100, 90.3700, 1700000000000, 1700000000000, 1700000000000);

INSERT OR IGNORE INTO promos (id, code, description, type, value, max_discount_poisha, min_order_poisha, is_active, created_at)
VALUES
  ('promo-1', 'WELCOME10', '10% off up to ৳100 on orders ৳300+', 'percent', 10, 10000, 30000, 1, 1700000000000),
  ('promo-2', 'FREEDEL', 'Free delivery on orders ৳500+', 'free_delivery', 0, NULL, 50000, 1, 1700000000000);

-- Default homepage slider banners (admin-editable in the admin panel).
INSERT OR IGNORE INTO home_banners (id, title, subtitle, image_url, cta_label, target_type, target_value, sort_order, is_active, created_at, updated_at)
VALUES
  ('banner-1', 'Biryani Festival', 'Kacchi, tehari & kebab — hot and fresh in Chandpur', 'https://thumb.wikimedia.org/wikipedia/commons/thumb/3/38/Dum_Biryani_Plate.jpg/960px-Dum_Biryani_Plate.jpg', 'Order biryani', 'category', 'biryani', 1, 1, 1700000000000, 1700000000000),
  ('banner-2', '10% OFF with WELCOME10', 'On orders ৳300+ — apply the code in your cart', 'https://thumb.wikimedia.org/wikipedia/commons/thumb/3/35/Biryani_Home.jpg/960px-Biryani_Home.jpg', 'Use WELCOME10', 'promo', 'WELCOME10', 2, 1, 1700000000000, 1700000000000),
  ('banner-3', 'Grill & kebab nights', 'Smoky tandoori platters and chicken grill', 'https://thumb.wikimedia.org/wikipedia/commons/thumb/f/ff/Kebab_Gerashi.jpg/960px-Kebab_Gerashi.jpg', 'See grill spots', 'category', 'kebab', 3, 1, 1700000000000, 1700000000000);

-- Retire the invented demo restaurants on existing databases (fresh DBs never insert them).
UPDATE restaurants SET is_active = 0 WHERE id IN ('rest-1', 'rest-2', 'rest-3', 'rest-4');
