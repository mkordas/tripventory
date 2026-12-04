CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE app_user (
    id          UUID PRIMARY KEY,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE geo_entity (
    id                  UUID PRIMARY KEY,
    entity_type         VARCHAR(40) NOT NULL,
    canonical_name      VARCHAR(240) NOT NULL,
    lifecycle_status    VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',
    canonical_entity_id UUID REFERENCES geo_entity(id),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_geo_entity_type CHECK (entity_type IN ('TERRITORIAL_UNIT', 'CITY', 'ATTRACTION', 'AIRPORT', 'TRANSPORT_HUB')),
    CONSTRAINT ck_geo_entity_status CHECK (lifecycle_status IN ('ACTIVE', 'CLOSED', 'HISTORICAL', 'DEPRECATED', 'MERGED')),
    CONSTRAINT ck_geo_entity_not_self_merged CHECK (canonical_entity_id IS NULL OR canonical_entity_id <> id),
    CONSTRAINT uq_geo_entity_id_type UNIQUE (id, entity_type)
);
CREATE INDEX ix_geo_entity_type ON geo_entity(entity_type);
CREATE INDEX ix_geo_entity_canonical_name_lower ON geo_entity(lower(canonical_name));

CREATE TABLE geo_entity_name (
    id              UUID PRIMARY KEY,
    geo_entity_id   UUID NOT NULL REFERENCES geo_entity(id),
    name            VARCHAR(240) NOT NULL,
    language_tag    VARCHAR(35),
    name_type       VARCHAR(30) NOT NULL DEFAULT 'ALIAS',
    valid_from      DATE,
    valid_to        DATE,
    source_code     VARCHAR(80),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_geo_name_type CHECK (name_type IN ('CANONICAL', 'ALIAS', 'HISTORICAL', 'LOCAL')),
    CONSTRAINT ck_geo_name_period CHECK (valid_from IS NULL OR valid_to IS NULL OR valid_from <= valid_to)
);
CREATE INDEX ix_geo_entity_name_entity ON geo_entity_name(geo_entity_id);
CREATE INDEX ix_geo_entity_name_lower ON geo_entity_name(lower(name));

CREATE TABLE geo_entity_identifier (
    id               UUID PRIMARY KEY,
    geo_entity_id    UUID NOT NULL REFERENCES geo_entity(id),
    identifier_type  VARCHAR(40) NOT NULL,
    identifier_value VARCHAR(120) NOT NULL,
    valid_from       DATE,
    valid_to         DATE,
    is_preferred     BOOLEAN NOT NULL DEFAULT FALSE,
    source_code      VARCHAR(80),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_geo_identifier_period CHECK (valid_from IS NULL OR valid_to IS NULL OR valid_from <= valid_to)
);
CREATE INDEX ix_geo_identifier_lookup ON geo_entity_identifier(identifier_type, upper(identifier_value));

CREATE TABLE geo_entity_geometry (
    id              UUID PRIMARY KEY,
    geo_entity_id   UUID NOT NULL REFERENCES geo_entity(id),
    geometry_role   VARCHAR(40) NOT NULL DEFAULT 'PRIMARY',
    geom            geometry(Geometry, 4326) NOT NULL,
    source_code     VARCHAR(80),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_geo_geometry_entity ON geo_entity_geometry(geo_entity_id);
CREATE INDEX ix_geo_geometry_gist ON geo_entity_geometry USING GIST(geom);

CREATE TABLE territorial_unit_detail (
    geo_entity_id UUID PRIMARY KEY,
    entity_type VARCHAR(40) NOT NULL DEFAULT 'TERRITORIAL_UNIT',
    unit_kind VARCHAR(40) NOT NULL,
    iso_3166_1_alpha2 CHAR(2),
    iso_3166_1_alpha3 CHAR(3),
    CONSTRAINT ck_tu_type CHECK (entity_type = 'TERRITORIAL_UNIT'),
    CONSTRAINT fk_tu_geo FOREIGN KEY (geo_entity_id, entity_type) REFERENCES geo_entity(id, entity_type),
    CONSTRAINT ck_tu_kind CHECK (unit_kind IN ('SOVEREIGN_STATE', 'DEPENDENT_TERRITORY', 'DE_FACTO_ENTITY', 'DISPUTED_AREA', 'SPECIAL_AREA', 'OTHER'))
);
CREATE UNIQUE INDEX ux_tu_iso2 ON territorial_unit_detail(iso_3166_1_alpha2) WHERE iso_3166_1_alpha2 IS NOT NULL;
CREATE UNIQUE INDEX ux_tu_iso3 ON territorial_unit_detail(iso_3166_1_alpha3) WHERE iso_3166_1_alpha3 IS NOT NULL;

CREATE TABLE city_detail (
    geo_entity_id UUID PRIMARY KEY,
    entity_type VARCHAR(40) NOT NULL DEFAULT 'CITY',
    settlement_kind VARCHAR(40),
    CONSTRAINT ck_city_type CHECK (entity_type = 'CITY'),
    CONSTRAINT fk_city_geo FOREIGN KEY (geo_entity_id, entity_type) REFERENCES geo_entity(id, entity_type)
);

CREATE TABLE airport_detail (
    geo_entity_id UUID PRIMARY KEY,
    entity_type VARCHAR(40) NOT NULL DEFAULT 'AIRPORT',
    current_iata_code CHAR(3),
    current_icao_code CHAR(4),
    city_geo_entity_id UUID,
    city_entity_type VARCHAR(40) NOT NULL DEFAULT 'CITY',
    country_geo_entity_id UUID,
    country_entity_type VARCHAR(40) NOT NULL DEFAULT 'TERRITORIAL_UNIT',
    latitude DOUBLE PRECISION,
    longitude DOUBLE PRECISION,
    operational_from DATE,
    operational_to DATE,
    CONSTRAINT ck_airport_type CHECK (entity_type = 'AIRPORT'),
    CONSTRAINT fk_airport_geo FOREIGN KEY (geo_entity_id, entity_type) REFERENCES geo_entity(id, entity_type),
    CONSTRAINT ck_airport_city_type CHECK (city_entity_type = 'CITY'),
    CONSTRAINT fk_airport_city FOREIGN KEY (city_geo_entity_id, city_entity_type) REFERENCES geo_entity(id, entity_type),
    CONSTRAINT ck_airport_country_type CHECK (country_entity_type = 'TERRITORIAL_UNIT'),
    CONSTRAINT fk_airport_country FOREIGN KEY (country_geo_entity_id, country_entity_type) REFERENCES geo_entity(id, entity_type),
    CONSTRAINT ck_airport_iata CHECK (current_iata_code IS NULL OR current_iata_code ~ '^[A-Z0-9]{3}$'),
    CONSTRAINT ck_airport_icao CHECK (current_icao_code IS NULL OR current_icao_code ~ '^[A-Z0-9]{4}$'),
    CONSTRAINT ck_airport_lat CHECK (latitude IS NULL OR latitude BETWEEN -90 AND 90),
    CONSTRAINT ck_airport_lon CHECK (longitude IS NULL OR longitude BETWEEN -180 AND 180),
    CONSTRAINT ck_airport_period CHECK (operational_from IS NULL OR operational_to IS NULL OR operational_from <= operational_to)
);
CREATE UNIQUE INDEX ux_airport_iata_current ON airport_detail(current_iata_code) WHERE current_iata_code IS NOT NULL;
CREATE INDEX ix_airport_city ON airport_detail(city_geo_entity_id);
CREATE INDEX ix_airport_country ON airport_detail(country_geo_entity_id);

CREATE TABLE activity (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES app_user(id),
    activity_type       VARCHAR(40) NOT NULL,
    status              VARCHAR(30) NOT NULL,
    occupied_start_at   TIMESTAMPTZ,
    occupied_end_at     TIMESTAMPTZ,
    deleted_at          TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version         BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_activity_type CHECK (activity_type IN ('FLIGHT', 'CAR_TRIP', 'TRAIN_RIDE', 'BUS_RIDE', 'FERRY_RIDE', 'OTHER_TRANSPORT', 'VISIT', 'STOP', 'TREKKING')),
    CONSTRAINT ck_activity_status CHECK (status IN ('PLANNED', 'CONFIRMED', 'COMPLETED', 'CANCELLED', 'SOFT_DELETED')),
    CONSTRAINT ck_activity_window CHECK ((occupied_start_at IS NULL AND occupied_end_at IS NULL) OR
        (occupied_start_at IS NOT NULL AND occupied_end_at IS NOT NULL AND occupied_start_at < occupied_end_at)),
    CONSTRAINT uq_activity_id_user UNIQUE (id, user_id),
    CONSTRAINT uq_activity_id_user_type UNIQUE (id, user_id, activity_type)
);
CREATE INDEX ix_activity_user_start ON activity(user_id, occupied_start_at);
CREATE INDEX ix_activity_interval ON activity(user_id, occupied_start_at, occupied_end_at)
    WHERE deleted_at IS NULL AND status NOT IN ('CANCELLED', 'SOFT_DELETED');

CREATE TABLE activity_relation (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    activity_id UUID NOT NULL,
    related_activity_id UUID NOT NULL,
    relation_type VARCHAR(50) NOT NULL,
    metadata JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_activity_relation_not_self CHECK (activity_id <> related_activity_id),
    CONSTRAINT ck_activity_relation_type CHECK (relation_type IN ('VISIT_DURING_TRANSPORT_STOP', 'STOP_DURING_TRANSPORT', 'TREKKING_DURING_TRIP', 'EXPLICITLY_RELATED')),
    CONSTRAINT fk_activity_relation_a FOREIGN KEY (activity_id, user_id) REFERENCES activity(id, user_id),
    CONSTRAINT fk_activity_relation_b FOREIGN KEY (related_activity_id, user_id) REFERENCES activity(id, user_id),
    CONSTRAINT uq_activity_relation UNIQUE (user_id, activity_id, related_activity_id, relation_type)
);
CREATE UNIQUE INDEX ux_activity_relation_undirected
    ON activity_relation(user_id, LEAST(activity_id, related_activity_id), GREATEST(activity_id, related_activity_id), relation_type);

CREATE TABLE flight_activity (
    activity_id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    activity_type VARCHAR(40) NOT NULL DEFAULT 'FLIGHT',
    provider_code VARCHAR(60) NOT NULL,
    provider_candidate_id VARCHAR(240) NOT NULL,
    flight_number VARCHAR(30) NOT NULL,
    marketing_carrier_code VARCHAR(8),
    operating_carrier_code VARCHAR(8),
    origin_airport_id UUID NOT NULL REFERENCES airport_detail(geo_entity_id),
    destination_airport_id UUID NOT NULL REFERENCES airport_detail(geo_entity_id),
    scheduled_departure_local TIMESTAMP NOT NULL,
    scheduled_departure_zone VARCHAR(80) NOT NULL,
    scheduled_departure_offset VARCHAR(12) NOT NULL,
    scheduled_departure_at TIMESTAMPTZ NOT NULL,
    scheduled_arrival_local TIMESTAMP NOT NULL,
    scheduled_arrival_zone VARCHAR(80) NOT NULL,
    scheduled_arrival_offset VARCHAR(12) NOT NULL,
    scheduled_arrival_at TIMESTAMPTZ NOT NULL,
    actual_departure_local TIMESTAMP,
    actual_departure_zone VARCHAR(80),
    actual_departure_offset VARCHAR(12),
    actual_departure_at TIMESTAMPTZ,
    actual_arrival_local TIMESTAMP,
    actual_arrival_zone VARCHAR(80),
    actual_arrival_offset VARCHAR(12),
    actual_arrival_at TIMESTAMPTZ,
    aircraft_type_code VARCHAR(30),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_flight_activity_type CHECK (activity_type = 'FLIGHT'),
    CONSTRAINT fk_flight_activity FOREIGN KEY (activity_id, user_id, activity_type) REFERENCES activity(id, user_id, activity_type),
    CONSTRAINT ck_flight_route CHECK (origin_airport_id <> destination_airport_id),
    CONSTRAINT ck_flight_schedule_order CHECK (scheduled_departure_at < scheduled_arrival_at),
    CONSTRAINT ck_flight_actual_pair CHECK ((actual_departure_at IS NULL AND actual_arrival_at IS NULL) OR
        (actual_departure_at IS NOT NULL AND actual_arrival_at IS NOT NULL)),
    CONSTRAINT ck_flight_actual_order CHECK (actual_departure_at IS NULL OR actual_departure_at < actual_arrival_at),
    CONSTRAINT uq_flight_candidate_per_user UNIQUE (user_id, provider_code, provider_candidate_id)
);
CREATE INDEX ix_flight_user_scheduled ON flight_activity(user_id, scheduled_departure_at DESC);
CREATE INDEX ix_flight_route_date ON flight_activity(origin_airport_id, destination_airport_id, scheduled_departure_at);
