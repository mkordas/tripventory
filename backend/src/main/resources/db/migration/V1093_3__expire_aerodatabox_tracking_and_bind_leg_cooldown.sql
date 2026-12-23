ALTER TABLE aerodatabox_journey_budget
    ADD COLUMN recent_legs JSONB NOT NULL DEFAULT '{}'::jsonb;

ALTER TABLE flight_live_track ADD COLUMN provider_retained_from TIMESTAMPTZ;
UPDATE flight_live_track
   SET provider_retained_from = LEAST(last_polled_at, observed_at, scheduled_departure_at)
 WHERE provider_code = 'AERODATABOX';
ALTER TABLE flight_live_track ALTER COLUMN provider_retained_from SET DEFAULT statement_timestamp();

CREATE INDEX idx_flight_live_track_aerodatabox_retention
    ON flight_live_track (provider_retained_from) WHERE provider_code = 'AERODATABOX';
