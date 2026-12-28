package io.tripventory.roadtrips.application

import io.tripventory.common.NotFoundException
import io.tripventory.footprint.application.NonFlightFootprintFacts
import io.tripventory.footprint.application.SourceLabel
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.TripStopFact
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.stubbing.Answer
import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant
import java.util.UUID

class TripUniqueContributionFootprintTest {
    private val userId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val tripA = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa")
    private val tripB = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb")
    private val paris = "10000000-0000-4000-8000-000000000001"
    private val lyon = "10000000-0000-4000-8000-000000000002"
    private val france = "20000000-0000-4000-8000-000000000001"
    private val stopParis = "30000000-0000-4000-8000-000000000001"
    private val stopLyon = "30000000-0000-4000-8000-000000000002"

    private val nodes = mapOf(
        france to GeoNode(france, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        paris to GeoNode(paris, GeoType.CITY, territorialUnitIds = listOf(france)),
        lyon to GeoNode(lyon, GeoType.CITY, territorialUnitIds = listOf(france)),
    )

    @Test
    fun `two trips in one country keep the country and credit each unique city`() {
        val service = service(
            trip(tripA, "COMPLETED"),
            facts(
                TripStopFact(stopParis, paris, roadTripId = tripA.toString()),
                TripStopFact(stopLyon, lyon, roadTripId = tripB.toString()),
            ),
        )
        val result = service.evaluate(userId, tripA, "en")
        assertTrue(result.countries.isEmpty())
        assertEquals(listOf(paris), result.cities.map { it.entityId })
        assertEquals(stopParis, result.cities.single().stopId)
    }

    @Test
    fun `independent visit keeps city and country credit`() {
        val service = service(
            trip(tripA, "COMPLETED"),
            facts(
                TripStopFact(stopParis, paris, roadTripId = tripA.toString()),
                visits = listOf(DirectVisitFact("visit-paris", paris)),
            ),
        )
        val result = service.evaluate(userId, tripA, "en")
        assertTrue(result.countries.isEmpty())
        assertTrue(result.cities.isEmpty())
    }

    @Test
    fun `trip with no eligible stop returns empty contribution`() {
        val service = service(trip(tripA, "COMPLETED"), facts())
        val result = service.evaluate(userId, tripA, "en")
        assertTrue(result.countries.isEmpty())
        assertTrue(result.cities.isEmpty())
    }

    @Test
    fun `missing trip is not found`() {
        val service = service(null, facts())
        assertThrows(NotFoundException::class.java) { service.evaluate(userId, tripA, "en") }
    }

    private fun service(trip: RoadTripRow?, facts: UserFootprintFacts) = TripUniqueContributionService(
        roadTrips = object : RoadTripRepository by mock(RoadTripRepository::class.java) {
            override fun findTrip(userId: UUID, tripId: UUID) = trip?.takeIf { it.id == tripId }
        },
        footprint = object : UserFootprintRepository {
            override fun loadFacts(userId: UUID) = facts
            override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?) =
                NonFlightFootprintFacts(facts.stops, facts.visits, emptySet())
            override fun loadNodes(userId: UUID, entityIds: Set<String>) = nodes
            override fun describeSources(userId: UUID, factIds: Set<String>) = emptyMap<String, SourceLabel>()
        },
        jdbc = mock(JdbcTemplate::class.java, Answer { invocation ->
            if (invocation.method.name.startsWith("query")) emptyList<Any>() else null
        }),
    )

    private fun facts(vararg stops: TripStopFact, visits: List<DirectVisitFact> = emptyList()) = UserFootprintFacts(
        flights = emptyList(), stops = stops.toList(), visits = visits, transitThresholdMinutes = 360,
    )

    private fun trip(id: UUID, status: String) = RoadTripRow(
        id, UUID.randomUUID(), "Trip", "HISTORICAL_CITIES", "CAR", status,
        null, null, null, null, null, null, null, null, 1, Instant.parse("2026-01-01T00:00:00Z"), false, "EXACT_DAY",
    )
}
