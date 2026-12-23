-- Shared live flight tracking state (zero PII / no user_id).
-- Multiple users observing the same flight share one row and one recorded trajectory.
CREATE TABLE flight_live_track (
    id UUID PRIMARY KEY,
    flight_number VARCHAR(16) NOT NULL,
    departure_date_utc DATE NOT NULL,
    origin_iata VARCHAR(8) NOT NULL,
    destination_iata VARCHAR(8) NOT NULL,
    provider_code VARCHAR(32) NOT NULL,
    operational_status VARCHAR(32),
    phase VARCHAR(32) NOT NULL,
    latitude DOUBLE PRECISION,
    longitude DOUBLE PRECISION,
    altitude_meters INTEGER,
    ground_speed_kmh INTEGER,
    heading_degrees DOUBLE PRECISION,
    vertical_speed_mps DOUBLE PRECISION,
    observed_at TIMESTAMPTZ,
    revised_departure_at TIMESTAMPTZ,
    revised_arrival_at TIMESTAMPTZ,
    runway_departure_at TIMESTAMPTZ,
    runway_arrival_at TIMESTAMPTZ,
    actual_destination_iata VARCHAR(8),
    aircraft_registration VARCHAR(32),
    last_polled_at TIMESTAMPTZ NOT NULL,
    next_poll_after TIMESTAMPTZ,
    tracking_stopped BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_flight_live_track_key UNIQUE (flight_number, departure_date_utc, origin_iata, destination_iata),
    CONSTRAINT ck_flight_live_track_lat CHECK (latitude IS NULL OR (latitude >= -90.0 AND latitude <= 90.0)),
    CONSTRAINT ck_flight_live_track_lon CHECK (longitude IS NULL OR (longitude >= -180.0 AND longitude <= 180.0))
);

CREATE INDEX idx_flight_live_track_poll_due
    ON flight_live_track (next_poll_after)
    WHERE NOT tracking_stopped;

CREATE TABLE flight_track_point (
    id BIGSERIAL PRIMARY KEY,
    track_id UUID NOT NULL REFERENCES flight_live_track(id) ON DELETE CASCADE,
    recorded_at TIMESTAMPTZ NOT NULL,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    altitude_meters INTEGER,
    ground_speed_kmh INTEGER,
    heading_degrees DOUBLE PRECISION,
    vertical_speed_mps DOUBLE PRECISION,
    CONSTRAINT uq_flight_track_point_time UNIQUE (track_id, recorded_at),
    CONSTRAINT ck_flight_track_point_lat CHECK (latitude >= -90.0 AND latitude <= 90.0),
    CONSTRAINT ck_flight_track_point_lon CHECK (longitude >= -180.0 AND longitude <= 180.0)
);

CREATE INDEX idx_flight_track_point_track_time
    ON flight_track_point (track_id, recorded_at);
