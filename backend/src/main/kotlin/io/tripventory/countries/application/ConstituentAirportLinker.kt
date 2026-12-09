package io.tripventory.countries.application

import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.util.UUID

/**
 * Makes the `LOCATED_IN` edges from constituent `TERRITORIAL_UNIT` rows (England, Saba, Svalbard, ...) to their airports match
 * `catalogue/constituent-airport-rules.tsv` exactly (TV-203). Only airports of the split ISO countries (`GB`, `BQ`, `GG`, `SH`, `SJ`)
 * are touched, so the work is bounded by those few hundred rows, never the whole catalogue. The edges carry the source
 * [SOURCE_CODE]; edges of other sources (for example the OurAirports city link) are never changed. Idempotent.
 */
@Service
class ConstituentAirportLinker(private val jdbc: JdbcTemplate) {
    private val rules = ConstituentAirportRules.load()
    private val log = LoggerFactory.getLogger(ConstituentAirportLinker::class.java)

    private data class AirportRow(val id: UUID, val iso2: String, val identifiers: AirportIdentifiers)

    @Transactional
    fun reconcile(): Int {
        val unitIds = jdbc.query(
            "SELECT map_key, geo_entity_id FROM territorial_unit_detail WHERE map_key = ANY (?::text[])",
            { rs, _ -> rs.getString(1) to rs.getObject(2, UUID::class.java) },
            rules.constituentMapKeys.toTypedArray()
        ).toMap()
        val missing = rules.constituentMapKeys - unitIds.keys
        if (missing.isNotEmpty()) {
            // A fresh database links nothing until TerritoryCatalogSyncService has created the units; never create them here.
            log.warn("Constituent units not in the catalogue yet, leaving airport links unchanged: {}", missing.sorted())
            return 0
        }
        val airports = jdbc.query(
            """SELECT airport.geo_entity_id, unit.iso_3166_1_alpha2, airport.current_iata_code, airport.current_icao_code, airport.source_ident
                 FROM airport_detail airport
                 JOIN territorial_unit_detail unit ON unit.geo_entity_id = airport.country_geo_entity_id
                WHERE unit.iso_3166_1_alpha2 = ANY (?::text[])""".trimIndent(),
            { rs, _ ->
                AirportRow(
                    rs.getObject(1, UUID::class.java), rs.getString(2),
                    AirportIdentifiers(rs.getString(3), rs.getString(4), rs.getString(5))
                )
            },
            rules.isoCodes.toTypedArray()
        )
        val desired = airports.mapNotNull { airport ->
            val constituentId = rules.constituentMapKey(airport.iso2, airport.identifiers)?.let(unitIds::get) ?: return@mapNotNull null
            airport.id to constituentId
        }.toMap()

        val current = jdbc.query(
            """SELECT child_geo_entity_id, parent_geo_entity_id FROM geo_entity_relationship
                WHERE source_code = ? AND relationship_type = 'LOCATED_IN'""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getObject(2, UUID::class.java) }, SOURCE_CODE
        )
        val stale = current.filter { (airportId, constituentId) -> desired[airportId] != constituentId }
        if (stale.isNotEmpty()) {
            jdbc.batchUpdate(
                """DELETE FROM geo_entity_relationship
                    WHERE child_geo_entity_id = ? AND parent_geo_entity_id = ? AND relationship_type = 'LOCATED_IN' AND source_code = ?""".trimIndent(),
                stale.map { (airportId, constituentId) -> arrayOf<Any>(airportId, constituentId, SOURCE_CODE) }
            )
        }
        val existing = current.toSet()
        val added = desired.filter { (airportId, constituentId) -> (airportId to constituentId) !in existing }
        if (added.isNotEmpty()) {
            jdbc.batchUpdate(
                """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                   VALUES (?, ?, ?, 'LOCATED_IN', ?) ON CONFLICT DO NOTHING""".trimIndent(),
                added.map { (airportId, constituentId) ->
                    arrayOf<Any>(
                        UUID.nameUUIDFromBytes("$SOURCE_CODE:$constituentId:$airportId:LOCATED_IN".toByteArray(StandardCharsets.UTF_8)),
                        constituentId, airportId, SOURCE_CODE
                    )
                }
            )
        }
        return desired.size
    }

    companion object {
        const val SOURCE_CODE = "TRIPVENTORY_CONSTITUENT_AIRPORT"
    }
}

/** Applies the links at startup, after the territory catalogue (order 5), the demo airports (30) and the passenger figures (20). */
@Component
@Order(35)
class ConstituentAirportLinkSeeder(private val linker: ConstituentAirportLinker) : ApplicationRunner {
    override fun run(args: ApplicationArguments) {
        linker.reconcile()
    }
}
