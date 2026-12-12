package io.tripventory.imports

import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.NotFoundException
import io.tripventory.imports.application.FlightCsvImportService
import io.tripventory.imports.application.ImportRevealService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** TV-255: Post-import World Reveal summary integration test against PostgreSQL/PostGIS. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class ImportRevealIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var csvImports: FlightCsvImportService
    @Autowired private lateinit var revealService: ImportRevealService

    private val userId: UUID = UUID.fromString("77777777-7777-4777-8777-777777777255")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", userId)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)
    }

    @Test
    fun `commits csv batch and computes world reveal delta with newly unlocked countries and airports`() {
        val csv = listOf(
            "flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset",
            "LO3902,KRK,FRA,2024-05-02T08:00:00,Europe/Warsaw,+02:00,2024-05-02T09:40:00,Europe/Berlin,+02:00"
        ).joinToString("\n")

        val preview = csvImports.preview(userId, csv)
        val committed = csvImports.commit(userId, preview.batchId)
        assertEquals(1, committed.rows.count { it.state == "COMMITTED" })

        // TV-372: committed CSV rows start UNCONFIRMED, so the saved summary must not count them as flown.
        val unconfirmed = revealService.reveal(userId, preview.batchId, "en")
        assertEquals(0, unconfirmed.importedFlightsCount)
        assertEquals(0, unconfirmed.newlyUnlockedAirportsCount)
        assertTrue(unconfirmed.newlyUnlockedCountries.isEmpty())

        jdbc.update("UPDATE flight_activity SET flight_status = 'COMPLETED' WHERE user_id = ?", userId)
        jdbc.update("UPDATE activity SET status = 'COMPLETED' WHERE user_id = ?", userId)

        val reveal = revealService.reveal(userId, preview.batchId, "en")
        assertEquals(reveal, revealService.reveal(userId, preview.batchId, "en"))
        assertEquals(preview.batchId.toString(), reveal.batchId)
        assertEquals(1, reveal.importedFlightsCount)
        assertEquals(2, reveal.newlyUnlockedAirportsCount)
        assertTrue(reveal.newlyUnlockedCountries.any { it.isoAlpha2 == "DE" })
        assertTrue(reveal.excludedTransitHubs.isEmpty())
    }

    @Test
    fun `rejects reveal for unknown batch`() {
        assertFailsWith<NotFoundException> {
            revealService.reveal(userId, UUID.randomUUID(), "en")
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_import_reveal_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
