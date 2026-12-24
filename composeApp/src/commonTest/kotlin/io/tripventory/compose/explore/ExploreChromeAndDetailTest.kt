package io.tripventory.compose.explore

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.EntityRefDto
import io.tripventory.shared.explore.ExploreSort
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExploreChromeAndDetailTest {
    @Test
    fun phoneControlBadgeCountsFiltersSortListModeAndLayers() {
        assertEquals(
            0,
            explorePhoneControlBadgeCount(
                activeFilterCount = 0,
                sort = ExploreSort.PROMINENCE,
                mapHidden = false,
                cityLayerVisible = false,
                dreamMapActive = false,
                timeMachineActive = false,
            ),
        )
        assertEquals(
            2,
            explorePhoneControlBadgeCount(
                activeFilterCount = 2,
                sort = ExploreSort.PROMINENCE,
                mapHidden = false,
                cityLayerVisible = false,
                dreamMapActive = false,
                timeMachineActive = false,
            ),
        )
        assertEquals(
            8,
            explorePhoneControlBadgeCount(
                activeFilterCount = 1,
                sort = ExploreSort.NAME,
                mapHidden = true,
                cityLayerVisible = true,
                densityVisible = true,
                airportLayerVisible = true,
                dreamMapActive = true,
                timeMachineActive = true,
            ),
        )
    }

    @Test
    fun foldedPhoneBadgeSignalsEachMapLayer() {
        for (density in listOf(false, true)) for (airports in listOf(false, true)) {
            assertEquals(
                listOf(density, airports).count { it },
                explorePhoneControlBadgeCount(
                    activeFilterCount = 0, sort = ExploreSort.PROMINENCE,
                    mapHidden = false, cityLayerVisible = false,
                    densityVisible = density, airportLayerVisible = airports,
                    dreamMapActive = false, timeMachineActive = false,
                ),
            )
        }
    }

    @Test
    fun candidatePreviewNeverExposesInProductionBuilds() {
        assertFalse(shouldExposeCandidatePreview(devEnvironment = false, pilotAccess = true))
        assertFalse(shouldExposeCandidatePreview(devEnvironment = false, pilotAccess = false))
        assertFalse(shouldExposeCandidatePreview(devEnvironment = true, pilotAccess = false))
        assertTrue(shouldExposeCandidatePreview(devEnvironment = true, pilotAccess = true))
    }

    @Test
    fun entityRegionLineFormatsCityAndCountrySidesWithoutCoordinates() {
        val cuscoPlace = EntityDetailDto(
            id = "place-1",
            entityType = "ATTRACTION",
            name = "Machu Picchu",
            lifecycleStatus = "ACTIVE",
            ancestors = listOf(
                EntityRefDto("city-1", "CITY", "Cusco"),
                EntityRefDto("country-1", "TERRITORIAL_UNIT", "Peru"),
            ),
            countrySides = listOf(EntityRefDto("country-1", "TERRITORIAL_UNIT", "Peru")),
        )
        assertEquals("Cusco, Peru", entityRegionLine(cuscoPlace))

        val countryOnly = cuscoPlace.copy(ancestors = listOf(EntityRefDto("country-1", "TERRITORIAL_UNIT", "Peru")))
        assertEquals("Peru", entityRegionLine(countryOnly))

        val transboundary = EntityDetailDto(
            id = "place-2",
            entityType = "ATTRACTION",
            name = "Matterhorn",
            lifecycleStatus = "ACTIVE",
            countrySides = listOf(
                EntityRefDto("che", "TERRITORIAL_UNIT", "Switzerland"),
                EntityRefDto("ita", "TERRITORIAL_UNIT", "Italy"),
            ),
        )
        assertEquals("Switzerland, Italy", entityRegionLine(transboundary))

        val countryCard = EntityDetailDto(
            id = "country-1",
            entityType = "TERRITORIAL_UNIT",
            name = "Peru",
            lifecycleStatus = "ACTIVE",
            countrySides = listOf(EntityRefDto("country-1", "TERRITORIAL_UNIT", "Peru")),
        )
        assertNull(entityRegionLine(countryCard))
    }

    @Test
    fun newExploreAndPlaceDetailStringsExistInAllSevenLocales() {
        val en = UiStrings(UiLanguages.fromTag("en"))
        assertEquals("No places match these filters", en.text(UiTextWorld.EXPLORE_FILTER_NO_MATCH))
        assertEquals("Open in maps", en.text(UiTextEntity.OPEN_IN_MAPS))

        for (language in UiLanguages.supported) {
            val strings = UiStrings(language)
            val noMatch = strings.text(UiTextWorld.EXPLORE_FILTER_NO_MATCH)
            val openInMaps = strings.text(UiTextEntity.OPEN_IN_MAPS)
            assertTrue(noMatch.isNotBlank() && noMatch != UiTextWorld.EXPLORE_FILTER_NO_MATCH, "Missing no-match in ${language.code}")
            assertTrue(openInMaps.isNotBlank() && openInMaps != UiTextEntity.OPEN_IN_MAPS, "Missing open-in-maps in ${language.code}")
        }
    }
}
