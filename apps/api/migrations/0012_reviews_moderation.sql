-- Review system completion (additive): moderation + owner replies.
-- Existing reviews are all order-linked (verified purchase by
-- construction: reviews.order_id is NOT NULL UNIQUE). Rating
-- aggregates are recomputed from actual visible reviews so stored
-- rating_avg/rating_count always match the reviews table.

ALTER TABLE reviews ADD COLUMN is_hidden INTEGER NOT NULL DEFAULT 0;
ALTER TABLE reviews ADD COLUMN owner_reply TEXT;
ALTER TABLE reviews ADD COLUMN owner_reply_at INTEGER;
ALTER TABLE reviews ADD COLUMN moderated_by TEXT;
ALTER TABLE reviews ADD COLUMN moderation_reason TEXT;
ALTER TABLE reviews ADD COLUMN moderated_at INTEGER;

CREATE INDEX idx_reviews_restaurant_visible ON reviews(restaurant_id, is_hidden, created_at);

UPDATE restaurants SET
  rating_avg = COALESCE((SELECT AVG(rating) FROM reviews r WHERE r.restaurant_id = restaurants.id AND r.is_hidden = 0), 0),
  rating_count = (SELECT COUNT(*) FROM reviews r WHERE r.restaurant_id = restaurants.id AND r.is_hidden = 0);
