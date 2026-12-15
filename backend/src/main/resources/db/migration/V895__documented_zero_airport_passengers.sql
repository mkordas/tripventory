-- Forward-only correction of the V27 invariant: zero is an observed count; NULL is unknown.
ALTER TABLE airport_detail DROP CONSTRAINT airport_detail_passengers_chk;
ALTER TABLE airport_detail ADD CONSTRAINT airport_detail_passengers_chk CHECK (
    (annual_passengers IS NULL AND passengers_year IS NULL)
    OR (annual_passengers IS NOT NULL AND passengers_year IS NOT NULL
        AND annual_passengers >= 0 AND passengers_year BETWEEN 1990 AND 2100
        AND (annual_passengers > 0 OR (passengers_source IS NOT NULL AND passengers_source ~ '^https://[^[:space:]]+$')))
);
