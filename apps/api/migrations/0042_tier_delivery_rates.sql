-- NULL preserves the historical base × plan multiplier until a tier rate is set.
-- Rollback: retain both nullable columns and restore the previous Worker.
ALTER TABLE delivery_reward_rates ADD COLUMN pro_points_per_100 INTEGER
  CHECK (pro_points_per_100 BETWEEN 0 AND 1000);
ALTER TABLE delivery_reward_rates ADD COLUMN plus_points_per_100 INTEGER
  CHECK (plus_points_per_100 BETWEEN 0 AND 1000);
