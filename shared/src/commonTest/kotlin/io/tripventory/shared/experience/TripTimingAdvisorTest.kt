package io.tripventory.shared.experience

import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.api.MonthRangeDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TripTimingAdvisorTest {

    private fun summary(best: String = "", avoid: String = ""): ExperienceSummaryDto = ExperienceSummaryDto(
        bestMonthsMask = MonthWindow.toBitmask(MonthWindow.parseRanges(best)),
        avoidMonthsMask = MonthWindow.toBitmask(MonthWindow.parseRanges(avoid)),
    )

    @Test
    fun allPlacesWithoutExperienceSummariesReturnNoTimingData() {
        val places = listOf(
            TripTimingPlace("p1", "Unknown One", null),
            TripTimingPlace("p2", "Empty Masks", ExperienceSummaryDto()),
        )

        val advice = TripTimingAdvisor.assess(places, selectedMonth = 5)

        assertFalse(advice.hasAnyTimingData)
        assertEquals(0, advice.knownTimingPlaceCount)
        assertEquals(2, advice.unknownCount)
        assertTrue(advice.bestOverlappingMonths.isEmpty())
        assertTrue(advice.bestOverlappingRanges.isEmpty())
        assertTrue(advice.peakPlaces.isEmpty())
        assertTrue(advice.avoidPlaces.isEmpty())
        assertTrue(advice.mixedCautionPlaces.isEmpty())
        assertTrue(advice.assessments.all { it.verdict == SeasonTimingVerdict.UNKNOWN })
    }

    @Test
    fun assessesPeakAvoidMixedNeutralAndUnknownAcrossCollection() {
        val places = listOf(
            TripTimingPlace("peak", "Colosseum", summary(best = "4-5,9-10", avoid = "7-8")),
            TripTimingPlace("avoid", "Death Valley", summary(best = "11-3", avoid = "5-9")),
            TripTimingPlace("mixed", "Kyoto", summary(best = "3-4,11", avoid = "6-8")),
            TripTimingPlace("neutral", "Reykjavik", summary(best = "6-8", avoid = "12-2")),
            TripTimingPlace("unknown", "Mystery Site", null),
        )

        // May (5): Colosseum = PEAK, Death Valley = AVOID, Kyoto = NEUTRAL, Reykjavik = NEUTRAL, Mystery = UNKNOWN
        val mayAdvice = TripTimingAdvisor.assess(places, selectedMonth = 5)
        assertTrue(mayAdvice.hasAnyTimingData)
        assertEquals(4, mayAdvice.knownTimingPlaceCount)
        assertEquals(1, mayAdvice.unknownCount)
        assertEquals(listOf("Colosseum"), mayAdvice.peakPlaces.map { it.name })
        assertEquals(listOf("Death Valley"), mayAdvice.avoidPlaces.map { it.name })
        assertTrue(mayAdvice.mixedCautionPlaces.isEmpty())
        assertEquals(listOf("Kyoto", "Reykjavik"), mayAdvice.neutralPlaces.map { it.name })
        assertEquals(SeasonTimingVerdict.UNKNOWN, mayAdvice.assessments.last().verdict)

        // April and June: Kyoto hits both windows; Colosseum and Reykjavik each hit a peak month.
        val springEarlySummer = TripTimingAdvisor.assess(places, setOf(4, 6))
        assertEquals(listOf("Kyoto"), springEarlySummer.mixedCautionPlaces.map { it.name })
        assertEquals(listOf("Colosseum", "Reykjavik"), springEarlySummer.peakPlaces.map { it.name })
        assertEquals(listOf("Death Valley"), springEarlySummer.avoidPlaces.map { it.name })
    }

    @Test
    fun computesBestOverlappingMonthsAndWrapAroundRanges() {
        val places = listOf(
            TripTimingPlace("a", "Place A", summary(best = "11-2", avoid = "6-8")),
            TripTimingPlace("b", "Place B", summary(best = "12-3", avoid = "7-9")),
            TripTimingPlace("c", "Place C", summary(best = "12-1", avoid = "5-8")),
        )

        val advice = TripTimingAdvisor.assess(places)
        assertTrue(advice.hasAnyTimingData)
        assertEquals(listOf(1, 12), advice.bestOverlappingMonths)
        assertEquals(listOf(MonthRangeDto(12, 1)), advice.bestOverlappingRanges)
        assertEquals(0, advice.unknownCount)
        assertTrue(advice.peakPlaces.isEmpty())
        assertTrue(advice.avoidPlaces.isEmpty())
    }

    @Test
    fun prefersConflictFreeOverlappingMonthsOverMonthsWithAvoidWarnings() {
        val places = listOf(
            TripTimingPlace("a", "Place A", summary(best = "4-5", avoid = "")),
            TripTimingPlace("b", "Place B", summary(best = "4-5", avoid = "")),
            TripTimingPlace("c", "Place C", summary(best = "5-6", avoid = "4")),
        )

        val advice = TripTimingAdvisor.assess(places)
        // Month 4 has peak=2, avoid=1; Month 5 has peak=3, avoid=0 -> Month 5 wins.
        assertEquals(listOf(5), advice.bestOverlappingMonths)
        assertEquals(listOf(MonthRangeDto(5, 5)), advice.bestOverlappingRanges)
        assertFalse(advice.bestOverlapHasAvoidWarnings)
    }

    @Test
    fun marksBestCompromiseWhenEveryPeakMonthHasAnAvoidWarning() {
        val places = listOf(
            TripTimingPlace("a", "Place A", summary(best = "4", avoid = "7")),
            TripTimingPlace("b", "Place B", summary(best = "7", avoid = "4")),
        )
        val all = TripTimingAdvisor.assess(places)
        assertEquals(listOf(4, 7), all.bestOverlappingMonths)
        assertTrue(all.bestOverlapHasAvoidWarnings)
        assertTrue(all.avoidPlaces.isEmpty()) // no specific month selected
        assertEquals(listOf("Place B"), TripTimingAdvisor.assess(places, 4).avoidPlaces.map { it.name })
    }

    @Test
    fun evaluatesWrapAroundDateSpansDecToJanAccurately() {
        val places = listOf(
            TripTimingPlace("dec_peak", "Winter Peak", summary(best = "12", avoid = "7-8")),
            TripTimingPlace("jan_avoid", "Jan Closure", summary(best = "5-9", avoid = "1")),
            TripTimingPlace("dec_jan_mixed", "Mixed Winter", summary(best = "12", avoid = "1")),
            TripTimingPlace("unknown", "Undocumented", null),
        )

        val decJan = TripTimingAdvisor.assessDateSpan(
            places = places,
            startsOn = "2026-12-20",
            endsOn = "2027-01-05",
        )

        assertEquals(setOf(12, 1), decJan.evaluatedMonths)
        assertEquals(listOf("Winter Peak"), decJan.peakPlaces.map { it.name })
        assertEquals(listOf("Jan Closure"), decJan.avoidPlaces.map { it.name })
        assertEquals(listOf("Mixed Winter"), decJan.mixedCautionPlaces.map { it.name })
        assertEquals(1, decJan.unknownCount)
    }

    @Test
    fun parsesDateSpansAndMonthRangesSafely() {
        assertEquals(setOf(12, 1), TripTimingAdvisor.monthsInDateSpan("2026-12-20", "2027-01-05"))
        assertEquals(setOf(11, 12, 1, 2), TripTimingAdvisor.monthsInDateSpan("2026-11-28T10:00:00Z", "2027-02-02T18:00:00Z"))
        assertEquals(setOf(7), TripTimingAdvisor.monthsInDateSpan("2026-07-10", null))
        assertEquals(setOf(8), TripTimingAdvisor.monthsInDateSpan(null, "2026-08-15"))
        assertEquals(emptySet(), TripTimingAdvisor.monthsInDateSpan(null, null))
        assertEquals(emptySet(), TripTimingAdvisor.monthsInDateSpan("2027-01-10", "2026-12-20"))
        assertEquals((1..12).toSet(), TripTimingAdvisor.monthsInDateSpan("2026-01-01", "2027-03-01"))
        assertEquals(setOf(12, 1), TripTimingAdvisor.monthsInMonthRange(12, 1))
        assertFailsWith<IllegalArgumentException> { TripTimingAdvisor.assess(emptyList(), selectedMonth = 13) }
        assertFailsWith<IllegalArgumentException> { TripTimingAdvisor.monthsInMonthRange(0, 2) }
    }

    @Test
    fun deduplicatesRepeatedPlacesInRoundTripRoutes() {
        val places = listOf(
            TripTimingPlace("a", "Colosseum", summary(best = "4-5", avoid = "7-8")),
            TripTimingPlace("b", "Eiffel Tower", summary(best = "4-5", avoid = "")),
            TripTimingPlace("a", "Colosseum", summary(best = "4-5", avoid = "7-8")),
            TripTimingPlace("u", "Unknown Stop", null),
            TripTimingPlace("u", "Unknown Stop", null),
        )

        val july = TripTimingAdvisor.assess(places, selectedMonth = 7)
        assertEquals(2, july.knownTimingPlaceCount)
        assertEquals(1, july.unknownCount)
        assertEquals(3, july.assessments.size)
        assertEquals(listOf("Colosseum"), july.avoidPlaces.map { it.name })
    }

    @Test
    fun avoidOnlyPlacesInAnyMonthReturnEmptyBestOverlap() {
        val places = listOf(
            TripTimingPlace("a", "Monsoon Site", summary(best = "", avoid = "6-9")),
        )

        val anyMonth = TripTimingAdvisor.assess(places, selectedMonth = null)
        assertTrue(anyMonth.hasAnyTimingData)
        assertTrue(anyMonth.bestOverlappingMonths.isEmpty())
        assertTrue(anyMonth.bestOverlappingRanges.isEmpty())
        assertTrue(anyMonth.avoidPlaces.isEmpty())
        assertTrue(anyMonth.mixedCautionPlaces.isEmpty())
        assertTrue(anyMonth.peakPlaces.isEmpty())
        assertEquals(0, anyMonth.unknownCount)

        val july = TripTimingAdvisor.assess(places, selectedMonth = 7)
        assertEquals(listOf("Monsoon Site"), july.avoidPlaces.map { it.name })
    }
}
