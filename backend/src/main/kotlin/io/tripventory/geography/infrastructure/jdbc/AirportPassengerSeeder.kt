package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.application.AirportPassengerCatalog
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.core.annotation.Order
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** Applies `catalogue/airport-passengers.tsv` to `airport_detail`; runs after airports are seeded. Idempotent. */
@Component
@Order(20)
class AirportPassengerSeeder(private val jdbc: JdbcTemplate) : ApplicationRunner {
    @Transactional
    override fun run(args: ApplicationArguments) {
        val text = ClassPathResource("catalogue/airport-passengers.tsv").inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        AirportPassengerCatalog.parse(text).forEach { f ->
            jdbc.update(
                """UPDATE airport_detail SET annual_passengers = ?, passengers_year = ?, passengers_source = ?
                    WHERE geo_entity_id = (
                        SELECT a.geo_entity_id FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
                         WHERE upper(btrim(a.current_iata_code)) = ?
                         ORDER BY (e.lifecycle_status = 'ACTIVE') DESC, a.geo_entity_id LIMIT 1)""",
                f.passengers, f.year, f.source, f.iataCode
            )
        }
    }
}
