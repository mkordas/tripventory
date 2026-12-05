ALTER TABLE airport_detail
    ADD COLUMN source_ident VARCHAR(16),
    ADD COLUMN website_url TEXT,
    ADD COLUMN wikipedia_url TEXT;

CREATE UNIQUE INDEX ux_airport_source_ident
    ON airport_detail(upper(source_ident))
    WHERE source_ident IS NOT NULL;

CREATE INDEX ix_airport_detail_icao
    ON airport_detail(upper(current_icao_code))
    WHERE current_icao_code IS NOT NULL;
