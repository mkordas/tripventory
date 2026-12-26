package io.tripventory.geography.application

import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.RegionalPresenceCriterion
import io.tripventory.shared.domain.footprint.RegionalPresenceTarget
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import java.time.LocalDate
import java.util.UUID

/** Review-only snapshot. Resolve once against a synced catalogue, never on a user read. */
internal data class RegionalCatalogue(
    val edition: String,
    val labels: Map<String, Map<String, String>>,
    val criteria: List<RegionalPresenceCriterion>,
)

internal object CatalanQuartet {
    const val EDITION = "catalan-quartet/2026-12-26"
    private val reviewedOn = LocalDate.parse(EDITION.substringAfterLast('/'))
    private val slots = listOf("catalonia", "andorra", "valencia", "balearics")
    private val locales = WorldSetCatalogLoader.SUPPORTED_LOCALES

    internal data class Entry(
        val slot: String,
        val type: GeoType,
        val key: String,
        val expectedId: UUID?,
        val iata: String,
        val latitude: String,
        val longitude: String,
        val source: String,
    )

    fun resolve(jdbc: JdbcTemplate): RegionalCatalogue =
        resolve(resource("labels"), resource("targets")) { entry -> lookup(jdbc, entry) }

    fun resource(name: String): List<String> =
        ClassPathResource("catalogue/regional/$name.tsv").inputStream.bufferedReader().use { it.readLines() }

    internal fun resolve(
        labelRows: List<String>,
        targetRows: List<String>,
        review: List<String> = resource("review"),
        lookup: (Entry) -> List<UUID>,
    ): RegionalCatalogue {
        require(labelRows.firstOrNull() == (listOf("id") + locales).joinToString("\t"))
        val labels = mutableMapOf<String, Map<String, String>>()
        for (row in labelRows.drop(1)) {
            val cells = row.split('\t')
            require(cells.size == locales.size + 1 && cells.none { it.isBlank() || it != it.trim() })
            require(labels.put(cells.first(), locales.zip(cells.drop(1)).toMap()) == null)
        }
        require(targetRows.firstOrNull() == "criterion\ttype\tkey\tuuid\tiata\tlatitude\tlongitude\tsource")
        val entries = targetRows.drop(1).map { row ->
            val cells = row.split('\t')
            require(cells.size == 8 && cells.none { it.isBlank() || it != it.trim() })
            Entry(cells[0], GeoType.valueOf(cells[1]), cells[2], cells[3].takeUnless { it == "-" }?.let(UUID::fromString),
                cells[4], cells[5], cells[6], cells[7])
        }
        val keys = entries.map { it.key }.toSet()
        require(keys.size == entries.size && keys.none { it in slots || it == "catalan-quartet" })
        require(labels.keys == slots.toSet() + "catalan-quartet" + keys)
        val bySlot = entries.groupBy { it.slot }
        require(bySlot.keys == slots.toSet())
        require(review.firstOrNull() == "edition\tcriterion\tkeys\tboundary")
        require(review.size == slots.size + 1)
        for ((slot, row) in slots.zip(review.drop(1))) {
            val cells = row.split('\t')
            require(cells.size == 4 && cells[0] == EDITION && cells[1] == slot && cells[3].startsWith("https://") && cells[3].length > 8)
            require(cells[2].split(',') == bySlot.getValue(slot).map { it.key })
        }
        val world = WorldSetCatalogLoader().load()
        val seen = mutableSetOf<UUID>()
        val codes = mutableSetOf<String>()
        val criteria = slots.map { slot ->
            val alternatives = bySlot.getValue(slot).map { entry ->
                require(entry.source.startsWith("https://") && entry.source.length > 8) { "Missing source for ${entry.key}" }
                require((entry.expectedId == null) == (entry.type == GeoType.TERRITORIAL_UNIT))
                if (entry.type != GeoType.AIRPORT) {
                    require(entry.iata == "-")
                    if (entry.type == GeoType.TERRITORIAL_UNIT) {
                        require(entry.latitude == "-" && entry.longitude == "-")
                    } else {
                        require(entry.latitude.toDouble() in -90.0..90.0 && entry.longitude.toDouble() in -180.0..180.0)
                    }
                }
                when (entry.type) {
                    GeoType.AIRPORT -> {
                        require(entry.source == "https://ourairports.com/airports/${entry.key}/")
                        require(entry.iata.matches(Regex("[A-Z]{3}")) && codes.add(entry.iata))
                        require(entry.latitude.toDouble() in -90.0..90.0 && entry.longitude.toDouble() in -180.0..180.0)
                    }
                    GeoType.CITY -> {
                        val country = listOf(if (slot == "andorra") "AND" else "ESP")
                        val ids = setOf(entry.key.toLong())
                        require(world.isNationalCapital(country, ids) || world.isTopCity(country, ids, emptySet()))
                    }
                    GeoType.ATTRACTION -> require(slot == "catalonia" && entry.key == "sagrada-familia")
                    GeoType.TERRITORIAL_UNIT -> require(slot == "andorra" && entry.key == "AD")
                    else -> throw IllegalArgumentException("Unsupported regional target")
                }
                val id = requireNotNull(lookup(entry).singleOrNull()) { "Missing or ambiguous target ${entry.key}" }
                require(entry.expectedId == null || entry.expectedId == id) { "Identity changed for ${entry.key}" }
                require(seen.add(id)) { "Repeated regional entity $id" }
                RegionalPresenceTarget(id.toString(), entry.type)
            }
            RegionalPresenceCriterion(slot, alternatives.toSet())
        }
        return RegionalCatalogue(EDITION, labels, criteria)
    }

