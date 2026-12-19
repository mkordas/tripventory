package io.tripventory.compose.explore.map

import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.MapNode
import io.tripventory.compose.icons.CollectibleCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MapNodeLayerArtRequestTest {
    @Test
    fun `clusters use the top member artwork at cluster layout size`() {
        val cluster = MapNode.Cluster(
            key = "2/1/1",
            lat = 50.0,
            lon = 19.0,
            total = 2,
            been = 1,
            want = 1,
            topPlaceId = "place-1",
            bounds = GeoBounds(49.0, 18.0, 51.0, 20.0),
        )
        val metadata = MapNodeMetadata(
            name = "Machu Picchu",
            prominence = 1,
            inkState = InkState.WANT,
            artKey = "sight-machu-picchu"
        )

        val request = markerArtRequest(cluster, metadata, placeSizePx = 24, clusterSizePx = 22)

        assertEquals(MarkerArtRequest("sight-machu-picchu", InkState.WANT, 22), request)
    }

    @Test
    fun `places use the pin layout size and category fallback metadata`() {
        val place = MapNode.Place("place-1")

        assertEquals(
            MarkerArtRequest("sight-matterhorn", InkState.INKED, 24),
            markerArtRequest(
                place,
                MapNodeMetadata(name = "Matterhorn", artKey = "sight-matterhorn", inkState = InkState.INKED),
                placeSizePx = 24,
                clusterSizePx = 22
            )
        )
        assertNull(markerArtRequest(place, MapNodeMetadata(name = "Matterhorn"), 24, 22))
        assertEquals(
            CollectibleCategory.LANDMARK,
            markerFallbackCategory(MapNodeMetadata(name = "Matterhorn", categoryCode = "LANDMARK"))
        )
        assertNull(markerFallbackCategory(MapNodeMetadata(name = "Matterhorn")))
    }
}
