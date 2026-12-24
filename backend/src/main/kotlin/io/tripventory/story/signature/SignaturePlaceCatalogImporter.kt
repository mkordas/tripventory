package io.tripventory.story.signature

import io.tripventory.geography.unesco.UnescoCatalogLoader
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.util.UUID

data class SignatureLinkImportSummary(
    val mappedRows: Int,
    val linkedEdges: Int,
    val unresolvedCities: Int,
    val unresolvedAttractions: Int
)

/**
 * Writes reviewed `WITHIN_CITY_BOUNDARY` relationships between mapped OD-64 cities and their
 * destination-equivalent UNESCO attractions (`@Order(30)`, immediately after `UnescoCatalogImporter` at `@Order(20)`).
 *
 * The UNESCO importer deliberately writes no city edges (OD-01). This importer adds ONLY the
 * explicitly reviewed pairs from `city-attraction-equivalents.tsv`, enabling attraction visits to
 * imply their city at read time without duplicating visits or altering OD-11 city visibility.
 */
@Service
@Order(30)
class SignaturePlaceCatalogImporter(
    private val loader: SignaturePlaceCatalogLoader,
    private val jdbc: JdbcTemplate
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(SignaturePlaceCatalogImporter::class.java)

    @Transactional
    override fun run(args: ApplicationArguments) {
        val summary = reconcileLinks()
        log.info("Signature Places link import: {}", summary)
    }

    @Transactional
    fun reconcileLinks(): SignatureLinkImportSummary {
        jdbc.update("DELETE FROM geo_entity_relationship WHERE source_code = ?", SOURCE_CODE)
        var linked = 0
        var missingCity = 0
        var missingAttraction = 0

        loader.equivalents.forEach { row ->
            val attractionId = findAttractionId(row.attractionUnescoRef)
            if (attractionId == null) {
                missingAttraction++
                return@forEach
            }
            val cityId = findCityId(row.cityCountryIso3, row.cityName, row.cityGeoNamesId)
            if (cityId == null) {
                missingCity++
                return@forEach
            }
            val edgeId = deterministicUuid("$SOURCE_CODE:WITHIN:$cityId:$attractionId")
            val n = jdbc.update(
                """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                   SELECT ?, ?, ?, 'WITHIN_CITY_BOUNDARY', ?
                   WHERE NOT EXISTS (
                       SELECT 1 FROM geo_entity_relationship r
                       WHERE r.parent_geo_entity_id = ? AND r.child_geo_entity_id = ?
                         AND r.relationship_type = 'WITHIN_CITY_BOUNDARY'
                   )
                   ON CONFLICT DO NOTHING""".trimIndent(),
                edgeId, cityId, attractionId, SOURCE_CODE, cityId, attractionId
            )
            if (n > 0) linked++
        }
        return SignatureLinkImportSummary(loader.equivalents.size, linked, missingCity, missingAttraction)
    }

    fun findAttractionId(unescoRef: String): UUID? =
        jdbc.query(
            "SELECT geo_entity_id FROM place_detail WHERE unesco_ref = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, unescoRef
        ).firstOrNull() ?: jdbc.query(
            "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = ? AND external_id = ? LIMIT 1",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, UnescoCatalogLoader.SOURCE_CODE, unescoRef
        ).firstOrNull()

    fun findCityId(countryIso3: String, cityName: String, geoNamesId: String?): UUID? {
        if (!geoNamesId.isNullOrBlank()) {
            val byExternal = jdbc.query(
                """SELECT g.id FROM geo_entity g
                     JOIN geo_entity_external_id e ON e.geo_entity_id = g.id
                    WHERE g.entity_type = 'CITY' AND g.lifecycle_status = 'ACTIVE'
                      AND e.source_code = 'GEONAMES' AND e.external_id = ?
                    LIMIT 1""".trimIndent(),
                { rs, _ -> rs.getObject(1, UUID::class.java) }, geoNamesId
            ).firstOrNull()
            if (byExternal != null) return byExternal
        }
        return jdbc.query(
            """SELECT g.id FROM geo_entity g
                 JOIN geo_entity_relationship rc ON rc.child_geo_entity_id = g.id AND rc.relationship_type = 'LOCATED_IN'
                 JOIN territorial_unit_detail t ON t.geo_entity_id = rc.parent_geo_entity_id
                WHERE g.entity_type = 'CITY' AND g.lifecycle_status = 'ACTIVE'
                  AND (t.iso_3166_1_alpha3 = ? OR t.map_key = ?)
                  AND (lower(g.canonical_name) = lower(?) OR EXISTS (
                       SELECT 1 FROM geo_entity_name n
                        WHERE n.geo_entity_id = g.id AND lower(n.name) = lower(?)
                  ))
                ORDER BY g.canonical_name
                LIMIT 1""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, countryIso3, countryIso3, cityName, cityName
        ).firstOrNull()
    }

    companion object {
        const val SOURCE_CODE = "TRIPVENTORY_SIGNATURE_PLACES"

        fun deterministicUuid(seed: String): UUID =
            UUID.nameUUIDFromBytes(seed.toByteArray(StandardCharsets.UTF_8))
    }
}
