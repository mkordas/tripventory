-- Retire the unused route-planning preview model. It was never a record of a journey taken.
DROP TABLE IF EXISTS road_trip_suggestion;
DROP TABLE IF EXISTS road_trip_stop;
DROP TABLE IF EXISTS road_trip_plan;
DROP TABLE IF EXISTS curated_geo_entity;

-- Road trips are a record of travel already taken, not an itinerary planner.
-- The older route-preview tables from V4 are intentionally no longer used by the application.
CREATE TABLE road_trip_entry (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    activity_id UUID NOT NULL UNIQUE,
    title VARCHAR(160) NOT NULL,
    capture_mode VARCHAR(24) NOT NULL,
    status VARCHAR(20) NOT NULL,
    starts_on DATE,
    ends_on DATE,
    started_at TIMESTAMPTZ,
    ended_at TIMESTAMPTZ,
    notes VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_road_trip_entry_user_id UNIQUE (id, user_id),
    CONSTRAINT fk_road_trip_entry_activity FOREIGN KEY (activity_id, user_id) REFERENCES activity(id, user_id),
    CONSTRAINT ck_road_trip_capture_mode CHECK (capture_mode IN ('HISTORICAL_CITIES','GPS_RECORDING')),
    CONSTRAINT ck_road_trip_entry_status CHECK (status IN ('RECORDING','COMPLETED')),
    CONSTRAINT ck_road_trip_entry_dates CHECK (starts_on IS NULL OR ends_on IS NULL OR starts_on <= ends_on),
    CONSTRAINT ck_road_trip_historical_dates CHECK (
        (capture_mode = 'HISTORICAL_CITIES' AND starts_on IS NOT NULL AND ends_on IS NOT NULL AND started_at IS NULL AND ended_at IS NULL AND status = 'COMPLETED') OR
        (capture_mode = 'GPS_RECORDING' AND starts_on IS NULL AND ends_on IS NULL AND started_at IS NOT NULL)
    ),
    CONSTRAINT ck_road_trip_recording_end CHECK (status <> 'COMPLETED' OR capture_mode <> 'GPS_RECORDING' OR ended_at IS NOT NULL)
);
CREATE INDEX ix_road_trip_entry_user_created ON road_trip_entry(user_id, created_at DESC);
CREATE INDEX ix_road_trip_entry_recording ON road_trip_entry(user_id, status) WHERE capture_mode = 'GPS_RECORDING' AND status = 'RECORDING';
CREATE UNIQUE INDEX uq_road_trip_one_active_recording_per_user ON road_trip_entry(user_id)
    WHERE capture_mode = 'GPS_RECORDING' AND status = 'RECORDING';

CREATE TABLE road_trip_city_stop (
    id UUID PRIMARY KEY,
    road_trip_id UUID NOT NULL,
    user_id UUID NOT NULL,
    ordinal INTEGER NOT NULL,
    city_geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    arrival_on DATE,
    departure_on DATE,
    note VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_road_trip_city_stop_owner FOREIGN KEY (road_trip_id, user_id)
        REFERENCES road_trip_entry(id, user_id) ON DELETE CASCADE,
    CONSTRAINT uq_road_trip_city_stop_order UNIQUE (road_trip_id, ordinal),
    CONSTRAINT ck_road_trip_city_stop_ordinal CHECK (ordinal >= 0),
    CONSTRAINT ck_road_trip_city_stop_dates CHECK (arrival_on IS NULL OR departure_on IS NULL OR arrival_on <= departure_on)
);
CREATE INDEX ix_road_trip_city_stop_trip ON road_trip_city_stop(road_trip_id, ordinal);

CREATE TABLE road_trip_track_point (
    id UUID PRIMARY KEY,
    road_trip_id UUID NOT NULL,
    user_id UUID NOT NULL,
    client_sample_id UUID NOT NULL,
    sequence_no BIGINT NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL,
    latitude DOUBLE PRECISION NOT NULL,
    longitude DOUBLE PRECISION NOT NULL,
    accuracy_meters DOUBLE PRECISION NOT NULL,
    altitude_meters DOUBLE PRECISION,
    speed_mps DOUBLE PRECISION,
    heading_degrees DOUBLE PRECISION,
    location geometry(Point, 4326) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_road_trip_track_point_owner FOREIGN KEY (road_trip_id, user_id)
        REFERENCES road_trip_entry(id, user_id) ON DELETE CASCADE,
    CONSTRAINT uq_road_trip_track_sequence UNIQUE (road_trip_id, sequence_no),
    CONSTRAINT uq_road_trip_track_sample UNIQUE (road_trip_id, client_sample_id),
    CONSTRAINT ck_road_trip_track_sequence CHECK (sequence_no >= 0),
    CONSTRAINT ck_road_trip_track_latitude CHECK (latitude BETWEEN -90 AND 90),
    CONSTRAINT ck_road_trip_track_longitude CHECK (longitude BETWEEN -180 AND 180),
    CONSTRAINT ck_road_trip_track_accuracy CHECK (accuracy_meters BETWEEN 0 AND 10000),
    CONSTRAINT ck_road_trip_track_speed CHECK (speed_mps IS NULL OR speed_mps >= 0),
    CONSTRAINT ck_road_trip_track_heading CHECK (heading_degrees IS NULL OR heading_degrees BETWEEN 0 AND 360),
    CONSTRAINT ck_road_trip_track_point_geometry CHECK (
        ST_X(location) = longitude AND ST_Y(location) = latitude AND ST_SRID(location) = 4326
    )
);
CREATE INDEX ix_road_trip_track_point_trip_time ON road_trip_track_point(road_trip_id, sequence_no);
CREATE INDEX ix_road_trip_track_point_geometry ON road_trip_track_point USING GIST(location);
