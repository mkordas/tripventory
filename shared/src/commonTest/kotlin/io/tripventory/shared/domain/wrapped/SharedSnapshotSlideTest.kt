package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PublicRedactedSnapshotDto
import io.tripventory.shared.api.TrophySnapshotSummaryDto
import io.tripventory.shared.api.WrappedSnapshotSummaryDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedSnapshotSlideTest {
    private val wrapped = WrappedSnapshotSummaryDto(year = 2025, visitedCountries = 12, totalCountries = 195, worldPercent = 6.2, flights = 30, distanceKm = 45000, airports = 20, hoursInAir = 70, airlines = 8, totalTp = 410)

    @Test
    fun `wrapped snapshot becomes a year card of figures only`() {
        val slide = PublicRedactedSnapshotDto(PrivacyScopeDto.WRAPPED_SUMMARY, "t", 2025, "2025-12-01", wrappedSummary = wrapped).toSharedSlide()!!
        assertEquals(WrappedSlideKind.YEAR_PASSPORT, slide.kind)
        assertEquals(WrappedValue.Progress(12, 195), slide.lines.first().value)
        assertTrue(slide.lines.all { it.kind == WrappedLineKind.FIGURE })
        assertTrue(slide.ranking.isEmpty() && slide.subject == null)
    }

    @Test
    fun `lifetime wrapped without a year and missing total points`() {
        val slide = PublicRedactedSnapshotDto(PrivacyScopeDto.WRAPPED_SUMMARY, "t", null, "2025-12-01", wrappedSummary = wrapped.copy(year = null, totalTp = null)).toSharedSlide()!!
        assertEquals(WrappedSlideKind.LIFETIME_PASSPORT, slide.kind)
        assertTrue(slide.lines.none { it.labelKey == "wrapped.line.explorer_points" || it.labelKey == "wrapped.line.year" })
    }

    @Test
    fun `trophy snapshot becomes a trophy cabinet card`() {
        val t = TrophySnapshotSummaryDto(totalTp = 90, entityTp = 60, trophyBonusTp = 30, unlockedTrophyCount = 7, families = emptyList())
        val slide = PublicRedactedSnapshotDto(PrivacyScopeDto.TROPHY_CABINET, "t", null, "2025-12-01", trophySummary = t).toSharedSlide()!!
        assertEquals(WrappedSlideKind.TROPHY_CABINET, slide.kind)
        assertEquals(WrappedValue.Count(90), slide.lines.first().value)
    }

    @Test
    fun `payload without figures for its scope or a private scope is unavailable`() {
        assertNull(PublicRedactedSnapshotDto(PrivacyScopeDto.WRAPPED_SUMMARY, "t", null, "d").toSharedSlide())
        assertNull(PublicRedactedSnapshotDto(PrivacyScopeDto.FLIGHTS_AND_ROUTES, "t", null, "d", wrappedSummary = wrapped).toSharedSlide())
    }
}
