-- TV-1170 (OD-63): Forward-only, backward-compatible Travel Story domain extensions.
-- Adds honest time precision/semantics, ordering modes, UNKNOWN transport mode, MONTH/YEAR flight precision,
-- optional journey grouping with multi-mode legs and partial order edges, and idempotent story commit receipts.

-- 1. Activity type: add UNKNOWN_TRANSPORT (no fabricated CAR default).
ALTER TABLE activity DROP CONSTRAINT IF EXISTS ck_activity_type;
ALTER TABLE activity ADD CONSTRAINT ck_activity_type CHECK (activity_type IN (
    'FLIGHT', 'CAR_TRIP', 'MOTORCYCLE', 'CAMPER', 'TRAIN_RIDE', 'BUS_RIDE', 'FERRY_RIDE',
    'CYCLING', 'WALKING', 'OTHER_TRANSPORT', 'UNKNOWN_TRANSPORT', 'VISIT', 'STOP', 'TREKKING'
));

-- 2. Optional journey grouping (no mandatory Trip parent for existing activities).
CREATE TABLE travel_journey (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    activity_id UUID NOT NULL UNIQUE,
    title VARCHAR(160) NOT NULL,
    title_is_custom BOOLEAN NOT NULL DEFAULT FALSE,
    date_precision VARCHAR(20) NOT NULL DEFAULT 'UNKNOWN',
    date_semantics VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED',
    starts_on DATE,
    ends_on DATE,
    time_meta JSONB,
    order_mode VARCHAR(16) NOT NULL DEFAULT 'UNORDERED',
    origin_geo_entity_id UUID REFERENCES geo_entity(id),
    origin_raw_label VARCHAR(200),
    origin_source VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    origin_reason VARCHAR(240),
    return_geo_entity_id UUID REFERENCES geo_entity(id),
    return_raw_label VARCHAR(200),
    return_source VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    notes VARCHAR(4000),
    source VARCHAR(24) NOT NULL DEFAULT 'TRAVEL_STORY',
    raw_story_excerpt VARCHAR(4000),
    row_version BIGINT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_travel_journey_user_id UNIQUE (id, user_id),
    CONSTRAINT fk_travel_journey_activity FOREIGN KEY (activity_id, user_id) REFERENCES activity(id, user_id),
    CONSTRAINT ck_travel_journey_precision CHECK (date_precision IN (
        'EXACT_DAY','DATE_RANGE','MONTH','MONTH_RANGE','YEAR','YEAR_RANGE',
        'SEASON','DECADE','APPROXIMATE','OPEN_ENDED','UNKNOWN'
    )),
    CONSTRAINT ck_travel_journey_semantics CHECK (date_semantics IN ('POINT','DURATION','WINDOW','UNSPECIFIED')),
    CONSTRAINT ck_travel_journey_order_mode CHECK (order_mode IN ('ORDERED','PARTIAL','UNORDERED')),
    CONSTRAINT ck_travel_journey_dates CHECK (starts_on IS NULL OR ends_on IS NULL OR starts_on <= ends_on),
    CONSTRAINT ck_travel_journey_origin_source CHECK (origin_source IN (
        'EXPLICIT','NARRATIVE','SAVED_BASE','INFERRED_BASE','UNKNOWN'
    )),
    CONSTRAINT ck_travel_journey_return_source CHECK (return_source IN (
        'EXPLICIT','NARRATIVE','SAVED_BASE','INFERRED_BASE','UNKNOWN'
    )),
    CONSTRAINT ck_travel_journey_source CHECK (source IN ('TRAVEL_STORY','MANUAL_USER','IMPORT'))
);
CREATE INDEX ix_travel_journey_user_created ON travel_journey(user_id, created_at DESC);
CREATE INDEX ix_travel_journey_user_dates ON travel_journey(user_id, starts_on, ends_on);

-- Members link activities (visits, flights, road trips) into a journey without owning pre-existing ones.
CREATE TABLE travel_journey_member (
    id UUID PRIMARY KEY,
    journey_id UUID NOT NULL,
    user_id UUID NOT NULL,
    activity_id UUID NOT NULL,
    member_kind VARCHAR(20) NOT NULL,
    occurrence_key VARCHAR(160),
    group_label VARCHAR(80),
    order_rank INTEGER,
    created_by_journey BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_journey_member_journey FOREIGN KEY (journey_id, user_id)
        REFERENCES travel_journey(id, user_id) ON DELETE CASCADE,
    CONSTRAINT fk_journey_member_activity FOREIGN KEY (activity_id, user_id)
        REFERENCES activity(id, user_id),
    CONSTRAINT uq_journey_member_activity UNIQUE (journey_id, activity_id),
    CONSTRAINT ck_journey_member_kind CHECK (member_kind IN ('VISIT','FLIGHT','ROAD_TRIP'))
);
CREATE INDEX ix_journey_member_journey ON travel_journey_member(journey_id, order_rank NULLS LAST);
CREATE INDEX ix_journey_member_activity ON travel_journey_member(user_id, activity_id);

