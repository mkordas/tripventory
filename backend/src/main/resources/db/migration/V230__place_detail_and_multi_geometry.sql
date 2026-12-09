-- TV-230: subcategory facts for ATTRACTION entities (the fixed 5 GeoEntity types stay untouched, FP-04) and
-- multi-geometry components for serial places (COMPONENT_POINT) without synthetic sub-attractions.
-- Every figure is nullable: an unknown stays NULL (Tier E), a visitor count needs a cited source (RV-03).
CREATE TABLE place_detail (
    geo_entity_id      UUID PRIMARY KEY,
    entity_type        VARCHAR(30) NOT NULL DEFAULT 'ATTRACTION',
    category_code      VARCHAR(40) NOT NULL,
    annual_visitors    BIGINT,
    visitors_source    VARCHAR(500),
    nearest_hub_km     NUMERIC(8, 1),
    elevation_meters   INTEGER,
    is_roadless_island BOOLEAN NOT NULL DEFAULT FALSE,
    unesco_ref         VARCHAR(40),
    created_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT fk_place_detail_geo FOREIGN KEY (geo_entity_id, entity_type) REFERENCES geo_entity(id, entity_type),
    CONSTRAINT ck_place_detail_attraction CHECK (entity_type = 'ATTRACTION'),
    CONSTRAINT ck_place_detail_category CHECK (category_code IN (
        'LANDMARK', 'PARK', 'ISLAND', 'PEAK', 'VOLCANO', 'WATERFALL', 'CAVE', 'GLACIER', 'DESERT', 'CANYON', 'CAPE')),
    CONSTRAINT ck_place_detail_visitors CHECK (annual_visitors IS NULL OR annual_visitors >= 0),
    CONSTRAINT ck_place_detail_visitors_cited CHECK (annual_visitors IS NULL OR length(btrim(coalesce(visitors_source, ''))) > 0),
    CONSTRAINT ck_place_detail_hub CHECK (nearest_hub_km IS NULL OR nearest_hub_km >= 0)
);
CREATE INDEX ix_place_detail_category ON place_detail(category_code);
CREATE INDEX ix_place_detail_unesco ON place_detail(unesco_ref) WHERE unesco_ref IS NOT NULL;

-- Serial places hold one COMPONENT_POINT geometry per component on the single GeoEntity.
CREATE INDEX ix_geo_geometry_component ON geo_entity_geometry(geo_entity_id) WHERE geometry_role = 'COMPONENT_POINT';
ALTER TABLE geo_entity_geometry ADD CONSTRAINT ck_geo_geometry_component_point
    CHECK (geometry_role <> 'COMPONENT_POINT' OR GeometryType(geom) = 'POINT');
