package io.tripventory.compose.wrapped

import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.domain.wrapped.WrappedPlace
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WrappedEditorialScoreTest {
    @Test
    fun onlyDistinctVisitsFullyWithinSelectedYearCount() {
        val places = listOf(
            WrappedPlace("a", "One", 2025, span = WrappedSpan.of("2025-01-01")),
            WrappedPlace("a", "One", 2025, span = WrappedSpan.of("2025-12-31")),
            WrappedPlace("b", "Two", 2025, span = WrappedSpan.year(2025)),
            WrappedPlace("c", "Cross-year", 2025, span = WrappedSpan.of("2025-12-31", "2026-01-01")),
            WrappedPlace("d", "Unknown interval", 2025),
            WrappedPlace("e", "Other year", 2026, span = WrappedSpan.of("2026-01-02")),
        )
        assertEquals(setOf("a", "b"), selectedEditorialVisitIds(places, 2025))
        assertEquals(setOf("e"), selectedEditorialVisitIds(places, 2026))
    }

    @Test
    fun editorialAverageIsReviewedOnlyAndRoundedOnce() {
        val scores = mapOf(
            "a" to score(940), "b" to score(945), "c" to score(1_000, SightScoreStatus.PILOT),
            "unvisited" to score(1_000),
        )
        assertEquals(WrappedEditorialScore(2, 4, 94), wrappedEditorialScore(setOf("a", "b", "c", "missing"), scores))
        assertNull(wrappedEditorialScore(setOf("c", "missing"), scores))
        assertEquals(WrappedEditorialScore(1, 1, 95), wrappedEditorialScore(setOf("b"), scores))
        assertEquals(WrappedEditorialScore(1, 1, 0), wrappedEditorialScore(setOf("zero"), mapOf("zero" to score(0))))
    }

    private fun score(value: Int, status: SightScoreStatus = SightScoreStatus.REVIEWED) =
        SightScore(value, value, value, value, value, "fact", "source", status)
}
