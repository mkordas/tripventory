package io.tripventory.compose.explore

import io.tripventory.compose.icons.CountrySealTileState
import io.tripventory.compose.icons.parseCountrySealsTsv
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CountrySealsSectionTest {
    @Test
    fun adaptiveColumnsRespectPhoneLargeTextAndDesktopWidths() {
        assertEquals(4, countrySealColumns(maxWidthDp = 360f, fontScale = 1.0f))
        assertEquals(3, countrySealColumns(maxWidthDp = 300f, fontScale = 1.0f))
        assertEquals(3, countrySealColumns(maxWidthDp = 360f, fontScale = 2.0f))
        assertEquals(4, countrySealColumns(maxWidthDp = 700f, fontScale = 2.0f))
        assertEquals(5, countrySealColumns(maxWidthDp = 640f, fontScale = 1.0f))
        assertEquals(6, countrySealColumns(maxWidthDp = 820f, fontScale = 1.0f))
        assertEquals(8, countrySealColumns(maxWidthDp = 1024f, fontScale = 1.0f))
    }

    @Test
    fun filtersDistinguishCompletedWithinReachAndUnavailable() {
        val completed = CountrySealTileItem("1", "COUNTRY_SEAL_BALTICS", "baltics", "Baltic Trio", 3, 3, "Europe", "geographic", null)
        val oneAway = CountrySealTileItem("2", "COUNTRY_SEAL_NORDICS", "nordics", "Nordic Five", 4, 5, "Europe", "sovereign subset", null)
        val partial = CountrySealTileItem("3", "COUNTRY_SEAL_ALPINE", "alpine", "Alpine Eight", 2, 8, "Europe", "organization", null)
        val empty = CountrySealTileItem("4", "COUNTRY_SEAL_DACH", "dach", "DACH Trio", 0, 3, "Europe", "editorial", null)
        val unavailable = CountrySealTileItem("5", "COUNTRY_SEAL_NONE", "none", "None", 0, 0, "World", "editorial", null)
        val all = listOf(completed, oneAway, partial, empty, unavailable)

        assertEquals(CountrySealTileState.COMPLETED, completed.state)
        assertEquals(RarityTier.COMMON, completed.tier)
        assertEquals(RarityTier.COMMON.trophyBonusTp, completed.tpBonus)
        assertEquals(CountrySealTileState.IN_PROGRESS, oneAway.state)
        assertEquals(RarityTier.UNCOMMON, oneAway.tier)
        assertEquals(CountrySealTileState.NOT_STARTED, empty.state)
        assertEquals(CountrySealTileState.UNAVAILABLE, unavailable.state)

        assertEquals(all, filterCountrySeals(all, CountrySealFilter.ALL))
        assertEquals(listOf(completed), filterCountrySeals(all, CountrySealFilter.COMPLETED))
        assertEquals(listOf(oneAway), filterCountrySeals(all, CountrySealFilter.WITHIN_REACH))
    }

    @Test
    fun parsesCountrySealVectorsCleanly() {
        val parsed = parseCountrySealsTsv(
            "# comment\nbaltics\tEurope\tgeographic\t99DEF0:M0 0h80v64h-80Z|FFCC63:M10 10h20v20h-20Z\n"
        )
        assertEquals(setOf("baltics"), parsed.keys)
        val item = parsed.getValue("baltics")
        assertEquals("Europe", item.region)
        assertEquals("geographic", item.scope)
        assertEquals(80f, item.vector.viewportWidth)
        assertEquals(64f, item.vector.viewportHeight)
        assertTrue(item.vector.root.size == 2)
    }
}
