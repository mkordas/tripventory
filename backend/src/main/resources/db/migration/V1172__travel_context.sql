-- TV-1170 (OD-60): Private, user-editable Travel Context (optional birth year/date, current & earlier travel bases,
-- and rejected inferred base guesses). Solely for interpreting travel stories; never credits countries/cities as visited.

CREATE TABLE user_travel_context (
    user_id UUID PRIMARY KEY REFERENCES app_user(id) ON DELETE CASCADE,
    birth_year SMALLINT CHECK (birth_year IS NULL OR birth_year BETWEEN 1900 AND 2100),
    birth_date DATE CHECK (birth_date IS NULL OR EXTRACT(YEAR FROM birth_date) BETWEEN 1900 AND 2100),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_travel_context_birth_match CHECK (
        birth_year IS NULL OR birth_date IS NULL OR birth_year = EXTRACT(YEAR FROM birth_date)::SMALLINT
    )
);

CREATE TABLE user_travel_base (
    id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    label VARCHAR(200) NOT NULL,
    entity_type VARCHAR(30) NOT NULL CHECK (entity_type IN ('CITY','TERRITORIAL_UNIT')),
    country_code VARCHAR(8),
    is_current BOOLEAN NOT NULL DEFAULT FALSE,
    starts_on DATE,
    ends_on DATE,
    start_precision VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN' CHECK (start_precision IN ('EXACT_DAY','MONTH','YEAR','UNKNOWN')),
    end_precision VARCHAR(16) NOT NULL DEFAULT 'UNKNOWN' CHECK (end_precision IN ('EXACT_DAY','MONTH','YEAR','UNKNOWN')),
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_travel_base_dates CHECK (starts_on IS NULL OR ends_on IS NULL OR starts_on <= ends_on)
);
CREATE INDEX ix_user_travel_base_user ON user_travel_base(user_id, is_current DESC, starts_on DESC NULLS LAST);

CREATE TABLE user_rejected_base_inference (
    user_id UUID NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    period_start_year SMALLINT,
    period_end_year SMALLINT,
    trip_count_at_rejection INTEGER NOT NULL DEFAULT 0,
    dismissed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_user_rejected_base_user ON user_rejected_base_inference(user_id, geo_entity_id);
