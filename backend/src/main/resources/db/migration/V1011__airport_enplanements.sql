-- Enplanements (boardings, e.g. FAA CY2025) are a different metric from total passengers (TV-1011).
-- They get their own value, year and source columns so a boarding count is never stored as annual_passengers.
-- annual_passengers keeps meaning verified total passengers only.
ALTER TABLE airport_detail
    ADD COLUMN annual_enplanements BIGINT,
    ADD COLUMN enplanements_year INTEGER,
    ADD COLUMN enplanements_source TEXT,
    ADD CONSTRAINT airport_detail_enplanements_chk CHECK (
        (annual_enplanements IS NULL AND enplanements_year IS NULL AND enplanements_source IS NULL)
        OR (annual_enplanements IS NOT NULL AND enplanements_year IS NOT NULL AND enplanements_source IS NOT NULL
            AND annual_enplanements >= 0 AND enplanements_year BETWEEN 1990 AND 2100
            AND enplanements_source ~ '^https://[^[:space:]]+$')
    );
