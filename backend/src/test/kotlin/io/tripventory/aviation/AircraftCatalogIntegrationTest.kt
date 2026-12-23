package io.tripventory.aviation

import io.tripventory.aviation.application.AircraftCatalog
import io.tripventory.aviation.infrastructure.jdbc.AircraftCatalogReconciler
import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class AircraftCatalogIntegrationTest {
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var reconciler: AircraftCatalogReconciler

    @Test
    fun startupSeedsTheCataloguesAndReconcileIsIdempotentAndSelfHealing() {
        val shipped = AircraftCatalog.parse(javaClass.getResourceAsStream("/catalogue/aircraft-types.tsv")!!.readBytes().toString(Charsets.UTF_8))
        assertEquals(shipped.size, jdbc.queryForObject("SELECT count(*) FROM aircraft_type", Int::class.java))
        val airlines = jdbc.queryForObject("SELECT count(*) FROM airline", Int::class.java)!!
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM airline WHERE icao_code = 'PAA' AND active_to = 1991", Int::class.java))

        jdbc.update("UPDATE aircraft_type SET produced_count = 1 WHERE icao_code = 'B738'")
        jdbc.update("INSERT INTO aircraft_type VALUES ('ZZZZ','x','x','x','JET',1,'OUT_OF_PRODUCTION',false,'stale')")
        reconciler.reconcile()
        reconciler.reconcile()

        assertEquals(shipped.single { it.icao == "B738" }.produced, jdbc.queryForObject("SELECT produced_count FROM aircraft_type WHERE icao_code = 'B738'", Int::class.java))
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM aircraft_type WHERE icao_code = 'ZZZZ'", Int::class.java))
        assertEquals(airlines, jdbc.queryForObject("SELECT count(*) FROM airline", Int::class.java))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlForMigrated("tripventory_aircraft_catalogue_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
