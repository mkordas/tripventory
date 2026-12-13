package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WrappedJourneyTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun span(a: String, b: String = a) = WrappedSpan(d(a), d(b))
    private fun flight(from: String, to: String, on: String) = WrappedFlight(
        on.take(4).toInt(), on.substring(5, 7).toInt(), from, to, distanceKm = 1000.0, span = span(on)
    )
    private val airports = listOf(WrappedAirport("LHR", "Heathrow", "London", "United Kingdom"), WrappedAirport("FAE", "Vágar", "Vágar", "Faroe Islands"))
    private val weekend = listOf(flight("LHR", "FAE", "2025-05-02"), flight("FAE", "LHR", "2025-05-04"), flight("LHR", "FAE", "2025-05-05"))
    private val input = WrappedInput(
        flights = weekend + flight("LHR", "FAE", "2025-06-20") + WrappedFlight(2025, 5, "LHR", "FAE"),
        airports = airports, countriesVisited = 12,
        sets = listOf(WrappedSetProgress("unesco", "t", 5, 10, RarityTier.RARE)),
        collectibles = listOf(WrappedCollectible("a", WrappedDomain.AIRPORT, RarityTier.LEGENDARY, name = "x"))
    )

    private fun journey(from: String, to: String, data: WrappedInput = input) =
        WrappedDeckBuilder.build(data, range = WrappedRange(d(from), d(to)))

    @Test fun threeFlightWeekendDeck() {
        val deck = journey("2025-05-01", "2025-05-05")
        val passport = deck.first()
        assertEquals(WrappedSlideKind.JOURNEY_PASSPORT, passport.kind)
        assertEquals(WrappedValue.DateRange(d("2025-05-01"), d("2025-05-05")), passport.lines.first().value)
        assertEquals(WrappedValue.Count(3), passport.lines.first { it.labelKey == "wrapped.line.flights" }.value)
        assertTrue(deck.none { it.kind == WrappedSlideKind.WORLD_SET_MILESTONE || it.kind == WrappedSlideKind.COLLECTOR_CARD || it.kind == WrappedSlideKind.LIFETIME_PASSPORT })
        assertNull(passport.lines.firstOrNull { it.labelKey == "wrapped.line.countries" }, "lifetime-only figure never invented for a range")
    }

    @Test fun flightWithoutRecordedIntervalIsNeverCounted() {
        // The input holds five flights, one of them without a span and one in June: only the three weekend flights fit May 1-5.
        val all = journey("2025-01-01", "2025-12-31").first().lines.first { it.labelKey == "wrapped.line.flights" }.value
        assertEquals(WrappedValue.Count(4), all)
    }

    @Test fun wholeIntervalMustLieInsideTheRange() {
        val overnight = flight("LHR", "FAE", "2025-05-04").copy(span = span("2025-05-04", "2025-05-05"))
        val data = input.copy(flights = listOf(overnight))
        assertTrue(journey("2025-05-04", "2025-05-05", data).isNotEmpty())
        assertTrue(journey("2025-05-04", "2025-05-04", data).isEmpty(), "arrival is outside the range")
    }

    @Test fun monthPrecisionVisitSplitByRangeIsExcluded() {
        val visit = WrappedPlace("p", "Tower", 2025, 5, span = WrappedSpan.month(2025, 5))
        val data = WrappedInput(places = listOf(visit))
        fun placeSlides(from: String, to: String) = journey(from, to, data).flatMap { it.lines }.any { it.labelKey.contains("place") || it.labelKey.contains("landmark") }
        assertFalse(placeSlides("2025-05-01", "2025-05-15"))
        assertEquals(WrappedSpan(d("2025-05-01"), d("2025-05-31")), visit.span)
        assertTrue(WrappedRange(d("2025-05-01"), d("2025-05-31")).contains(visit.span))
        assertFalse(WrappedRange(d("2025-05-01"), d("2025-05-30")).contains(visit.span))
        assertFalse(WrappedRange(d("2025-05-01"), d("2025-05-31")).contains(null))
    }

    @Test fun tripOnlyRangeStillGetsItsPeriodCard() {
        val data = WrappedInput(trips = listOf(WrappedTrip("Alps", "CAR", 2025, 5, 3, 400.0, span = span("2025-05-02", "2025-05-04"))))
        val deck = journey("2025-05-01", "2025-05-05", data)
        assertEquals(WrappedSlideKind.JOURNEY_PASSPORT, deck.first().kind)
    }

    @Test fun emptyRangeIsEmpty() = assertTrue(journey("2020-01-01", "2020-01-31").isEmpty())

    @Test fun rangeAcrossNewYearAndOneDay() {
        val data = input.copy(flights = listOf(flight("LHR", "FAE", "2024-12-31"), flight("FAE", "LHR", "2025-01-01")))
        val passport = journey("2024-12-30", "2025-01-02", data).first()
        assertEquals(WrappedValue.Count(2), passport.lines.first { it.labelKey == "wrapped.line.flights" }.value)
        val busiest = passport.lines.firstOrNull { it.labelKey == "wrapped.line.busiest_month" }
        assertEquals(2024, (busiest?.value as? WrappedValue.Month)?.year ?: 2024, "month carries its year across years")
        val oneDay = journey("2025-01-01", "2025-01-01", data).first()
        assertEquals(WrappedValue.Count(1), oneDay.lines.first { it.labelKey == "wrapped.line.flights" }.value)
    }

    @Test fun yearAndLifetimeDecksAreUnchanged() {
        assertEquals(WrappedDeckBuilder.build(input, 2025), WrappedDeckBuilder.build(input, 2025, WrappedRedaction(), null))
        assertEquals(WrappedDeckBuilder.build(input), WrappedDeckBuilder.build(input, null, WrappedRedaction(), null))
        assertEquals(WrappedSlideKind.LIFETIME_PASSPORT, WrappedDeckBuilder.build(input).first().kind)
    }

    @Test fun hideDatesDropsThePeriodLine() {
        val deck = WrappedDeckBuilder.build(input, redaction = WrappedRedaction(hideDates = true), range = WrappedRange(d("2025-05-01"), d("2025-05-05")))
        assertNull(deck.first().lines.firstOrNull { it.value is WrappedValue.DateRange })
    }

    @Test fun rangeParsing() {
        assertEquals(WrappedRange(d("2025-05-01"), d("2025-05-01")), WrappedRange.parse("2025-05-01", ""))
        assertNull(WrappedRange.parse("", ""))
        assertNull(WrappedRange.parse("2025-05-05", "2025-05-01"))
        assertNotNull(WrappedSpan.of("2025-05-01T10:00", "2025-05-02T08:00"))
        assertNull(WrappedSpan.of("2025-05-03", "2025-05-02"))
        assertNull(WrappedSpan.of(null))
    }
}
