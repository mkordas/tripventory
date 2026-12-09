-- TV-213: one `collection` table for personal lists (USER_COLLECTION) and curated system sets (SYSTEM_SET) over any GeoEntity type.
-- V21 `sight_collection` / `sight_catalog_entry` stay as the Top-1000 read model until TV-234; their rows are mirrored here.
ALTER TABLE collection ALTER COLUMN owner_user_id DROP NOT NULL;
ALTER TABLE collection
    ADD COLUMN collection_kind VARCHAR(20) NOT NULL DEFAULT 'USER_COLLECTION',
    ADD COLUMN system_code VARCHAR(60),
    ADD COLUMN name_key VARCHAR(120),
    ADD COLUMN description_key VARCHAR(160);
ALTER TABLE collection
    ADD CONSTRAINT ck_collection_kind CHECK (
        (collection_kind = 'USER_COLLECTION' AND owner_user_id IS NOT NULL AND system_code IS NULL) OR
        (collection_kind = 'SYSTEM_SET' AND owner_user_id IS NULL AND system_code IS NOT NULL AND name_key IS NOT NULL));
CREATE UNIQUE INDEX uq_collection_system_code ON collection(system_code) WHERE system_code IS NOT NULL;

INSERT INTO collection(id, owner_user_id, name, description, collection_kind, system_code, name_key, description_key)
SELECT sc.id, NULL, CASE sc.collection_code WHEN 'TOP_1000_SIGHTS' THEN 'Top 1000 sights' ELSE sc.collection_code END, NULL, 'SYSTEM_SET', sc.collection_code, sc.name_key, sc.description_key
  FROM sight_collection sc
ON CONFLICT (id) DO NOTHING;

INSERT INTO collection_member(id, collection_id, geo_entity_id)
SELECT gen_random_uuid(), e.collection_id, e.geo_entity_id
  FROM sight_catalog_entry e
 WHERE e.active
   AND EXISTS (SELECT 1 FROM collection c WHERE c.id = e.collection_id AND c.collection_kind = 'SYSTEM_SET')
ON CONFLICT (collection_id, geo_entity_id) DO NOTHING;
