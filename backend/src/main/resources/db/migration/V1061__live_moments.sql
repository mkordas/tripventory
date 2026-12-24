-- TV-1061: live moments storage, suppression counts and delivery outbox (docs/architecture/LIVE_MOMENTS.md).
-- No coordinates, street addresses or flight numbers are stored in any table.
-- All user-owned rows cascade on app_user deletion for synchronous GDPR account erasure.

CREATE TABLE live_moment (
    id              UUID         PRIMARY KEY,
    user_id         UUID         NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    kind            VARCHAR(32)  NOT NULL,
    origin          VARCHAR(32)  NOT NULL,
    place_entity_id UUID         NULL REFERENCES geo_entity(id),
    source_ref      VARCHAR(128) NOT NULL,
    occurred_at     TIMESTAMPTZ  NOT NULL,
    observed_at     TIMESTAMPTZ  NOT NULL,
    processed_at    TIMESTAMPTZ  NOT NULL,
    visible_at      TIMESTAMPTZ  NOT NULL,
    local_date      DATE         NOT NULL,
    zone_id         VARCHAR(64)  NOT NULL,
    dedup_key       VARCHAR(160) NOT NULL,
    payload         JSONB        NOT NULL DEFAULT '{}'::jsonb,
    revision        INTEGER      NOT NULL DEFAULT 1,
    deleted_at      TIMESTAMPTZ  NULL,
    CONSTRAINT uq_live_moment_user_dedup UNIQUE (user_id, dedup_key),
    CONSTRAINT chk_live_moment_kind CHECK (
        kind IN ('AT_ATTRACTION', 'ARRIVED_CITY', 'LANDED', 'UPCOMING_COUNTRY', 'NEW_COUNTRY', 'COLLECTION_MILESTONE')
    ),
    CONSTRAINT chk_live_moment_origin CHECK (
        origin IN ('LIVE_HERE_NOW', 'LIVE_FLIGHT_STATE', 'LIVE_LANDING_DETECTED', 'AUTO_VISIT_CONFIRMED')
    ),
    CONSTRAINT chk_live_moment_source_ref CHECK (btrim(source_ref) <> ''),
    CONSTRAINT chk_live_moment_zone_id CHECK (btrim(zone_id) <> ''),
    CONSTRAINT chk_live_moment_dedup_key CHECK (btrim(dedup_key) <> ''),
    CONSTRAINT chk_live_moment_visible_after_processed CHECK (visible_at >= processed_at),
    CONSTRAINT chk_live_moment_payload_object CHECK (jsonb_typeof(payload) = 'object'),
    CONSTRAINT chk_live_moment_revision CHECK (revision >= 1)
);

CREATE INDEX idx_live_moment_user_visible
    ON live_moment (user_id, visible_at, id);

CREATE INDEX idx_live_moment_user_source_active
    ON live_moment (user_id, source_ref)
    WHERE deleted_at IS NULL;

CREATE TABLE live_moment_suppression (
    user_id UUID        NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    day     DATE        NOT NULL,
    kind    VARCHAR(32) NOT NULL,
    reason  VARCHAR(32) NOT NULL,
    count   INTEGER     NOT NULL DEFAULT 1,
    PRIMARY KEY (user_id, day, kind, reason),
    CONSTRAINT chk_live_moment_suppression_kind CHECK (
        kind IN ('AT_ATTRACTION', 'ARRIVED_CITY', 'LANDED', 'UPCOMING_COUNTRY', 'NEW_COUNTRY', 'COLLECTION_MILESTONE')
    ),
    CONSTRAINT chk_live_moment_suppression_reason CHECK (
        reason IN ('NOT_LIVE_ORIGIN', 'CLOCK_SKEW', 'STALE_OCCURRENCE', 'SYNC_REPLAY', 'LOW_CONFIDENCE', 'DUPLICATE', 'NO_CONSENT')
    ),
    CONSTRAINT chk_live_moment_suppression_count CHECK (count >= 1)
);

CREATE INDEX idx_live_moment_suppression_day
    ON live_moment_suppression (day);

CREATE TABLE live_moment_outbox (
    id         UUID        PRIMARY KEY,
    moment_id  UUID        NOT NULL REFERENCES live_moment(id) ON DELETE CASCADE,
    created_at TIMESTAMPTZ NOT NULL,
    due_at     TIMESTAMPTZ NOT NULL,
    drained_at TIMESTAMPTZ NULL,
    CONSTRAINT uq_live_moment_outbox_moment UNIQUE (moment_id),
    CONSTRAINT chk_live_moment_outbox_due CHECK (due_at >= created_at)
);

CREATE INDEX idx_live_moment_outbox_pending
    ON live_moment_outbox (due_at, id)
    WHERE drained_at IS NULL;
