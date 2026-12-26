package io.tripventory.geography.application

import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.RegionalPresenceCriterion
import io.tripventory.shared.domain.footprint.RegionalPresenceTarget
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

/** Review-only snapshot. Resolve once against a synced catalogue, never on a user read. */
internal data class RegionalCatalogue(
    val edition: String,
    val labels: Map<String, Map<String, String>>,
    val criteria: List<RegionalPresenceCriterion>,
)

internal object CatalanQuartet {
    const val EDITION = "catalan-quartet/2026-12-26"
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
            require(cells.size == 4 && cells[0] == EDITION && cells[1] == slot && cells[3].startsWith("https://"))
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
                    require(entry.iata == "-" && entry.latitude == "-" && entry.longitude == "-")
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
            listOf(entry.key, entry.iata, entry.latitude.toDouble(), entry.longitude.toDouble())
        } else listOf(entry.key)
        return jdbc.query(
            """SELECT e.id FROM ($query) candidate JOIN geo_entity e ON e.id = candidate.geo_entity_id
               WHERE e.lifecycle_status = 'ACTIVE' AND e.entity_type = ? LIMIT 2""",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, *(args + entry.type.name).toTypedArray()
        )
    }
}
