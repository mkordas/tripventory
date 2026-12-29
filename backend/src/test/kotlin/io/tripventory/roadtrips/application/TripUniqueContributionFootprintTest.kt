package io.tripventory.roadtrips.application

import io.tripventory.common.NotFoundException
import io.tripventory.footprint.application.DescribedEntity
import io.tripventory.footprint.application.NonFlightFootprintFacts
import io.tripventory.footprint.application.SourceLabel
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.TripStopFact
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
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

    private val berlin = "10000000-0000-4000-8000-000000000003"
    private val germany = "20000000-0000-4000-8000-000000000002"
    private val stopBerlin = "30000000-0000-4000-8000-000000000003"
    private val rome = "10000000-0000-4000-8000-000000000004"
    private val italy = "20000000-0000-4000-8000-000000000003"
    private val stopRome = "30000000-0000-4000-8000-000000000004"
    private val cdg = "40000000-0000-4000-8000-000000000001"
    private val fco = "40000000-0000-4000-8000-000000000002"

    private val nodes = mapOf(
        france to GeoNode(france, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        germany to GeoNode(germany, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        italy to GeoNode(italy, GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        paris to GeoNode(paris, GeoType.CITY, territorialUnitIds = listOf(france)),
        lyon to GeoNode(lyon, GeoType.CITY, territorialUnitIds = listOf(france)),
        berlin to GeoNode(berlin, GeoType.CITY, territorialUnitIds = listOf(germany)),
        rome to GeoNode(rome, GeoType.CITY, territorialUnitIds = listOf(italy)),
        cdg to GeoNode(cdg, GeoType.AIRPORT, territorialUnitIds = listOf(france)),
        fco to GeoNode(fco, GeoType.AIRPORT, territorialUnitIds = listOf(italy)),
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
        assertEquals("Paris", result.cities.single().stopName)
    }

    @Test
    fun `equal remaining country count still reports the lost country id`() {
        val facts = facts(
            TripStopFact(stopParis, paris, roadTripId = tripA.toString()),
            TripStopFact(stopBerlin, berlin, roadTripId = tripB.toString()),
        )
        val onlyA = service(trip(tripA, "COMPLETED"), facts).evaluate(userId, tripA, "en")
        val onlyB = service(trip(tripB, "COMPLETED"), facts).evaluate(userId, tripB, "en")
        assertEquals(listOf(france), onlyA.countries.map { it.entityId })
        assertEquals(listOf(germany), onlyB.countries.map { it.entityId })
        assertEquals(1, onlyA.countries.size)
        assertEquals(onlyA.countries.size, onlyB.countries.size)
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
    fun `independent stay flight keeps country credit`() {
        val day = LocalDate(2025, 3, 1)
        val service = service(
            trip(tripA, "COMPLETED"),
            facts(
                TripStopFact(stopRome, rome, roadTripId = tripA.toString()),
                flights = listOf(
                    FlightSegmentFact("in", cdg, fco, FlightPrecision.TIMED, day, day, 0, 2 * 60 * 60_000L),
                    FlightSegmentFact("out", fco, cdg, FlightPrecision.TIMED, day, day, 10 * 60 * 60_000L, 12 * 60 * 60_000L),
                ),
            ),
        )
        val result = service.evaluate(userId, tripA, "en")
        assertTrue(result.countries.none { it.entityId == italy })
        assertEquals(listOf(rome), result.cities.map { it.entityId })
    }

    @Test
    fun `trip with no eligible stop returns empty contribution`() {
        val service = service(trip(tripA, "COMPLETED"), facts())
        val result = service.evaluate(userId, tripA, "en")
        assertTrue(result.countries.isEmpty())
        assertTrue(result.cities.isEmpty())
    }

    @Test
    fun `planned trip returns empty contribution`() {
        val service = service(
            trip(tripA, "PLANNED"),
            facts(TripStopFact(stopParis, paris, roadTripId = tripA.toString())),
        )
        val result = service.evaluate(userId, tripA, "en")
        assertTrue(result.countries.isEmpty())
        assertTrue(result.cities.isEmpty())
    }

    @Test
    fun `missing trip is not found`() {
        val service = service(null, facts())
        assertThrows(NotFoundException::class.java) { service.evaluate(userId, tripA, "en") }
    }

    @Test
    fun `batch resolver receives both credited entity and stop identities and exact requested language`() {
        val service = service(trip(tripA, "COMPLETED"), facts(TripStopFact(stopParis, paris, roadTripId = tripA.toString()))) { ids, language ->
            assertEquals(setOf(france, paris), ids)
            assertEquals("pl-PL", language)
            mapOf(france to DescribedEntity(france, "TERRITORIAL_UNIT", "Francja"),
                paris to DescribedEntity(paris, "CITY", "Paryż"))
        }
        val result = service.evaluate(userId, tripA, "pl-PL")
        assertEquals("Francja", result.countries.single().name)
        assertEquals("Paryż", result.countries.single().stopName)
        assertEquals("Paryż", result.cities.single().name)
    }

    @Test
    fun `incomplete resolver cannot invent a name for credited entity or stop`() {
        val service = service(trip(tripA, "COMPLETED"), facts(TripStopFact(stopParis, paris, roadTripId = tripA.toString()))) { _, _ ->
            mapOf(france to DescribedEntity(france, "TERRITORIAL_UNIT", "France"))
        }
        val failure = assertThrows(IllegalStateException::class.java) { service.evaluate(userId, tripA, "en") }
        assertEquals("Unique trip credit catalogue descriptions are incomplete", failure.message)
    }

    private fun service(
        trip: RoadTripRow?, facts: UserFootprintFacts,
        describe: (Set<String>, String) -> Map<String, DescribedEntity> = { ids, _ ->
            ids.associateWith { DescribedEntity(it, "CITY", if (it == paris) "Paris" else "Fixture") }
        },
    ) = TripUniqueContributionService(
        roadTrips = object : RoadTripRepository by mock(RoadTripRepository::class.java) {
            override fun findTrip(userId: UUID, tripId: UUID) = trip?.takeIf { it.id == tripId }
        },
        footprint = object : UserFootprintRepository {
            override fun loadFacts(userId: UUID) = facts
            override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?) =
                NonFlightFootprintFacts(facts.stops, facts.visits, emptySet())
            override fun loadNodes(userId: UUID, entityIds: Set<String>) = nodes
            override fun describeSources(userId: UUID, factIds: Set<String>) = emptyMap<String, SourceLabel>()
            override fun describeEntities(entityIds: Set<String>, languageTag: String) = describe(entityIds, languageTag)
        },
    )

    private fun facts(
        vararg stops: TripStopFact,
        visits: List<DirectVisitFact> = emptyList(),
        flights: List<FlightSegmentFact> = emptyList(),
    ) = UserFootprintFacts(
        flights = flights, stops = stops.toList(), visits = visits, transitThresholdMinutes = 360,
    )

    private fun trip(id: UUID, status: String) = RoadTripRow(
        id, UUID.randomUUID(), "Trip", "HISTORICAL_CITIES", "CAR", status,
        null, null, null, null, null, null, null, null, 1, Instant.parse("2026-01-01T00:00:00Z"), false, "EXACT_DAY",
    )
}
