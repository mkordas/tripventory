-- TV-1198: Airport Briefing private lounge access/visits, pre-flight alert prefs,
-- community baggage check & Wi-Fi speed reports, and Owner moderation audit log.
-- Forward-only migration; account-scoped tables are wired into account erasure and local E2E reset.

CREATE TABLE user_lounge_access (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL,
    program             VARCHAR(40) NOT NULL,
    alias               VARCHAR(120) NOT NULL,
    issuer              VARCHAR(120),
    variant             VARCHAR(120),
    country             VARCHAR(8),
    valid_from          DATE,
    valid_to            DATE,
    visits_limit        INTEGER,
    visits_used         INTEGER NOT NULL DEFAULT 0,
    reset_policy        VARCHAR(40),
    guest_fee_amount    NUMERIC(12, 2),
    guest_fee_currency  VARCHAR(3),
    free_guests_count   INTEGER,
    children_policy     VARCHAR(240),
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_user_lounge_access_user ON user_lounge_access(user_id);

CREATE TABLE user_lounge_visits (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL,
    access_id           UUID NOT NULL REFERENCES user_lounge_access(id) ON DELETE CASCADE,
    airport_iata        VARCHAR(3) NOT NULL,
    branch_id           VARCHAR(120) NOT NULL,
    flight_segment_key  VARCHAR(160),
    guests_count        INTEGER NOT NULL DEFAULT 0,
    visited_at          TIMESTAMPTZ NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_user_lounge_visits_user ON user_lounge_visits(user_id);
CREATE INDEX idx_user_lounge_visits_access ON user_lounge_visits(access_id);

CREATE TABLE flight_terminal_alert_prefs (
    user_id                       UUID PRIMARY KEY,
    enabled                       BOOLEAN NOT NULL DEFAULT TRUE,
    lead_minutes_before_departure INTEGER NOT NULL DEFAULT 240 CHECK (lead_minutes_before_departure BETWEEN 30 AND 1440),
    gate_reminder_buffer_minutes  INTEGER NOT NULL DEFAULT 10 CHECK (gate_reminder_buffer_minutes BETWEEN 0 AND 120),
    updated_at                    TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE baggage_check_reports (
    id                    UUID PRIMARY KEY,
    user_id               UUID NOT NULL,
    airport_iata          VARCHAR(3) NOT NULL,
    operating_airline     VARCHAR(8) NOT NULL,
    local_departure_date  DATE NOT NULL,
    flight_segment_key    VARCHAR(160) NOT NULL,
    terminal              VARCHAR(32),
    stage                 VARCHAR(24) NOT NULL DEFAULT 'UNKNOWN',
    bag_type              VARCHAR(32),
    dimension_checked     VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN',
    weight_checked        VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN',
    fee_charged_amount    NUMERIC(12, 2),
    fee_charged_currency  VARCHAR(3),
    gate_checked_free     BOOLEAN,
    client_mutation_id    VARCHAR(120),
    moderation_status     VARCHAR(24) NOT NULL DEFAULT 'APPROVED',
    version               INTEGER NOT NULL DEFAULT 1,
    retracted             BOOLEAN NOT NULL DEFAULT FALSE,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    CONSTRAINT uq_baggage_report_user_departure UNIQUE (user_id, airport_iata, operating_airline, local_departure_date, flight_segment_key)
);
CREATE INDEX idx_baggage_reports_pair_date ON baggage_check_reports(airport_iata, operating_airline, local_departure_date) WHERE NOT retracted;
CREATE INDEX idx_baggage_reports_user ON baggage_check_reports(user_id);

CREATE TABLE wifi_speed_reports (
    id                    UUID PRIMARY KEY,
    user_id               UUID NOT NULL,
    airport_iata          VARCHAR(3) NOT NULL,
    network_id            VARCHAR(120) NOT NULL,
    terminal              VARCHAR(32),
    zone                  VARCHAR(32),
    download_mbps         NUMERIC(10, 2),
    upload_mbps           NUMERIC(10, 2),
    ping_idle_ms          NUMERIC(10, 2),
    latency_down_ms       NUMERIC(10, 2),
    latency_up_ms         NUMERIC(10, 2),
    jitter_ms             NUMERIC(10, 2),
    packet_loss_pct       NUMERIC(6, 2),
    is_vpn                BOOLEAN NOT NULL DEFAULT FALSE,
    is_cellular_excluded  BOOLEAN NOT NULL DEFAULT FALSE,
    external_provider     VARCHAR(32),
    external_platform     VARCHAR(16),
    external_result_id    VARCHAR(64),
    manual_override       BOOLEAN NOT NULL DEFAULT FALSE,
    is_owner_verified     BOOLEAN NOT NULL DEFAULT FALSE,
    ads_type              VARCHAR(32),
    login_notes           VARCHAR(500),
    measured_at           TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    client_mutation_id    VARCHAR(120),
    moderation_status     VARCHAR(24) NOT NULL DEFAULT 'APPROVED',
    version               INTEGER NOT NULL DEFAULT 1,
    retracted             BOOLEAN NOT NULL DEFAULT FALSE,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE UNIQUE INDEX uq_wifi_external_result ON wifi_speed_reports(external_provider, external_platform, external_result_id)
    WHERE external_provider IS NOT NULL AND external_platform IS NOT NULL AND external_result_id IS NOT NULL AND NOT retracted;
CREATE INDEX idx_wifi_reports_airport_net ON wifi_speed_reports(airport_iata, network_id, measured_at DESC) WHERE NOT retracted;
CREATE INDEX idx_wifi_reports_user ON wifi_speed_reports(user_id);

CREATE TABLE briefing_moderation_audit (
    id                UUID PRIMARY KEY,
    item_kind         VARCHAR(32) NOT NULL,
    item_id           UUID NOT NULL,
    moderator_user_id UUID NOT NULL,
    action            VARCHAR(32) NOT NULL,
    previous_status   VARCHAR(24) NOT NULL,
    new_status        VARCHAR(24) NOT NULL,
    note              VARCHAR(500),
    created_at        TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
CREATE INDEX idx_briefing_mod_audit_item ON briefing_moderation_audit(item_kind, item_id);
CREATE INDEX idx_briefing_mod_audit_mod ON briefing_moderation_audit(moderator_user_id);
