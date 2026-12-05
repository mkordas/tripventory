package io.tripventory.sights.infrastructure.jdbc

import io.tripventory.shared.catalog.TopSightDefinition
import io.tripventory.sights.application.SightCatalogRepository
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

@Repository
class JdbcSightCatalogRepository(private val jdbc: JdbcTemplate) : SightCatalogRepository {
    override fun findVisitedGeoEntityIds(userId: UUID, collectionCode: String): List<UUID> = jdbc.query(
        """SELECT entry.geo_entity_id
             FROM sight_catalog_entry entry
             JOIN sight_collection collection ON collection.id = entry.collection_id
             JOIN visit_episode visit
               ON visit.geo_entity_id = entry.geo_entity_id AND visit.user_id = ?
             LEFT JOIN activity a
               ON a.id = visit.activity_id AND a.user_id = visit.user_id
            WHERE collection.collection_code = ?
              AND entry.active = TRUE
              AND (visit.activity_id IS NULL OR (a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'))
            GROUP BY entry.geo_entity_id, entry.rank
            ORDER BY entry.rank""".trimIndent(),
        { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) },
        userId, collectionCode
    )

    override fun syncCatalog(collectionId: UUID, collectionCode: String, entries: List<TopSightDefinition>) {
        jdbc.update(
            """INSERT INTO sight_collection(id, collection_code, name_key, description_key)
               VALUES (?, ?, 'sights.top1000.name', 'sights.top1000.description')
               ON CONFLICT (collection_code) DO NOTHING""".trimIndent(),
            collectionId, collectionCode
        )

        entries.forEach { entry ->
            val entityId = UUID.fromString(entry.geoEntityId)
            val catalogEntryId = UUID.fromString(entry.catalogEntryId)
            val canonicalName = entry.localizedNames["en"] ?: entry.slug

            jdbc.update(
                """INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status)
                   VALUES (?, 'ATTRACTION', ?, 'ACTIVE')
                   ON CONFLICT (id) DO UPDATE SET
                     canonical_name = EXCLUDED.canonical_name,
                     lifecycle_status = 'ACTIVE',
                     updated_at = now()""".trimIndent(),
                entityId, canonicalName
            )

            jdbc.update(
                """INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id)
                   VALUES (?, ?, 'TRIPVENTORY_CURATED_SIGHT', ?)
                   ON CONFLICT (source_code, external_id) DO UPDATE SET
                     geo_entity_id = EXCLUDED.geo_entity_id,
                     last_imported_at = now()""".trimIndent(),
                md5Uuid("TRIPVENTORY_SIGHT:${entry.slug}:EXTERNAL"), entityId, entry.slug
            )

            jdbc.update(
                """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
                   VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(?, ?), 4326), 'TRIPVENTORY_CURATED_SIGHT')
                   ON CONFLICT (id) DO UPDATE SET geom = EXCLUDED.geom""".trimIndent(),
                md5Uuid("TRIPVENTORY_SIGHT_GEOMETRY:${entry.slug}"), entityId, entry.longitude, entry.latitude
            )

            entry.localizedNames.forEach { (lang, localizedName) ->
                jdbc.update(
                    """INSERT INTO geo_entity_name(
                           id, geo_entity_id, name, language_tag, name_type, source_code, source_external_id, is_preferred_name
                       )
                       VALUES (?, ?, ?, ?, 'LOCAL', 'TRIPVENTORY_CURATED_SIGHT', ?, TRUE)
                       ON CONFLICT (id) DO UPDATE SET
                         name = EXCLUDED.name,
                         language_tag = EXCLUDED.language_tag,
                         is_preferred_name = TRUE""".trimIndent(),
                    md5Uuid("TRIPVENTORY_SIGHT_NAME:${entry.slug}:$lang"),
                    entityId,
                    localizedName,
                    lang,
                    "${entry.slug}:$lang"
                )
            }

            jdbc.update(
                """INSERT INTO sight_catalog_entry(
                       id, collection_id, geo_entity_id, slug, rank, category_code, illustration_asset_key, active
                   )
                   VALUES (?, ?, ?, ?, ?, ?, ?, TRUE)
                   ON CONFLICT (collection_id, geo_entity_id) DO UPDATE SET
                     slug = EXCLUDED.slug,
                     rank = EXCLUDED.rank,
                     category_code = EXCLUDED.category_code,
                     illustration_asset_key = EXCLUDED.illustration_asset_key,
                     active = TRUE""".trimIndent(),
                catalogEntryId, collectionId, entityId, entry.slug, entry.rank, entry.categoryCode, entry.illustrationAssetKey
            )
        }

        val activeEntityIds = entries.map { UUID.fromString(it.geoEntityId) }
        if (activeEntityIds.isNotEmpty()) {
            val placeholders = activeEntityIds.joinToString(",") { "?" }
            jdbc.update(
                "UPDATE sight_catalog_entry SET active = FALSE WHERE collection_id = ? AND geo_entity_id NOT IN ($placeholders)",
                collectionId, *activeEntityIds.toTypedArray()
            )
        }

        reconcileCountryRelationships(entries)
    }

    override fun reconcileCountryRelationships(entries: List<TopSightDefinition>) {
        entries.forEach { entry ->
            val entityId = UUID.fromString(entry.geoEntityId)
            entry.countryCodes.forEach { iso3 ->
                jdbc.update(
                    """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                       SELECT ?, country.geo_entity_id, ?, 'LOCATED_IN', 'TRIPVENTORY_CURATED_SIGHT'
                         FROM territorial_unit_detail country
                        WHERE country.iso_3166_1_alpha3 = ?
                       ON CONFLICT (parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) DO NOTHING""".trimIndent(),
                    md5Uuid("TRIPVENTORY_SIGHT_COUNTRY:${entry.slug}:$iso3"),
                    entityId,
                    iso3
                )
            }
        }
    }

    private fun md5Uuid(input: String): UUID {
        val bytes = MessageDigest.getInstance("MD5").digest(input.toByteArray(StandardCharsets.UTF_8))
        val hex = bytes.joinToString("") { "%02x".format(it) }
        return UUID.fromString(
            "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
        )
    }
}
