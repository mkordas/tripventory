-- Inert without an explicitly constructed sync worker and a key ring. No OAuth material.
CREATE TABLE mailbox_sync (
    user_id UUID PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    connection_id UUID NOT NULL UNIQUE,
    state BYTEA NOT NULL,
    expires_at BIGINT NOT NULL
);
CREATE INDEX mailbox_sync_expiry ON mailbox_sync(expires_at);

-- Dismissal drops ciphertext but keeps the keyed replay barrier until its original expiry.
CREATE TABLE mailbox_receipt (
    id UUID PRIMARY KEY,
    connection_id UUID NOT NULL REFERENCES mailbox_sync(connection_id) ON DELETE CASCADE,
    key_version INTEGER NOT NULL,
    message_digest BYTEA NOT NULL,
    booking_digest BYTEA,
    segment_digest BYTEA,
    event_order BIGINT,
    ambiguous BOOLEAN NOT NULL,
    kind TEXT,
    outcome TEXT NOT NULL,
    suggestion BYTEA,
    recorded_at BIGINT NOT NULL,
    UNIQUE (connection_id, key_version, message_digest)
);
CREATE INDEX mailbox_booking ON mailbox_receipt(connection_id, key_version, booking_digest);
CREATE INDEX mailbox_expiry ON mailbox_receipt(connection_id, recorded_at);
