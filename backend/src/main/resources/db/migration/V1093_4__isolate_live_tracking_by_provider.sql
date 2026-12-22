ALTER TABLE flight_live_track DROP CONSTRAINT uq_flight_live_track_key;
ALTER TABLE flight_live_track ADD CONSTRAINT uq_flight_live_track_key
    UNIQUE (flight_number, departure_date_utc, origin_iata, destination_iata, scheduled_departure_at, provider_code);
