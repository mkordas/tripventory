-- Allow manual visits to be recorded with optional/unknown dates (date_precision = 'UNKNOWN')
-- alongside exact day, date range, month, and year precision.

ALTER TABLE visit_episode
    ALTER COLUMN starts_on DROP NOT NULL,
    ALTER COLUMN ends_on DROP NOT NULL;

ALTER TABLE visit_episode
    DROP CONSTRAINT ck_visit_precision,
    ADD CONSTRAINT ck_visit_precision CHECK (
        date_precision IN ('EXACT_DAY', 'DATE_RANGE', 'MONTH', 'YEAR', 'UNKNOWN')
    );

ALTER TABLE visit_episode
    DROP CONSTRAINT ck_visit_dates,
    ADD CONSTRAINT ck_visit_dates CHECK (
        (date_precision = 'UNKNOWN' AND starts_on IS NULL AND ends_on IS NULL)
        OR (date_precision <> 'UNKNOWN' AND starts_on IS NOT NULL AND ends_on IS NOT NULL AND starts_on <= ends_on)
    );
