package io.tripventory.geography.infrastructure.jdbc

/** One catalogue artwork identity for every read model. Explicit curated assets win; official refs use the art pack's four-digit key. */
internal fun placeArtKeySql(entityId: String, unescoRef: String): String = """
    COALESCE(
      (SELECT NULLIF(art.illustration_asset_key, '') FROM sight_catalog_entry art
       JOIN sight_collection art_collection ON art_collection.id = art.collection_id
       WHERE art.geo_entity_id = $entityId AND art.active AND NULLIF(art.illustration_asset_key, '') IS NOT NULL
       ORDER BY CASE art_collection.collection_code WHEN 'WORLD_ICONS_250' THEN 0 WHEN 'WORLD_UNESCO' THEN 2 ELSE 1 END,
                art.rank, art_collection.collection_code, art.id LIMIT 1),
      CASE WHEN $unescoRef ~ '^[0-9]+$' THEN 'unesco-' || LPAD($unescoRef, GREATEST(4, LENGTH($unescoRef)), '0') END
    )
""".trimIndent()
