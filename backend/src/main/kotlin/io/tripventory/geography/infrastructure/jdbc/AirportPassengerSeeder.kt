package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.application.AirportPassengerCatalog
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/**
 * Makes `airport_detail` passenger figures match `catalogue/airport-passengers.tsv` exactly: listed airports get their figure
 * (one entity per IATA code, ACTIVE first), every other airport has its figure cleared, and unchanged rows are not rewritten.
 */
@Component
class AirportPassengerReconciler(
    private val jdbc: JdbcTemplate,
    private val snapshots: io.tripventory.geography.application.AirportSnapshotService
) {
    private val log = org.slf4j.LoggerFactory.getLogger(AirportPassengerReconciler::class.java)

    @Transactional
    fun reconcile() {
        val text = ClassPathResource("catalogue/airport-passengers.tsv").inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        val seeded = mutableListOf<UUID>()
        val figures = AirportPassengerCatalog.parse(text)
        if (figures.isEmpty()) log.warn("airport-passengers.tsv has no data rows: every airport passenger figure is cleared and the unvisited-airports page stays empty")
        figures.forEach { f ->
            val id = jdbc.query(
                """SELECT a.geo_entity_id FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
                    WHERE upper(btrim(a.current_iata_code)) = ?
                    ORDER BY (e.lifecycle_status = 'ACTIVE') DESC, a.geo_entity_id LIMIT 1""",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, f.iataCode
            ).firstOrNull() ?: return@forEach
            seeded += id
            jdbc.update(
                """UPDATE airport_detail SET annual_passengers = ?, passengers_year = ?, passengers_source = ?
                    WHERE geo_entity_id = ?
                      AND (annual_passengers, passengers_year, passengers_source) IS DISTINCT FROM (?::bigint, ?::integer, ?::text)""",
                f.passengers, f.year, f.source, id, f.passengers, f.year, f.source
            )
        }
        jdbc.update(
            """UPDATE airport_detail SET annual_passengers = NULL, passengers_year = NULL, passengers_source = NULL
                WHERE annual_passengers IS NOT NULL AND geo_entity_id <> ALL (?::uuid[])""",
            seeded.map { it.toString() }.toTypedArray()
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
