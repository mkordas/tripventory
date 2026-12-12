package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.application.AircraftCatalog
import io.tripventory.aviation.application.AirlineCatalog
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Makes `aircraft_type` and `airline` match `catalogue/aircraft-types.tsv` and `catalogue/airlines.tsv` exactly (idempotent upsert; removed rows are deleted). */
@Component
class AircraftCatalogReconciler(private val jdbc: JdbcTemplate) {
    private fun read(path: String) = ClassPathResource(path).inputStream.use { String(it.readBytes(), Charsets.UTF_8) }

    @Transactional
    fun reconcile() {
        val types = AircraftCatalog.parse(read("catalogue/aircraft-types.tsv"))
        val airlines = AirlineCatalog.parse(read("catalogue/airlines.tsv"))
        require(types.isNotEmpty() && airlines.isNotEmpty()) { "Refusing to reconcile empty aviation catalogues" }
        types.forEach { t ->
            jdbc.update(
                """INSERT INTO aircraft_type (icao_code, manufacturer, family, model, propulsion, produced_count, production_status, classic, source)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (icao_code) DO UPDATE SET manufacturer = EXCLUDED.manufacturer, family = EXCLUDED.family, model = EXCLUDED.model,
                        propulsion = EXCLUDED.propulsion, produced_count = EXCLUDED.produced_count, production_status = EXCLUDED.production_status,
                        classic = EXCLUDED.classic, source = EXCLUDED.source
                    WHERE (aircraft_type.manufacturer, aircraft_type.family, aircraft_type.model, aircraft_type.propulsion, aircraft_type.produced_count,
                           aircraft_type.production_status, aircraft_type.classic, aircraft_type.source)
                        IS DISTINCT FROM (EXCLUDED.manufacturer, EXCLUDED.family, EXCLUDED.model, EXCLUDED.propulsion, EXCLUDED.produced_count,
                           EXCLUDED.production_status, EXCLUDED.classic, EXCLUDED.source)""",
                t.icao, t.manufacturer, t.family, t.model, t.propulsion, t.produced, t.productionStatus, t.classic, t.source
            )
        }
        jdbc.update("DELETE FROM aircraft_type WHERE icao_code <> ALL (?::varchar[])", types.map { it.icao }.toTypedArray())

        airlines.forEach { a ->
            jdbc.update(
                """INSERT INTO airline (id, icao_code, iata_code, name, country_code, active_from, active_to, source)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (icao_code, active_from) DO UPDATE SET iata_code = EXCLUDED.iata_code, name = EXCLUDED.name,
                        country_code = EXCLUDED.country_code, active_to = EXCLUDED.active_to, source = EXCLUDED.source
                    WHERE (airline.iata_code, airline.name, airline.country_code, airline.active_to, airline.source)
                        IS DISTINCT FROM (EXCLUDED.iata_code, EXCLUDED.name, EXCLUDED.country_code, EXCLUDED.active_to, EXCLUDED.source)""",
                UUID.randomUUID(), a.icao, a.iata, a.name, a.country, a.activeFrom, a.activeTo, a.source
            )
        }
        jdbc.update(
            "DELETE FROM airline WHERE (icao_code || ':' || active_from) <> ALL (?::text[])",
            airlines.map { "${it.icao}:${it.activeFrom}" }.toTypedArray()
        )
    }
}

@Component
@Order(30)
class AircraftCatalogSeeder(private val reconciler: AircraftCatalogReconciler) : ApplicationRunner {
    override fun run(args: ApplicationArguments) = reconciler.reconcile()
}
