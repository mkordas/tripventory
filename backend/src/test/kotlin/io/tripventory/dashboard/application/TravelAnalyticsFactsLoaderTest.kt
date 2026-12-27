package io.tripventory.dashboard.application

import io.tripventory.countries.application.CountryFlightOverview
import io.tripventory.countries.application.FlightAirportRead
import io.tripventory.countries.application.FlightLanding
import io.tripventory.countries.application.OverviewFlightRead
import io.tripventory.footprint.application.FootprintProjection
import io.tripventory.footprint.application.visitFactDate
import io.tripventory.footprint.application.stopFactDate
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.footprint.Because
import io.tripventory.shared.domain.footprint.BecauseKind
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.TripStopFact
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.time.Instant
import java.util.UUID

class TravelAnalyticsFactsLoaderTest {
    private val date = LocalDate(2024, 3, 10)

    @Test
    fun `source precision is explicit and legacy sorting date never establishes a stop span`() {
        val visit = DirectVisitFact("v", "entity", occurredOn = date)
        assertNull(visitFactDate(visit).span)
        fun recorded(precision: String, from: String, to: String) = visit.copy(precision = precision,
            occurredOn = LocalDate.parse(from), endsOn = LocalDate.parse(to),
            recordedSpan = io.tripventory.visits.domain.recordedSpan(precision, java.time.LocalDate.parse(from), java.time.LocalDate.parse(to)))
        val month = recorded("MONTH", "2024-03-01", "2024-03-31")
        assertEquals(WrappedSpan.month(2024, 3), visitFactDate(month).span)
        assertFalse(visitFactDate(month).exactDays)
        assertEquals(WrappedSpan.year(2024), visitFactDate(recorded("YEAR", "2024-01-01", "2024-12-31")).span)
        assertTrue(visitFactDate(recorded("EXACT_DAY", "2024-03-10", "2024-03-10")).exactDays)
        assertNull(visitFactDate(visit.copy(precision = "DATE_RANGE")).span)
        val range = recorded("DATE_RANGE", "2024-03-10", "2024-03-12")
        assertFalse(visitFactDate(range.copy(dateSemantics = "WINDOW")).exactDays)
        assertTrue(visitFactDate(range.copy(dateSemantics = "DURATION")).exactDays)
        val stop = TripStopFact("s", "city", occurredOn = date)
        assertNull(stopFactDate(stop).span, "Legacy on_date may come from UTC timestamp")
        val trip = stop.copy(tripStartsOn = LocalDate(2024, 3, 1), tripEndsOn = LocalDate(2024, 3, 31))
        assertFalse(stopFactDate(trip).exactDays)
        assertEquals(WrappedSpan.month(2024, 3), stopFactDate(trip).span)
        assertEquals(WrappedSpan.day(date), stopFactDate(trip.copy(stopStartsOn = date)).span)
        assertFalse(stopFactDate(trip.copy(stopStartsOn = date)).exactDays)
        assertTrue(stopFactDate(trip.copy(stopStartsOn = date, stopEndsOn = date)).exactDays)
    }

