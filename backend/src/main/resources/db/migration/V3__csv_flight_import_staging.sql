CREATE TABLE csv_import_batch (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    original_csv TEXT NOT NULL,
    content_sha256 CHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'PREVIEWED',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    committed_at TIMESTAMPTZ,
    CONSTRAINT ck_csv_batch_status CHECK (status IN ('PREVIEWED','PARTIALLY_COMMITTED','COMMITTED'))
);
CREATE INDEX ix_csv_batch_user_created ON csv_import_batch(user_id, created_at DESC);
CREATE TABLE csv_import_row (
    batch_id UUID NOT NULL REFERENCES csv_import_batch(id) ON DELETE CASCADE,
    row_number INTEGER NOT NULL,
    original_row TEXT NOT NULL,
    flight_number VARCHAR(30),
    origin_iata CHAR(3),
    destination_iata CHAR(3),
    departure_local TIMESTAMP,
    departure_zone VARCHAR(80),
    departure_offset VARCHAR(12),
    departure_at TIMESTAMPTZ,
    arrival_local TIMESTAMP,
    arrival_zone VARCHAR(80),
    arrival_offset VARCHAR(12),
    arrival_at TIMESTAMPTZ,
    row_state VARCHAR(24) NOT NULL,
    issues JSONB NOT NULL DEFAULT '[]'::jsonb,
    duplicate_of_row INTEGER,
    reviewed BOOLEAN NOT NULL DEFAULT FALSE,
    committed_activity_id UUID,
    PRIMARY KEY (batch_id, row_number),
    CONSTRAINT ck_csv_row_state CHECK (row_state IN ('READY','INVALID','DUPLICATE','REQUIRES_REVIEW','COMMITTED')),
    CONSTRAINT ck_csv_row_number CHECK (row_number >= 2)
);
CREATE INDEX ix_csv_row_batch_state ON csv_import_row(batch_id, row_state, row_number);
