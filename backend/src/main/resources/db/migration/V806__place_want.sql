CREATE TABLE place_want_episode (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    wanted_at TIMESTAMPTZ NOT NULL,
    closed_at TIMESTAMPTZ,
    row_version BIGINT NOT NULL DEFAULT 0,
    linked_evidence_id UUID,
    wanted_time_uncertain BOOLEAN NOT NULL DEFAULT FALSE,
    closed_time_uncertain BOOLEAN NOT NULL DEFAULT FALSE,
    CHECK (closed_at IS NULL OR closed_at >= wanted_at)
);

CREATE INDEX ix_place_want_episode_user_place ON place_want_episode (user_id, geo_entity_id, wanted_at, id);
CREATE UNIQUE INDEX ux_place_want_open ON place_want_episode (user_id, geo_entity_id) WHERE closed_at IS NULL;

-- Keep a per-place revision even after the last episode is removed so old operations stay stale.
CREATE TABLE place_want_revision (
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    revision BIGINT NOT NULL CHECK (revision > 0),
    PRIMARY KEY (user_id, geo_entity_id)
);

-- Receipts retain only the operation identity, command digest and response revision.
CREATE TABLE place_want_operation (
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    operation_id UUID NOT NULL,
    command_digest TEXT NOT NULL,
    result_revision TEXT NOT NULL,
    PRIMARY KEY (user_id, operation_id)
);
