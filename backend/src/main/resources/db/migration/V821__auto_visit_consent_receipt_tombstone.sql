-- TV-821: coordinate-free automatic visit receipts, consent epochs, suppressions and detection tombstones.

ALTER TABLE visit_episode DROP CONSTRAINT ck_visit_source;
ALTER TABLE visit_episode ADD CONSTRAINT ck_visit_source
    CHECK (source IN ('MANUAL_USER','CSV_IMPORT','ROAD_TRIP_CONFIRMATION','DERIVED_PROPAGATION','GPS_AUTOMATIC'));

CREATE TABLE auto_visit_consent_epoch (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    epoch_revision BIGINT NOT NULL CHECK (epoch_revision > 0),
    standing_foreground BOOLEAN NOT NULL DEFAULT FALSE,
    background_started_at TIMESTAMPTZ,
    background_ends_at TIMESTAMPTZ,
    revoked_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_auto_visit_consent_epoch_user_revision UNIQUE (user_id, epoch_revision)
);

CREATE INDEX ix_auto_visit_consent_epoch_user ON auto_visit_consent_epoch (user_id, epoch_revision DESC);

CREATE TABLE auto_visit_detection_tombstone (
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    detection_id UUID NOT NULL,
    epoch_revision BIGINT NOT NULL CHECK (epoch_revision > 0),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, detection_id)
);

CREATE TABLE auto_visit_suppression (
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    suppression_revision BIGINT NOT NULL CHECK (suppression_revision > 0),
    reason TEXT NOT NULL CHECK (reason IN ('AUTOMATIC_UNDO','SUGGESTION_DISMISS','USER_RESET')),
    visit_episode_id UUID REFERENCES visit_episode(id) ON DELETE SET NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, geo_entity_id)
);

CREATE TABLE auto_visit_receipt (
    visit_episode_id UUID PRIMARY KEY REFERENCES visit_episode(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    profile_version TEXT NOT NULL,
    consent_epoch_id UUID NOT NULL REFERENCES auto_visit_consent_epoch(id),
    consent_epoch_revision BIGINT NOT NULL,
    first_fix_at TIMESTAMPTZ NOT NULL,
    last_fix_at TIMESTAMPTZ NOT NULL,
    local_date DATE NOT NULL,
    zone_id TEXT NOT NULL,
    independent_fix_count INT NOT NULL CHECK (independent_fix_count >= 3),
    worst_accuracy_m DOUBLE PRECISION NOT NULL CHECK (worst_accuracy_m > 0 AND worst_accuracy_m <= 200),
    trigger_kind TEXT NOT NULL CHECK (trigger_kind IN ('FOREGROUND','GEOFENCE','TRIP_RECORDING')),
    detection_id UUID NOT NULL,
    device_created_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_auto_visit_receipt_detection UNIQUE (user_id, detection_id),
    CHECK (last_fix_at >= first_fix_at)
);

CREATE INDEX ix_auto_visit_receipt_user_place ON auto_visit_receipt (user_id, geo_entity_id);

ALTER TABLE sync_mutation DROP CONSTRAINT IF EXISTS ck_sync_mutation_type;
ALTER TABLE sync_mutation ADD CONSTRAINT ck_sync_mutation_type
    CHECK (mutation_type IN (
        'FLIGHT_SELECT','FLIGHT_MANUAL_CORRECTION','VISIT_CREATE','ROAD_TRIP_TRACK_APPEND',
        'COUNTRY_PREFERENCES_UPDATE','TRIP_HISTORICAL_UPSERT','VISIT_UPDATE',
        'ACTIVITY_SOFT_DELETE','ACTIVITY_RESTORE','COLLECTION_MEMBER_TOGGLE','WANT_MUTATE',
        'FLIGHT_MANUAL_CREATE','AUTO_VISIT_CONSENT_UPSERT'));