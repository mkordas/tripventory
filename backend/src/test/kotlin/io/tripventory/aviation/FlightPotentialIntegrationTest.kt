package io.tripventory.aviation

import io.tripventory.aviation.application.FlightPotentialService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.time.Instant
import java.util.UUID

/** TV-337: the saved-plan endpoint is a deterministic, zero-write read-only scenario. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("local")
class FlightPotentialIntegrationTest {
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var potential: FlightPotentialService
    @Autowired private lateinit var footprint: UserFootprintService

    private val userId = UUID.fromString("66666666-6666-4666-8666-666666666666")
    private val otherUserId = UUID.fromString("66666666-6666-4666-8666-666666666667")

    @BeforeEach
    fun resetUsers() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?), (?) ON CONFLICT (id) DO NOTHING", userId, otherUserId)
        listOf(userId, otherUserId).forEach { owner ->
            jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", owner)
            jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", owner)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", owner)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", owner)
            jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", owner)
        }
    }

    @Test
    fun `evaluation is deterministic and changes no stored flight footprint or awards`() {
        val planned = create(userId, status = FlightStatus.PLANNED, number = "LH777")
        val beforeVersion = rowVersion(planned)
        val beforeFootprint = footprint.footprint(userId)
        val beforeFlightCount = count("flight_activity", userId)
        val beforeVisitCount = count("visit_episode", userId)
        val beforeAwardCount = jdbc.queryForObject(
            "SELECT count(*) FROM effective_attraction_achievement_confirmation WHERE user_id = ?",
            Long::class.java,
            userId,
        )

        val beforeFirst = Instant.now()
        val first = potential.evaluate(userId, planned)
        val betweenEvaluations = Instant.now()
        val second = potential.evaluateSelection(userId, listOf(planned, planned))
        val afterSecond = Instant.now()

        // The briefing timestamp describes the current read, not the underlying saved plan.
        assertTrue(first.briefing.loadedAt >= beforeFirst && first.briefing.loadedAt <= betweenEvaluations)
        assertTrue(second.briefing.loadedAt >= betweenEvaluations && second.briefing.loadedAt <= afterSecond)
        assertEquals(first, second.copy(briefing = second.briefing.copy(loadedAt = first.briefing.loadedAt)))
        assertEquals(planned, first.flightId)
        assertEquals(beforeVersion, first.version)
        assertEquals(beforeFootprint, footprint.footprint(userId))
        assertEquals(beforeFlightCount, count("flight_activity", userId))
        assertEquals(beforeVisitCount, count("visit_episode", userId))
        assertEquals(beforeAwardCount, jdbc.queryForObject(
            "SELECT count(*) FROM effective_attraction_achievement_confirmation WHERE user_id = ?",
            Long::class.java,
            userId,
        ))
    }

    @Test
    fun `missing foreign and non-planned flights are scoped and rejected`() {
        assertThrows(NotFoundException::class.java) { potential.evaluate(userId, UUID.randomUUID()) }

        val foreign = create(otherUserId, status = FlightStatus.PLANNED, number = "AF888")
        assertThrows(NotFoundException::class.java) { potential.evaluate(userId, foreign) }

        val completed = create(userId, status = FlightStatus.COMPLETED, number = "LH999")
        assertThrows(ConflictException::class.java) { potential.evaluate(userId, completed) }
    }

    @Test
    fun `a planned onward flight remains context-only`() {
        val arriving = create(userId, status = FlightStatus.COMPLETED, number = "LH100")
        val onward = create(userId, status = FlightStatus.PLANNED, number = "LH101")
        val arrivingOriginAirport = jdbc.queryForObject(
            "SELECT origin_airport_id FROM flight_activity WHERE activity_id = ?",
            UUID::class.java,
            arriving,
        )

        val result = potential.evaluate(userId, onward)

        assertTrue(result.variants.single().airports.none { it.airportId == arrivingOriginAirport.toString() })
        assertEquals(listOf(arriving, onward).sorted(), activeFlightIds().sorted())
    }

    @Test
    fun `a changed deleted or foreign member invalidates the entire selection without mutating history`() {
        val first = create(userId, FlightStatus.PLANNED, "LH101")
        val second = requireNotNull(flights.create(userId, ManualFlightCommand(
            UUID.randomUUID(), "AF102", "CDG", "KRK",
            ManualFlightMoment("2030-01-02T15:40"), ManualFlightMoment("2030-01-02T17:50"), FlightStatus.PLANNED,
        )).activity).id
        val foreign = create(otherUserId, FlightStatus.PLANNED, "LH103")
        val ids = listOf(first, second)
        val versions = ids.associateWith(::rowVersion)
        val actual = footprint.footprint(userId)
        val preview = potential.evaluateSelection(userId, ids, versions)
        assertEquals(3, preview.variants.single().airports.size)
        assertEquals(versions, ids.associateWith(::rowVersion))
        assertEquals(actual, footprint.footprint(userId))
        assertEquals(ids.sorted(), activeFlightIds().sorted())
        assertThrows(NotFoundException::class.java) { potential.evaluateSelection(userId, ids + foreign) }
        jdbc.update("UPDATE activity SET row_version = row_version + 1 WHERE id = ?", second)
        assertThrows(ConflictException::class.java) { potential.evaluateSelection(userId, ids, versions) }
        jdbc.update("UPDATE activity SET status = 'SOFT_DELETED', deleted_at = now() WHERE id = ?", second)
        assertThrows(NotFoundException::class.java) { potential.evaluateSelection(userId, ids) }
    }

    private fun create(owner: UUID, status: FlightStatus, number: String): UUID {
        val command = if (status == FlightStatus.COMPLETED) {
            ManualFlightCommand(
                UUID.randomUUID(), number, "KRK", "FRA",
                ManualFlightMoment("2026-01-02T08:00"), ManualFlightMoment("2026-01-02T09:40"), status,
            )
        } else {
            ManualFlightCommand(
                UUID.randomUUID(), number, "FRA", "CDG",
                ManualFlightMoment("2030-01-02T12:40"), ManualFlightMoment("2030-01-02T14:10"), status,
            )
        }
        return requireNotNull(flights.create(owner, command).activity).id
    }

    private fun rowVersion(flightId: UUID): Long = requireNotNull(
        jdbc.queryForObject(
            "SELECT a.row_version FROM activity a WHERE a.id = ?",
            Long::class.java,
            flightId,
        )
    )

    private fun count(table: String, owner: UUID): Long = jdbc.queryForObject(
        "SELECT count(*) FROM $table WHERE user_id = ?",
        Long::class.java,
        owner,
    ) ?: 0L

    private fun activeFlightIds(): List<UUID> = jdbc.queryForList(
        "SELECT f.activity_id FROM flight_activity f JOIN activity a ON a.id = f.activity_id WHERE f.user_id = ? AND a.deleted_at IS NULL",
        UUID::class.java,
        userId,
    ).filterNotNull()

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_flight_potential_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
