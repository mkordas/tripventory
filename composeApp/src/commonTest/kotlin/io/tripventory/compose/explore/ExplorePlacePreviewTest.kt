package io.tripventory.compose.explore

import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.EntityRefDto
import io.tripventory.shared.api.EntitySetDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ExplorePlacePreviewTest {
    @Test
    fun `transboundary country sides are explicit and set preview shows at most three names`() {
        val detail = EntityDetailDto(
            id = "p-carpathians",
            entityType = "ATTRACTION",
            name = "Carpathian Beech Forests",
            lifecycleStatus = "ACTIVE",
            ancestors = listOf(EntityRefDto("c-sk", "COUNTRY", "Slovakia")),
            sets = listOf(
                EntitySetDto("WORLD_UNESCO"),
                EntitySetDto("ALPHA"),
                EntitySetDto("BETA"),
                EntitySetDto("GAMMA"),
                EntitySetDto("DELTA"),
            ),
            countrySides = listOf(
                EntityRefDto("c-sk", "COUNTRY", "Slovakia"),
                EntityRefDto("c-ua", "COUNTRY", "Ukraine"),
            ),
        )
        val place = place(setCodes = listOf("WORLD_UNESCO", "ALPHA", "BETA", "GAMMA", "DELTA"))

        assertEquals(listOf("Slovakia", "Ukraine"), previewCountryNames(detail))
        assertEquals(listOf("ALPHA", "BETA", "GAMMA"), previewSetCodes(place, detail))
        assertEquals(listOf("ALPHA", "BETA", "GAMMA"), previewSetCodes(place, detail.copy(sets = emptyList())))
    }

    @Test
    fun `distance uses a verified component point only when the catalogue location is known`() {
        val bounds = GeoBounds(south = 49.0, west = 19.0, north = 51.0, east = 21.0)
        val place = place(
            componentPoints = listOf(
                GeoPoint(48.0, 18.0),
                GeoPoint(50.1, 20.1),
            ),
        )

        val distance = assertNotNull(previewDistanceKm(GeoPoint(50.0, 20.0), place, bounds))
        assertTrue(distance > 10.0 && distance < 20.0)
    }

    private fun place(
        setCodes: List<String> = emptyList(),
        componentPoints: List<GeoPoint> = emptyList(),
    ) = ExplorePlace(
        id = "p-preview",
        name = "Preview Place",
        lat = null,
        lon = null,
        categoryCode = "PARK",
        unescoKind = null,
        rarity = null,
        prominence = 1,
        countryIso3 = emptyList(),
        setCodes = setCodes,
        artKey = null,
        componentCount = componentPoints.size,
        componentPoints = componentPoints,
        autoVisit = AutoVisitMode.OFF,
    )
}
