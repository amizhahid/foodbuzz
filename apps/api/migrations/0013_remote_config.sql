-- Remote configuration service (additive): versioned, environment-keyed
-- app configuration with draft/publish/rollback + audit. Data-only JSON;
-- the server validates against a strict whitelist schema (see
-- routes/remoteConfig.ts) — no executable content is ever stored or served.

CREATE TABLE remote_config_versions (
  id TEXT PRIMARY KEY,
  environment TEXT NOT NULL,
  version INTEGER NOT NULL,
  status TEXT NOT NULL CHECK (status IN ('draft', 'published', 'superseded')),
  config_json TEXT NOT NULL,
  etag TEXT NOT NULL,
  note TEXT,
  created_by TEXT,
  created_at INTEGER NOT NULL,
  published_at INTEGER
);
CREATE UNIQUE INDEX idx_rc_env_version ON remote_config_versions(environment, version);
CREATE UNIQUE INDEX idx_rc_one_draft ON remote_config_versions(environment) WHERE status = 'draft';
CREATE INDEX idx_rc_env_status ON remote_config_versions(environment, status, version);

CREATE TABLE remote_config_current (
  environment TEXT PRIMARY KEY,
  version INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  updated_by TEXT
);

CREATE TABLE remote_config_audit (
  id TEXT PRIMARY KEY,
  environment TEXT NOT NULL,
  version INTEGER,
  action TEXT NOT NULL,
  actor_id TEXT,
  detail TEXT,
  created_at INTEGER NOT NULL
);

-- Seeded v1 defaults, one independent row-set per environment. Identical
-- safe content initially; staging/production diverge from here on.
INSERT INTO remote_config_versions (id, environment, version, status, config_json, etag, note, created_by, created_at, published_at) VALUES
  ('rc-seed-staging-v1', 'staging', 1, 'published',
   '{"version":1,"minimum_app_version":1,"features":{"featured_restaurants":true,"customer_reviews":true,"time_collections":true,"new_homepage":true,"announcements":true},"homepage":{"sections":[{"id":"nearby","type":"restaurant_carousel","visible":true,"title":"Restaurants Nearby","limit":10},{"id":"promotions","type":"promotion_carousel","visible":true,"title":"Promotions For You","limit":8},{"id":"collections","type":"time_collection","visible":true},{"id":"featured_restaurants","type":"restaurant_carousel","visible":true,"title":"Featured Restaurants","limit":10},{"id":"try_something_new","type":"restaurant_carousel","visible":true,"title":"Try Something New","limit":10},{"id":"featured_food","type":"product_carousel","visible":true,"title":"Featured Products","limit":10},{"id":"fast_delivery","type":"restaurant_carousel","visible":true,"title":"Fast Delivery","limit":10},{"id":"categories","type":"category_shortcuts","visible":true}],"announcement":{"visible":false,"message":"","imageUrl":null}},"theme":{"announcement_color":"#780020"}}',
   '"rc-staging-v1"', 'seed v1', NULL, 0, 0),
  ('rc-seed-production-v1', 'production', 1, 'published',
   '{"version":1,"minimum_app_version":1,"features":{"featured_restaurants":true,"customer_reviews":true,"time_collections":true,"new_homepage":true,"announcements":true},"homepage":{"sections":[{"id":"nearby","type":"restaurant_carousel","visible":true,"title":"Restaurants Nearby","limit":10},{"id":"promotions","type":"promotion_carousel","visible":true,"title":"Promotions For You","limit":8},{"id":"collections","type":"time_collection","visible":true},{"id":"featured_restaurants","type":"restaurant_carousel","visible":true,"title":"Featured Restaurants","limit":10},{"id":"try_something_new","type":"restaurant_carousel","visible":true,"title":"Try Something New","limit":10},{"id":"featured_food","type":"product_carousel","visible":true,"title":"Featured Products","limit":10},{"id":"fast_delivery","type":"restaurant_carousel","visible":true,"title":"Fast Delivery","limit":10},{"id":"categories","type":"category_shortcuts","visible":true}],"announcement":{"visible":false,"message":"","imageUrl":null}},"theme":{"announcement_color":"#780020"}}',
   '"rc-production-v1"', 'seed v1', NULL, 0, 0),
  ('rc-seed-local-v1', 'local', 1, 'published',
   '{"version":1,"minimum_app_version":1,"features":{"featured_restaurants":true,"customer_reviews":true,"time_collections":true,"new_homepage":true,"announcements":true},"homepage":{"sections":[{"id":"nearby","type":"restaurant_carousel","visible":true,"title":"Restaurants Nearby","limit":10},{"id":"promotions","type":"promotion_carousel","visible":true,"title":"Promotions For You","limit":8},{"id":"collections","type":"time_collection","visible":true},{"id":"featured_restaurants","type":"restaurant_carousel","visible":true,"title":"Featured Restaurants","limit":10},{"id":"try_something_new","type":"restaurant_carousel","visible":true,"title":"Try Something New","limit":10},{"id":"featured_food","type":"product_carousel","visible":true,"title":"Featured Products","limit":10},{"id":"fast_delivery","type":"restaurant_carousel","visible":true,"title":"Fast Delivery","limit":10},{"id":"categories","type":"category_shortcuts","visible":true}],"announcement":{"visible":false,"message":"","imageUrl":null}},"theme":{"announcement_color":"#780020"}}',
   '"rc-local-v1"', 'seed v1', NULL, 0, 0);

INSERT INTO remote_config_current (environment, version, updated_at, updated_by) VALUES
  ('staging', 1, 0, NULL),
  ('production', 1, 0, NULL),
  ('local', 1, 0, NULL);

INSERT INTO remote_config_audit (id, environment, version, action, actor_id, detail, created_at) VALUES
  ('rc-audit-seed-staging', 'staging', 1, 'seed', NULL, 'seed v1', 0),
  ('rc-audit-seed-production', 'production', 1, 'seed', NULL, 'seed v1', 0),
  ('rc-audit-seed-local', 'local', 1, 'seed', NULL, 'seed v1', 0);
