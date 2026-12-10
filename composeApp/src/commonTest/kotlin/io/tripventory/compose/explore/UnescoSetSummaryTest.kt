package io.tripventory.compose.explore

import io.tripventory.shared.api.SightCatalogItemDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UnescoSetSummaryTest {
    private fun item(
        rank: Int, name: String, visited: Boolean = false, country: String? = "Italy", countries: Int = 1, components: Int = 1
    ) = SightCatalogItemDto(
        catalogEntryId = "e$rank", geoEntityId = "g$rank", rank = rank, categoryCode = "LANDMARK", name = name,
        countryName = country, visited = visited, countryCount = countries, componentCount = components
    )

    private fun detail(item: SightCatalogItemDto) = UnescoSetSummary.detail(item, { "$it countries" }, { "$it components" })

    @Test
    fun singleSiteShowsOnlyItsCountry() {
        assertEquals("Italy", detail(item(1, "Rome")))
    }

    @Test
    fun transboundarySerialSiteShowsCountryAndComponentCounts() {
        assertEquals("Austria, Italy · 2 countries · 12 components", detail(item(2, "Alps", country = "Austria, Italy", countries = 2, components = 12)))
    }

    @Test
    fun missingCountryLabelFallsBackToNothing() {
        assertNull(detail(item(3, "Unknown", country = null)))
    }

    @Test
    fun summaryCountsCollectedInRankOrderAndKeepsEntityIds() {
        val summary = UnescoSetSummary.summary(
            items = listOf(item(2, "B", visited = true), item(1, "A")),
            title = "UNESCO", subtitle = "sub", countries = { "$it c" }, components = { "$it k" }
        )
        assertEquals(1, summary.collected)
        assertEquals(2, summary.total)
        assertEquals(listOf("A", "B"), summary.members.map { it.label })
        assertEquals(listOf("g1", "g2"), summary.members.map { it.entityId })
    }
}
