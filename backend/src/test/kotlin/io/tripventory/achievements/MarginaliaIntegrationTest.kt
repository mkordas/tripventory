package io.tripventory.achievements

import io.tripventory.achievements.application.MarginaliaService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.backend.TripventoryApplication
import io.tripventory.shared.api.MarginaliaAvailability
import io.tripventory.shared.api.MarginaliaSummaryDto
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.marginalia.EvidenceKind
import io.tripventory.shared.marginalia.MarginEvidence
import io.tripventory.testing.SharedPostgisContainer
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.mockingDetails
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.LocalDate
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["tripventory.local.demo-data.enabled=false", "tripventory.local.user-id=41100000-0000-4000-8000-000000000001"],
)
@ActiveProfiles("local")
class MarginaliaIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @MockitoSpyBean private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var service: MarginaliaService
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var visits: VisitEpisodeService
    @Autowired private lateinit var mapper: ObjectMapper

    private fun user(id: UUID = UUID.randomUUID()) = id.also {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", id)
    }

    private fun create(id: UUID, date: String, from: String = "KRK", to: String = "CDG", planned: Boolean = false) =
        flights.create(id, ManualFlightCommand(
            UUID.randomUUID(), "XX123", from, to,
            ManualFlightMoment(if (planned) "${date}T01:00" else "${date}T21:00"),
            ManualFlightMoment(if (planned) "${date}T03:00" else "${date}T23:00"),
            if (planned) FlightStatus.PLANNED else FlightStatus.COMPLETED,
        )).activity!!.id

    private fun airport(code: String) = jdbc.queryForObject(
        "SELECT geo_entity_id FROM airport_detail WHERE current_iata_code = ?", UUID::class.java, code,
    )!!

    @Test fun privateWireReflectsActualLandingAndOnlyCurrentAuthorizedEvidence() {
        val me = user(UUID.fromString("41100000-0000-4000-8000-000000000001"))
        val other = user()
        val unrelated = create(other, "2024-12-31")
        val inbound = create(me, "2024-12-31")
        val onward = create(me, "2025-01-01", "FRA", "KRK", planned = true)
        val actual = airport("FRA")
        val country = jdbc.queryForObject("SELECT country_geo_entity_id FROM airport_detail WHERE geo_entity_id = ?", UUID::class.java, actual)!!
        jdbc.update("UPDATE flight_activity SET flight_status = 'DIVERTED', actual_destination_airport_id = ? WHERE activity_id = ?", actual, inbound)
        val range = requireNotNull(WrappedRange.parse("2024-12-31", "2024-12-31"))
        val expected = service.summary(me, range, "pl")
        assertEquals(1, expected.coverage.eligibleFlights)
        assertEquals(listOf(MarginEvidence(EvidenceKind.FLIGHT, inbound.toString())), expected.facts.single { it.id == "DIVERSIONS" }.evidence)
        assertEquals(listOf(MarginEvidence(EvidenceKind.COUNTRY, country.toString())), expected.facts.single { it.id == "CHANGED_PLANES_ONLY" }.evidence)
        assertTrue(service.summary(other, range, "pl").facts.none { it.id == "DIVERSIONS" })

        val http = HttpClient.newHttpClient()
        fun read(query: String) = http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/achievements/marginalia?$query"))
                .header("Accept-Language", "pl-PL").GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(400, read("userId=$other").statusCode())
        val response = read("from=2024-12-31&to=2024-12-31")
        assertEquals(200, response.statusCode())
        val cache = response.headers().firstValue("Cache-Control").orElse("")
        assertTrue("no-store" in cache && "private" in cache)
        val wire = response.body()
        // HTTP can omit default arguments (zero decimals and empty notes). Compare the decoded contract.
        assertEquals(expected, mapper.readValue(wire, MarginaliaSummaryDto::class.java))
        assertEquals(4, mapper.readTree(wire).size()) // no additional top-level payload
        for (blocked in listOf(me, other, unrelated, onward, airport("CDG"), "XX123", "latitude", "longitude",
            "departure", "arrival", "utcMs", "presence", "roadTrips", "sourceId", "flightNumber", "notesText")) {
            assertFalse(wire.contains(blocked.toString(), ignoreCase = true))
        }

        jdbc.update("UPDATE flight_activity SET flight_status = 'COMPLETED', actual_destination_airport_id = NULL WHERE activity_id = ?", inbound)
        assertTrue(service.summary(me, null, "pl").facts.none { it.id == "DIVERSIONS" || it.id == "CHANGED_PLANES_ONLY" })
        jdbc.update("UPDATE activity SET status='SOFT_DELETED', deleted_at=now() WHERE id=?", inbound)
        val cleared = service.summary(me, null, "pl")
        assertEquals(MarginaliaAvailability.EMPTY, cleared.availability)
        assertEquals(0, cleared.coverage.eligibleFlights)
        assertTrue(cleared.facts.isEmpty())
    }

    @Test fun wholeVisitIsRequiredToSuppressTransitAndDeletionRestoresIt() {
        val me = user()
        create(me, "2024-12-31", to = "FRA")
        create(me, "2025-01-01", "FRA", "KRK", planned = true)
        val place = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'ATTRACTION', 'Test place', 'ACTIVE')", place)
        jdbc.update(
            """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
               SELECT ?, country_geo_entity_id, ?, 'CONTAINS', 'TEST' FROM airport_detail WHERE geo_entity_id = ?""",
            UUID.randomUUID(), place, airport("FRA"),
        )
        val visit = visits.create(me, CreateVisitCommand(place, VisitDatePrecision.MONTH, LocalDate.of(2024, 12, 1), LocalDate.of(2024, 12, 31)))
        fun transit(from: String?) = service.summary(me, from?.let { WrappedRange.parse(it, "2024-12-31") }, "en")
            .facts.any { it.id == "CHANGED_PLANES_ONLY" }
        assertFalse(transit(null))
        assertFalse(transit("2024-12-01"))
        assertTrue(transit("2024-12-02"))
        visits.softDelete(me, visit.id)
        assertTrue(transit(null))
    }

    @Test fun groupedReadsDoNotGrowWithEligibleHistoryOrUnlockedFactCount() {
        val me = user()
        create(me, "2024-01-01")
        fun measure(): Pair<Int, Int> {
            clearInvocations(jdbc)
            val summary = service.summary(me, null, "en")
            val calls = mockingDetails(jdbc).invocations
            assertTrue(calls.none { it.method.name in setOf("update", "batchUpdate") })
            // JdbcTemplate delegates through several overloads on the same spy. Count the caller's entry point once.
            val sql = calls.filter { it.method.name == "query" && it.method.isVarArgs && it.method.parameterTypes.first() == String::class.java }
            assertEquals(1, sql.count {
                it.method.parameterTypes[1] == RowCallbackHandler::class.java &&
                    "FROM airport_detail a JOIN geo_entity g" in it.arguments[0].toString()
            })
            return summary.facts.size to sql.size
        }
        val single = measure()
        for (day in 2..16) create(me, "2024-01-${day.toString().padStart(2, '0')}")
        val multiple = measure()
        assertTrue(multiple.first > single.first)
        assertEquals(single.second, multiple.second)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_marginalia_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
