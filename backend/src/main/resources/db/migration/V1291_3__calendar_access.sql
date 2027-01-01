CREATE TABLE deal_calendar_attempt (
    owner_id uuid PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    session_id uuid NOT NULL REFERENCES auth_session(id) ON DELETE CASCADE,
    state_hash text NOT NULL UNIQUE,
    verifier bytea NOT NULL,
    scopes text NOT NULL,
    expires_at timestamptz NOT NULL
);
CREATE TABLE deal_calendar (
    owner_id uuid PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    generation uuid NOT NULL,
    scopes text NOT NULL,
    refresh_secret bytea NOT NULL,
    selection bytea,
    snapshot bytea,
    checked_at timestamptz,
    next_at timestamptz,
    failure int,
    failures int NOT NULL DEFAULT 0,
    revision bigint NOT NULL DEFAULT 0
);
CREATE INDEX deal_calendar_due ON deal_calendar(next_at) WHERE next_at IS NOT NULL;
