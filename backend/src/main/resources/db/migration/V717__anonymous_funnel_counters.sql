-- TV-717: Allowlisted anonymous aggregate funnel counters, sealed-week state, and operational maintenance checkpoint.
-- Normative contract: docs/architecture/ANONYMOUS_FUNNELS.md (TV-716).
-- Zero per-event rows, zero user/account keys, zero timestamps finer than UTC day on funnel_counter.

CREATE TABLE funnel_counter (
    period_type TEXT NOT NULL CHECK (period_type IN ('DAY', 'WEEK')),
    period_start DATE NOT NULL,
    event TEXT NOT NULL CHECK (event IN (
        'onboarding_shown',
        'onboarding_first_flight_added',
        'onboarding_first_country_marked',
        'onboarding_completed',
        'import_started',
        'import_preview_shown',
        'import_commit_succeeded',
        'import_commit_abandoned',
        'feature_opened_explore',
        'feature_opened_sets',
        'feature_opened_flights',
        'feature_opened_road_trips',
        'feature_opened_wrapped',
        'feature_share_created'
    )),
    count BIGINT NOT NULL CHECK (count >= 0),
    PRIMARY KEY (period_type, period_start, event),
    CONSTRAINT chk_funnel_counter_week_monday CHECK (
        period_type <> 'WEEK' OR EXTRACT(ISODOW FROM period_start) = 1
    )
);

CREATE TABLE funnel_sealed_week (
    week_start DATE PRIMARY KEY CHECK (EXTRACT(ISODOW FROM week_start) = 1),
    status TEXT NOT NULL CHECK (status IN ('FINALIZED', 'INCOMPLETE_WITHHELD', 'DISCLOSURE_WITHHELD')),
    sealed_at TIMESTAMPTZ NOT NULL
);

CREATE TABLE funnel_maintenance_state (
    job_name TEXT PRIMARY KEY,
    last_successful_run_at TIMESTAMPTZ,
    last_attempted_run_at TIMESTAMPTZ,
    last_status TEXT NOT NULL DEFAULT 'NEVER_RUN' CHECK (last_status IN ('NEVER_RUN', 'OK', 'FAILED')),
    last_purged_before_day DATE,
    last_purged_before_week DATE
);
