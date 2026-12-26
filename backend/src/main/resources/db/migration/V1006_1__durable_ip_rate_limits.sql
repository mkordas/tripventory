-- TV-1006: durable, bounded per-IP token buckets shared across replicas and restarts.
-- Only scoped cryptographic digests (never raw IP addresses or user/session tokens) are persisted,
-- and rows expire automatically once the bucket refills to capacity.
CREATE TABLE abuse_rate_limit_bucket (
    scope TEXT NOT NULL,
    identity_hash TEXT NOT NULL,
    tokens_scaled BIGINT NOT NULL CHECK (tokens_scaled >= 0),
    last_refill_ms BIGINT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (scope, identity_hash)
);

CREATE INDEX idx_abuse_rate_limit_bucket_expires_at
    ON abuse_rate_limit_bucket (expires_at);

CREATE INDEX idx_abuse_rate_limit_bucket_scope_expires_at
    ON abuse_rate_limit_bucket (scope, expires_at);
