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
    val unresolvedCountryLinks: Int,
    val linkedCurated: Int = 0,
    val retired: Int = 0
)

/**
 * Loads the UNESCO World Heritage manifest as `ATTRACTION` entities (TV-293). Idempotent and non-merging:
 * an entity is reused only when it already carries this UNESCO id (external id or `place_detail.unesco_ref`),
 * never by name or distance matching. Serial properties keep one entity with `COMPONENT_POINT` geometries.
 * Country links are `LOCATED_IN` only. No `WITHIN_CITY_BOUNDARY` edge is written: the manifest's city column is a
 * GeoNames candidate, not an official municipal boundary (OD-01).
 * Curated World Set sights that are also UNESCO properties are linked only through the reviewed
 * `unesco-curated-map.tsv` (TV-294), never by name or distance. A sight of `unesco-primary.tsv` is this importer's own entity
 * from the start, so nothing has to be taken over. Properties dropped from a later snapshot are retired.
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
        correctEverestDesignation()
        val linkedCurated = reconcileCuratedLinks()
        val existing = HashMap<String, UUID>()
        jdbc.query("SELECT external_id, geo_entity_id FROM geo_entity_external_id WHERE source_code = ?", { rs ->
            existing[rs.getString(1)] = rs.getObject(2, UUID::class.java)
        }, SOURCE_CODE)
        jdbc.query("SELECT unesco_ref, geo_entity_id FROM place_detail WHERE unesco_ref IS NOT NULL", { rs ->
            existing.putIfAbsent(rs.getString(1), rs.getObject(2, UUID::class.java))
        })
        // A curated place that keeps the UNESCO record brings its own names, country and point.
        val primaryIds = UnescoCatalogLoader.primaryRefsBySlug.values.map(UnescoCatalogLoader::entityId)
        val preexistingIds = (existing.values + primaryIds).toHashSet()

        val ids = sites.associate { it.unescoRef to (existing[it.unescoRef] ?: UnescoCatalogLoader.entityId(it.unescoRef)) }
        val created = sites.count { it.unescoRef !in existing }
        val importerIds = sites.mapTo(hashSetOf()) { UnescoCatalogLoader.entityId(it.unescoRef) }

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
               ON CONFLICT (id) DO UPDATE SET geo_entity_id = EXCLUDED.geo_entity_id, name = EXCLUDED.name, language_tag = EXCLUDED.language_tag,
                 is_preferred_name = EXCLUDED.is_preferred_name""".trimIndent(),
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
        jdbc.update(
            """DELETE FROM geo_entity_geometry g WHERE g.geo_entity_id = ANY (?::uuid[]) AND g.geometry_role = 'PRIMARY' AND g.source_code = ?
                  AND EXISTS (SELECT 1 FROM geo_entity_geometry o WHERE o.geo_entity_id = g.geo_entity_id AND o.geometry_role = 'PRIMARY' AND o.source_code IS DISTINCT FROM ?)""".trimIndent(),
            primaryIds.toTypedArray(), SOURCE_CODE, SOURCE_CODE
        )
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
        // Curated sights keep their own reviewed country links: a UNESCO property can be wider than the sight
        // (property 91 spans Italy and the Holy See, the Colosseum is Italy only), and adding edges would make a
        // single-country sight transboundary at check-in (OD-01: explicit country-side selection).
        val curatedIds = jdbc.query(
            "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT'",
            { rs, _ -> rs.getObject(1, UUID::class.java) }
        ).toHashSet()
        var links = 0
        var unresolved = 0
        sites.filter { ids.getValue(it.unescoRef) !in curatedIds }.forEach { site ->
            site.countryCodes.forEach { territoryCode ->
                val n = jdbc.update(
                    """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                       SELECT ?, c.geo_entity_id, ?, 'LOCATED_IN', ? FROM territorial_unit_detail c WHERE (c.iso_3166_1_alpha3 = ? OR c.map_key = ?)
                          AND NOT EXISTS (SELECT 1 FROM geo_entity_relationship r WHERE r.parent_geo_entity_id = c.geo_entity_id
                                             AND r.child_geo_entity_id = ? AND r.relationship_type = 'LOCATED_IN')
                       ON CONFLICT DO NOTHING""".trimIndent(),
                    uuid("UNESCO_WHC:COUNTRY:${site.unescoRef}:$territoryCode"), ids.getValue(site.unescoRef), SOURCE_CODE, territoryCode, territoryCode,
                    ids.getValue(site.unescoRef)
                )
                if (n > 0) links++ else if (!countryExists(territoryCode)) unresolved++
            }
        }
        val reviving = sites.map { ids.getValue(it.unescoRef) }.filter { it in importerIds }
        jdbc.update(
            "UPDATE geo_entity SET lifecycle_status = 'ACTIVE', updated_at = now() WHERE id = ANY (?::uuid[]) AND lifecycle_status = 'DEPRECATED'",
            reviving.toTypedArray()
        )
        val retired = retireDropped(sites.map { it.unescoRef })
        return UnescoImportSummary(sites.size, created, sites.size - created, componentArgs.size, links, unresolved, linkedCurated, retired)
    }

    /**
     * Applies the reviewed curated-sight mapping: the curated entity takes over the UNESCO id so the import reuses it.
     * A standalone entity this importer created earlier for the same id is retired (never deleted) when nobody references it;
     * otherwise the link is skipped with a warning, because merging referenced entities needs an owner decision.
     */
    // Explicit owner-reviewed identity corrections. These seven mappings must
    // succeed or the import fails atomically; do not silently publish a split catalogue.
    private val correctedRefs = setOf("18", "28", "63", "76", "120", "147", "156")

    /**
     * UNESCO 120 describes the park in Nepal, not the transboundary summit.
     * Remove only the obsolete UNESCO designation on the exact legacy owner.
     * No visit, achievement, Want, curated membership or geometry from another
     * source is transferred. A referenced legacy owner requires manual review.
     */
    private fun correctEverestDesignation() {
        val link = loader.curatedLinks.singleOrNull { it.unescoRef == "120" }
        if (link?.slug != "sagarmatha" || "120" !in loader.relatedRefs("everest")) return
        val everest = jdbc.query(
            "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id = 'everest'",
            { rs, _ -> rs.getObject(1, UUID::class.java) }
        ).singleOrNull() ?: return
        val holder = jdbc.query(
            "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = ? AND external_id = '120'",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, SOURCE_CODE
        ).singleOrNull()
        val carries = jdbc.queryForObject("SELECT unesco_ref FROM place_detail WHERE geo_entity_id = ?", String::class.java, everest)
        if (holder != everest && carries != "120") return
        check((holder == null || holder == everest) && (carries == null || carries == "120")) {
            "Conflicting legacy UNESCO 120 owner; review before migration"
        }
        check(!isReferenced(everest, allowCuratedMembership = true)) {
            "Legacy Everest UNESCO designation has user references; review before migration"
        }
        jdbc.update("UPDATE place_detail SET unesco_ref = NULL, updated_at = now() WHERE geo_entity_id = ? AND unesco_ref = '120'", everest)
        jdbc.update("DELETE FROM geo_entity_external_id WHERE source_code = ? AND external_id = '120' AND geo_entity_id = ?", SOURCE_CODE, everest)
        // The curated summit keeps its own primary point. The old UNESCO
        // primary point described the park and must not survive on Everest.
        jdbc.update("DELETE FROM geo_entity_geometry WHERE id = ? AND geo_entity_id = ? AND source_code = ?",
            uuid("UNESCO_WHC:PRIMARY:120"), everest, SOURCE_CODE)
    }

    private fun reconcileCuratedLinks(): Int {
        var linked = 0
        loader.curatedLinks.forEach { link ->
            val curated = jdbc.query(
                "SELECT DISTINCT geo_entity_id FROM sight_catalog_entry WHERE slug = ?",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, link.slug
            ).singleOrNull()
            if (curated == null) {
                check(link.unescoRef !in correctedRefs) { "Missing reviewed canonical sight: ${link.slug}" }
                return@forEach
            }
            val external = jdbc.query(
                "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = ? AND external_id = ?",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, SOURCE_CODE, link.unescoRef
            ).firstOrNull()
            val detail = if (link.unescoRef in correctedRefs) jdbc.query(
                "SELECT geo_entity_id FROM place_detail WHERE unesco_ref = ?",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, link.unescoRef
            ) else emptyList()
            check(detail.size <= 1 && (external == null || detail.isEmpty() || detail.single() == external)) {
                "Conflicting reviewed UNESCO ownership: ${link.unescoRef}"
            }
            val holder = external ?: detail.singleOrNull()
            if (holder == curated) return@forEach
            val carried = jdbc.queryForObject("SELECT unesco_ref FROM place_detail WHERE geo_entity_id = ?", String::class.java, curated)
            if (carried != null && carried != link.unescoRef) {
                check(link.unescoRef !in correctedRefs) { "Reviewed canonical sight ${link.slug} already carries UNESCO id $carried" }
                log.warn("UNESCO link '{}' skipped: curated entity already carries UNESCO id {}", link.slug, carried)
                return@forEach
            }
            if (holder != null) {
                if (holder != UnescoCatalogLoader.entityId(link.unescoRef) || isReferenced(holder)) {
                    check(link.unescoRef !in correctedRefs) { "Reviewed canonical migration ${link.slug} has an unexpected or referenced owner $holder" }
                    log.warn("UNESCO link '{}' skipped: id {} already belongs to a referenced entity {}", link.slug, link.unescoRef, holder)
                    return@forEach
                }
                jdbc.update("UPDATE place_detail SET unesco_ref = NULL, updated_at = now() WHERE geo_entity_id = ?", holder)
                jdbc.update("DELETE FROM geo_entity_external_id WHERE source_code = ? AND external_id = ?", SOURCE_CODE, link.unescoRef)
                jdbc.update("UPDATE geo_entity SET lifecycle_status = 'DEPRECATED', updated_at = now() WHERE id = ?", holder)
            }
            jdbc.update("UPDATE place_detail SET unesco_ref = ?, updated_at = now() WHERE geo_entity_id = ?", link.unescoRef, curated)
            linked++
        }
        return linked
    }

    private fun isReferenced(entityId: UUID, allowCuratedMembership: Boolean = false): Boolean = jdbc.queryForObject(
        """SELECT EXISTS (SELECT 1 FROM visit_episode WHERE geo_entity_id = ?)
               OR EXISTS (SELECT 1 FROM attraction_achievement_confirmation WHERE parent_geo_entity_id = ?)
               OR EXISTS (SELECT 1 FROM place_want_episode WHERE geo_entity_id = ?)
               OR EXISTS (SELECT 1 FROM place_want_revision WHERE geo_entity_id = ?)
               OR EXISTS (SELECT 1 FROM collection_member m JOIN collection c ON c.id = m.collection_id
                           WHERE m.geo_entity_id = ? AND (c.owner_user_id IS NOT NULL
                             OR (NOT ? AND c.system_code IS DISTINCT FROM 'WORLD_UNESCO')))""".trimIndent(),
        Boolean::class.java, entityId, entityId, entityId, entityId, entityId, allowCuratedMembership
    ) ?: true

    /**
     * Retires properties missing from the current snapshot: the importer's own entities become `DEPRECATED`
     * (history is preserved); a reused curated entity merely loses its UNESCO link.
     */
    private fun retireDropped(currentRefs: List<String>): Int {
        val dropped = jdbc.query(
            "SELECT external_id, geo_entity_id FROM geo_entity_external_id WHERE source_code = ? AND NOT (external_id = ANY (?::text[]))",
            { rs, _ -> rs.getString(1) to rs.getObject(2, UUID::class.java) }, SOURCE_CODE, currentRefs.toTypedArray()
        )
        dropped.forEach { (ref, entityId) ->
            jdbc.update("UPDATE place_detail SET unesco_ref = NULL, updated_at = now() WHERE geo_entity_id = ? AND unesco_ref = ?", entityId, ref)
            jdbc.update("DELETE FROM geo_entity_external_id WHERE source_code = ? AND external_id = ?", SOURCE_CODE, ref)
            if (entityId == UnescoCatalogLoader.entityId(ref)) {
                jdbc.update("UPDATE geo_entity SET lifecycle_status = 'DEPRECATED', updated_at = now() WHERE id = ?", entityId)
            }
        }
        return dropped.size
    }

    private fun countryExists(territoryCode: String): Boolean =
        jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM territorial_unit_detail WHERE iso_3166_1_alpha3 = ? OR map_key = ?)", Boolean::class.java, territoryCode, territoryCode) == true
}
