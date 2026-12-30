-- Forward-only schema for Tripventory Autopilot (AP01, AP05, AP07, AP10, AP17, AP18, AP20).
-- Additive only: old clients continue to read/write road_trip_entry, road_trip_city_stop and road_trip_track_point untouched.
-- All user-owned tables cascade on DELETE FROM app_user (GDPR erasure, OD-08).

CREATE TABLE IF NOT EXISTS road_trip_segment (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    trip_id             UUID NOT NULL REFERENCES road_trip_entry(id) ON DELETE CASCADE,
    mode                TEXT NOT NULL,
    confidence          DOUBLE PRECISION NOT NULL CHECK (confidence >= 0.0 AND confidence <= 1.0),
    reason              TEXT NOT NULL,
    rules_version       TEXT NOT NULL,
    provenance          TEXT NOT NULL CHECK (provenance IN ('OBSERVED','INFERRED','PLANNED','RECONSTRUCTED','UNKNOWN','MANUAL_OVERRIDE')),
    activity_label      TEXT NULL,
    start_epoch_ms      BIGINT NOT NULL,
    end_epoch_ms        BIGINT NOT NULL CHECK (end_epoch_ms >= start_epoch_ms),
    start_zone_id       TEXT NOT NULL,
    end_zone_id         TEXT NOT NULL,
    start_local_date    TEXT NOT NULL,
    end_local_date      TEXT NOT NULL,
    start_sequence_no   BIGINT NOT NULL,
    end_sequence_no     BIGINT NOT NULL CHECK (end_sequence_no >= start_sequence_no),
    distance_meters     DOUBLE PRECISION NOT NULL CHECK (distance_meters >= 0.0),
    elevation_gain_m    DOUBLE PRECISION NOT NULL DEFAULT 0.0 CHECK (elevation_gain_m >= 0.0),
    linked_flight_id    UUID NULL REFERENCES flight_activity(activity_id) ON DELETE SET NULL,
    is_private          BOOLEAN NOT NULL DEFAULT FALSE,
    is_transit          BOOLEAN NOT NULL DEFAULT FALSE,
    manual_override     BOOLEAN NOT NULL DEFAULT FALSE,
    row_version         BIGINT NOT NULL DEFAULT 1,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_road_trip_segment_trip ON road_trip_segment(trip_id, start_sequence_no);
CREATE INDEX IF NOT EXISTS idx_road_trip_segment_user ON road_trip_segment(user_id, start_epoch_ms DESC);

CREATE TABLE IF NOT EXISTS road_trip_edit_op (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    trip_id             UUID NULL REFERENCES road_trip_entry(id) ON DELETE SET NULL,
    client_mutation_id  UUID NOT NULL,
    op_kind             TEXT NOT NULL CHECK (op_kind IN ('SPLIT','MERGE','FLIGHT_SPLIT','METADATA','SEGMENTS_UPSERT','UNDO')),
    snapshot_json       JSONB NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, client_mutation_id)
);
CREATE INDEX IF NOT EXISTS idx_road_trip_edit_op_user ON road_trip_edit_op(user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS autopilot_preferences (
    user_id                     UUID PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    enabled                     BOOLEAN NOT NULL DEFAULT FALSE,
    profile                     TEXT NOT NULL DEFAULT 'SMART' CHECK (profile IN ('SMART','PRECISION','BATTERY_SAVER')),
    flight_split_policy         TEXT NOT NULL DEFAULT 'ASK_WHEN_AMBIGUOUS'
                                CHECK (flight_split_policy IN ('NEW_TRIP_AFTER_DESTINATION_FLIGHT','SINGLE_JOURNEY_UNTIL_RETURN','ASK_WHEN_AMBIGUOUS')),
    auto_finish_on_flight       BOOLEAN NOT NULL DEFAULT FALSE,
    auto_start_after_flight     BOOLEAN NOT NULL DEFAULT FALSE,
    on_device_only              BOOLEAN NOT NULL DEFAULT TRUE,
    cloud_track_sync            BOOLEAN NOT NULL DEFAULT FALSE,
    smart_alerts                BOOLEAN NOT NULL DEFAULT FALSE,
    driving_mute                BOOLEAN NOT NULL DEFAULT TRUE,
    anonymous_quality_counters  BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS travel_together_share (
    id                      UUID PRIMARY KEY,
    owner_user_id           UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    trip_id                 UUID NULL REFERENCES road_trip_entry(id) ON DELETE CASCADE,
    segment_id              UUID NULL REFERENCES road_trip_segment(id) ON DELETE CASCADE,
    title                   TEXT NOT NULL,
    scope                   TEXT NOT NULL CHECK (scope IN ('TRIP','SEGMENT','JOURNEY')),
    visibility              TEXT NOT NULL DEFAULT 'ONLY_ME' CHECK (visibility IN ('ONLY_ME','LINK_ACTIVE')),
    visible_from_at         TIMESTAMPTZ NULL,
    live_position_enabled   BOOLEAN NOT NULL DEFAULT FALSE,
    expires_at              TIMESTAMPTZ NOT NULL,
    revoked_at              TIMESTAMPTZ NULL,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_travel_together_share_owner ON travel_together_share(owner_user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS travel_together_invite (
    id              UUID PRIMARY KEY,
    share_id        UUID NOT NULL REFERENCES travel_together_share(id) ON DELETE CASCADE,
    owner_user_id   UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    role            TEXT NOT NULL CHECK (role IN ('CO_TRAVELER','GUEST','OBSERVER')),
    token_hash      TEXT NOT NULL UNIQUE,
    token_prefix    TEXT NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    revoked_at      TIMESTAMPTZ NULL,
    accepted_at     TIMESTAMPTZ NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS idx_travel_together_invite_share ON travel_together_invite(share_id);

CREATE TABLE IF NOT EXISTS travel_together_participant (
    id                  UUID PRIMARY KEY,
    share_id            UUID NOT NULL REFERENCES travel_together_share(id) ON DELETE CASCADE,
    participant_user_id UUID NULL REFERENCES app_user(id) ON DELETE CASCADE,
    role                TEXT NOT NULL CHECK (role IN ('CO_TRAVELER','GUEST','OBSERVER')),
    visible_from_at     TIMESTAMPTZ NOT NULL,
    accepted_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    left_at             TIMESTAMPTZ NULL,
    removed_at          TIMESTAMPTZ NULL
);
CREATE INDEX IF NOT EXISTS idx_travel_together_participant_share ON travel_together_participant(share_id);

-- Anonymous aggregate quality counts only (zero coordinates, zero PII, zero device IDs).
CREATE TABLE IF NOT EXISTS autopilot_quality_counter (
    user_id     UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    bucket_day  DATE NOT NULL,
    metric_key  TEXT NOT NULL,
    count_value BIGINT NOT NULL DEFAULT 0 CHECK (count_value >= 0),
    PRIMARY KEY (user_id, bucket_day, metric_key)
);
