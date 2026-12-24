-- Forward-only hardening migration for Live Flight Journey (follow-up to PR #802).
-- 1. Validate previously added NOT VALID CHECK constraint on flight_personal_track.source.
ALTER TABLE flight_personal_track VALIDATE CONSTRAINT flight_personal_track_source_check;

-- 2. Index owner_id for fast cascading deletes during account erasure.
CREATE INDEX IF NOT EXISTS idx_flight_personal_track_owner_id
    ON flight_personal_track (owner_id);

-- 3. Drop unused polling index on flight_live_track.
DROP INDEX IF EXISTS idx_flight_live_track_poll_due;

-- 4. Every newly admitted track must have a proven scheduled departure.
-- Preserve legacy NULL rows and their observations: those rows need not belong to
-- the same aircraft or leg. V1093_1 intentionally excluded them from exact lookups.
-- Existing UNIQUE already protects the complete provider/leg key for new rows.
ALTER TABLE flight_live_track ADD CONSTRAINT ck_flight_live_track_proven_departure
    CHECK (scheduled_departure_at IS NOT NULL) NOT VALID;
