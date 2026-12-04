-- GeoNames source identity is separate from Tripventory UUIDs. The mapping keeps imports idempotent
-- and lets Tripventory attach more sources later without changing user-owned visit references.
CREATE TABLE geo_entity_external_id (
    id UUID PRIMARY KEY,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id),
    source_code VARCHAR(40) NOT NULL,
    external_id VARCHAR(120) NOT NULL,
    source_modified_at DATE,
    last_imported_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_geo_external_source_id UNIQUE (source_code, external_id)
);
CREATE INDEX ix_geo_external_entity ON geo_entity_external_id(geo_entity_id, source_code);

-- Keep provider IDs on aliases too so a daily re-import updates rather than duplicates names.
ALTER TABLE geo_entity_name ADD COLUMN source_external_id VARCHAR(120);
ALTER TABLE geo_entity_name ADD COLUMN is_preferred_name BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE geo_entity_name ADD COLUMN is_short_name BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE geo_entity_name ADD COLUMN is_colloquial BOOLEAN NOT NULL DEFAULT FALSE;
CREATE UNIQUE INDEX ux_geo_entity_name_source_external_id
    ON geo_entity_name(source_code, source_external_id)
    WHERE source_code IS NOT NULL AND source_external_id IS NOT NULL;

-- Population and administrative codes improve disambiguation and ranking without making
-- the source's administrative hierarchy into Tripventory visit events.
ALTER TABLE city_detail ADD COLUMN population BIGINT;
ALTER TABLE city_detail ADD COLUMN admin1_code VARCHAR(20);
ALTER TABLE city_detail ADD COLUMN admin2_code VARCHAR(80);
ALTER TABLE city_detail ADD COLUMN timezone_id VARCHAR(80);
CREATE INDEX ix_city_detail_population ON city_detail(population DESC);

-- Search is substring-oriented (including names in scripts other than Latin).
CREATE EXTENSION IF NOT EXISTS pg_trgm;
CREATE INDEX ix_geo_entity_name_trgm ON geo_entity_name USING GIN (name gin_trgm_ops);
CREATE INDEX ix_geo_entity_canonical_name_trgm ON geo_entity USING GIN (canonical_name gin_trgm_ops);

-- This release always estimates historical legs between GeoNames populated-place coordinates.
-- It intentionally does not store user-entered or road-distance values.
ALTER TABLE road_trip_city_stop DROP COLUMN distance_from_previous_km;
