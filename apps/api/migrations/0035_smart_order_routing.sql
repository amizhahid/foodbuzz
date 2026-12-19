-- Smart order routing configuration and durable escalation state.
CREATE TABLE IF NOT EXISTS order_routing_settings (
  environment TEXT PRIMARY KEY CHECK (environment IN ('local','staging','production')),
  strategy TEXT NOT NULL DEFAULT 'parallel' CHECK (strategy IN ('restaurant_first','rider_first','parallel')),
  restaurant_response_timeout_sec INTEGER NOT NULL DEFAULT 180 CHECK (restaurant_response_timeout_sec BETWEEN 30 AND 1800),
  reminder_after_sec INTEGER NOT NULL DEFAULT 120 CHECK (reminder_after_sec BETWEEN 30 AND 1800),
  admin_alert_after_sec INTEGER NOT NULL DEFAULT 300 CHECK (admin_alert_after_sec BETWEEN 60 AND 3600),
  intervention_after_sec INTEGER NOT NULL DEFAULT 420 CHECK (intervention_after_sec BETWEEN 60 AND 7200),
  auto_escalation INTEGER NOT NULL DEFAULT 1 CHECK (auto_escalation IN (0,1)),
  auto_cancel_unresponsive INTEGER NOT NULL DEFAULT 0 CHECK (auto_cancel_unresponsive = 0),
  updated_by TEXT,
  updated_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS order_routing_state (
  -- One response per kitchen; rider offers still target the parent delivery.
  order_id TEXT PRIMARY KEY REFERENCES orders(id),
  parent_order_id TEXT REFERENCES parent_orders(id),
  strategy TEXT NOT NULL CHECK (strategy IN ('restaurant_first','rider_first','parallel')),
  reminder_due_at INTEGER NOT NULL,
  admin_alert_due_at INTEGER NOT NULL,
  intervention_due_at INTEGER NOT NULL,
  restaurant_deadline_at INTEGER NOT NULL,
  reminder_sent_at INTEGER,
  admin_alert_sent_at INTEGER,
  intervention_at INTEGER,
  resolved_at INTEGER,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_order_routing_state_deadline
  ON order_routing_state(restaurant_deadline_at, admin_alert_sent_at, resolved_at);
CREATE INDEX IF NOT EXISTS idx_order_routing_parent ON order_routing_state(parent_order_id);
CREATE TABLE IF NOT EXISTS order_routing_events (
  id TEXT PRIMARY KEY,
  order_id TEXT NOT NULL REFERENCES order_routing_state(order_id),
  event_type TEXT NOT NULL,
  actor_type TEXT NOT NULL CHECK (actor_type IN ('system','admin','restaurant','rider')),
  actor_id TEXT,
  note TEXT,
  created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_order_routing_events_order_created
  ON order_routing_events(order_id, created_at);
