package io.tripventory.shared.domain.story

import io.tripventory.shared.domain.analytics.AnalyticsDatePrecision
import io.tripventory.shared.domain.analytics.AnalyticsEntityItem
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsFacts
import io.tripventory.shared.domain.analytics.AnalyticsFlight
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.domain.analytics.AnalyticsSource
import io.tripventory.shared.domain.analytics.AnalyticsStatus
import io.tripventory.shared.domain.analytics.TravelAnalytics
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TravelAnalyticsStoryTest {

    @Test
    fun `two-year window is never assigned to a single wrapped year`() {
        val age18Window = WrappedSpan(LocalDate(2002, 1, 1), LocalDate(2003, 12, 31))
        val facts = AnalyticsFacts(
            evidence = listOf(
                AnalyticsEvidence(
                    entityId = "italy",
                    kind = AnalyticsKind.COUNTRY,
                    span = age18Window,
                    exactDays = false,
                    source = AnalyticsSource(AnalyticsKind.SIGHT, "visit-1")
                )
            )
        )
        val y2002 = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2002), today = LocalDate(2026, 12, 22))
        val italy2002 = y2002.kinds.single { it.kind == AnalyticsKind.COUNTRY }
        assertEquals(0, italy2002.inPeriod)
        assertEquals(1, italy2002.possible)

        val y2003 = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2003), today = LocalDate(2026, 12, 22))
        val italy2003 = y2003.kinds.single { it.kind == AnalyticsKind.COUNTRY }
        assertEquals(0, italy2003.inPeriod)
        assertEquals(1, italy2003.possible)

        val lifetimeItems = TravelAnalytics.items(facts, AnalyticsPeriod.Lifetime, AnalyticsKind.COUNTRY, AnalyticsStatus.ALL)
        val item = lifetimeItems.single() as AnalyticsEntityItem
        assertTrue(item.staysAtLeast, "Window/coarse evidence must be labeled 'at least', never an exact stay count")
    }

    @Test
    fun `month and year precision flights count honestly without inventing times`() {
        val facts = AnalyticsFacts(
            flights = listOf(
                AnalyticsFlight(
                    segmentId = "f-month",
                    departureSpan = WrappedSpan(LocalDate(2015, 7, 1), LocalDate(2015, 7, 31)),
                    datePrecision = AnalyticsDatePrecision.MONTH,
                    originAirportId = "waw",
                    destinationAirportId = "fco",
                    distanceKm = 1315.0,
                    airMinutes = null,
                    flightNumber = null
                ),
                AnalyticsFlight(
                    segmentId = "f-year",
                    departureSpan = WrappedSpan(LocalDate(2015, 1, 1), LocalDate(2015, 12, 31)),
                    datePrecision = AnalyticsDatePrecision.YEAR,
                    originAirportId = "fco",
                    destinationAirportId = "waw",
                    distanceKm = 1315.0,
                    airMinutes = null,
                    flightNumber = null
                )
            )
        )
        val summary = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(2015), today = LocalDate(2026, 12, 22))
        assertEquals(2, summary.flights.count)
        assertEquals(1, summary.flights.monthOnly)
        assertEquals(1, summary.flights.yearOnly)
        assertEquals(2630L, summary.flights.distanceKm)
        assertEquals(0L, summary.flights.minutesInAir)
        assertEquals(2, summary.flights.minutesCoverage.missingCount)
    }
}
