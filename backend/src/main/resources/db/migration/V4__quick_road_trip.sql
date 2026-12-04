CREATE TABLE road_trip_plan (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    routing_provider VARCHAR(40) NOT NULL,
    routing_profile VARCHAR(40) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PREVIEW',
    estimated_distance_meters DOUBLE PRECISION NOT NULL,
    estimated_duration_seconds DOUBLE PRECISION NOT NULL,
    route_geom geometry(LineString, 4326) NOT NULL,
    provider_attribution TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_road_trip_status CHECK (status IN ('PREVIEW','ARCHIVED')),
    CONSTRAINT ck_road_trip_metrics CHECK (estimated_distance_meters > 0 AND estimated_duration_seconds > 0)
);
CREATE INDEX ix_road_trip_user_created ON road_trip_plan(user_id, created_at DESC);
CREATE INDEX ix_road_trip_geometry ON road_trip_plan USING GIST(route_geom);
CREATE TABLE road_trip_stop (
    road_trip_id UUID NOT NULL REFERENCES road_trip_plan(id) ON DELETE CASCADE,
    ordinal INTEGER NOT NULL,
    city_geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    PRIMARY KEY (road_trip_id, ordinal),
    CONSTRAINT uq_road_trip_city_order UNIQUE (road_trip_id, city_geo_entity_id),
    CONSTRAINT ck_road_trip_stop_ordinal CHECK (ordinal >= 0)
);
CREATE TABLE road_trip_suggestion (
    id UUID PRIMARY KEY,
    road_trip_id UUID NOT NULL REFERENCES road_trip_plan(id) ON DELETE CASCADE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    distance_from_route_meters DOUBLE PRECISION NOT NULL,
    catalogue_code VARCHAR(40) NOT NULL,
    source_attribution TEXT NOT NULL,
    confirmed_visit_episode_id UUID REFERENCES visit_episode(id),
    confirmed_at TIMESTAMPTZ,
    CONSTRAINT uq_road_trip_suggestion UNIQUE (road_trip_id, geo_entity_id),
    CONSTRAINT ck_route_suggestion_distance CHECK (distance_from_route_meters >= 0)
);
