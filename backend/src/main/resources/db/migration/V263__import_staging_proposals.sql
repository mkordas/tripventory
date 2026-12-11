-- Tier C proposals have no activity IDs and are erased with their owning account.
CREATE TABLE import_staging_proposal (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    proposal_type   TEXT NOT NULL CHECK (proposal_type IN ('FLIGHT_PROPOSAL', 'TRIP_PROPOSAL', 'VISIT_PROPOSAL')),
    source          TEXT NOT NULL CHECK (source IN ('BOOKING', 'TRAVEL_NOTE')),
    confidence      DOUBLE PRECISION CHECK (confidence BETWEEN 0 AND 1),
    details         JSONB NOT NULL CHECK (jsonb_typeof(details) = 'object'),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_import_staging_proposal_user_created ON import_staging_proposal(user_id, created_at DESC, id);
