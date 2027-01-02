-- No passenger identifiers. Legacy debits retain V1292_2's direct two-clock window.
CREATE TABLE pulse_schedule_match (
    scope TEXT NOT NULL,
    occurrence_id UUID NOT NULL,
    schedule BIGINT NOT NULL,
    matched_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (scope, occurrence_id, schedule)
);
CREATE INDEX pulse_schedule_lookup ON pulse_schedule_match(scope, schedule, occurrence_id);
CREATE INDEX pulse_schedule_expiry ON pulse_schedule_match(matched_at);
CREATE INDEX pulse_pending_radar ON pulse_occurrence(valid_until)
    WHERE reading->>'radarPending'='true';
