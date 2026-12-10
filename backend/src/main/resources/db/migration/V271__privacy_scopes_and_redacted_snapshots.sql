-- TV-271: ONLY_ME granular visibility scopes and revocable redacted snapshot share links (OD-07).

CREATE TABLE user_privacy_scope (
    user_id     UUID        NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    scope       VARCHAR(48) NOT NULL,
    visibility  VARCHAR(32) NOT NULL DEFAULT 'ONLY_ME',
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (user_id, scope),
    CONSTRAINT chk_user_privacy_scope_name CHECK (
        scope IN (
            'WRAPPED_SUMMARY',
            'TROPHY_CABINET',
            'PROFILE_SUMMARY',
            'FLIGHTS_AND_ROUTES',
            'TRIPS_AND_TRACKS'
        )
    ),
    CONSTRAINT chk_user_privacy_visibility CHECK (
        visibility IN ('ONLY_ME', 'SHARE_LINK_SNAPSHOT')
    ),
    -- Raw activities, tracks, and profile summary are strictly locked to ONLY_ME.
    CONSTRAINT chk_user_privacy_sensitive_only_me CHECK (
        scope IN ('WRAPPED_SUMMARY', 'TROPHY_CABINET') OR visibility = 'ONLY_ME'
    )
);

CREATE TABLE redacted_share_snapshot (
    id           UUID         PRIMARY KEY,
    user_id      UUID         NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    scope        VARCHAR(48)  NOT NULL,
    token_hash   VARCHAR(64)  NOT NULL UNIQUE,
    token_prefix VARCHAR(24)  NOT NULL,
    title        VARCHAR(120) NOT NULL,
    period_year  INT          NULL,
    payload_json JSONB        NOT NULL,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now(),
    expires_at   TIMESTAMPTZ  NULL,
    revoked_at   TIMESTAMPTZ  NULL,
    CONSTRAINT chk_redacted_snapshot_scope CHECK (
        scope IN ('WRAPPED_SUMMARY', 'TROPHY_CABINET')
    ),
    CONSTRAINT chk_redacted_snapshot_year CHECK (
        period_year IS NULL OR (period_year BETWEEN 1900 AND 2200)
    )
);

CREATE INDEX idx_redacted_share_snapshot_user_created
    ON redacted_share_snapshot (user_id, created_at DESC);

CREATE INDEX idx_redacted_share_snapshot_user_scope_active
    ON redacted_share_snapshot (user_id, scope)
    WHERE revoked_at IS NULL;
