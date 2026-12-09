-- Airport Collector 2.0 physical facets (TV-220). Inputs only: AirportRarity v2 (TV-221) turns them into a tier.
-- NULL always means "unknown", never "false": a missing source value must not demote or promote an airport.
ALTER TABLE airport_detail
    ADD COLUMN scheduled_service BOOLEAN,
    ADD COLUMN elevation_meters INTEGER,
    ADD COLUMN shortest_commercial_runway_meters INTEGER,
    ADD COLUMN unusual_surface_code VARCHAR(24),
    ADD COLUMN within_150km_major_hub BOOLEAN,
    ADD COLUMN special_approach_code VARCHAR(40),
    ADD COLUMN vaulted_historic_tier VARCHAR(16),
    ADD COLUMN vaulted_source TEXT,
    ADD CONSTRAINT ck_airport_elevation CHECK (elevation_meters IS NULL OR elevation_meters BETWEEN -500 AND 6000),
    ADD CONSTRAINT ck_airport_runway_length CHECK (shortest_commercial_runway_meters IS NULL OR shortest_commercial_runway_meters BETWEEN 1 AND 8000),
    ADD CONSTRAINT ck_airport_vault_tier CHECK (vaulted_historic_tier IS NULL
        OR vaulted_historic_tier IN ('COMMON', 'UNCOMMON', 'RARE', 'EPIC', 'LEGENDARY', 'MYTHIC')),
    ADD CONSTRAINT ck_airport_vault_source CHECK ((vaulted_historic_tier IS NULL) = (vaulted_source IS NULL));

-- Candidate lookup for the hub-proximity pass (>= 1M passengers).
CREATE INDEX ix_airport_major_hub ON airport_detail(latitude) WHERE annual_passengers >= 1000000;
