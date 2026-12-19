-- Partner Busy Mode (rush-hour prep-time override), additive only.
-- busy_until is an epoch-ms deadline; expiry is evaluated lazily by time
-- comparison on every read, so a busy period resumes automatically with no
-- cron job and no mutation of the stored eta_minutes/open state.
-- busy_boost_minutes defaults to the +15 min rush-hour boost.
ALTER TABLE restaurants ADD COLUMN busy_until INTEGER;
ALTER TABLE restaurants ADD COLUMN busy_boost_minutes INTEGER NOT NULL DEFAULT 15;
