-- TV-224: airline and aircraft-type reference catalogues. Rows are loaded from catalogue/*.tsv at startup (no data in this migration).
-- Rarity is derived at read time from produced_count (shared AircraftRarity), so it is never stored here.
CREATE TABLE aircraft_type (
    icao_code          VARCHAR(4) PRIMARY KEY,
    manufacturer       VARCHAR(80) NOT NULL,
    family             VARCHAR(80) NOT NULL,
    model              VARCHAR(120) NOT NULL,
    propulsion         VARCHAR(16) NOT NULL,
    produced_count     INTEGER NOT NULL,
    production_status  VARCHAR(20) NOT NULL,
    classic            BOOLEAN NOT NULL DEFAULT FALSE,
    source             VARCHAR(200) NOT NULL,
    CONSTRAINT ck_aircraft_type_propulsion CHECK (propulsion IN ('JET', 'TURBOPROP', 'PISTON')),
    CONSTRAINT ck_aircraft_type_status CHECK (production_status IN ('IN_PRODUCTION', 'OUT_OF_PRODUCTION')),
    CONSTRAINT ck_aircraft_type_count CHECK (produced_count >= 0)
);

CREATE TABLE airline (
    id           UUID PRIMARY KEY,
    icao_code    VARCHAR(3) NOT NULL,
    iata_code    VARCHAR(2),
    name         VARCHAR(160) NOT NULL,
    country_code VARCHAR(2) NOT NULL,
    active_from  INTEGER NOT NULL,
    active_to    INTEGER,
    source       VARCHAR(200) NOT NULL,
    CONSTRAINT uq_airline_icao_from UNIQUE (icao_code, active_from),
    CONSTRAINT ck_airline_years CHECK (active_to IS NULL OR active_to >= active_from)
);
CREATE INDEX idx_airline_iata ON airline (iata_code) WHERE iata_code IS NOT NULL;
