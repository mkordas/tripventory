-- TV-704. No provider, scheduler or production keys are configured.
CREATE TABLE gmail_oauth_attempt (
    owner_id UUID PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    session_id UUID NOT NULL REFERENCES auth_session(id) ON DELETE CASCADE,
    state_hash CHAR(64) NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    -- NULL during exchange. Keep the fence until commit, cancellation or expiry.
    challenge_secret BYTEA
);
CREATE INDEX gmail_attempt_session ON gmail_oauth_attempt(session_id);
CREATE INDEX gmail_attempt_expiry ON gmail_oauth_attempt(expires_at);

CREATE SEQUENCE gmail_grant_generation;
CREATE TABLE gmail_oauth_grant (
    owner_id UUID PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    generation BIGINT NOT NULL DEFAULT nextval('gmail_grant_generation'),
    credential_version BIGINT NOT NULL DEFAULT 1,
    consent_version INT NOT NULL,
    authorized_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    phase TEXT NOT NULL CHECK (phase IN ('PAUSED', 'ACTIVE', 'REVOKING')),
    refresh_started_at TIMESTAMPTZ,
    refresh_secret BYTEA,
    CHECK ((phase = 'REVOKING') = (refresh_secret IS NULL))
);
CREATE INDEX gmail_grant_expiry ON gmail_oauth_grant(expires_at);

-- Reserve every current and retiring lookup key in the same transaction as the grant.
CREATE TABLE gmail_mailbox_binding (
    key_version INT NOT NULL,
    digest BYTEA NOT NULL,
    owner_id UUID NOT NULL REFERENCES gmail_oauth_grant(owner_id) ON DELETE CASCADE,
    PRIMARY KEY (key_version, digest),
    UNIQUE (owner_id, key_version)
);

-- A deployment must share a lookup key across all writers. This probe contains no account data.
-- Switch the anchor only after every live binding has an alias under its replacement.
CREATE TABLE gmail_lookup_anchor (
    singleton BOOLEAN PRIMARY KEY DEFAULT TRUE CHECK (singleton),
    key_version INT NOT NULL,
    probe BYTEA NOT NULL
);
