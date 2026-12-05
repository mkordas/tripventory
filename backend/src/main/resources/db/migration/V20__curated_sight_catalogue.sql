-- Curated sight collections are separate from canonical place identity and user visit history.
-- One attraction may belong to multiple collections without duplicating geo_entity rows.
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
    rank INTEGER NOT NULL,
    category_code VARCHAR(40) NOT NULL,
    illustration_asset_key VARCHAR(120),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT ck_sight_rank_positive CHECK (rank > 0),
    CONSTRAINT uq_sight_collection_rank UNIQUE (collection_id, rank),
    CONSTRAINT uq_sight_collection_entity UNIQUE (collection_id, geo_entity_id)
);
CREATE INDEX ix_sight_catalog_active_rank ON sight_catalog_entry(collection_id, rank)
    WHERE active = TRUE;
CREATE INDEX ix_sight_catalog_entity ON sight_catalog_entry(geo_entity_id);

-- Descriptions are translated independently of canonical names in geo_entity_name.
CREATE TABLE sight_catalog_localization (
    catalog_entry_id UUID NOT NULL REFERENCES sight_catalog_entry(id) ON DELETE CASCADE,
    language_tag VARCHAR(35) NOT NULL,
    description TEXT,
    short_description VARCHAR(500),
    PRIMARY KEY (catalog_entry_id, language_tag),
    CONSTRAINT ck_sight_language_tag CHECK (language_tag = lower(language_tag))
);

INSERT INTO sight_collection(id, collection_code, name_key, description_key)
VALUES ('10000000-0000-4000-8000-000000000100', 'TOP_1000_SIGHTS',
        'sights.top1000.name', 'sights.top1000.description')
ON CONFLICT (collection_code) DO UPDATE SET
    name_key = EXCLUDED.name_key, description_key = EXCLUDED.description_key;
