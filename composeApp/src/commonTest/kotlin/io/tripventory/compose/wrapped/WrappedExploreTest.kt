package io.tripventory.compose.wrapped

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.explore.ExploreFreshness
import io.tripventory.compose.explore.ExploreStoreSnapshot
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.wrapped.WrappedExplore
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.domain.wrapped.WrappedRedaction
import io.tripventory.shared.domain.wrapped.WrappedSlideKind
import io.tripventory.shared.domain.wrapped.WrappedValue
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreStats
import io.tripventory.shared.explore.PlaceEvidence
import io.tripventory.shared.explore.WantEpisode
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WrappedExploreTest {
    private val first = LocalDate(2024, 1, 1)
    private val last = LocalDate(2024, 12, 31)
    private val before = LocalDate(2023, 12, 31)
    private fun place(id: String, tier: RarityTier? = null) = ExplorePlace(
        id, "Test $id", null, null, "LANDMARK", null, tier, 1, emptyList(), emptyList(),
        "test-art-$id", 1, emptyList(), AutoVisitMode.OFF,
    )
    private fun visit(id: String, day: LocalDate) = PlaceEvidence("test-$id-$day", id, EvidencePrecision.EXACT_DAY, day, day)

    @Test
    fun inclusiveBoundsAndClosedDreamsReconcileWithLedger() {
        val places = listOf(place("A"), place("B", RarityTier.RARE), place("C", RarityTier.MYTHIC),
            place("D"), place("E"), place("A"))
        val state = ExploreState(
            evidencesByPlace = mapOf(
                "A" to listOf(visit("A", first), visit("A", last)),
                "B" to listOf(visit("B", before), visit("B", last)),
                "C" to listOf(PlaceEvidence("cross", "C", EvidencePrecision.DATE_RANGE, before, first)),
                "D" to listOf(PlaceEvidence("unknown", "D", EvidencePrecision.UNKNOWN)),
                "E" to listOf(visit("E", first).copy(active = false)),
            ),
            wantEpisodesByPlace = mapOf(
                "A" to listOf(WantEpisode("test-closed", "A", before, closedOn = last)),
                "B" to listOf(WantEpisode("test-open", "B", first)),
                "C" to listOf(WantEpisode("test-cross", "C", LocalDate(2023, 1, 1))),
            ),
        )
        val input = WrappedExplore(places, state)
        val slides = input.slides(2024)
        val summary = slides.first()
        val sheet = slides.last()
        assertEquals(WrappedSlideKind.EXPLORE, summary.kind)
        assertEquals(listOf(2L, 1L, 2L, 2L, 1L), summary.lines.mapNotNull { (it.value as? WrappedValue.Count)?.value })
        assertEquals(listOf("Test B", "Test A"), sheet.stamps.map { it.name })
        assertEquals(WrappedValue.Text("Test B"), summary.lines.single { it.labelKey == "explore.ledger_rarest" }.value)
        val period = ExploreStats.periodSummary(places, state, first, last)
        assertEquals(period.visitedPlaceIds.size, sheet.stamps.size)
        assertEquals(period.fulfilledDreams.size.toLong(), (summary.lines[2].value as WrappedValue.Count).value)
        assertEquals(summary.lines, input.slides(range = WrappedRange(first, last)).first().lines)
        assertEquals(listOf("Test A"), input.slides(range = WrappedRange(first, first)).last().stamps.map { it.name })
        val lifetime = input.slides()
        assertEquals(ExploreStats.snapshot(places, state).inkedCount, lifetime.last().stamps.size)
        assertEquals("Test C", lifetime.last().stamps.first().name)
        assertFalse(slides.toString().contains("test-closed"))
        assertFalse(slides.toString().contains("waitingDays"))
    }

    @Test
    fun noPartialMonthOrUndatedStampAndNoFabricatedRarity() {
        val leap = LocalDate(2024, 2, 29)
        val month = PlaceEvidence("month", "A", EvidencePrecision.MONTH, LocalDate(2024, 2, 1), leap)
        val input = WrappedExplore(listOf(place("A")), ExploreState(evidencesByPlace = mapOf("A" to listOf(month))))
        val partial = input.slides(range = WrappedRange(leap, leap)).single()
        assertEquals(WrappedValue.Count(0), partial.lines.first().value)
        assertEquals("wrapped.line.unplaced", partial.lines.last().labelKey)
        assertEquals(1, input.slides(2024).last().stamps.size)
        assertTrue(input.slides(2025).isEmpty())
        assertFalse(input.slides().first().lines.any { it.labelKey == "explore.ledger_rarest" })
    }

    @Test
    fun redactionPrecedesArtworkAndPaginationRetainsEveryPlace() {
        val places = (1..13).map { place(it.toString(), RarityTier.RARE) }
        val state = ExploreState(evidencesByPlace = places.associate { it.id to listOf(visit(it.id, first)) })
        val slides = WrappedExplore(places, state).slides(2024)
        assertEquals(listOf(6, 6, 1), slides.drop(1).map { it.stamps.size })
        assertEquals(places.map { it.name }.toSet(), slides.flatMap { it.stamps }.map { it.name }.toSet())
        val hidden = redactedEntries(slides, WrappedRedaction(hideDates = true))
        assertTrue(hidden.all { it.second.subject == null })
        assertEquals(13, hidden.sumOf { it.second.stamps.size })
        val figures = WrappedRedaction(numbersOnly = true)
        val safe = redactedEntries(slides, figures).single().second
        assertTrue(slides.all { figures.apply(it).stamps.isEmpty() })
        assertTrue(safe.lines.all { it.value is WrappedValue.Count })
        UiLanguages.supported.forEach { lang ->
            val strings = UiStrings(lang)
            val model = safe.toRenderModel(strings)
            assertNull(model.badge)
            assertFalse(model.toString().contains("Test "))
            assertEquals("13", model.heroValue)
            assertTrue(slides.last().toRenderModel(strings).stamps.single().mark.artKey != null)
        }
    }

    @Test
    fun placesWithoutArtworkNeverReachASheet() {
        val places = (1..8).map { place(it.toString()) }
        val state = ExploreState(evidencesByPlace = places.associate { it.id to listOf(visit(it.id, first)) })
        val slides = WrappedExplore(places, state) { it == "test-art-1" }.slides(2024)
        assertEquals(WrappedValue.Count(8), slides.first().lines.first().value)
        assertEquals(listOf("Test 1"), slides.drop(1).flatMap { it.stamps }.map { it.name })
        assertEquals(listOf(WrappedSlideKind.EXPLORE), WrappedExplore(places, state) { false }.slides(2024).map { it.kind })
    }

    @Test
    fun onlyMatchingCompleteHistoryCanReachTheCards() {
        val live = ExploreStoreSnapshot("test", serverRevision = "r1", catalogueEdition = "v1",
            historyLoaded = true, historyRevision = "r1", freshness = ExploreFreshness.FRESH)
        assertTrue(live.canWrap("test", "v1"))
        assertFalse(live.canWrap("other", "v1"))
        assertFalse(live.canWrap("test", "v2"))
        assertFalse(live.copy(historyLoaded = false).canWrap("test", "v1"))
        assertFalse(live.copy(historyRevision = "r0").canWrap("test", "v1"))
        assertFalse(live.copy(state = ExploreState(isPartial = true)).canWrap("test", "v1"))
        assertFalse(live.copy(freshness = ExploreFreshness.STALE_OFFLINE).canWrap("test", "v1"))
    }
}
