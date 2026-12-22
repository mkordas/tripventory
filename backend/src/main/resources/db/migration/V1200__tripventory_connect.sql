-- Tripventory Connect: OAuth 2.1 Authorization Server, connections, confirmation tokens, idempotency, and audit log.
-- All opaque tokens and authorization codes are stored strictly as SHA-256 hex hashes.
-- All user-owned rows carry ON DELETE CASCADE to app_user(id) for synchronous GDPR account erasure.

CREATE TABLE IF NOT EXISTS connect_oauth_client (
    client_id                   TEXT PRIMARY KEY,
    client_name                 TEXT NOT NULL,
    registration_type           TEXT NOT NULL CHECK (registration_type IN ('DCR', 'CIMD', 'STATIC')),
    provider_hint               TEXT NOT NULL DEFAULT 'custom',
    redirect_uris               JSONB NOT NULL,
    token_endpoint_auth_method  TEXT NOT NULL DEFAULT 'none'
                                CHECK (token_endpoint_auth_method IN ('none', 'client_secret_post', 'client_secret_basic', 'private_key_jwt')),
    client_secret_hash          TEXT,
    jwks_uri                    TEXT,
    created_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS connect_oauth_connection (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    client_id       TEXT NOT NULL REFERENCES connect_oauth_client(client_id) ON DELETE CASCADE,
    provider_id     TEXT NOT NULL,
    display_name    TEXT NOT NULL,
    granted_scopes  TEXT[] NOT NULL,
    status          TEXT NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'REVOKED')),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_used_at    TIMESTAMPTZ,
    revoked_at      TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_connect_connection_user_status
    ON connect_oauth_connection(user_id, status);

CREATE TABLE IF NOT EXISTS connect_oauth_authorization_code (
    code_hash               TEXT PRIMARY KEY,
    client_id               TEXT NOT NULL REFERENCES connect_oauth_client(client_id) ON DELETE CASCADE,
    user_id                 UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    redirect_uri            TEXT NOT NULL,
    scopes                  TEXT[] NOT NULL,
    code_challenge          TEXT NOT NULL,
    code_challenge_method   TEXT NOT NULL CHECK (code_challenge_method = 'S256'),
    resource                TEXT,
    nonce                   TEXT,
    expires_at              TIMESTAMPTZ NOT NULL,
    consumed_at             TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_connect_auth_code_user_expires
    ON connect_oauth_authorization_code(user_id, expires_at);

CREATE TABLE IF NOT EXISTS connect_oauth_token (
    token_hash      TEXT PRIMARY KEY,
    token_type      TEXT NOT NULL CHECK (token_type IN ('ACCESS', 'REFRESH')),
    token_family    UUID NOT NULL,
    connection_id   UUID NOT NULL REFERENCES connect_oauth_connection(id) ON DELETE CASCADE,
    user_id         UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    client_id       TEXT NOT NULL,
    audience        TEXT NOT NULL,
    scopes          TEXT[] NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    rotated_at      TIMESTAMPTZ,
    revoked_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_connect_token_connection
    ON connect_oauth_token(connection_id);
CREATE INDEX IF NOT EXISTS idx_connect_token_family
    ON connect_oauth_token(token_family);
CREATE INDEX IF NOT EXISTS idx_connect_token_user_expires
    ON connect_oauth_token(user_id, expires_at);

CREATE TABLE IF NOT EXISTS connect_mutation_confirmation (
    token_hash      TEXT PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    connection_id   UUID,
    operation_type  TEXT NOT NULL,
    payload_hash    TEXT NOT NULL,
    summary_json    JSONB NOT NULL,
    expires_at      TIMESTAMPTZ NOT NULL,
    consumed_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_connect_confirmation_user_expires
    ON connect_mutation_confirmation(user_id, expires_at);

CREATE TABLE IF NOT EXISTS connect_idempotency_key (
    user_id         UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    operation_type  TEXT NOT NULL,
    idempotency_key TEXT NOT NULL,
    response_json   JSONB NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, operation_type, idempotency_key)
);

-- Metadata-only audit log: never stores raw prompts, booking text, or PII payloads.
CREATE TABLE IF NOT EXISTS connect_audit_log (
    id              BIGSERIAL PRIMARY KEY,
    user_id         UUID REFERENCES app_user(id) ON DELETE CASCADE,
    connection_id   UUID,
    provider_id     TEXT NOT NULL,
    event_type      TEXT NOT NULL,
    tool_name       TEXT,
    outcome         TEXT NOT NULL,
    error_code      TEXT,
    correlation_id  TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS idx_connect_audit_user_created
    ON connect_audit_log(user_id, created_at DESC);