    private fun lookup(jdbc: JdbcTemplate, entry: Entry): List<UUID> {
        val query = when (entry.type) {
            GeoType.AIRPORT -> """SELECT a.geo_entity_id FROM airport_detail a
                JOIN territorial_unit_detail t ON t.geo_entity_id = a.country_geo_entity_id
                WHERE a.source_ident = ? AND a.current_iata_code = ? AND t.iso_3166_1_alpha2 = 'ES'
                  AND airport_iata_on(a.geo_entity_id, ?) = ?
                  AND (a.operational_from IS NULL OR a.operational_from <= ?)
                  AND (a.operational_to IS NULL OR a.operational_to >= ?)
                  AND a.latitude = ? AND a.longitude = ?"""
            GeoType.CITY -> """SELECT geo_entity_id FROM geo_entity_external_id
                WHERE source_code = 'GEONAMES' AND external_id = ?"""
            GeoType.ATTRACTION -> """SELECT DISTINCT geo_entity_id FROM sight_catalog_entry
                WHERE active AND slug = ?"""
            GeoType.TERRITORIAL_UNIT -> """SELECT geo_entity_id FROM territorial_unit_detail
                WHERE iso_3166_1_alpha2 = ? AND iso_3166_1_alpha3 = 'AND'"""
            else -> throw IllegalArgumentException("Unsupported regional target")
        }
        val args: List<Any> = if (entry.type == GeoType.AIRPORT) {
            listOf(
                entry.key, entry.iata, reviewedOn, entry.iata, reviewedOn, reviewedOn,
                entry.latitude.toDouble(), entry.longitude.toDouble(),
            )
        } else listOf(entry.key)
        val ids = jdbc.query(
            """SELECT e.id FROM ($query) candidate JOIN geo_entity e ON e.id = candidate.geo_entity_id
               WHERE e.lifecycle_status = 'ACTIVE' AND e.entity_type = ? LIMIT 2""",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, *(args + entry.type.name).toTypedArray()
        )
        // Stable identity alone does not establish current geography. GeoNames
        // can retain an earlier containment edge when a later import moves a city.
        // Never filter away an ambiguous candidate or its other country edges.
        if (ids.size != 1 || entry.type !in setOf(GeoType.CITY, GeoType.ATTRACTION)) return ids
        val expectedCountry = if (entry.slot == "andorra") "AND" else "ESP"
        val (source, relationship) = if (entry.type == GeoType.CITY) "GEONAMES" to "CONTAINS"
            else "TRIPVENTORY_CURATED_SIGHT" to "LOCATED_IN"
        val parents = jdbc.query(
            """SELECT DISTINCT p.id, t.iso_3166_1_alpha3, p.lifecycle_status
                 FROM geo_entity_relationship r
                 JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                 LEFT JOIN territorial_unit_detail t ON t.geo_entity_id = p.id
                WHERE r.child_geo_entity_id = ? AND r.source_code = ? AND r.relationship_type = ?""",
            { rs, _ -> rs.getString("iso_3166_1_alpha3")?.trim() to rs.getString("lifecycle_status") },
            ids.single(), source, relationship,
        )
        if (parents.singleOrNull() != (expectedCountry to "ACTIVE")) return emptyList()
        // The curated point is exact; GeoNames displays five decimal places.
        // Tolerance is half a last displayed unit, not a geographical radius.
        val epsilon = if (entry.type == GeoType.CITY) 0.000005000001 else 0.0
        val locations = jdbc.query(
            """SELECT CASE WHEN ST_GeometryType(geom) = 'ST_Point' AND NOT ST_IsEmpty(geom)
                      THEN abs(ST_Y(geom) - ?) <= ? AND abs(ST_X(geom) - ?) <= ?
                      ELSE FALSE END AS matches
                 FROM geo_entity_geometry
                WHERE geo_entity_id = ? AND geometry_role = 'PRIMARY' AND source_code = ?""",
            { rs, _ -> rs.getBoolean("matches") },
            entry.latitude.toDouble(), epsilon, entry.longitude.toDouble(), epsilon, ids.single(), source,
        )
        return ids.takeIf { locations.singleOrNull() == true }.orEmpty()
    }
}
