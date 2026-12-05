-- Curated sight collections are separate from canonical place identity and user visit history.
-- PostgreSQL/PostGIS is the single runtime source of truth for canonical attraction entities,
-- geometry, search aliases, country relationships, and localized sight descriptions;
-- declarative files in backend/src/main/resources/catalogue/ seed these tables idempotently at startup.
CREATE TABLE sight_collection (
    id UUID PRIMARY KEY,
    collection_code VARCHAR(60) NOT NULL UNIQUE,
    name_key VARCHAR(120) NOT NULL,
    description_key VARCHAR(160) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE sight_catalog_entry (
    id UUID PRIMARY KEY,
    collection_id UUID NOT NULL REFERENCES sight_collection(id) ON DELETE CASCADE,
    geo_entity_id UUID NOT NULL REFERENCES geo_entity(id) ON DELETE CASCADE,
    slug VARCHAR(120) NOT NULL,
    rank INTEGER NOT NULL,
    category_code VARCHAR(40) NOT NULL,
    illustration_asset_key VARCHAR(120),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_sight_rank_positive CHECK (rank > 0),
    CONSTRAINT uq_sight_collection_slug UNIQUE (collection_id, slug),
    CONSTRAINT uq_sight_collection_rank UNIQUE (collection_id, rank),
    CONSTRAINT uq_sight_collection_entity UNIQUE (collection_id, geo_entity_id)
);
CREATE INDEX ix_sight_catalog_active_rank ON sight_catalog_entry(collection_id, rank)
    WHERE active = TRUE;
CREATE INDEX ix_sight_catalog_entity ON sight_catalog_entry(geo_entity_id);

CREATE TABLE sight_catalog_entry_text (
    catalog_entry_id UUID NOT NULL REFERENCES sight_catalog_entry(id) ON DELETE CASCADE,
    language_tag VARCHAR(16) NOT NULL,
    country_label VARCHAR(200) NOT NULL,
    short_description VARCHAR(500) NOT NULL,
    PRIMARY KEY (catalog_entry_id, language_tag)
);

INSERT INTO sight_collection(id, collection_code, name_key, description_key)
VALUES ('10000000-0000-4000-8000-000000000100', 'TOP_1000_SIGHTS',
        'sights.top1000.name', 'sights.top1000.description')
ON CONFLICT (collection_code) DO UPDATE SET
    name_key = EXCLUDED.name_key, description_key = EXCLUDED.description_key;
