package io.tripventory.motion

import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.backend.TripventoryApplication
import io.tripventory.common.ConflictException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.motion.application.MotionExportFactsService
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.motion.MotionFactPrecision
import io.tripventory.shared.domain.motion.MotionFactScopeKind
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFactValue
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import tools.jackson.databind.ObjectMapper
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class MotionExportFactsIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var flights: ManualFlightService
    @Autowired private lateinit var corrections: FlightCorrectionService
    @Autowired private lateinit var airports: AirportCatalogService
    @Autowired private lateinit var facts: MotionExportFactsService
    @Autowired private lateinit var countries: CountryCatalogService
    @Autowired private lateinit var json: ObjectMapper

    @Test
    fun `annual export uses scheduled local year and requires a fresh approval from the same owner`() {
        val owner = user()
        val other = user()
        val empty = facts.preview(owner, 2021, "en")
        val flightCount = empty.snapshot.facts.first()
        assertEquals(MotionFactValue.Count(0), flightCount.value)
        assertNotEquals(empty.privacySnapshotHash, facts.preview(other, 2021, "en").privacySnapshotHash)
        assertFailsWith<ConflictException> {
            facts.requireConfirmed(other, 2021, "en", empty.privacySnapshotHash, setOf(flightCount.id))
        }

        addFlight(other, "2021-01-01T00:15", "2021-01-01T01:55")
        addFlight(owner, "2021-01-03", "2021-01-03", precision = FlightTimePrecision.DATE_ONLY)
        addFlight(owner, "2021-01-04T11:00", "2021-01-04T13:00", status = FlightStatus.PLANNED)
        assertEquals(empty, facts.preview(owner, 2021, "en"))

        val flightId = addFlight(owner, "2021-01-01T00:15", "2021-01-01T01:55")
        val fresh = facts.preview(owner, 2021, "en")
        assertEquals(listOf("motion.method.timedFlightsLocal", "motion.method.timedFlightGreatCircle"), fresh.snapshot.facts.map { it.methodKey })
        assertTrue(fresh.snapshot.facts.all { it.scope.kind == MotionFactScopeKind.YEAR && it.scope.year == 2021 })
        assertEquals(MotionFactValue.Count(1), fresh.snapshot.facts.first().value)
        assertEquals(MotionFactValue.Count(0), facts.preview(owner, 2020, "en").snapshot.facts.first().value)
        assertEquals(fresh, facts.requireConfirmed(owner, 2021, "en", fresh.privacySnapshotHash, fresh.snapshot.factIds))
        assertFailsWith<ConflictException> {
            facts.requireConfirmed(owner, 2021, "en", empty.privacySnapshotHash, setOf(flightCount.id))
        }
        assertFailsWith<IllegalArgumentException> {
            facts.requireConfirmed(owner, 2021, "en", fresh.privacySnapshotHash, setOf("f" + "1".repeat(20)))
        }
        val serialized = MotionFactValidator.canonicalJson(fresh.snapshot)
        for (privateValue in listOf(owner.toString(), flightId.toString(), "KRK", "FRA", "00:15", "LH1363")) {
            assertFalse(privateValue in serialized)
        }
        jdbc.update("UPDATE activity SET status = 'SOFT_DELETED', deleted_at = now() WHERE id = ?", flightId)
        assertEquals(empty, facts.preview(owner, 2021, "en"))
    }

    @Test
    fun `lifetime rules are pinned and an unknown fact cannot be confirmed for export`() {
        val owner = user()
        val initial = facts.preview(owner, null, "pl")
        val selected = initial.snapshot.facts.single { it.methodKey == "motion.method.selectedCountryList" }
        val progress = countries.progress(owner, null)
        val included = progress.categoryProgress.filter { it.included }.map { it.code }.toSet()
        assertEquals(MotionFactValue.Count(0, progress.countries.count { it.counts(included) }.toLong()), selected.value)

        countries.updateIncludedCategories(owner, emptySet(), null, "pl")
        val updated = facts.preview(owner, null, "pl")
        val unknown = updated.snapshot.facts.single { it.methodKey == selected.methodKey }
        assertEquals(MotionFactValue.Unknown, unknown.value)
        assertNotEquals(initial.privacySnapshotHash, updated.privacySnapshotHash)
        assertFailsWith<IllegalArgumentException> {
            facts.requireConfirmed(owner, null, "pl", updated.privacySnapshotHash, setOf(unknown.id))
        }
        assertTrue(updated.snapshot.facts.filter { it.methodKey.startsWith("motion.method.current") }
            .all { it.scope.kind == MotionFactScopeKind.CURRENT })
    }

    @Test
    fun `a diversion uses the actual destination without exposing either airport`() {
        val owner = user()
        val id = addFlight(owner, "2021-02-01T11:00", "2021-02-01T13:00", status = FlightStatus.PLANNED)
        val scheduled = facts.preview(owner, null, "en")
        val version = jdbc.queryForObject("SELECT row_version FROM activity WHERE id = ?", Long::class.java, id)!!
        corrections.correct(owner, id, FlightCorrectionCommand(version, FlightStatus.DIVERTED, actualDestinationIata = "CDG"))
        val diverted = facts.preview(owner, null, "en")
        val measure = diverted.snapshot.facts.single { it.methodKey == "motion.method.timedFlightGreatCircle" }
        val origin = airports.requireByIataCode("KRK")
        val actual = airports.requireByIataCode("CDG")
        val expected = FlightDistanceCalculator.greatCircleKm(
            GeoCoordinate(origin.latitude!!, origin.longitude!!),
            GeoCoordinate(actual.latitude!!, actual.longitude!!)
        ).toLong()
        assertEquals(MotionFactValue.Measure(expected, "km"), measure.value)
        assertEquals(MotionFactPrecision.APPROXIMATE, measure.precision)
        assertNotEquals(scheduled.privacySnapshotHash, diverted.privacySnapshotHash)
        assertFalse("CDG" in MotionFactValidator.canonicalJson(diverted.snapshot))
    }

    @Test
    fun `contextual export facts authorize the owner and hide another account`() {
        val owner = user()
        val other = user()
        val flightId = addFlight(owner, "2021-03-01T11:00", "2021-03-01T13:00")
        addFlight(owner, "2021-03-02T11:00", "2021-03-02T13:00")
        val owned = facts.preview(owner, null, "en", "SELECTED_ACTIVITIES", flightId.toString())
        assertEquals(MotionFactValue.Count(1), owned.snapshot.facts.single().value)
        assertFalse(flightId.toString() in MotionFactValidator.canonicalJson(owned.snapshot))
        val period = facts.preview(owner, null, "en", "SELECTED_ACTIVITIES", "2021-03-01_2021-03-02")
        assertEquals(MotionFactValue.Count(2), period.snapshot.facts.single().value)
        for (invalid in listOf("2021-02-31_2021-03-02", "2021-03-01_2021-03-01", "2021-03-02_2021-03-01")) {
            assertFailsWith<io.tripventory.common.NotFoundException> {
                facts.preview(owner, null, "en", "SELECTED_ACTIVITIES", invalid)
            }
        }
        assertFailsWith<io.tripventory.common.NotFoundException> {
            facts.preview(other, null, "en", "SELECTED_ACTIVITIES", "2021-03-01_2021-03-02")
        }
        assertNotEquals(owned.privacySnapshotHash, facts.preview(owner, null, "en").privacySnapshotHash)
        assertFailsWith<io.tripventory.common.NotFoundException> {
            facts.preview(other, null, "en", "SELECTED_ACTIVITIES", flightId.toString())
        }
        val planned = addFlight(owner, "2021-04-01T11:00", "2021-04-01T13:00", status = FlightStatus.PLANNED)
        assertFailsWith<io.tripventory.common.NotFoundException> {
            facts.preview(owner, null, "en", "SELECTED_ACTIVITIES", planned.toString())
        }
    }

    @Test
    fun `preview endpoint returns the facts in canonical wire format without caching`() {
        val request = HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/motion/export-facts?year=1900&locale=it")).build()
        val response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, response.statusCode())
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElseThrow())
        val body = json.readTree(response.body())
        assertEquals("it", body.at("/snapshot/locale").stringValue())
        assertEquals("COUNT", body.at("/snapshot/facts/0/value/type").stringValue())
        assertEquals("SCHEDULED_DEPARTURE_LOCAL", body.at("/timeZonePolicy").stringValue())
    }

    private fun user(): UUID = UUID.randomUUID().also { jdbc.update("INSERT INTO app_user(id) VALUES (?)", it) }

    private fun addFlight(
        ownerId: UUID,
        departure: String,
        arrival: String,
        status: FlightStatus = FlightStatus.COMPLETED,
        precision: FlightTimePrecision = FlightTimePrecision.EXACT_INSTANT
    ): UUID = flights.create(
        ownerId,
        ManualFlightCommand(
            UUID.randomUUID(), "LH1363", "KRK", "FRA", ManualFlightMoment(departure), ManualFlightMoment(arrival),
            status, precision
        )
    ).id

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_motion_facts_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
