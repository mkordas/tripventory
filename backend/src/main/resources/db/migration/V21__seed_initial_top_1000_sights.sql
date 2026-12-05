-- Small deterministic starter catalogue. Entries are canonical ATTRACTION entities;
-- replace/extend the ranking through data migrations or the catalogue import, never app constants.
WITH sights(rank, slug, name, country_iso3, category, asset) AS (
    VALUES
    (1,'machu-picchu','Machu Picchu','PER','CULTURAL','sight-machu-picchu'),
    (2,'petra','Petra','JOR','CULTURAL','sight-petra'),
    (3,'taj-mahal','Taj Mahal','IND','CULTURAL','sight-taj-mahal'),
    (4,'angkor-wat','Angkor Wat','KHM','CULTURAL','sight-angkor-wat'),
    (5,'colosseum','Colosseum','ITA','CULTURAL','sight-colosseum'),
    (6,'iguazu-falls','Iguazú Falls','ARG','NATURAL','sight-iguazu-falls'),
    (7,'victoria-falls','Victoria Falls','ZMB','NATURAL','sight-victoria-falls'),
    (8,'grand-canyon','Grand Canyon','USA','NATURAL','sight-grand-canyon'),
    (9,'great-wall','Great Wall of China','CHN','CULTURAL','sight-great-wall'),
    (10,'sagrada-familia','Sagrada Família','ESP','CULTURAL','sight-sagrada-familia'),
    (11,'acropolis','Acropolis of Athens','GRC','CULTURAL','sight-acropolis'),
    (12,'pyramids-giza','Pyramids of Giza','EGY','CULTURAL','sight-pyramids-giza'),
    (13,'matterhorn','Matterhorn','CHE','NATURAL','sight-matterhorn'),
    (14,'torres-del-paine','Torres del Paine','CHL','NATURAL','sight-torres-del-paine'),
    (15,'ha-long-bay','Ha Long Bay','VNM','NATURAL','sight-ha-long-bay')
), entities AS (
    INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status)
    SELECT md5('TRIPVENTORY_SIGHT:' || slug)::uuid, 'ATTRACTION', name, 'ACTIVE'
      FROM sights
    ON CONFLICT (id) DO UPDATE SET canonical_name = EXCLUDED.canonical_name,
                                   lifecycle_status = 'ACTIVE', updated_at = now()
    RETURNING id, canonical_name
), source_ids AS (
    INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id)
    SELECT md5('TRIPVENTORY_SIGHT:' || slug || ':EXTERNAL')::uuid,
           md5('TRIPVENTORY_SIGHT:' || slug)::uuid, 'TRIPVENTORY_CURATED_SIGHT', slug
      FROM sights
    ON CONFLICT (source_code, external_id) DO UPDATE SET
        geo_entity_id = EXCLUDED.geo_entity_id, last_imported_at = now()
    RETURNING geo_entity_id
), names AS (
    INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code, is_preferred_name)
    SELECT md5('TRIPVENTORY_SIGHT_NAME:' || slug || ':' || lang)::uuid,
           md5('TRIPVENTORY_SIGHT:' || slug)::uuid, localized_name, lang, 'LOCAL',
           'TRIPVENTORY_CURATED_SIGHT', TRUE
      FROM sights
      CROSS JOIN LATERAL (VALUES
        ('en', name),
        ('pl', CASE slug
          WHEN 'machu-picchu' THEN 'Machu Picchu'
          WHEN 'petra' THEN 'Petra'
          WHEN 'taj-mahal' THEN 'Tadź Mahal'
          WHEN 'angkor-wat' THEN 'Angkor Wat'
          WHEN 'colosseum' THEN 'Koloseum'
          WHEN 'iguazu-falls' THEN 'Wodospady Iguazu'
          WHEN 'victoria-falls' THEN 'Wodospady Wiktorii'
          WHEN 'grand-canyon' THEN 'Wielki Kanion Kolorado'
          WHEN 'great-wall' THEN 'Wielki Mur Chiński'
          WHEN 'sagrada-familia' THEN 'Sagrada Família'
          WHEN 'acropolis' THEN 'Akropol'
          WHEN 'pyramids-giza' THEN 'Piramidy w Gizie'
          WHEN 'matterhorn' THEN 'Matterhorn'
          WHEN 'torres-del-paine' THEN 'Torres del Paine'
          ELSE 'Zatoka Ha Long' END)
      ) localized(lang, localized_name)
    ON CONFLICT (id) DO UPDATE SET name = EXCLUDED.name, language_tag = EXCLUDED.language_tag,
                                   is_preferred_name = TRUE
    RETURNING geo_entity_id
)
INSERT INTO sight_catalog_entry(id, collection_id, geo_entity_id, rank, category_code, illustration_asset_key)
SELECT md5('TRIPVENTORY_TOP_1000:' || sights.slug)::uuid,
       '10000000-0000-4000-8000-000000000100'::uuid,
       md5('TRIPVENTORY_SIGHT:' || sights.slug)::uuid,
       sights.rank, sights.category, sights.asset
  FROM sights
ON CONFLICT (collection_id, geo_entity_id) DO UPDATE SET
    rank = EXCLUDED.rank, category_code = EXCLUDED.category_code,
    illustration_asset_key = EXCLUDED.illustration_asset_key, active = TRUE;

-- Explicit country containment makes attraction visits eligible for the existing country logic.
INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
SELECT md5('TRIPVENTORY_SIGHT_COUNTRY:' || sights.slug)::uuid,
       country.geo_entity_id, md5('TRIPVENTORY_SIGHT:' || sights.slug)::uuid,
       'LOCATED_IN', 'TRIPVENTORY_CURATED_SIGHT'
  FROM sights
  JOIN territorial_unit_detail country ON country.iso_3166_1_alpha3 = sights.country_iso3
ON CONFLICT (parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) DO NOTHING;
