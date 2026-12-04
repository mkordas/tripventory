-- Production identity mapping. A subject is namespaced by issuer; emails are deliberately not identity keys.
CREATE TABLE oidc_identity (
    id UUID PRIMARY KEY,
    issuer VARCHAR(500) NOT NULL,
    subject VARCHAR(500) NOT NULL,
    user_id UUID NOT NULL REFERENCES app_user(id),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_oidc_identity_issuer_subject UNIQUE (issuer, subject),
    CONSTRAINT uq_oidc_identity_user_issuer UNIQUE (user_id, issuer)
);
CREATE INDEX ix_oidc_identity_user ON oidc_identity(user_id);

-- Local wall-clock schedule data needs the airport's IANA zone; no fixed offset is persisted as a substitute.
ALTER TABLE airport_detail ADD COLUMN timezone_id VARCHAR(80);

-- Flight-specific lifecycle is separate from the generic activity lifecycle.
ALTER TABLE flight_activity ADD COLUMN flight_status VARCHAR(24) NOT NULL DEFAULT 'PLANNED';
ALTER TABLE flight_activity ADD COLUMN actual_aircraft_registration VARCHAR(24);
ALTER TABLE flight_activity ADD COLUMN actual_destination_airport_id UUID REFERENCES airport_detail(geo_entity_id);
ALTER TABLE flight_activity ADD COLUMN actual_departure_source VARCHAR(24);
ALTER TABLE flight_activity ADD COLUMN actual_arrival_source VARCHAR(24);
ALTER TABLE flight_activity ADD COLUMN aircraft_source VARCHAR(24);
ALTER TABLE flight_activity ADD COLUMN actual_destination_source VARCHAR(24);
ALTER TABLE flight_activity ADD COLUMN manual_correction_at TIMESTAMPTZ;
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_status
    CHECK (flight_status IN ('PLANNED','COMPLETED','CANCELLED','DIVERTED','UNCONFIRMED'));
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_departure_source
    CHECK (actual_departure_source IS NULL OR actual_departure_source IN ('PROVIDER','CSV_IMPORT','MANUAL_USER'));
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_arrival_source
    CHECK (actual_arrival_source IS NULL OR actual_arrival_source IN ('PROVIDER','CSV_IMPORT','MANUAL_USER'));
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_aircraft_source
    CHECK (aircraft_source IS NULL OR aircraft_source IN ('PROVIDER','CSV_IMPORT','MANUAL_USER'));
ALTER TABLE flight_activity ADD CONSTRAINT ck_flight_destination_source
    CHECK (actual_destination_source IS NULL OR actual_destination_source IN ('PROVIDER','CSV_IMPORT','MANUAL_USER'));
UPDATE flight_activity f SET flight_status = CASE a.status
    WHEN 'COMPLETED' THEN 'COMPLETED'
    WHEN 'CANCELLED' THEN 'CANCELLED'
    ELSE 'PLANNED' END
FROM activity a WHERE a.id = f.activity_id;

CREATE TABLE flight_change_audit (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    activity_id UUID NOT NULL,
    change_source VARCHAR(24) NOT NULL,
    changed_fields JSONB NOT NULL,
    previous_values JSONB NOT NULL,
    new_values JSONB NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_flight_audit_source CHECK (change_source IN ('PROVIDER','CSV_IMPORT','MANUAL_USER')),
    CONSTRAINT fk_flight_audit_activity FOREIGN KEY (activity_id, user_id) REFERENCES activity(id, user_id)
);
CREATE INDEX ix_flight_audit_activity ON flight_change_audit(user_id, activity_id, created_at DESC);

