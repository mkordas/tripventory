-- Annual passenger count per airport (any recent year) used to rank the largest airports the user has not visited.
-- Values are seeded from catalogue/airport-passengers.tsv; NULL means no figure is known.
ALTER TABLE airport_detail
    ADD COLUMN annual_passengers BIGINT,
    ADD COLUMN passengers_year INTEGER,
    ADD COLUMN passengers_source TEXT,
    ADD CONSTRAINT airport_detail_passengers_chk CHECK (
        (annual_passengers IS NULL AND passengers_year IS NULL)
        OR (annual_passengers IS NOT NULL AND passengers_year IS NOT NULL
            AND annual_passengers > 0 AND passengers_year BETWEEN 1990 AND 2100)
    );
