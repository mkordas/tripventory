-- TV-1051: sharing circles and live-sharing consent (docs/architecture/LIVE_MOMENTS.md).
-- No row means ONLY_ME: nothing is shared until a circle has an active consent.

CREATE TABLE sharing_circle (
    id         UUID        PRIMARY KEY,
    user_id    UUID        NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    name       VARCHAR(60) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL,
    deleted_at TIMESTAMPTZ NULL,
    CONSTRAINT chk_sharing_circle_name CHECK (btrim(name) <> '')
);

CREATE INDEX idx_sharing_circle_user ON sharing_circle (user_id, created_at);

CREATE TABLE circle_consent (
    id           UUID        PRIMARY KEY,
    circle_id    UUID        NOT NULL REFERENCES sharing_circle(id) ON DELETE CASCADE,
    consent_kind VARCHAR(32) NOT NULL,
    granted_at   TIMESTAMPTZ NOT NULL,
    expires_at   TIMESTAMPTZ NOT NULL,
    revoked_at   TIMESTAMPTZ NULL,
    CONSTRAINT chk_circle_consent_kind CHECK (
        consent_kind IN ('PLACES', 'FLIGHTS', 'COLLECTIBLES', 'UPCOMING', 'NOTIFICATION_DETAIL')
    ),
    CONSTRAINT chk_circle_consent_window CHECK (expires_at > granted_at)
);

-- One open row per circle and kind. An expired row stays open until the next grant closes it.
CREATE UNIQUE INDEX uq_circle_consent_open
    ON circle_consent (circle_id, consent_kind)
    WHERE revoked_at IS NULL;
