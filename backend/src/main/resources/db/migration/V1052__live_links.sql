CREATE TABLE live_link (
    id UUID PRIMARY KEY,
    circle_id UUID NOT NULL REFERENCES sharing_circle(id) ON DELETE CASCADE,
    token_hash VARCHAR(64) NOT NULL UNIQUE,
    token_prefix VARCHAR(16) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CHECK (expires_at > created_at AND expires_at <= created_at + INTERVAL '720 hours')
);

CREATE INDEX idx_live_link_circle ON live_link(circle_id);
