CREATE TABLE connect_consent_request (
    digest TEXT PRIMARY KEY,
    payload TEXT NOT NULL,
    user_id UUID REFERENCES app_user(id) ON DELETE CASCADE,
    session_id UUID,
    connection_id UUID REFERENCES connect_oauth_connection(id) ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX connect_consent_expiry ON connect_consent_request(expires_at);
CREATE INDEX connect_consent_owner ON connect_consent_request(user_id);