-- Multi-mode movement legs inside a journey. Origin, destination and transport mode may all be honestly unknown.
CREATE TABLE travel_journey_leg (
    id UUID PRIMARY KEY,
    journey_id UUID NOT NULL,
    user_id UUID NOT NULL,
    travel_mode VARCHAR(20) NOT NULL DEFAULT 'UNKNOWN',
    direction VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED',
    origin_geo_entity_id UUID REFERENCES geo_entity(id),
    origin_raw_label VARCHAR(200),
    origin_inferred BOOLEAN NOT NULL DEFAULT FALSE,
    origin_source VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    origin_reason VARCHAR(240),
    destination_geo_entity_id UUID REFERENCES geo_entity(id),
    destination_raw_label VARCHAR(200),
    destination_inferred BOOLEAN NOT NULL DEFAULT FALSE,
    destination_source VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    after_member_group VARCHAR(80),
    before_member_group VARCHAR(80),
    order_rank INTEGER,
    notes VARCHAR(1000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_journey_leg_journey FOREIGN KEY (journey_id, user_id)
        REFERENCES travel_journey(id, user_id) ON DELETE CASCADE,
    CONSTRAINT ck_journey_leg_mode CHECK (travel_mode IN (
        'CAR','MOTORCYCLE','CAMPER','TRAIN','BUS','FERRY','BICYCLE','WALKING','HIKING','OTHER','UNKNOWN'
    )),
    CONSTRAINT ck_journey_leg_direction CHECK (direction IN ('OUTBOUND','RETURN','INTERNAL','UNSPECIFIED')),
    CONSTRAINT ck_journey_leg_origin_source CHECK (origin_source IN (
        'EXPLICIT','NARRATIVE','SAVED_BASE','INFERRED_BASE','UNKNOWN'
    )),
    CONSTRAINT ck_journey_leg_dest_source CHECK (destination_source IN (
        'EXPLICIT','NARRATIVE','SAVED_BASE','INFERRED_BASE','UNKNOWN'
    ))
);
CREATE INDEX ix_journey_leg_journey ON travel_journey_leg(journey_id, order_rank NULLS LAST);

-- Explicit partial ordering edges between member nodes (or legs) inside a journey.
CREATE TABLE travel_journey_order_edge (
    id UUID PRIMARY KEY,
    journey_id UUID NOT NULL,
    user_id UUID NOT NULL,
    before_node_id UUID NOT NULL,
    after_node_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_journey_edge_journey FOREIGN KEY (journey_id, user_id)
        REFERENCES travel_journey(id, user_id) ON DELETE CASCADE,
    CONSTRAINT ck_journey_edge_distinct CHECK (before_node_id <> after_node_id),
    CONSTRAINT uq_journey_edge UNIQUE (journey_id, before_node_id, after_node_id)
);

-- 3. Visit episode extensions: new precisions, semantics, provenance, optional journey link, order rank, TRAVEL_STORY source.
ALTER TABLE visit_episode DROP CONSTRAINT IF EXISTS ck_visit_precision;
ALTER TABLE visit_episode ADD CONSTRAINT ck_visit_precision CHECK (date_precision IN (
    'EXACT_DAY','DATE_RANGE','MONTH','MONTH_RANGE','YEAR','YEAR_RANGE',
    'SEASON','DECADE','APPROXIMATE','OPEN_ENDED','UNKNOWN'
));

ALTER TABLE visit_episode DROP CONSTRAINT IF EXISTS ck_visit_dates;
ALTER TABLE visit_episode ADD CONSTRAINT ck_visit_dates CHECK (
    (date_precision = 'UNKNOWN' AND starts_on IS NULL AND ends_on IS NULL)
    OR (date_precision IN ('OPEN_ENDED','APPROXIMATE') AND (starts_on IS NULL OR ends_on IS NULL OR starts_on <= ends_on))
    OR (date_precision NOT IN ('UNKNOWN','OPEN_ENDED','APPROXIMATE') AND starts_on IS NOT NULL AND ends_on IS NOT NULL AND starts_on <= ends_on)
);

ALTER TABLE visit_episode DROP CONSTRAINT IF EXISTS ck_visit_source;
ALTER TABLE visit_episode ADD CONSTRAINT ck_visit_source CHECK (source IN (
    'MANUAL_USER','CSV_IMPORT','ROAD_TRIP_CONFIRMATION','DERIVED_PROPAGATION','GPS_AUTOMATIC','TRAVEL_STORY'
));

ALTER TABLE visit_episode
    ADD COLUMN IF NOT EXISTS date_semantics VARCHAR(16) NOT NULL DEFAULT 'UNSPECIFIED',
    ADD COLUMN IF NOT EXISTS time_meta JSONB,
    ADD COLUMN IF NOT EXISTS provenance_kind VARCHAR(32) NOT NULL DEFAULT 'MANUAL',
    ADD COLUMN IF NOT EXISTS provenance_detail JSONB,
    ADD COLUMN IF NOT EXISTS journey_id UUID REFERENCES travel_journey(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS order_rank INTEGER;

ALTER TABLE visit_episode DROP CONSTRAINT IF EXISTS ck_visit_semantics;
ALTER TABLE visit_episode ADD CONSTRAINT ck_visit_semantics CHECK (
    date_semantics IN ('POINT','DURATION','WINDOW','UNSPECIFIED')
);
CREATE INDEX IF NOT EXISTS ix_visit_episode_journey ON visit_episode(user_id, journey_id) WHERE journey_id IS NOT NULL;

-- 4. Road trip entry extensions: UNKNOWN travel mode, date precision/semantics, ordering mode, optional journey link.
ALTER TABLE road_trip_entry DROP CONSTRAINT IF EXISTS ck_road_trip_travel_mode;
ALTER TABLE road_trip_entry ADD CONSTRAINT ck_road_trip_travel_mode CHECK (travel_mode IN (
    'CAR','MOTORCYCLE','CAMPER','TRAIN','BUS','FERRY','BICYCLE','WALKING','HIKING','OTHER','UNKNOWN'
));

ALTER TABLE road_trip_entry
    ADD COLUMN IF NOT EXISTS date_precision VARCHAR(20) NOT NULL DEFAULT 'EXACT_DAY',
    ADD COLUMN IF NOT EXISTS date_semantics VARCHAR(16) NOT NULL DEFAULT 'DURATION',
    ADD COLUMN IF NOT EXISTS time_meta JSONB,
    ADD COLUMN IF NOT EXISTS order_mode VARCHAR(16) NOT NULL DEFAULT 'ORDERED',
    ADD COLUMN IF NOT EXISTS journey_id UUID REFERENCES travel_journey(id) ON DELETE SET NULL;

ALTER TABLE road_trip_entry DROP CONSTRAINT IF EXISTS ck_road_trip_precision;
ALTER TABLE road_trip_entry ADD CONSTRAINT ck_road_trip_precision CHECK (date_precision IN (
    'EXACT_DAY','DATE_RANGE','MONTH','MONTH_RANGE','YEAR','YEAR_RANGE',
    'SEASON','DECADE','APPROXIMATE','OPEN_ENDED','UNKNOWN'
));
ALTER TABLE road_trip_entry DROP CONSTRAINT IF EXISTS ck_road_trip_semantics;
ALTER TABLE road_trip_entry ADD CONSTRAINT ck_road_trip_semantics CHECK (
    date_semantics IN ('POINT','DURATION','WINDOW','UNSPECIFIED')
);
ALTER TABLE road_trip_entry DROP CONSTRAINT IF EXISTS ck_road_trip_order_mode;
ALTER TABLE road_trip_entry ADD CONSTRAINT ck_road_trip_order_mode CHECK (
    order_mode IN ('ORDERED','PARTIAL','UNORDERED')
);

-- 5. Flight activity: allow MONTH and YEAR precision for historical Travel Story flights (OD-63).
-- Never fabricates clock times or occupies a timeline window.
ALTER TABLE flight_activity DROP CONSTRAINT IF EXISTS ck_flight_time_precision;
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_time_precision CHECK (
    (time_precision = 'EXACT_INSTANT'
        AND scheduled_departure_local IS NOT NULL AND scheduled_departure_zone IS NOT NULL
        AND scheduled_departure_offset IS NOT NULL AND scheduled_departure_at IS NOT NULL
        AND scheduled_arrival_local IS NOT NULL AND scheduled_arrival_zone IS NOT NULL
        AND scheduled_arrival_offset IS NOT NULL AND scheduled_arrival_at IS NOT NULL
        AND scheduled_departure_at < scheduled_arrival_at
        AND scheduled_departure_date IS NULL AND scheduled_arrival_date IS NULL)
    OR
    (time_precision IN ('DATE_ONLY','MONTH','YEAR')
        AND scheduled_departure_local IS NULL AND scheduled_departure_zone IS NULL
        AND scheduled_departure_offset IS NULL AND scheduled_departure_at IS NULL
        AND scheduled_arrival_local IS NULL AND scheduled_arrival_zone IS NULL
        AND scheduled_arrival_offset IS NULL AND scheduled_arrival_at IS NULL
        AND actual_departure_local IS NULL AND actual_departure_at IS NULL
        AND actual_arrival_local IS NULL AND actual_arrival_at IS NULL AND actual_destination_airport_id IS NULL
        AND scheduled_departure_date IS NOT NULL AND scheduled_arrival_date IS NOT NULL
        AND scheduled_departure_date <= scheduled_arrival_date
        AND flight_status = 'COMPLETED')
);

-- 6. Idempotent atomic story commit receipts (erased with account).
CREATE TABLE story_commit_operation (
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    operation_id UUID NOT NULL,
    request_hash VARCHAR(64) NOT NULL,
    result_payload JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, operation_id)
);

-- 7. Optional occurrence_key on staged proposals so deliberate repeats in one story do not collapse.
ALTER TABLE import_staging_proposal
    ADD COLUMN IF NOT EXISTS occurrence_key VARCHAR(160);
