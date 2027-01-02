-- Fly Together: direct flight invitations, temporary QR/short-code/Nearby sessions,
-- confirmed co-traveller links, read-only observers, guest access, personal arrival confirmations,
-- and opt-in recurring sharing. Strictly separate from flight_booking_detail and sharing_circle.

CREATE TABLE user_pairing_code (
    user_id         UUID PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    code_hash       CHAR(64) NOT NULL UNIQUE,
    code_display    VARCHAR(16) NOT NULL,
    active          BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE flight_share_connection (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    peer_user_id    UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    status          VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    source          VARCHAR(32) NOT NULL DEFAULT 'CO_TRAVEL',
    muted           BOOLEAN NOT NULL DEFAULT FALSE,
    last_shared_at  TIMESTAMPTZ,
    shared_count    INTEGER NOT NULL DEFAULT 0,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_fsc_not_self CHECK (user_id <> peer_user_id),
    CONSTRAINT ck_fsc_status CHECK (status IN ('ACTIVE', 'BLOCKED', 'REMOVED')),
    CONSTRAINT ck_fsc_source CHECK (source IN ('CO_TRAVEL', 'PAIRING_CODE', 'INVITATION')),
    CONSTRAINT uq_fsc_pair UNIQUE (user_id, peer_user_id)
);
CREATE INDEX ix_fsc_user_status ON flight_share_connection(user_id, status, last_shared_at DESC);

CREATE TABLE flight_share_session (
    id                          UUID PRIMARY KEY,
    host_user_id                UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    mode                        VARCHAR(24) NOT NULL,
    status                      VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    token_hash                  CHAR(64) UNIQUE,
    token_prefix                VARCHAR(16),
    short_code_hash             CHAR(64) UNIQUE,
    short_code_display          VARCHAR(12),
    short_code_attempts         INTEGER NOT NULL DEFAULT 0,
    admission_expires_at        TIMESTAMPTZ,
    access_expires_at           TIMESTAMPTZ,
    admissions_closed_at        TIMESTAMPTZ,
    revoked_at                  TIMESTAMPTZ,
    nearby_token_hash           CHAR(64),
    nearby_symbol_key           VARCHAR(24),
    nearby_phrase               VARCHAR(48),
    nearby_match_number         VARCHAR(8),
    nearby_expires_at           TIMESTAMPTZ,
    created_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at                  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_fss_mode CHECK (mode IN ('DIRECT_ONLY', 'QR_SESSION', 'PUBLIC_LINK')),
    CONSTRAINT ck_fss_status CHECK (status IN ('ACTIVE', 'ADMISSIONS_CLOSED', 'REVOKED', 'EXPIRED')),
    CONSTRAINT ck_fss_direct_no_token CHECK (mode <> 'DIRECT_ONLY' OR (token_hash IS NULL AND short_code_hash IS NULL))
);
CREATE INDEX ix_fss_host ON flight_share_session(host_user_id, created_at DESC);
CREATE INDEX ix_fss_nearby_token ON flight_share_session(nearby_token_hash) WHERE nearby_token_hash IS NOT NULL;

CREATE TABLE flight_share_session_leg (
    id                      UUID PRIMARY KEY,
    session_id              UUID NOT NULL REFERENCES flight_share_session(id) ON DELETE CASCADE,
    host_flight_id          UUID REFERENCES activity(id) ON DELETE SET NULL,
    leg_order               INTEGER NOT NULL DEFAULT 0,
    canonical_key           VARCHAR(160) NOT NULL,
    flight_number           VARCHAR(30) NOT NULL DEFAULT '',
    airline_code            VARCHAR(12),
    operating_carrier_code  VARCHAR(12),
    origin_airport_id       UUID REFERENCES airport_detail(geo_entity_id),
    destination_airport_id  UUID REFERENCES airport_detail(geo_entity_id),
    origin_iata             VARCHAR(8) NOT NULL,
    destination_iata        VARCHAR(8) NOT NULL,
    origin_city             VARCHAR(120),
    destination_city        VARCHAR(120),
    scheduled_dep_local     VARCHAR(32),
    scheduled_arr_local     VARCHAR(32),
    departure_zone          VARCHAR(80),
    arrival_zone            VARCHAR(80),
    scheduled_dep_at        TIMESTAMPTZ,
    scheduled_arr_at        TIMESTAMPTZ,
    date_only               BOOLEAN NOT NULL DEFAULT FALSE,
    flight_status           VARCHAR(24) NOT NULL DEFAULT 'PLANNED',
    origin_lat              DOUBLE PRECISION,
    origin_lon              DOUBLE PRECISION,
    dest_lat                DOUBLE PRECISION,
    dest_lon                DOUBLE PRECISION,
    CONSTRAINT uq_fssl_session_canonical UNIQUE (session_id, canonical_key)
);
CREATE INDEX ix_fssl_session ON flight_share_session_leg(session_id, leg_order);
CREATE INDEX ix_fssl_host_flight ON flight_share_session_leg(host_flight_id) WHERE host_flight_id IS NOT NULL;

CREATE TABLE flight_share_invitation (
    id                      UUID PRIMARY KEY,
    session_id              UUID NOT NULL REFERENCES flight_share_session(id) ON DELETE CASCADE,
    sender_user_id          UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    recipient_user_id       UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    suggested_role          VARCHAR(24) NOT NULL DEFAULT 'CO_TRAVELLER',
    source                  VARCHAR(24) NOT NULL DEFAULT 'DIRECT',
    status                  VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    idempotency_key         VARCHAR(80) NOT NULL,
    match_label             VARCHAR(64),
    undo_until_at           TIMESTAMPTZ,
    created_at              TIMESTAMPTZ NOT NULL DEFAULT now(),
    responded_at            TIMESTAMPTZ,
    expires_at              TIMESTAMPTZ,
    CONSTRAINT ck_fsi_role CHECK (suggested_role IN ('CO_TRAVELLER', 'FOLLOWER')),
    CONSTRAINT ck_fsi_source CHECK (source IN ('DIRECT', 'REPEAT', 'SHORT_CODE', 'NEARBY', 'QR_CLAIM', 'RECURRING')),
    CONSTRAINT ck_fsi_status CHECK (status IN ('PENDING', 'PENDING_APPROVAL', 'ACCEPTED_JOINED', 'ACCEPTED_LINKED', 'ACCEPTED_FOLLOWING', 'DECLINED', 'WITHDRAWN', 'REJECTED', 'EXPIRED')),
    CONSTRAINT uq_fsi_sender_idem UNIQUE (sender_user_id, recipient_user_id, session_id)
);
CREATE INDEX ix_fsi_recipient_status ON flight_share_invitation(recipient_user_id, status, created_at DESC);
CREATE INDEX ix_fsi_session_status ON flight_share_invitation(session_id, status);

CREATE TABLE flight_share_participant (
    id                              UUID PRIMARY KEY,
    session_id                      UUID NOT NULL REFERENCES flight_share_session(id) ON DELETE CASCADE,
    user_id                         UUID REFERENCES app_user(id) ON DELETE CASCADE,
    guest_token_hash                CHAR(64) UNIQUE,
    guest_nickname                  VARCHAR(64),
    role                            VARCHAR(24) NOT NULL,
    verified                        BOOLEAN NOT NULL DEFAULT TRUE,
    accepted_leg_keys               TEXT[] NOT NULL DEFAULT '{}'::text[],
    linked_flight_ids               UUID[] NOT NULL DEFAULT '{}'::uuid[],
    status                          VARCHAR(24) NOT NULL DEFAULT 'ACTIVE',
    alert_delays_cancellations      BOOLEAN NOT NULL DEFAULT TRUE,
    alert_departure_landing         BOOLEAN NOT NULL DEFAULT TRUE,
    alert_personal_confirmation     BOOLEAN NOT NULL DEFAULT TRUE,
    alert_approaching_arrival       BOOLEAN NOT NULL DEFAULT FALSE,
    alert_gate_terminal             BOOLEAN NOT NULL DEFAULT FALSE,
    joined_at                       TIMESTAMPTZ NOT NULL DEFAULT now(),
    left_at                         TIMESTAMPTZ,
    CONSTRAINT ck_fsp_role CHECK (role IN ('CO_TRAVELLER', 'FOLLOWER', 'GUEST_PARTICIPANT')),
    CONSTRAINT ck_fsp_status CHECK (status IN ('ACTIVE', 'LEFT', 'REMOVED', 'REVOKED')),
    CONSTRAINT ck_fsp_identity CHECK (user_id IS NOT NULL OR guest_token_hash IS NOT NULL OR status IN ('LEFT', 'REMOVED', 'REVOKED'))
);
CREATE UNIQUE INDEX ux_fsp_session_user ON flight_share_participant(session_id, user_id) WHERE user_id IS NOT NULL;
CREATE INDEX ix_fsp_user_active ON flight_share_participant(user_id, role, status) WHERE user_id IS NOT NULL;

CREATE TABLE flight_personal_arrival (
    id                  UUID PRIMARY KEY,
    flight_id           UUID NOT NULL REFERENCES activity(id) ON DELETE CASCADE,
    user_id             UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    note                VARCHAR(240),
    idempotency_key     VARCHAR(80) NOT NULL,
    confirmed_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_fpa_flight_user UNIQUE (flight_id, user_id)
);

CREATE TABLE flight_share_alert_event (
    id                  UUID PRIMARY KEY,
    session_id          UUID NOT NULL REFERENCES flight_share_session(id) ON DELETE CASCADE,
    event_kind          VARCHAR(32) NOT NULL,
    dedup_key           VARCHAR(160) NOT NULL,
    payload_summary     VARCHAR(240),
    occurred_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_fsae_dedup UNIQUE (session_id, dedup_key)
);
CREATE INDEX ix_fsae_session_time ON flight_share_alert_event(session_id, occurred_at DESC);

CREATE TABLE flight_share_session_previous_token (
    token_hash          CHAR(64) PRIMARY KEY,
    session_id          UUID NOT NULL REFERENCES flight_share_session(id) ON DELETE CASCADE,
    retired_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_fsspt_session ON flight_share_session_previous_token(session_id);

CREATE TABLE flight_recurring_share (
    id                  UUID PRIMARY KEY,
    sender_user_id      UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    recipient_user_id   UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    status              VARCHAR(24) NOT NULL DEFAULT 'PENDING',
    paused_by_user_id   UUID REFERENCES app_user(id) ON DELETE SET NULL,
    activated_at        TIMESTAMPTZ,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_frs_not_self CHECK (sender_user_id <> recipient_user_id),
    CONSTRAINT ck_frs_status CHECK (status IN ('PENDING', 'ACTIVE', 'PAUSED', 'REVOKED')),
    CONSTRAINT uq_frs_pair UNIQUE (sender_user_id, recipient_user_id)
);

CREATE TABLE flight_recurring_exclusion (
    share_id            UUID NOT NULL REFERENCES flight_recurring_share(id) ON DELETE CASCADE,
    flight_id           UUID NOT NULL REFERENCES activity(id) ON DELETE CASCADE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (share_id, flight_id)
);