    @Test
    fun `coarse diverted flight and propagated visit preserve actual identity and source date`() {
        val origin = FlightAirportRead(UUID.randomUUID(), "KRK", 50.08, 19.8)
        val destination = FlightAirportRead(UUID.randomUUID(), "LHR", 51.47, -0.46)
        val segment = UUID.randomUUID()
        val country = UUID.randomUUID()
        val excludedCountry = UUID.randomUUID()
        val row = OverviewFlightRead(
            departure = null, arrival = null, departureDate = java.time.LocalDate.of(2024, 1, 1),
            origin = origin, destination = destination, carrier = null, scheduledDepartureDate = java.time.LocalDate.of(2024, 1, 1),
            timePrecision = "YEAR", departureSpanStart = java.time.LocalDate.of(2024, 1, 1),
            departureSpanEnd = java.time.LocalDate.of(2024, 12, 31), flightId = segment, diverted = true,
        )
        val flight = analyticsFlight(row)
        assertEquals(destination.id.toString(), flight.destinationAirportId)
        assertEquals(WrappedSpan.year(2024), flight.departureSpan)
        assertNull(flight.airMinutes)
        assertTrue(flight.diverted)
        assertTrue(checkNotNull(flight.distanceKm) > 1000)
        val landing = FlightLanding(segment, "", "KRK", "LHR", country, "Country", null, "2024", null, true, "COUNT")
        val direct = DirectVisitFact("visit", "city", occurredOn = LocalDate(2024, 3, 1), precision = "MONTH",
            recordedSpan = WrappedSpan.month(2024, 3))
        val manual = DirectVisitFact("manual", excludedCountry.toString(), precision = "UNKNOWN")
        val source = Because(BecauseKind.PROPAGATED, "visit", listOf("city", country.toString()), LocalDate(2026, 12, 1),
            sourceKind = EvidenceSourceKind.DIRECT_VISIT)
        val mark = Because(BecauseKind.DIRECT_VISIT, "manual", listOf(excludedCountry.toString()))
        val result = FootprintResult(emptyMap(), emptyMap(), mapOf("city" to listOf(source, source)), mapOf(country.toString() to listOf(source, source),
            excludedCountry.toString() to listOf(mark)), emptySet(), emptyList())
        val projection = FootprintProjection(UserFootprintFacts(emptyList(), emptyList(), listOf(direct, manual), 1440), result)
        val events = analyticsEvidence(CountryFlightOverview(listOf(landing), listOf(row), emptySet()), listOf(flight), projection)
        assertEquals(2, events.count { it.kind == AnalyticsKind.AIRPORT })
        assertFalse(events.any { it.kind == AnalyticsKind.COUNTRY }, "Country credit is supplied by the shared CountryEvidenceReader")
        assertTrue(events.filter { it.kind == AnalyticsKind.AIRPORT }.all { it.span == WrappedSpan.year(2024) && !it.exactDays })
        val city = events.single { it.kind == AnalyticsKind.CITY }
        assertEquals(WrappedSpan.month(2024, 3), city.span, "Because.occurredOn is not the authoritative date")
        assertEquals(EvidenceSourceKind.DIRECT_VISIT, city.source.factKind)
        assertFalse(city.exactDays)
    }

    @Test
    fun `unknown actual destination and split clocks never create a route or duration`() {
        val origin = FlightAirportRead(UUID.randomUUID(),"KRK",50.08,19.8)
        val row = OverviewFlightRead(Instant.parse("2023-12-31T23:00:00Z"),Instant.parse("2024-01-01T07:00:00Z"),
            java.time.LocalDate.of(2023,12,31),origin,null,"LO",java.time.LocalDate.of(2023,12,31),
            flightId=UUID.randomUUID(),diverted=true,coherentDuration=false)
        val flight = analyticsFlight(row)
        assertNull(flight.destinationAirportId)
        assertNull(flight.distanceKm)
        assertNull(flight.airMinutes)
        val evidence = airportAnalyticsEvidence(CountryFlightOverview(emptyList(),listOf(row),emptySet()),listOf(flight))
        assertEquals(listOf(origin.id.toString()),evidence.map { it.entityId })
        assertEquals(480,analyticsFlight(row.copy(coherentDuration=true)).airMinutes)
    }

    @Test
    fun `timed flight uses distinct recorded origin and destination local days`() {
        val origin = FlightAirportRead(UUID.randomUUID(), "LHR", 51.47, -0.46)
        val destination = FlightAirportRead(UUID.randomUUID(), "JFK", 40.64, -73.78)
        val row = OverviewFlightRead(Instant.parse("2023-12-31T23:00:00Z"), Instant.parse("2024-01-01T07:00:00Z"),
            java.time.LocalDate.of(2023, 12, 31), origin, destination, "BA", java.time.LocalDate.of(2023, 12, 30),
            flightId = UUID.randomUUID(), arrivalDate = java.time.LocalDate.of(2024, 1, 1))
        val flight = analyticsFlight(row)
        val projection = FootprintProjection(UserFootprintFacts(emptyList(), emptyList(), emptyList(), 1440),
            FootprintResult(emptyMap(), emptyMap(), emptyMap(), emptyMap(), emptySet(), emptyList()))
        val evidence = analyticsEvidence(CountryFlightOverview(emptyList(), listOf(row), emptySet()), listOf(flight), projection)
        assertEquals(480, flight.airMinutes)
        assertEquals(WrappedSpan.day(LocalDate(2023, 12, 31)), flight.departureSpan)
        assertEquals(WrappedSpan.day(LocalDate(2024, 1, 1)), evidence.single { it.entityId == destination.id.toString() }.span)
        assertEquals(0, evidence.count { it.kind == AnalyticsKind.COUNTRY }, "Transit/takeoff cannot credit countries")
    }
}
