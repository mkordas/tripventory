-- Forward-only hardening migration for Live Flight Journey (follow-up to PR #802).
-- 1. Validate previously added NOT VALID CHECK constraint on flight_personal_track.source.
ALTER TABLE flight_personal_track VALIDATE CONSTRAINT flight_personal_track_source_check;

-- 2. Index owner_id for fast cascading deletes during account erasure.
CREATE INDEX IF NOT EXISTS idx_flight_personal_track_owner_id
    ON flight_personal_track (owner_id);

-- 3. Drop unused polling index on flight_live_track.
DROP INDEX IF EXISTS idx_flight_live_track_poll_due;

-- 4. Prevent duplicate NULL scheduled_departure_at rows under uq_flight_live_track_key.
DELETE FROM flight_live_track a
 USING flight_live_track b
 WHERE a.scheduled_departure_at IS NULL
   AND b.scheduled_departure_at IS NULL
   AND a.flight_number = b.flight_number
   AND a.departure_date_utc = b.departure_date_utc
   AND a.origin_iata = b.origin_iata
   AND a.destination_iata = b.destination_iata
   AND a.provider_code = b.provider_code
   AND (a.last_polled_at, a.id) < (b.last_polled_at, b.id);

ALTER TABLE flight_live_track DROP CONSTRAINT uq_flight_live_track_key;
ALTER TABLE flight_live_track ADD CONSTRAINT uq_flight_live_track_key
    UNIQUE NULLS NOT DISTINCT (flight_number, departure_date_utc, origin_iata, destination_iata, scheduled_departure_at, provider_code);
