package io.tripventory.shared.marginalia

import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.domain.footprint.TripStopFact
import io.tripventory.shared.domain.journey.IataSpan
import io.tripventory.shared.domain.journey.JourneyAirportRecord
import io.tripventory.shared.domain.journey.JourneyFactsInputs
import io.tripventory.shared.domain.journey.JourneyPeriod
import io.tripventory.shared.domain.journey.JourneyTripRow
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarginaliaPeriodTest {
    private val last = LocalDate(2024, 12, 31)
    private val first = LocalDate(2025, 1, 1)
    private val year = WrappedRange(first, LocalDate(2025, 12, 31))
    private val nodes = listOf(
        GeoNode("country", GeoType.TERRITORIAL_UNIT, countsAsCountry = true),
        GeoNode("city", GeoType.CITY, territorialUnitIds = listOf("country")),
        GeoNode("A", GeoType.AIRPORT, territorialUnitIds = listOf("country")),
        GeoNode("B", GeoType.AIRPORT, territorialUnitIds = listOf("country")),
    ).associateBy { it.id }

    private fun input(
        flights: List<FlightSegmentFact> = emptyList(),
        visits: List<DirectVisitFact> = emptyList(),
        stops: List<TripStopFact> = emptyList(),
        trips: List<JourneyTripRow> = emptyList(),
    ) = JourneyFactsInputs(
        flights, emptyMap(), listOf("A", "B").associateWith { JourneyAirportRecord(it) },
        emptyMap(), emptyMap(), emptyMap(), stops, visits, FootprintPolicy.evaluate(flights, stops, visits, nodes), trips,
    )

    @Test fun wrappedEligibilityRejectsMissingBoundsEvenWhenTheKnownDayFits() {
        assertTrue(!year.contains(WrappedSpan.flight(first, null)))
        assertTrue(!year.contains(WrappedSpan.flight(null, first)))
        assertTrue(!year.contains(WrappedSpan.closed(first, null)))
        assertTrue(!year.contains(WrappedSpan.closed(null, first)))
        assertTrue(!year.contains(WrappedSpan.closed(year.end, first)))
        assertTrue(year.contains(WrappedSpan.flight(year.end, first)))
        assertTrue(year.contains(WrappedSpan.closed(first, year.end)))
    }

    @Test fun wholeFlightsUseBothEndpointDatesInEitherDirection() {
        val flight = FlightSegmentFact("out", "A", "B", FlightPrecision.DATE_ONLY, last, first)
        val data = input(listOf(
            flight, flight.copy(id = "back", departLocalDate = first, arriveLocalDate = last),
            flight.copy(id = "month", departLocalDate = first, arriveLocalDate = LocalDate(2025, 1, 31), precision = FlightPrecision.MONTH),
            flight.copy(id = "year", departLocalDate = first, arriveLocalDate = year.end, precision = FlightPrecision.YEAR),
        ))
        fun ids(range: WrappedRange?) = JourneyPeriod.select(data, range).facts.flights.map { it.segmentId }.toSet()
        assertEquals(setOf("month", "year"), ids(year))
        assertEquals(setOf("out", "back"), ids(WrappedRange(last, first)))
        assertTrue(ids(WrappedRange(first, first)).isEmpty())
        assertEquals(4, ids(null).size)
    }

    @Test fun coarseFlightsNeedOneUnambiguousCodeThroughoutTheRecordedWindow() {
        val mid = LocalDate(2025, 1, 15)
        val end = LocalDate(2025, 1, 31)
        val flight = FlightSegmentFact("f", "A", "B", FlightPrecision.MONTH, first, end)
        fun words(vararg lineage: IataSpan): List<String> {
            val data = input(listOf(flight)).copy(airports = mapOf(
                "A" to JourneyAirportRecord("A", currentIata = "ACT", lineage = listOf(IataSpan("ACT", null, null))),
                "B" to JourneyAirportRecord("B", currentIata = "CAT", lineage = lineage.toList()),
            ))
            val facts = JourneyPeriod.select(data, year).facts
            return MarginaliaEngine.facts(facts, MarginaliaCatalogueValues(year.end))
                .map { it.id }.filter { it == "AIRPORT_WORDSMITH" || it == "ALPHABET_TWINS" }
        }
        assertTrue(words().isEmpty())
        assertTrue(words(IataSpan("OLD", null, LocalDate(2025, 1, 14)), IataSpan("CAT", mid, null)).isEmpty())
        assertTrue(words(IataSpan("CAT", first, end), IataSpan("OLD", mid, end)).isEmpty())
        assertEquals(setOf("AIRPORT_WORDSMITH", "ALPHABET_TWINS"), words(IataSpan("CAT", first, end)).toSet())
    }

    @Test fun onwardOutsideRangeStillClassifiesActualLanding() {
        val data = input(listOf(
            FlightSegmentFact("in", "A", "B", FlightPrecision.TIMED, last, last, 0, 3_600_000),
            FlightSegmentFact("next", "B", "A", FlightPrecision.TIMED, first, first, 7_200_000, 10_800_000, contextOnly = true),
        ))
        val facts = JourneyPeriod.select(data, WrappedRange(last, last)).facts
        assertEquals(LandingClass.TRANSIT, facts.flights.single().landing)
        assertTrue(facts.presence.isEmpty())
        val result = MarginaliaEngine.facts(facts, MarginaliaCatalogueValues(first, airportCountryIds = mapOf("B" to "country")))
        assertEquals(listOf(MarginEvidence(EvidenceKind.COUNTRY, "country")), result.single { it.id == "CHANGED_PLANES_ONLY" }.evidence)
    }

    @Test fun occurrenceDatesCannotAdmitPartialVisitsOrStopsOfPartialTrips() {
        val data = input(
            visits = listOf(
                DirectVisitFact("month", "city", occurredOn = first, recordedSpan = WrappedSpan.month(2025, 1)),
                DirectVisitFact("unknown", "city"),
                DirectVisitFact("ambiguous", "city", occurredOn = first),
                DirectVisitFact("day", "city", occurredOn = first, recordedSpan = WrappedSpan.day(first)),
            ),
            stops = listOf(TripStopFact("stop", "city", occurredOn = first), TripStopFact("live", "city", occurredOn = first)),
            trips = listOf(JourneyTripRow("trip", last, first, "stop", WrappedSpan(last, first)), JourneyTripRow("utc", first, first, "live")),
        )
        fun sources(range: WrappedRange?) = JourneyPeriod.select(data, range).facts.presence.map { it.sourceId }.toSet()
        assertEquals(setOf("day"), sources(WrappedRange(first, first)))
        assertEquals(setOf("day", "month"), sources(year))
        assertEquals(setOf("day", "stop"), sources(WrappedRange(last, first)))
        assertEquals(6, sources(null).size)
    }
}
