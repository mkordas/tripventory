package io.tripventory.compose.explore

import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.MapNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExploreSightMapTest {
    private fun sight(id: String, lat: Double?, lon: Double?, art: String?) = SightCatalogItemDto(
        catalogEntryId = id, geoEntityId = id, rank = 1, categoryCode = "MOUNTAIN",
        name = id, illustrationAssetKey = art, visited = false, latitude = lat, longitude = lon,
    )

    @Test
    fun mapUsesCanonicalIdsCoordinatesAndArtworkWithoutInventingMissingLocations() {
        val mountain = sight("mountain", 45.9766, 7.6585, "sight-matterhorn")
        val missing = sight("missing", null, null, null)
        val invalid = sight("invalid", 95.0, 7.0, null)
        val places = sightMapPlaces(listOf(mountain, mountain, missing, invalid))
        val index = ExploreIndex(places)
        assertEquals(3, places.size)
        assertEquals(GeoPoint(45.9766, 7.6585), index.anchorFor("mountain"))
        assertEquals("sight-matterhorn", index.findById("mountain")?.artKey)
        assertNull(index.anchorFor("missing"))
        assertNull(index.anchorFor("invalid"))
        val nodes = index.nodes(ExploreQuery(), ExploreState.EMPTY, 8)
        assertEquals(listOf("mountain"), nodes.filterIsInstance<MapNode.Place>().map { it.id })
    }
}
