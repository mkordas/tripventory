package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.application.AirportPassengerCatalog
import io.tripventory.geography.application.PassengerMetric
import io.tripventory.geography.application.HistoricalIataCodeCatalog
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Makes `airport_detail` figures match `catalogue/airport-passengers.tsv` exactly. A TOTAL_PASSENGERS row writes
 * `annual_passengers`; an ENPLANEMENTS row writes `annual_enplanements`, so a boarding count is never stored as a total.
 * Each listed airport gets its figure (unique active IATA match or an unambiguous dated holding for the measurement year).
 * Every other airport has only its own metric's columns cleared. Unchanged rows are not rewritten.
 */
@Component
class AirportPassengerReconciler(
    private val jdbc: JdbcTemplate,
    private val snapshots: io.tripventory.geography.application.AirportSnapshotService
) {
    @Transactional
    fun reconcile() {
        val text = ClassPathResource("catalogue/airport-passengers.tsv").inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        val seeded = PassengerMetric.entries.associateWith { mutableListOf<UUID>() }
        val figures = AirportPassengerCatalog.parse(text)
        require(figures.isNotEmpty()) { "Refusing to reconcile an empty airport passenger catalogue" }
        val lineage = HistoricalIataCodeCatalog.parse(
            ClassPathResource("catalogue/airport-historical-codes.tsv").inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        ).groupBy { it.iata }
        figures.forEach { f ->
            val known = lineage[f.iataCode].orEmpty()
            val physicalIcao = f.physicalIcao
            val faaIdent = f.faaSourceIdent
            val id = (if (faaIdent != null) {
                // FAA location IDs belong to a physical airport, not to whichever record now carries the IATA code.
                jdbc.query(
                    """SELECT a.geo_entity_id FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
                        WHERE upper(btrim(a.current_iata_code)) = ? AND e.lifecycle_status = 'ACTIVE'
                          AND upper(a.source_ident) = ?""",
                    { rs, _ -> rs.getObject(1, UUID::class.java) }, f.iataCode, faaIdent
                ).singleOrNull()
            } else if (physicalIcao != null) {
                // Match both the pinned physical identity and current codes; never fall back to IATA alone.
                if (known.isNotEmpty()) return@forEach
                jdbc.query(
                    """SELECT a.geo_entity_id FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
                        WHERE upper(btrim(a.current_iata_code)) = ? AND e.lifecycle_status = 'ACTIVE'
                          AND upper(a.source_ident) = ? AND upper(a.current_icao_code) = ?""",
                    { rs, _ -> rs.getObject(1, UUID::class.java) }, f.iataCode, physicalIcao, physicalIcao
                ).singleOrNull()
            } else if (known.isEmpty()) {
                jdbc.query(
                    """SELECT a.geo_entity_id FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
                        WHERE upper(btrim(a.current_iata_code)) = ? AND e.lifecycle_status = 'ACTIVE'""",
                    { rs, _ -> rs.getObject(1, UUID::class.java) }, f.iataCode
                ).singleOrNull()
            } else {
                val holding = AirportPassengerCatalog.unambiguousHolding(f, known) ?: return@forEach
                jdbc.query(
                    """SELECT a.geo_entity_id FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
                        WHERE (CASE ? WHEN 'ACTIVE' THEN e.lifecycle_status = 'ACTIVE'
                            WHEN 'CLOSED' THEN e.lifecycle_status IN ('CLOSED', 'HISTORICAL') ELSE TRUE END)
                        AND ((?::text IS NOT NULL AND (upper(a.current_icao_code) = ? OR upper(a.source_ident) = ?))
                             OR lower(e.canonical_name) = lower(?))""",
                    { rs, _ -> rs.getObject(1, UUID::class.java) },
                    holding.lifecycle, holding.ident, holding.ident, holding.ident, holding.name
                ).singleOrNull()
            }) ?: return@forEach
            seeded.getValue(f.metric).add(id)
            when (f.metric) {
                PassengerMetric.TOTAL_PASSENGERS -> jdbc.update(
                    """UPDATE airport_detail SET annual_passengers = ?, passengers_year = ?, passengers_source = ?
                        WHERE geo_entity_id = ?
                          AND (annual_passengers, passengers_year, passengers_source) IS DISTINCT FROM (?::bigint, ?::integer, ?::text)""",
                    f.passengers, f.year, f.source, id, f.passengers, f.year, f.source
                )
                PassengerMetric.ENPLANEMENTS -> jdbc.update(
                    """UPDATE airport_detail SET annual_enplanements = ?, enplanements_year = ?, enplanements_source = ?
                        WHERE geo_entity_id = ?
                          AND (annual_enplanements, enplanements_year, enplanements_source) IS DISTINCT FROM (?::bigint, ?::integer, ?::text)""",
                    f.passengers, f.year, f.source, id, f.passengers, f.year, f.source
                )
            }
        }
        jdbc.update(
            """UPDATE airport_detail SET annual_passengers = NULL, passengers_year = NULL, passengers_source = NULL
                WHERE annual_passengers IS NOT NULL AND geo_entity_id <> ALL (?::uuid[])""",
            seeded.getValue(PassengerMetric.TOTAL_PASSENGERS).map { it.toString() }.toTypedArray()
        )
        jdbc.update(
            """UPDATE airport_detail SET annual_enplanements = NULL, enplanements_year = NULL, enplanements_source = NULL
                WHERE annual_enplanements IS NOT NULL AND geo_entity_id <> ALL (?::uuid[])""",
            seeded.getValue(PassengerMetric.ENPLANEMENTS).map { it.toString() }.toTypedArray()
        )
        snapshots.invalidate()
    }
}

/** Applies the figures at startup; the airport import calls [AirportPassengerReconciler] again so late-added airports get theirs. */
@Component
@Order(20)
class AirportPassengerSeeder(private val reconciler: AirportPassengerReconciler) : ApplicationRunner {
    override fun run(args: ApplicationArguments) = reconciler.reconcile()
}
