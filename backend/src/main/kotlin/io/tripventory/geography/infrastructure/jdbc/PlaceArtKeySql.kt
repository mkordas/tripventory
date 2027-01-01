package io.tripventory.geography.infrastructure.jdbc

/** One artwork identity per canonical registry place. Curated keys win, including generated sight-<slug>; unmapped UNESCO retains its legacy numeric key. */
fun placeArtKeySql(entityId: String, unescoRef: String): String = """
    COALESCE(
      (SELECT COALESCE(NULLIF(art.illustration_asset_key, ''), 'sight-' || art.slug) FROM sight_catalog_entry art
       JOIN sight_collection art_collection ON art_collection.id = art.collection_id
       WHERE art.geo_entity_id = $entityId AND art.active
         AND (NULLIF(art.illustration_asset_key, '') IS NOT NULL OR
              art_collection.collection_code IN ('WORLD_ICONS_250', 'WORLD_ISLANDS', 'WORLD_NATIONAL_PARKS',
                'WORLD_PEAKS_VOLCANOES', 'WORLD_WATERFALLS', 'WORLD_CAVES', 'WORLD_DESERTS',
                'WORLD_RIVERS_LONGEST_100', 'WORLD_RIVERS_BEAUTIFUL', 'WORLD_LAKES_LARGEST_100', 'WORLD_LAKES_BEAUTIFUL'))
       ORDER BY CASE WHEN NULLIF(art.illustration_asset_key, '') IS NULL THEN 1 ELSE 0 END,
                CASE art_collection.collection_code WHEN 'WORLD_ICONS_250' THEN 0 WHEN 'WORLD_UNESCO' THEN 2 ELSE 1 END,
                art.rank, art_collection.collection_code, art.id LIMIT 1),
      CASE WHEN $unescoRef ~ '^[0-9]+$' THEN 'unesco-' || LPAD($unescoRef, GREATEST(4, LENGTH($unescoRef)), '0') END
    )
""".trimIndent()
