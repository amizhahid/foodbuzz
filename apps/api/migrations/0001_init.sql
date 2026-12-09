-- FoodBuzz initial schema (D1 / SQLite). Money = integer poisha (1/100 BDT).
-- Delivery: delivery_mode on restaurants + delivery_type snapshot per order (PLATFORM | RESTAURANT).
-- Payments: COD | manual bKash/Nagad claims (payment_claims) now; official API refs can reuse payments later.

CREATE TABLE users (
  id TEXT PRIMARY KEY,
  email TEXT NOT NULL UNIQUE,
  display_name TEXT,
  phone TEXT,
  role TEXT NOT NULL DEFAULT 'customer' CHECK (role IN ('customer','restaurant','rider','admin')),
  avatar_url TEXT,
  is_active INTEGER NOT NULL DEFAULT 1,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE TABLE addresses (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  label TEXT,
  address_text TEXT NOT NULL,
  area TEXT,
  lat REAL,
  lng REAL,
  is_default INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_addresses_user ON addresses(user_id);

CREATE TABLE otp_codes (
  id TEXT PRIMARY KEY,
  email TEXT NOT NULL,
  code_hash TEXT NOT NULL,
  attempts INTEGER NOT NULL DEFAULT 0,
  expires_at INTEGER NOT NULL,
  consumed_at INTEGER,
  requested_ip_hash TEXT,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_otp_email_created ON otp_codes(email, created_at);
CREATE INDEX idx_otp_ip_created ON otp_codes(requested_ip_hash, created_at);

CREATE TABLE refresh_tokens (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  token_hash TEXT NOT NULL UNIQUE,
  expires_at INTEGER NOT NULL,
  revoked_at INTEGER,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_refresh_user ON refresh_tokens(user_id);

CREATE TABLE delivery_zones (
  id TEXT PRIMARY KEY,
  name TEXT NOT NULL,
  polygon_json TEXT NOT NULL,
  fee_base_poisha INTEGER NOT NULL DEFAULT 0,
  fee_per_km_poisha INTEGER NOT NULL DEFAULT 0,
  avg_speed_kmh REAL NOT NULL DEFAULT 20,
  is_active INTEGER NOT NULL DEFAULT 1,
  created_at INTEGER NOT NULL
);

CREATE TABLE restaurants (
  id TEXT PRIMARY KEY,
  owner_user_id TEXT REFERENCES users(id),
  name TEXT NOT NULL,
  slug TEXT NOT NULL UNIQUE,
  description TEXT,
  image_url TEXT,
  address_text TEXT,
  lat REAL,
  lng REAL,
  zone_id TEXT REFERENCES delivery_zones(id),
  delivery_mode TEXT NOT NULL DEFAULT 'both' CHECK (delivery_mode IN ('platform','restaurant','both')),
  commission_percent REAL NOT NULL DEFAULT 15,
  is_open INTEGER NOT NULL DEFAULT 1,
  is_active INTEGER NOT NULL DEFAULT 1,
  rating_avg REAL NOT NULL DEFAULT 0,
  rating_count INTEGER NOT NULL DEFAULT 0,
  min_order_poisha INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX idx_restaurants_active_rating ON restaurants(is_active, rating_avg DESC);

CREATE TABLE categories (
  id TEXT PRIMARY KEY,
  restaurant_id TEXT REFERENCES restaurants(id) ON DELETE CASCADE,
  name TEXT NOT NULL,
  image_url TEXT,
  sort_order INTEGER NOT NULL DEFAULT 0
);
CREATE INDEX idx_categories_restaurant ON categories(restaurant_id, sort_order);

CREATE TABLE menu_items (
  id TEXT PRIMARY KEY,
  restaurant_id TEXT NOT NULL REFERENCES restaurants(id) ON DELETE CASCADE,
  category_id TEXT REFERENCES categories(id) ON DELETE SET NULL,
  name TEXT NOT NULL,
  description TEXT,
  price_poisha INTEGER NOT NULL DEFAULT 0,
  image_url TEXT,
  is_veg INTEGER NOT NULL DEFAULT 0,
  is_available INTEGER NOT NULL DEFAULT 1,
  sort_order INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX idx_menu_restaurant ON menu_items(restaurant_id, sort_order);

CREATE TABLE modifier_groups (
  id TEXT PRIMARY KEY,
  menu_item_id TEXT NOT NULL REFERENCES menu_items(id) ON DELETE CASCADE,
  name TEXT NOT NULL,
  min_select INTEGER NOT NULL DEFAULT 0,
  max_select INTEGER NOT NULL DEFAULT 1,
  sort_order INTEGER NOT NULL DEFAULT 0
);

CREATE TABLE modifier_options (
  id TEXT PRIMARY KEY,
  group_id TEXT NOT NULL REFERENCES modifier_groups(id) ON DELETE CASCADE,
  name TEXT NOT NULL,
  price_delta_poisha INTEGER NOT NULL DEFAULT 0,
  is_available INTEGER NOT NULL DEFAULT 1
);

CREATE TABLE promos (
  id TEXT PRIMARY KEY,
  code TEXT NOT NULL UNIQUE,
  description TEXT,
  type TEXT NOT NULL CHECK (type IN ('percent','flat','free_delivery')),
  value INTEGER NOT NULL DEFAULT 0,
  max_discount_poisha INTEGER,
  min_order_poisha INTEGER NOT NULL DEFAULT 0,
  starts_at INTEGER,
  ends_at INTEGER,
  usage_limit INTEGER,
  used_count INTEGER NOT NULL DEFAULT 0,
  is_active INTEGER NOT NULL DEFAULT 1,
  created_at INTEGER NOT NULL
);

CREATE TABLE carts (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  restaurant_id TEXT REFERENCES restaurants(id) ON DELETE SET NULL,
  promo_id TEXT REFERENCES promos(id),
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  UNIQUE (user_id)
);

CREATE TABLE cart_items (
  id TEXT PRIMARY KEY,
  cart_id TEXT NOT NULL REFERENCES carts(id) ON DELETE CASCADE,
  menu_item_id TEXT NOT NULL REFERENCES menu_items(id),
  qty INTEGER NOT NULL DEFAULT 1,
  note TEXT,
  modifiers_json TEXT,
  unit_price_poisha INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);

CREATE TABLE riders (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL UNIQUE REFERENCES users(id) ON DELETE CASCADE,
  vehicle_type TEXT,
  vehicle_number TEXT,
  is_online INTEGER NOT NULL DEFAULT 0,
  is_verified INTEGER NOT NULL DEFAULT 0,
  is_active INTEGER NOT NULL DEFAULT 1,
  current_lat REAL,
  current_lng REAL,
  last_seen_at INTEGER,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE TABLE orders (
  id TEXT PRIMARY KEY,
  order_code TEXT NOT NULL UNIQUE,
  user_id TEXT NOT NULL REFERENCES users(id),
  restaurant_id TEXT NOT NULL REFERENCES restaurants(id),
  address_id TEXT REFERENCES addresses(id),
  address_text TEXT,
  lat REAL,
  lng REAL,
  customer_name TEXT,
  customer_phone TEXT,
  delivery_instructions TEXT,
  subtotal_poisha INTEGER NOT NULL DEFAULT 0,
  discount_poisha INTEGER NOT NULL DEFAULT 0,
  delivery_fee_poisha INTEGER NOT NULL DEFAULT 0,
  total_poisha INTEGER NOT NULL DEFAULT 0,
  promo_id TEXT REFERENCES promos(id),
  payment_method TEXT NOT NULL DEFAULT 'cod' CHECK (payment_method IN ('cod','bkash','nagad')),
  payment_status TEXT NOT NULL DEFAULT 'cod_due' CHECK (payment_status IN ('cod_due','unpaid','pending_verification','paid','refunded','partially_refunded')),
  status TEXT NOT NULL DEFAULT 'placed' CHECK (status IN ('placed','accepted','rejected','preparing','ready','picked_up','on_the_way','delivered','cancelled')),
  delivery_type TEXT NOT NULL CHECK (delivery_type IN ('platform','restaurant')),
  rider_id TEXT REFERENCES riders(id),
  restaurant_rider_name TEXT,
  restaurant_rider_phone TEXT,
  tracking_token_hash TEXT,
  prep_time_min INTEGER,
  placed_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX idx_orders_user ON orders(user_id, placed_at DESC);
CREATE INDEX idx_orders_restaurant_status ON orders(restaurant_id, status);
CREATE INDEX idx_orders_status ON orders(status, placed_at);

CREATE TABLE order_items (
  id TEXT PRIMARY KEY,
  order_id TEXT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
  menu_item_id TEXT REFERENCES menu_items(id),
  name TEXT NOT NULL,
  unit_price_poisha INTEGER NOT NULL DEFAULT 0,
  qty INTEGER NOT NULL DEFAULT 1,
  modifiers_json TEXT,
  note TEXT
);
CREATE INDEX idx_order_items_order ON order_items(order_id);

CREATE TABLE order_events (
  id TEXT PRIMARY KEY,
  order_id TEXT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
  status TEXT NOT NULL,
  note TEXT,
  actor_type TEXT NOT NULL DEFAULT 'system',
  actor_id TEXT,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_order_events_order ON order_events(order_id, created_at);

-- Manual bKash/Nagad: customer submits TrxID, admin verifies before prep.
CREATE TABLE payment_claims (
  id TEXT PRIMARY KEY,
  order_id TEXT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
  method TEXT NOT NULL CHECK (method IN ('bkash','nagad')),
  trx_id TEXT NOT NULL,
  sender_number TEXT,
  amount_poisha INTEGER NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','verified','rejected')),
  verified_by TEXT REFERENCES users(id),
  verified_at INTEGER,
  reject_reason TEXT,
  created_at INTEGER NOT NULL,
  UNIQUE (method, trx_id)
);
CREATE INDEX idx_payment_claims_status ON payment_claims(status, created_at);

CREATE TABLE refunds (
  id TEXT PRIMARY KEY,
  order_id TEXT NOT NULL REFERENCES orders(id) ON DELETE CASCADE,
  payment_claim_id TEXT REFERENCES payment_claims(id),
  method TEXT NOT NULL,
  amount_poisha INTEGER NOT NULL DEFAULT 0,
  trx_id TEXT,
  status TEXT NOT NULL DEFAULT 'pending' CHECK (status IN ('pending','completed','rejected')),
  processed_by TEXT REFERENCES users(id),
  created_at INTEGER NOT NULL
);

CREATE TABLE reviews (
  id TEXT PRIMARY KEY,
  order_id TEXT NOT NULL UNIQUE REFERENCES orders(id) ON DELETE CASCADE,
  user_id TEXT NOT NULL REFERENCES users(id),
  restaurant_id TEXT NOT NULL REFERENCES restaurants(id),
  rating INTEGER NOT NULL CHECK (rating BETWEEN 1 AND 5),
  comment TEXT,
  created_at INTEGER NOT NULL
);

CREATE TABLE favourites (
  id TEXT PRIMARY KEY,
  user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
  restaurant_id TEXT NOT NULL REFERENCES restaurants(id) ON DELETE CASCADE,
  created_at INTEGER NOT NULL,
  UNIQUE (user_id, restaurant_id)
);

CREATE TABLE rider_payouts (
  id TEXT PRIMARY KEY,
  rider_id TEXT NOT NULL REFERENCES riders(id),
  period_start INTEGER NOT NULL,
  period_end INTEGER NOT NULL,
  amount_poisha INTEGER NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'pending',
  trx_id TEXT,
  created_at INTEGER NOT NULL
);

CREATE TABLE restaurant_payouts (
  id TEXT PRIMARY KEY,
  restaurant_id TEXT NOT NULL REFERENCES restaurants(id),
  period_start INTEGER NOT NULL,
  period_end INTEGER NOT NULL,
  order_count INTEGER NOT NULL DEFAULT 0,
  gross_poisha INTEGER NOT NULL DEFAULT 0,
  commission_poisha INTEGER NOT NULL DEFAULT 0,
  net_poisha INTEGER NOT NULL DEFAULT 0,
  status TEXT NOT NULL DEFAULT 'pending',
  trx_id TEXT,
  created_at INTEGER NOT NULL
);

CREATE TABLE notifications (
  id TEXT PRIMARY KEY,
  recipient_type TEXT NOT NULL,
  recipient_id TEXT NOT NULL,
  type TEXT NOT NULL,
  title TEXT,
  body TEXT,
  data_json TEXT,
  is_read INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL
);
CREATE INDEX idx_notifications_recipient ON notifications(recipient_type, recipient_id, is_read);

CREATE TABLE support_tickets (
  id TEXT PRIMARY KEY,
  user_id TEXT REFERENCES users(id),
  order_id TEXT REFERENCES orders(id),
  subject TEXT,
  body TEXT,
  status TEXT NOT NULL DEFAULT 'open',
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE TABLE audit_logs (
  id TEXT PRIMARY KEY,
  actor_type TEXT,
  actor_id TEXT,
  action TEXT NOT NULL,
  entity_type TEXT,
  entity_id TEXT,
  metadata_json TEXT,
  created_at INTEGER NOT NULL
);
