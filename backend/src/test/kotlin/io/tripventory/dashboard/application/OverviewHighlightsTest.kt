package io.tripventory.dashboard.application

import io.tripventory.countries.application.FlightAirportRead
import io.tripventory.shared.domain.StatisticsCoverageState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OverviewHighlightsTest {
    private val utc = ZoneOffset.UTC
    private fun flight(
        departure: String, from: String, to: String, km: Double, carrier: String? = "LO",
        scheduledDay: LocalDate = Instant.parse(departure).atZone(utc).toLocalDate(),
    ) = FlownFlight(
        Instant.parse(departure), Instant.parse(departure).plusSeconds(3600),
        Instant.parse(departure).atZone(utc).toLocalDate(),
        FlightAirportRead(UUID.randomUUID(), from, null, null),
        FlightAirportRead(UUID.randomUUID(), to, null, null),
        km, carrier, scheduledDay,
    )

    private val flights = listOf(
        flight("2024-01-10T08:00:00Z", "WAW", "LHR", 1450.0),
        flight("2024-01-20T08:00:00Z", "LHR", "WAW", 1450.0),
        flight("2025-01-05T08:00:00Z", "WAW", "SIN", 9000.0, "SQ"),
        flight("2025-03-05T08:00:00Z", "WAW", "GDN", 280.0)
    )

    private fun summarize(flights: List<FlownFlight>, zone: ZoneId = utc) = OverviewHighlights.summarize(flights.asSequence(), zone)

    @Test
    fun bothModesUseRecordedEffectiveOriginDayEvenWhenDelayMovesDepartureToNextYear() {
        val delayed = flight("2025-01-01T04:30:00Z", "KRK", "FRA", 800.0, scheduledDay = LocalDate.of(2024, 12, 31))
        for (studio in listOf(false, true)) {
            val oldYear = OverviewHighlights.summarize(sequenceOf(delayed), utc, inPeriod = { it == 2024 }, useScheduledLocalDate = studio)
            assertEquals(0, oldYear.flights)
            val actualYear = OverviewHighlights.summarize(sequenceOf(delayed), utc, inPeriod = { it == 2025 }, useScheduledLocalDate = studio)
            assertEquals(1, actualYear.flights)
            assertEquals(1, actualYear.monthly[0].flights)
            assertEquals(60L, actualYear.minutesInAir)
            assertEquals("2025-01-01", actualYear.longestFlight?.date)
        }
    }

    @Test
    fun monthlyAlwaysHasTwelveMonthsAndSumsTheSameMonthOfEveryYear() {
        val months = summarize(flights).monthly
        assertEquals((1..12).toList(), months.map { it.month })
        assertEquals(3, months[0].flights)
        assertEquals(1450.0 * 2 + 9000.0, months[0].distanceKm)
        assertEquals(1, months[2].flights)
        assertEquals(0, months[5].flights)
    }

    @Test
    fun monthUsesRecordedOriginDateRegardlessOfCallerTimeZone() {
        val late = flight("2025-01-31T23:30:00Z", "WAW", "LHR", 1450.0).copy(departureDate = LocalDate.of(2025, 2, 1))
        for (zone in listOf(utc, ZoneId.of("Pacific/Pago_Pago"), ZoneId.of("Pacific/Kiritimati"))) {
            val summary = summarize(listOf(late), zone)
            assertEquals(0, summary.monthly[0].flights)
            assertEquals(1, summary.monthly[1].flights)
            assertEquals("2025-02-01", summary.longestFlight?.date)
        }
    }

    @Test
    fun equalDistanceHighlightsPreferTheEarliestTimedDepartureRegardlessOfInputOrder() {
        val early = flight("2025-01-01T04:30:00Z", "KRK", "FRA", 800.0)
        val late = flight("2025-01-01T05:30:00Z", "WAW", "FRA", 800.0)
        val dateOnly = early.copy(origin = late.origin, departure = null, arrival = null, timePrecision = "DATE_ONLY")
        for (order in listOf(listOf(late, dateOnly, early), listOf(early, dateOnly, late))) {
            val summary = summarize(order)
            assertEquals("KRK", summary.longestFlight?.originIata)
            assertEquals("KRK", summary.shortestFlight?.originIata)
        }
    }

    @Test
    fun tiedHighlightsUseTheSelectedCalendarBeforeComparingInstants() {
        val earlyInstant = flight("2025-01-01T22:30:00Z", "KRK", "FRA", 800.0, scheduledDay = LocalDate.of(2025, 1, 2))
        val earlyScheduled = flight("2025-01-01T23:30:00Z", "WAW", "FRA", 800.0, scheduledDay = LocalDate.of(2025, 1, 1))
        val warsaw = ZoneId.of("Europe/Warsaw")

        for (order in listOf(listOf(earlyScheduled, earlyInstant), listOf(earlyInstant, earlyScheduled))) {
            for (studio in listOf(false, true)) {
                val summary = OverviewHighlights.summarize(order.asSequence(), warsaw, useScheduledLocalDate = studio)
                for (highlight in listOf(summary.longestFlight, summary.shortestFlight)) {
                    assertEquals("KRK", highlight?.originIata)
                    assertEquals("2025-01-01", highlight?.date)
                }
            }
        }
    }

    @Test
    fun coarseFlightsContributeTotalsButUnknownMonthAndTimesAreNotInvented() {
        val template = flights.first()
        val year = template.copy(timePrecision = "YEAR", departure = null, arrival = null, departureDate = LocalDate.of(2024, 1, 1))
        val month = template.copy(timePrecision = "MONTH", departure = null, arrival = null, departureDate = LocalDate.of(2024, 3, 1))
        val summary = summarize(listOf(year, month))
        assertEquals(2, summary.flights)
        assertEquals(1, summary.yearOnlyFlights)
        assertEquals(1, summary.monthOnlyFlights)
        assertEquals(0, summary.monthly[0].flights)
        assertEquals(1, summary.monthly[2].flights)
        assertEquals(0L, summary.minutesInAir)
        assertEquals(2, summary.timeInAirCoverage.missingInputs)
    }

    @Test
    fun longestAndShortestIgnoreFlightsWithoutADistance() {
        val unknown = flight("2025-04-01T08:00:00Z", "AAA", "BBB", 0.0)
        val all = summarize(flights + unknown)
        assertEquals("WAW", all.longestFlight?.originIata)
        assertEquals("SIN", all.longestFlight?.destinationIata)
        assertEquals("2025-01-05", all.longestFlight?.date)
        assertEquals("GDN", all.shortestFlight?.destinationIata)
        assertNull(summarize(listOf(unknown)).longestFlight)
    }

    @Test
    fun canonicalEndpointIdentityDoesNotDependOnOptionalAirportMetadata() {
        val row = flights.first().copy(origin = null, destination = null, km = null)
        val summary = summarize(listOf(row))
        assertEquals(2, summary.airports)
        assertNull(summary.topAirport)
        assertEquals(StatisticsCoverageState.UNKNOWN, summary.distanceCoverage.state)
    }

    @Test
    fun missingDistanceAndTimesStayCoverageInsteadOfZero() {
        val incomplete = FlownFlight(
            departure = null,
            arrival = null,
            departureDate = LocalDate.of(2025, 5, 1),
            origin = null,
            destination = null,
            km = null,
            carrier = null,
            scheduledDepartureDate = LocalDate.of(2025, 5, 1)
        )
        val known = flight("2025-05-02T08:00:00Z", "WAW", "LHR", 1450.0)
        val summary = summarize(listOf(known, incomplete))

        assertEquals(1450.0, summary.distanceKm)
        assertEquals(StatisticsCoverageState.PARTIAL, summary.distanceCoverage.state)
        assertEquals(1, summary.distanceCoverage.missingInputs)
        assertEquals(60L, summary.minutesInAir)
        assertEquals(StatisticsCoverageState.PARTIAL, summary.timeInAirCoverage.state)
        assertEquals(1, summary.timeInAirCoverage.missingInputs)
    }

    @Test
    fun onlyMissingInputsAreUnknownAndNeverAZeroValue() {
        val incomplete = FlownFlight(
            departure = null,
            arrival = null,
            departureDate = LocalDate.of(2025, 5, 1),
            origin = null,
            destination = null,
            km = null,
            carrier = null,
            scheduledDepartureDate = LocalDate.of(2025, 5, 1)
        )
        val summary = summarize(listOf(incomplete))

        assertEquals(0.0, summary.distanceKm)
        assertEquals(StatisticsCoverageState.UNKNOWN, summary.distanceCoverage.state)
        assertEquals(0L, summary.minutesInAir)
        assertEquals(StatisticsCoverageState.UNKNOWN, summary.timeInAirCoverage.state)
    }

    @Test
    fun favouritesCountEitherEndAndBreakTiesAlphabetically() {
        val summary = summarize(flights)
        assertEquals(OverviewTop("WAW", 4), summary.topAirport)
        assertEquals(OverviewTop("LHR–WAW", 2), summary.topRoute)
        assertEquals(OverviewTop("LO", 3), summary.topAirline)
        val tie = listOf(flight("2025-01-01T00:00:00Z", "BBB", "AAA", 10.0), flight("2025-01-02T00:00:00Z", "CCC", "AAA", 10.0, null))
        val tied = summarize(tie)
        assertEquals("AAA", tied.topAirport?.label)
        assertEquals("AAA–BBB", tied.topRoute?.label)
    }

    @Test
    fun noFlightsGivesNoHighlights() {
        val empty = summarize(emptyList())
        assertEquals(12, empty.monthly.size)
        assertNull(empty.topAirport)
        assertNull(empty.topAirline)
        assertEquals(StatisticsCoverageState.COMPLETE, empty.distanceCoverage.state)
        assertEquals(StatisticsCoverageState.COMPLETE, empty.timeInAirCoverage.state)
    }
}
