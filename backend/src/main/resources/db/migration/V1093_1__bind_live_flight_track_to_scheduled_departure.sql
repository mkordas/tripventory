-- The same flight number and route can repeat on one UTC date. Only exact scheduled-leg caches are reusable.
ALTER TABLE flight_live_track ADD COLUMN scheduled_departure_at TIMESTAMPTZ;
ALTER TABLE flight_live_track DROP CONSTRAINT uq_flight_live_track_key;
ALTER TABLE flight_live_track ADD CONSTRAINT uq_flight_live_track_key
    UNIQUE (flight_number, departure_date_utc, origin_iata, destination_iata, scheduled_departure_at);
-- Rows created by the original schema have no proven departure time. Keep their history but never bind them to a guessed leg.
