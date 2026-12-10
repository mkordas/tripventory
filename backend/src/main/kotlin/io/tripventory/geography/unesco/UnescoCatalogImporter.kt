package io.tripventory.geography.unesco

import io.tripventory.geography.unesco.UnescoCatalogLoader.Companion.SOURCE_CODE
import io.tripventory.geography.unesco.UnescoCatalogLoader.Companion.uuid
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

data class UnescoImportSummary(
    val sites: Int,
    val createdEntities: Int,
    val reusedEntities: Int,
    val componentPoints: Int,
    val countryLinks: Int,
    val unresolvedCountryLinks: Int
)

/**
 * Loads the UNESCO World Heritage manifest as `ATTRACTION` entities (TV-293). Idempotent and non-merging:
 * an entity is reused only when it already carries this UNESCO id (external id or `place_detail.unesco_ref`),
 * never by name or distance matching. Serial properties keep one entity with `COMPONENT_POINT` geometries.
 * Country links are `LOCATED_IN` only. No `WITHIN_CITY_BOUNDARY` edge is written: the manifest's city column is a
 * GeoNames candidate, not an official municipal boundary (OD-01).
 * Known gap: curated World Set sights that are also UNESCO sites are not linked automatically (no name/distance merging); see TV-294.
 */
@Service
@Order(20)
class UnescoCatalogImporter(
    private val loader: UnescoCatalogLoader,
    private val jdbc: JdbcTemplate
) : ApplicationRunner {
    private val log = org.slf4j.LoggerFactory.getLogger(UnescoCatalogImporter::class.java)

    @Transactional
    override fun run(args: ApplicationArguments) {
        val summary = importCatalog()
        if (summary.unresolvedCountryLinks > 0) log.warn("UNESCO import: {} country codes have no territorial unit: {}", summary.unresolvedCountryLinks, summary)
        else log.info("UNESCO import: {}", summary)
    }

    @Transactional
    fun importCatalog(): UnescoImportSummary {
        val sites = loader.sites
        val existing = HashMap<String, UUID>()
        jdbc.query("SELECT external_id, geo_entity_id FROM geo_entity_external_id WHERE source_code = ?", { rs ->
            existing[rs.getString(1)] = rs.getObject(2, UUID::class.java)
        }, SOURCE_CODE)
        jdbc.query("SELECT unesco_ref, geo_entity_id FROM place_detail WHERE unesco_ref IS NOT NULL", { rs ->
            existing.putIfAbsent(rs.getString(1), rs.getObject(2, UUID::class.java))
        })
        val preexistingIds = existing.values.toHashSet()

        val ids = sites.associate { it.unescoRef to (existing[it.unescoRef] ?: UnescoCatalogLoader.entityId(it.unescoRef)) }
        val created = sites.count { it.unescoRef !in existing }

        jdbc.batchUpdate(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', ?, 'ACTIVE') ON CONFLICT (id) DO NOTHING",
            sites.map { arrayOf<Any?>(ids.getValue(it.unescoRef), it.englishName.take(240)) }
        )
        jdbc.batchUpdate(
            """INSERT INTO place_detail(geo_entity_id, entity_type, category_code, unesco_ref)
               VALUES (?, 'ATTRACTION', 'LANDMARK', ?)
               ON CONFLICT (geo_entity_id) DO UPDATE SET unesco_ref = EXCLUDED.unesco_ref, updated_at = now()""".trimIndent(),
            sites.map { arrayOf<Any?>(ids.getValue(it.unescoRef), it.unescoRef) }
        )
        jdbc.batchUpdate(
            """INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id) VALUES (?, ?, ?, ?)
               ON CONFLICT (source_code, external_id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, last_imported_at = now()""".trimIndent(),
            sites.map { arrayOf<Any?>(uuid("UNESCO_WHC:EXTERNAL:${it.unescoRef}"), ids.getValue(it.unescoRef), SOURCE_CODE, it.unescoRef) }
        )

        // Localized names; a reused (e.g. curated) entity keeps its own preferred names.
        jdbc.batchUpdate(
            """INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code, source_external_id, is_preferred_name)
               VALUES (?, ?, ?, ?, 'LOCAL', ?, ?, ?)
               ON CONFLICT (id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, name = EXCLUDED.name, language_tag = EXCLUDED.language_tag""".trimIndent(),
            sites.flatMap { site ->
                val entityId = ids.getValue(site.unescoRef)
                site.localizedNames.map { (lang, name) ->
                    arrayOf<Any?>(
                        uuid("UNESCO_WHC:NAME:${site.unescoRef}:$lang"), entityId, name.take(240), lang, SOURCE_CODE,
                        "${site.unescoRef}:$lang", entityId !in preexistingIds
                    )
                }
            }
        )

        // Geometry: PRIMARY only if no other source already supplies one; components are owned by this source.
        sites.filter { it.latitude != null && it.longitude != null }.forEach { site ->
            jdbc.update(
                """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
                   SELECT ?::uuid, ?::uuid, 'PRIMARY', ST_SetSRID(ST_Point(?, ?), 4326), ?
                    WHERE NOT EXISTS (SELECT 1 FROM geo_entity_geometry g WHERE g.geo_entity_id = ?
                                       AND g.geometry_role = 'PRIMARY' AND g.source_code IS DISTINCT FROM ?)
                   ON CONFLICT (id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, geom = EXCLUDED.geom""".trimIndent(),
                uuid("UNESCO_WHC:PRIMARY:${site.unescoRef}"), ids.getValue(site.unescoRef), site.longitude, site.latitude,
                SOURCE_CODE, ids.getValue(site.unescoRef), SOURCE_CODE
            )
        }
        val componentArgs = sites.flatMap { site ->
            site.components.map { c ->
                arrayOf<Any?>(uuid("UNESCO_WHC:COMPONENT:${c.ref}"), ids.getValue(site.unescoRef), c.longitude, c.latitude, SOURCE_CODE)
            }
        }
        jdbc.update(
            "DELETE FROM geo_entity_geometry WHERE source_code = ? AND geometry_role = 'COMPONENT_POINT' AND NOT (id = ANY (?::uuid[]))",
            SOURCE_CODE, componentArgs.map { it[0] as UUID }.toTypedArray()
        )
        jdbc.batchUpdate(
            """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
               VALUES (?, ?, 'COMPONENT_POINT', ST_SetSRID(ST_Point(?, ?), 4326), ?)
               ON CONFLICT (id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, geom = EXCLUDED.geom""".trimIndent(),
            componentArgs
        )

        // Country links are owned by this source and rebuilt each run.
        jdbc.update("DELETE FROM geo_entity_relationship WHERE source_code = ?", SOURCE_CODE)
        var links = 0
        var unresolved = 0
        sites.forEach { site ->
            site.countryCodes.forEach { iso3 ->
                val n = jdbc.update(
                    """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                       SELECT ?, c.geo_entity_id, ?, 'LOCATED_IN', ? FROM territorial_unit_detail c WHERE c.iso_3166_1_alpha3 = ?
                       ON CONFLICT DO NOTHING""".trimIndent(),
                    uuid("UNESCO_WHC:COUNTRY:${site.unescoRef}:$iso3"), ids.getValue(site.unescoRef), SOURCE_CODE, iso3
                )
                if (n > 0) links++ else unresolved++
            }
        }
        return UnescoImportSummary(sites.size, created, sites.size - created, componentArgs.size, links, unresolved)
    }
}
