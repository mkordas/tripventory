package io.tripventory.backend

import io.tripventory.geography.application.AirportSnapshotService
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.annotation.Profile
import org.springframework.core.annotation.Order
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Country-seal E2E uses real manual flight landings into canonical Nordic countries. The
 * minimal browser reference catalogue omits these airports; seed only their existing demo
 * identities after territory, passenger, facet and score reconciliation, before either test
 * worker starts. Never add demo passenger figures or delete shared airport identities.
 */
@Component
@Profile("local")
@Order(42)
class LocalNordicLandingFixture(
    private val jdbc: JdbcTemplate,
    private val snapshots: AirportSnapshotService,
    @Value("\${tripventory.local.e2e-country-seal-fixture:false}") private val enabled: Boolean,
) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        if (!enabled) return
        val codes = setOf("CPH", "OSL", "ARN", "HEL")
        val airports = LocalDemoData.places().filter { it.iata in codes }
        check(airports.mapNotNull { it.iata }.toSet() == codes)
        airports.forEach { place ->
            val iata = requireNotNull(place.iata)
            val icao = requireNotNull(place.icao)
            val airportId = UUID.nameUUIDFromBytes("LOCAL_SEAL_E2E_FIXTURE:$iata".toByteArray(Charsets.UTF_8))
            val existing = jdbc.query(
                "SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ?",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, iata,
            ).singleOrNull()
            if (existing == null) {
                val countryId = checkNotNull(jdbc.queryForObject(
                    "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = ?",
                    UUID::class.java, place.iso2,
                ))
                val (latitude, longitude) = LocalDemoData.airportPosition(place)
                jdbc.update(
                    "INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'AIRPORT', ?) ON CONFLICT (id) DO NOTHING",
                    airportId, requireNotNull(place.airportName),
                )
                jdbc.update(
                    """INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, country_geo_entity_id, latitude, longitude, timezone_id)
                       VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (geo_entity_id) DO NOTHING""".trimIndent(),
                    airportId, iata, icao, countryId, latitude, longitude, requireNotNull(place.timeZone),
                )
                listOf("IATA" to iata, "ICAO" to icao).forEach { (type, code) ->
                    jdbc.update(
                        """INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, source_code)
                           VALUES (?, ?, ?, ?, 'LOCAL_SEAL_E2E_FIXTURE') ON CONFLICT (id) DO NOTHING""".trimIndent(),
                        UUID.nameUUIDFromBytes("$airportId:$type".toByteArray(Charsets.UTF_8)), airportId, type, code,
                    )
                }
            } else if (existing == airportId && jdbc.queryForObject(
                    """SELECT EXISTS(SELECT 1 FROM geo_entity_identifier WHERE geo_entity_id = ?
                          AND identifier_type = 'IATA' AND identifier_value = ? AND source_code = 'LOCAL_SEAL_E2E_FIXTURE')""",
                    Boolean::class.java, airportId, iata,
                ) == true) {
                // A reused local E2E database may have received ranked facts during startup.
                // Keep only our fixture's own synthetic identities unranked, never touch a
                // real imported airport or operator-managed score.
                jdbc.update(
                    """UPDATE airport_detail SET annual_passengers = NULL, passengers_year = NULL, passengers_source = NULL,
                           annual_enplanements = NULL, enplanements_year = NULL, enplanements_source = NULL
                       WHERE geo_entity_id = ? AND current_iata_code = ?""".trimIndent(),
                    airportId, iata,
                )
                jdbc.update("DELETE FROM airport_score WHERE geo_entity_id = ? AND repository_managed IS TRUE", airportId)
            }
        }
        snapshots.invalidate()
    }
}
