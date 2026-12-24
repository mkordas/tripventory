package io.tripventory.compose.explore

import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreStatusFilter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExploreContextLayersTest {
    private fun airport(
        id: String,
        iata: String,
        lat: Double?,
        lon: Double?,
        lifecycle: String = "ACTIVE",
        vaulted: Boolean = false,
    ) = AirportSnapshotEntryDto(
        geoEntityId = id,
        iataCode = iata,
        name = "$iata fixture",
        cityName = null,
        countryName = null,
        latitude = lat,
        longitude = lon,
        lifecycleStatus = lifecycle,
        isVaulted = vaulted,
    )

    @Test
    fun `airport context uses only direct active IATA catalogue facts and never infers a city`() {
        val points = commercialAirportPoints(
            listOf(
                airport("active-z", "ZZZ", 1.0, 2.0),
                airport("active-a", "AAA", 3.0, 4.0),
                airport("closed", "CCC", 5.0, 6.0, lifecycle = "CLOSED"),
                airport("vaulted", "VVV", 5.0, 6.0, vaulted = true),
                airport("bad-code", "TOOLONG", 5.0, 6.0),
                airport("missing-point", "MMP", null, 6.0),
            ),
        )

        assertEquals(listOf("AAA", "ZZZ"), points.map { it.iataCode })
        assertTrue(points.all { it.id != "closed" && it.id != "vaulted" })
    }

    @Test
    fun `nonzero low density is not rounded to zero in any locale`() {
        for (tag in listOf("de", "en", "es", "fr", "it", "pl", "pt")) {
            val strings = UiStrings(UiLanguages.fromTag(tag))
            assertEquals("<${strings.decimal(0.01, 2)}", densityDisplayRate(0.001, strings))
            assertEquals(strings.decimal(0.0, 2), densityDisplayRate(0.0, strings))
            assertEquals(strings.decimal(2.42, 2), densityDisplayRate(2.42, strings))
            assertTrue(strings.text(UiTextWorld.EXPLORE_LAYER_AIRPORTS_UNAVAILABLE).isNotBlank())
        }
    }

    @Test
    fun `density labels stay inside the viewport without overlapping even at edges`() {
        val viewport = IntSize(320, 400)
        val label = IntSize(108, 48)
        val first = requireNotNull(densityLabelBounds(4, 5, label, viewport, emptyList(), 4))
        assertEquals(IntRect(0, 0, 108, 48), first)
        assertEquals(null, densityLabelBounds(125, 5, label, viewport, listOf(first), 4))
        assertEquals(IntRect(212, 352, 320, 400), densityLabelBounds(319, 399, label, viewport, listOf(first), 4))
        assertEquals(null, densityLabelBounds(160, 200, IntSize(321, 48), viewport, emptyList(), 4))
    }

    @Test
    fun `density and airport labels are localized in all seven supported locales`() {
        val tags = listOf("de", "en", "es", "fr", "it", "pl", "pt")

        for (tag in tags) {
            val strings = UiStrings(UiLanguages.fromTag(tag))
            val density = strings.text(UiTextWorld.EXPLORE_LAYER_DENSITY, 4)
            val cell = strings.text(UiTextWorld.EXPLORE_LAYER_DENSITY_CELL, 3, "1.25")
            val airports = strings.text(UiTextWorld.EXPLORE_LAYER_AIRPORTS_DESCRIPTION, 7)

            assertTrue("4" in density, "Missing zoom label in $tag")
            assertTrue("3" in cell && "1.25" in cell, "Missing count/density label in $tag")
            assertTrue("7" in airports, "Missing airport count in $tag")
        }
    }

    @Test
    fun `density waits for known state when a personal status filter is active`() {
        val place = ExplorePlace(
            id = "fixture",
            name = "Fixture",
            lat = 0.0,
            lon = 0.0,
            categoryCode = null,
            unescoKind = null,
            rarity = null,
            prominence = 0,
            countryIso3 = emptyList(),
            setCodes = emptyList(),
            artKey = null,
            componentCount = 0,
            componentPoints = emptyList(),
            autoVisit = AutoVisitMode.OFF,
        )
        val index = ExploreIndex(listOf(place))
        val filter = ExploreFilter(status = ExploreStatusFilter.NOT_BEEN)

        assertTrue(wonderDensityCells(index, filter, ExploreState.EMPTY, 10, statusFilterPending = true).isEmpty())
        assertTrue(wonderDensityCells(index, filter, ExploreState.EMPTY, 10, statusFilterPending = false).isNotEmpty())
    }
}
