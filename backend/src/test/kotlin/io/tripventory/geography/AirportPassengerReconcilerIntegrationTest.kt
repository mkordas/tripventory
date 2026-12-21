package io.tripventory.geography

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.application.AirportPassengerCatalog
import io.tripventory.geography.application.PassengerMetric
import io.tripventory.geography.imports.OurAirportsImportService
import io.tripventory.geography.infrastructure.jdbc.AirportPassengerReconciler
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers

/**
 * Real PostGIS checks for the TV-1011 metric columns: values keep their metric, each metric clears only its own
 * columns, re-running is idempotent, and the schema refuses an enplanement count without its year and source.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class AirportPassengerReconcilerIntegrationTest {
    @Autowired private lateinit var importer: OurAirportsImportService
    @Autowired private lateinit var reconciler: AirportPassengerReconciler
    @Autowired private lateinit var jdbc: JdbcTemplate

    private val shipped = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!
        .bufferedReader(Charsets.UTF_8).use { it.readText() }
        .let { AirportPassengerCatalog.parse(it) }

    private val doy = shipped.single { it.iataCode == "DYL" && it.metric == PassengerMetric.ENPLANEMENTS }

    private fun row(iata: String) = jdbc.queryForMap(
        "SELECT source_ident, annual_passengers, passengers_year, passengers_source, annual_enplanements, enplanements_year, enplanements_source " +
            "FROM airport_detail WHERE current_iata_code = ?",
        iata
    )

    private fun seedAirports() {
        // FMN is already owned by the local browser fixture (without an OurAirports source ident).
        // Use a different shipped FAA observation so this exercises the actual import + reconciler.
        importer.import(
            """
            ident,type,name,latitude_deg,longitude_deg,elevation_ft,iso_country,municipality,scheduled_service,iata_code,gps_code
            KDYL,small_airport,Passenger Fixture Doylestown,40.3331,-75.1223,394,US,Doylestown,no,DYL,KDYL
            TVP-ATL,large_airport,Passenger Fixture Atlanta,33.64,-84.43,1026,US,Atlanta,yes,ATL,KATL
            """.trimIndent()
        )
    }

    @Test
    fun `each metric lands in its own columns with its own year and source`() {
        seedAirports()
        reconciler.reconcile()
        val atl = shipped.single { it.iataCode == "ATL" && it.metric == PassengerMetric.TOTAL_PASSENGERS }
        val enplaned = row("DYL")
        assertEquals("KDYL", enplaned["source_ident"])
        assertEquals(doy.passengers, (enplaned["annual_enplanements"] as? Number)?.toLong())
        assertEquals(doy.year, enplaned["enplanements_year"])
        assertEquals(doy.source, enplaned["enplanements_source"])
        assertNull(enplaned["annual_passengers"], "boardings must never be stored as total passengers")
        val total = row("ATL")
        assertEquals(atl.passengers, (total["annual_passengers"] as Number).toLong())
        assertEquals(atl.year, total["passengers_year"])
        assertNull(total["annual_enplanements"])
    }

    @Test
    fun `FAA figure does not follow an IATA code to a different source ident`() {
        seedAirports()
        assertEquals(doy.passengers, (row("DYL")["annual_enplanements"] as? Number)?.toLong())
        val changed = jdbc.update("UPDATE airport_detail SET source_ident = 'TVP-WRONG-DYL' WHERE current_iata_code = 'DYL' AND source_ident = 'KDYL'")
        assertEquals(1, changed)
        try {
            reconciler.reconcile()
            assertNull(row("DYL")["annual_enplanements"])
        } finally {
            jdbc.update("UPDATE airport_detail SET source_ident = 'KDYL' WHERE current_iata_code = 'DYL'")
            reconciler.reconcile()
        }
        assertEquals(doy.passengers, (row("DYL")["annual_enplanements"] as? Number)?.toLong())
    }

    @Test
    fun `re-running the reconciler is idempotent`() {
        seedAirports()
        reconciler.reconcile()
        val first = listOf(row("DYL"), row("ATL"))
        reconciler.reconcile()
        assertEquals(first, listOf(row("DYL"), row("ATL")))
    }

    @Test
    fun `a metric clears only its own columns and leaves the other metric alone`() {
        seedAirports()
        reconciler.reconcile()
        // Stale values stand in for a figure that was removed from the file.
        jdbc.update("UPDATE airport_detail SET annual_passengers = 999, passengers_year = 2020, passengers_source = 'stale' WHERE current_iata_code = 'DYL'")
        jdbc.update("UPDATE airport_detail SET annual_enplanements = 1, enplanements_year = 2020, enplanements_source = 'https://example.test/stale' WHERE current_iata_code = 'ATL'")
        reconciler.reconcile()
        val dyl = row("DYL")
        assertNull(dyl["annual_passengers"], "TOTAL clear removes the stale total for DYL")
        assertEquals(doy.passengers, (dyl["annual_enplanements"] as? Number)?.toLong(), "ENPLANEMENTS for DYL is untouched by the total clear")
        val atl = row("ATL")
        assertNull(atl["annual_enplanements"], "ENPLANEMENTS clear removes the stale boarding count for ATL")
        assertEquals(shipped.single { it.iataCode == "ATL" && it.metric == PassengerMetric.TOTAL_PASSENGERS }.passengers,
            (atl["annual_passengers"] as Number).toLong(), "TOTAL for ATL is untouched by the boarding clear")
    }

    @Test
    fun `the schema refuses an enplanement count without its year and source`() {
        seedAirports()
        assertThrows<DataIntegrityViolationException> {
            // ATL carries no enplanement fields, so the count arrives without its year and source.
            jdbc.update("UPDATE airport_detail SET annual_enplanements = 5 WHERE current_iata_code = 'ATL'")
        }
    }

    companion object {
        @JvmStatic @DynamicPropertySource
        fun props(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_airport_passengers_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
