package io.tripventory.shared.mappamundi

import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import kotlinx.datetime.LocalDate
import kotlin.test.*

class MappaMundiMeasuresTest {
    @Test
    fun routeIsAnOverviewDetail() {
        assertEquals("#/mappa-mundi", AppRoutes.toHash(AppRoute.MappaMundi))
        assertEquals(AppRoute.MappaMundi, AppRoutes.parse("#/mappa-mundi"))
        assertEquals(AppRoute.Overview, AppRoutes.parse("#/mappa-mundi/extra"))
    }

    @Test
    fun visitsKeepDistinctSourcesButDaysUnionOverlapsAndExcludeUnknownLengths() {
        val episodes = listOf(
            MappaEpisode(2024, LocalDate(2024, 2, 28), LocalDate(2024, 3, 1)),
            MappaEpisode(2024, LocalDate(2024, 2, 29), LocalDate(2024, 3, 2)),
            MappaEpisode(2024, LocalDate(2024, 3, 8), LocalDate(2024, 3, 8)),
            MappaEpisode(2004, null, null),
            MappaEpisode(null, null, null),
        )
        val totals = mappaTotals(episodes.reversed(), 2, "EU")
        assertEquals(MappaMundiTotals(5, 4, 3, 5, 2, 2004, "EU"), totals)
        assertEquals(listOf(4, 5, 2), MappaMeasure.entries.map { it.value(totals) })
        assertFalse(offersDays(listOf(totals)))
        assertFalse(offersDays(emptyList()))
        assertFalse(offersDays(listOf(totals.copy(episodes = 100, knownLengths = 69))))
        assertTrue(offersDays(listOf(totals, totals.copy(knownLengths = 4))))
    }

    @Test
    fun twoCountryGoldenIsIndependentOfInputOrder() {
        val a = MappaMundiCountry("AA", 0.4, 0.5, 1)
        val b = MappaMundiCountry("BB", 1.5, 0.5, 3)
        val circles = mappaMundiLayout(listOf(b, a))
        assertEquals(mappaMundiLayout(listOf(a, b)), circles)
        assertEquals(listOf("AA", "BB"), circles.map { it.iso })
        assertEquals(listOf(0.4, 1.5), circles.map { it.x })
        assertEquals(0.19947114020071635, circles.first().radius, 1e-12)
        assertEquals(0.3454941494713355, circles.last().radius, 1e-12)
    }
}