-- Canonical entity relationships are explicit. Containment never creates a visit on its own.
CREATE TABLE geo_entity_relationship (
    id UUID PRIMARY KEY,
    parent_geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    child_geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    relationship_type VARCHAR(30) NOT NULL,
    source_code VARCHAR(80) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_geo_relationship_not_self CHECK (parent_geo_entity_id <> child_geo_entity_id),
    CONSTRAINT ck_geo_relationship_type CHECK (relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')),
    CONSTRAINT uq_geo_relationship UNIQUE (parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
);
CREATE INDEX ix_geo_relationship_child ON geo_entity_relationship(child_geo_entity_id, relationship_type);
CREATE INDEX ix_geo_relationship_parent ON geo_entity_relationship(parent_geo_entity_id, relationship_type);

CREATE TABLE visit_episode (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    activity_id UUID NOT NULL UNIQUE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    date_precision VARCHAR(20) NOT NULL,
    starts_on DATE NOT NULL,
    ends_on DATE NOT NULL,
    stay_group_id UUID,
    parent_episode_id UUID,
    source VARCHAR(24) NOT NULL,
    notes VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT ck_visit_precision CHECK (date_precision IN ('EXACT_DAY','DATE_RANGE','MONTH','YEAR')),
    CONSTRAINT ck_visit_dates CHECK (starts_on <= ends_on),
    CONSTRAINT ck_visit_source CHECK (source IN ('MANUAL_USER','CSV_IMPORT','ROAD_TRIP_CONFIRMATION')),
    CONSTRAINT fk_visit_activity FOREIGN KEY (activity_id, user_id) REFERENCES activity(id, user_id),
    CONSTRAINT fk_visit_parent FOREIGN KEY (parent_episode_id) REFERENCES visit_episode(id)
);
CREATE INDEX ix_visit_user_entity_dates ON visit_episode(user_id, geo_entity_id, starts_on, ends_on);
CREATE INDEX ix_visit_stay_group ON visit_episode(user_id, stay_group_id) WHERE stay_group_id IS NOT NULL;
CREATE UNIQUE INDEX ux_visit_user_entity_stay_group ON visit_episode(user_id, geo_entity_id, stay_group_id)
    WHERE stay_group_id IS NOT NULL;

-- Propagation is opt-in and typed. There are deliberately no default rules in this migration.
CREATE TABLE visit_propagation_rule (
    id UUID PRIMARY KEY,
    source_entity_type VARCHAR(40) NOT NULL,
    target_entity_type VARCHAR(40) NOT NULL,
    relationship_type VARCHAR(30) NOT NULL,
    enabled BOOLEAN NOT NULL DEFAULT FALSE,
    rule_version BIGINT NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_visit_propagation_types CHECK (
        source_entity_type IN ('TERRITORIAL_UNIT','CITY','ATTRACTION','AIRPORT','TRANSPORT_HUB') AND
        target_entity_type IN ('TERRITORIAL_UNIT','CITY','ATTRACTION','AIRPORT','TRANSPORT_HUB')),
    CONSTRAINT ck_visit_propagation_relationship CHECK (relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')),
    CONSTRAINT ck_visit_propagation_not_same CHECK (source_entity_type <> target_entity_type),
    CONSTRAINT uq_visit_propagation_rule UNIQUE (source_entity_type, target_entity_type, relationship_type)
);

CREATE TABLE collection (
    id UUID PRIMARY KEY,
    owner_user_id UUID NOT NULL REFERENCES app_user(id),
    name VARCHAR(160) NOT NULL,
    description VARCHAR(2000),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 0,
    CONSTRAINT uq_collection_owner_name UNIQUE (owner_user_id, name)
);
CREATE TABLE collection_member (
    id UUID PRIMARY KEY,
    collection_id UUID NOT NULL REFERENCES collection(id),
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    added_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    removed_at TIMESTAMPTZ,
    CONSTRAINT uq_collection_member UNIQUE (collection_id, geo_entity_id)
);
CREATE INDEX ix_collection_member_active ON collection_member(collection_id, geo_entity_id) WHERE removed_at IS NULL;

-- Legacy route-preview provenance table. Removed by V6 when Road Trips were redefined as travel-history capture.
CREATE TABLE curated_geo_entity (
    geo_entity_id UUID PRIMARY KEY REFERENCES geo_entity(id),
    catalogue_code VARCHAR(40) NOT NULL,
    external_id VARCHAR(240) NOT NULL,
    source_name VARCHAR(120) NOT NULL,
    source_url VARCHAR(1000) NOT NULL,
    license_code VARCHAR(80) NOT NULL,
    attribution TEXT NOT NULL,
    imported_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_curated_external UNIQUE (catalogue_code, external_id)
);
