package io.tripventory.achievements.application

import io.tripventory.footprint.application.NonFlightFootprintFacts
import io.tripventory.footprint.application.SourceLabel
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.TripStopFact
import io.tripventory.shared.domain.journey.JourneyAircraft
import io.tripventory.shared.domain.journey.JourneyAirportRecord
import io.tripventory.shared.domain.journey.JourneyFlightDetail
import io.tripventory.shared.domain.journey.JourneyPlace
import io.tripventory.shared.domain.journey.JourneyTripRow
import io.tripventory.shared.domain.journey.PresenceSource
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class JourneyFactsLoaderTest {
    private val me = UUID.fromString("00000000-0000-4000-8000-000000000001")
    private val other = UUID.fromString("00000000-0000-4000-8000-000000000002")
    private val day = LocalDate(2025, 3, 1)
    private val later = LocalDate(2025, 3, 10)

    private val nodes = listOf(
        GeoNode("PT", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("FR", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("LIS", GeoType.AIRPORT, territorialUnitIds = listOf("PT")),
        GeoNode("CDG", GeoType.AIRPORT, territorialUnitIds = listOf("FR")),
        GeoNode("PARIS", GeoType.CITY, territorialUnitIds = listOf("FR")),
    ).associateBy { it.id }

    private val footprintFacts = mapOf(
        me to UserFootprintFacts(
            flights = listOf(
                FlightSegmentFact("f1", "LIS", "CDG", FlightPrecision.TIMED, day, day, 0, 7_200_000),
                FlightSegmentFact("p1", "CDG", "LIS", FlightPrecision.TIMED, later, later, 777_600_000, 777_700_000, contextOnly = true),
            ),
            stops = listOf(TripStopFact("s1", "PARIS", occurredOn = day)),
            visits = emptyList(), transitThresholdMinutes = 360,
        ),
        other to UserFootprintFacts(
            flights = listOf(FlightSegmentFact("x1", "CDG", "LIS", FlightPrecision.DATE_ONLY, day, day)),
            stops = emptyList(), visits = emptyList(), transitThresholdMinutes = 360,
        ),
    )

    private val footprintRepo = object : UserFootprintRepository {
        override fun loadFacts(userId: UUID) = footprintFacts.getValue(userId)
        override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?) = NonFlightFootprintFacts(emptyList(), emptyList(), emptySet())
        override fun loadNodes(userId: UUID, entityIds: Set<String>) = nodes // the real repository also returns ancestors
        override fun describeSources(userId: UUID, factIds: Set<String>) = emptyMap<String, SourceLabel>()
    }

    private class CountingRepo(private val day: LocalDate) : JourneyFactsRepository {
        val calls = mutableListOf<String>()
        val askedAirports = mutableSetOf<String>()
        override fun flightDetails(userId: UUID): Map<String, JourneyFlightDetail> {
            calls += "details"
            return mapOf("f1" to JourneyFlightDetail("Europe/Lisbon", "+00:00", "Europe/Paris", "+01:00", "A320"))
        }
        override fun airports(airportIds: Set<String>): Map<String, JourneyAirportRecord> {
            calls += "airports"; askedAirports += airportIds
            return airportIds.associateWith { JourneyAirportRecord(it, currentIata = it) }
        }
        override fun currentCodeHolders(codes: Set<String>): Map<String, String> { calls += "holders"; return codes.associateWith { it } }
        override fun aircraft(icaoCodes: Set<String>): Map<String, JourneyAircraft> {
            calls += "aircraft"; return icaoCodes.associateWith { JourneyAircraft(it, "Airbus") }
        }
        override fun places(entityIds: Set<String>): Map<String, JourneyPlace> {
            calls += "places"; return entityIds.associateWith { JourneyPlace(it, GeoType.CITY, 1.0, 2.0) }
        }
        override fun completedTrips(userId: UUID): List<JourneyTripRow> { calls += "trips"; return listOf(JourneyTripRow("t1", day, day, "s1")) }
    }

    @Test
    fun `loads actual flights, presence and trips with a fixed number of bounded reads`() {
        val repo = CountingRepo(day)
        val facts = JourneyFactsLoader(UserFootprintService(footprintRepo), repo).load(me)
        assertEquals(listOf("f1"), facts.flights.map { it.segmentId }) // planned context flight is not a fact
        assertEquals("A320", facts.flights.single().aircraft?.icao)
        assertEquals(setOf(PresenceSource.LANDING, PresenceSource.STOP), facts.presence.map { it.source }.toSet())
        assertEquals(listOf("FR"), facts.roadTrips.single().countryIds)
        assertEquals(6, repo.calls.size, "one read per concern, independent of the number of flights: ${repo.calls}")
        assertEquals(setOf("LIS", "CDG"), repo.askedAirports)
    }

    @Test
    fun `another user's flights never leak in`() {
        val repo = CountingRepo(day)
        val facts = JourneyFactsLoader(UserFootprintService(footprintRepo), repo).load(me)
        assertTrue(facts.flights.none { it.segmentId == "x1" })
        assertTrue(facts.presence.none { it.sourceId == "x1" })
    }
}
