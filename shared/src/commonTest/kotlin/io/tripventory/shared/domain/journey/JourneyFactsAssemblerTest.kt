package io.tripventory.shared.domain.journey

import io.tripventory.shared.domain.footprint.Because
import io.tripventory.shared.domain.footprint.BecauseKind
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.footprint.TripStopFact
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JourneyFactsAssemblerTest {
    private val d1 = LocalDate(2025, 3, 1)
    private val d2 = LocalDate(2025, 3, 2)
    private val hour = 3_600_000L

    private val nodes = listOf(
        GeoNode("PT", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("FR", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("LIS", GeoType.AIRPORT, territorialUnitIds = listOf("PT")),
        GeoNode("CDG", GeoType.AIRPORT, territorialUnitIds = listOf("FR")),
        GeoNode("PARIS", GeoType.CITY, territorialUnitIds = listOf("FR")),
    ).associateBy { it.id }

    private val airports = mapOf(
        "LIS" to JourneyAirportRecord("LIS", "LPPT", "LIS", latitude = 38.8, longitude = -9.1, elevationMeters = 114, traits = setOf("SPECIAL_APPROACH")),
        "CDG" to JourneyAirportRecord(
            "CDG", "LFPG", "CDG", lineage = listOf(IataSpan("OLD", null, LocalDate(2020, 1, 1)), IataSpan("PAR", LocalDate(2020, 1, 2), null)),
            annualPassengers = 70_000_000, closedOn = null,
        ),
    )

    private fun inputs(
        flights: List<FlightSegmentFact>,
        stops: List<TripStopFact> = emptyList(),
        visits: List<DirectVisitFact> = emptyList(),
        trips: List<JourneyTripRow> = emptyList(),
    ) = JourneyFactsInputs(
        flights = flights,
        flightDetails = mapOf("f1" to JourneyFlightDetail("Europe/Lisbon", "+00:00", "Europe/Paris", "+01:00", "A320")),
        airports = airports,
        codeHolders = mapOf("CDG" to "CDG", "PAR" to "CDG"),
        aircraft = mapOf("A320" to JourneyAircraft("A320", "Airbus", "JET", 11_000, false)),
        places = mapOf(
            "PARIS" to JourneyPlace("PARIS", GeoType.CITY, 48.85, 2.35, 35),
            "CDG" to JourneyPlace("CDG", GeoType.AIRPORT, 49.0, 2.5, 119),
        ),
        stops = stops, visits = visits,
        footprint = FootprintPolicy.evaluate(flights, stops, visits, nodes, 360),
        trips = trips,
    )

    private fun timed(id: String, from: String, to: String, dep: Long, arr: Long, date: LocalDate = d1, contextOnly: Boolean = false) =
        FlightSegmentFact(id, from, to, FlightPrecision.TIMED, date, date, dep, arr, contextOnly = contextOnly)

    @Test
    fun `diverted flag follows the flight detail`() {
        val flights = listOf(timed("f1", "LIS", "CDG", 0, 2 * hour))
        val diverted = inputs(flights).copy(flightDetails = mapOf("f1" to JourneyFlightDetail(diverted = true)))
        assertEquals(true, JourneyFactsAssembler.assemble(diverted).flights.single().diverted)
        assertEquals(false, JourneyFactsAssembler.assemble(inputs(flights)).flights.single().diverted)
    }

    @Test
    fun `flight carries actual endpoints, dated code, aircraft and landing class`() {
        val facts = JourneyFactsAssembler.assemble(inputs(listOf(timed("f1", "LIS", "CDG", 0, 2 * hour))))
        val f = facts.flights.single()
        assertEquals("LIS", f.departure.airport.airportId)
        assertEquals("LFPG", f.arrival.airport.ident)
        assertEquals("PAR", f.arrival.airport.iataOnDate)
        assertEquals("CDG", f.arrival.airport.currentCodeHolderId)
        assertEquals("Europe/Paris", f.arrival.zone)
        assertEquals("+01:00", f.arrival.utcOffset)
        assertEquals(2 * hour, f.arrival.utcMs)
        assertEquals("A320", f.aircraft?.icao)
        assertEquals(LandingClass.STAY, f.landing)
    }

    @Test
    fun `dated lineage span wins on its dates and the current code applies otherwise`() {
        val old = JourneyFactsAssembler.assemble(inputs(listOf(timed("f1", "LIS", "CDG", 0, hour, LocalDate(2019, 5, 5)))))
        assertEquals("OLD", old.flights.single().arrival.airport.iataOnDate)
        val noLineage = JourneyFactsAssembler.assemble(inputs(listOf(timed("f1", "CDG", "LIS", 0, hour))))
        assertEquals("LIS", noLineage.flights.single().arrival.airport.iataOnDate)
    }

    @Test
    fun `planned context flights are not facts`() {
        val facts = JourneyFactsAssembler.assemble(inputs(listOf(timed("p", "LIS", "CDG", 0, hour, contextOnly = true))))
        assertTrue(facts.flights.isEmpty())
        assertTrue(facts.presence.isEmpty())
    }

    @Test
    fun `date only flight keeps no clock, zone or offset and never fabricates them`() {
        val f = FlightSegmentFact("f2", "LIS", "CDG", FlightPrecision.DATE_ONLY, d1, d1)
        val facts = JourneyFactsAssembler.assemble(inputs(listOf(f)))
        val flight = facts.flights.single()
        assertEquals(FlightPrecision.DATE_ONLY, flight.precision)
        assertNull(flight.departure.utcMs)
        assertNull(flight.arrival.zone)
        assertNull(flight.aircraft)
        assertEquals(d1, flight.arrival.localDate)
    }

    @Test
    fun `only qualifying stay landings yield presence and transit does not`() {
        val stay = timed("f1", "LIS", "CDG", 0, 2 * hour)
        val onward = timed("f3", "CDG", "LIS", 3 * hour, 5 * hour) // 1 h stay at CDG: transit
        val facts = JourneyFactsAssembler.assemble(inputs(listOf(stay, onward)))
        val landing = facts.presence.filter { it.source == PresenceSource.LANDING }
        assertEquals(listOf("f3"), landing.map { it.sourceId }) // f3 lands at LIS and is the last leg: a stay in PT
        assertEquals(LandingClass.TRANSIT, facts.flights.first { it.segmentId == "f1" }.landing)
        assertEquals("PT", landing.single().countryId)
        assertEquals("LIS", landing.single().entityId)
    }

    @Test
    fun `stops visits and trips carry provenance, dates and coordinates`() {
        val stops = listOf(TripStopFact("s1", "PARIS", occurredOn = d2))
        val visits = listOf(DirectVisitFact("v1", "PARIS", occurredOn = null))
        val trips = listOf(JourneyTripRow("t1", d1, d2, "s1"), JourneyTripRow("t2", null, null, null))
        val facts = JourneyFactsAssembler.assemble(inputs(emptyList(), stops, visits, trips))
        val stop = facts.presence.first { it.source == PresenceSource.STOP }
        assertEquals("FR", stop.countryId)
        assertEquals(d2, stop.localDate)
        assertEquals(48.85, stop.latitude)
        assertEquals(35, stop.elevationMeters)
        assertNull(facts.presence.first { it.source == PresenceSource.VISIT }.localDate)
        assertEquals(d2, facts.presence.first().localDate) // dated rows first, undated last
        assertEquals(listOf("t1", "t2"), facts.roadTrips.map { it.id })
        assertEquals(listOf("FR"), facts.roadTrips.first().countryIds)
        assertEquals(listOf("s1"), facts.roadTrips.first().stopIds)
        assertTrue(facts.roadTrips.last().countryIds.isEmpty())
    }

    @Test
    fun `unresolved sources are skipped and an uncounted place yields no presence`() {
        val result = FootprintPolicy.evaluate(emptyList(), listOf(TripStopFact("s1", "GHOST")), emptyList(), nodes, 360)
        val facts = JourneyFactsAssembler.assemble(inputs(emptyList()).copy(footprint = result))
        assertTrue(facts.presence.isEmpty())
        val withStray = result.copy(
            countedCountries = setOf("FR"),
            territorialUnits = mapOf("FR" to listOf(Because(BecauseKind.PROPAGATED, "unknown", listOf("X", "FR"), d1))),
        )
        assertTrue(JourneyFactsAssembler.assemble(inputs(emptyList()).copy(footprint = withStray)).presence.isEmpty())
    }
}
