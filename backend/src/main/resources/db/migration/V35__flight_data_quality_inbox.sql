-- TV-040: Flight data quality inbox with separate proposed corrections and resolve/dismiss lifecycle.
CREATE TABLE flight_quality_issue (
    id                  UUID PRIMARY KEY,
    user_id             UUID NOT NULL REFERENCES app_user(id),
    rule_id             VARCHAR(40) NOT NULL,
    severity            VARCHAR(16) NOT NULL,
    status              VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    target_kind         VARCHAR(24) NOT NULL,
    target_key          VARCHAR(120) NOT NULL,
    flight_activity_id  UUID,
    csv_batch_id        UUID REFERENCES csv_import_batch(id) ON DELETE CASCADE,
    csv_row_number      INTEGER,
    issue_fingerprint   VARCHAR(200) NOT NULL,
    detail_code         VARCHAR(64) NOT NULL,
    detail_args         JSONB NOT NULL DEFAULT '[]'::jsonb,
    proposed_correction JSONB,
    resolution_action   VARCHAR(40),
    dismiss_reason      VARCHAR(500),
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now(),
    resolved_at         TIMESTAMPTZ,
    dismissed_at        TIMESTAMPTZ,
    CONSTRAINT ck_fq_rule_id CHECK (rule_id IN ('MISSING_AIRPORT', 'IMPOSSIBLE_DURATION', 'AMBIGUOUS_ZONE', 'UNCONFIRMED_IMPORT')),
    CONSTRAINT ck_fq_severity CHECK (severity IN ('HIGH', 'MEDIUM')),
    CONSTRAINT ck_fq_status CHECK (status IN ('OPEN', 'RESOLVED', 'DISMISSED')),
    CONSTRAINT ck_fq_target_kind CHECK (target_kind IN ('FLIGHT', 'CSV_IMPORT_ROW')),
    CONSTRAINT ck_fq_target_ref CHECK (
        (target_kind = 'FLIGHT' AND flight_activity_id IS NOT NULL AND csv_batch_id IS NULL AND csv_row_number IS NULL) OR
        (target_kind = 'CSV_IMPORT_ROW' AND flight_activity_id IS NULL AND csv_batch_id IS NOT NULL AND csv_row_number IS NOT NULL)
    ),
    CONSTRAINT fk_fq_flight FOREIGN KEY (flight_activity_id, user_id) REFERENCES activity(id, user_id) ON DELETE CASCADE,
    CONSTRAINT uq_fq_user_rule_target UNIQUE (user_id, rule_id, target_key)
);

CREATE INDEX ix_fq_user_status ON flight_quality_issue(user_id, status, created_at DESC);
CREATE INDEX ix_fq_user_flight ON flight_quality_issue(user_id, flight_activity_id) WHERE flight_activity_id IS NOT NULL;
