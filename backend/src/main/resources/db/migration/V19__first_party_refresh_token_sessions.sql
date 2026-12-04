-- First-party refresh-token sessions minted from verified external OIDC logins.
-- Plaintext access and refresh tokens are never persisted; only SHA-256 digests are stored.
CREATE TABLE auth_session (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id),
    oidc_issuer VARCHAR(500) NOT NULL,
    oidc_subject VARCHAR(500) NOT NULL,
    client_platform VARCHAR(16) NOT NULL,
    display_name VARCHAR(255),
    email VARCHAR(320),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_refreshed_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    revocation_reason VARCHAR(64),
    CONSTRAINT ck_auth_session_platform CHECK (client_platform IN ('WEB', 'ANDROID', 'IOS', 'OTHER')),
    CONSTRAINT ck_auth_session_expiry CHECK (expires_at > created_at)
);
CREATE INDEX ix_auth_session_user_active ON auth_session(user_id, created_at ASC) WHERE revoked_at IS NULL;

CREATE TABLE auth_refresh_token (
    id UUID PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES auth_session(id) ON DELETE CASCADE,
    token_hash CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    rotated_at TIMESTAMPTZ,
    replaced_by_token_id UUID REFERENCES auth_refresh_token(id),
    revoked_at TIMESTAMPTZ,
    CONSTRAINT uq_auth_refresh_token_hash UNIQUE (token_hash),
    CONSTRAINT ck_auth_refresh_token_expiry CHECK (expires_at > created_at)
);
CREATE INDEX ix_auth_refresh_token_session ON auth_refresh_token(session_id, created_at DESC);

CREATE TABLE auth_access_token (
    id UUID PRIMARY KEY,
    session_id UUID NOT NULL REFERENCES auth_session(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES app_user(id),
    token_hash CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at TIMESTAMPTZ NOT NULL,
    revoked_at TIMESTAMPTZ,
    CONSTRAINT uq_auth_access_token_hash UNIQUE (token_hash),
    CONSTRAINT ck_auth_access_token_expiry CHECK (expires_at > created_at)
);
CREATE INDEX ix_auth_access_token_session ON auth_access_token(session_id, expires_at DESC);
