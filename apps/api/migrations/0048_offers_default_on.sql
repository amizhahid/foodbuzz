-- Promotional notifications are on by default: existing customers who
-- never chose a preference get offersEnabled=true. An explicit customer
-- opt-out (offersEnabled=false) is preserved. New registrations rely on
-- the same absent-means-on semantics in parseSettings.
UPDATE users
SET settings_json = json_set(
      CASE WHEN json_valid(settings_json) THEN COALESCE(settings_json, '{}') ELSE '{}' END,
      '$.offersEnabled', json('true')),
    updated_at = updated_at
WHERE role = 'customer' AND deleted_at IS NULL
  AND (settings_json IS NULL
       OR (json_valid(settings_json)
           AND json_extract(settings_json, '$.offersEnabled') IS NULL));
