package io.tripventory.compose.explore.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.MapNode
import io.tripventory.compose.icons.CollectibleCategory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapNodeLayerArtRequestTest {
    @Test
    fun `cluster count keeps its default corner when clear and stays inside the phone map at its edges`() {
        val viewport = Size(350f, 192f)
        val pill = Size(29f, 18f) // e.g. a padded 999+ label, wider than its height
        val normal = clusterCountBadgeBounds(Offset(120f, 80f), 16f, pill, viewport, null, 1f)
        assertTrue(normal.center.x > 120f && normal.center.y > 80f)
        assertEquals(pill.width, normal.width, 0.01f)
        assertEquals(pill.height, normal.height, 0.01f)
        val edge = clusterCountBadgeBounds(Offset(346f, 185f), 16f, pill, viewport, null, 1f)
        assertTrue(edge.center.x < 346f && edge.center.y < 185f)
        assertTrue(edge.left >= 1f && edge.top >= 1f && edge.right <= 349f && edge.bottom <= 191f)
        assertEquals(pill.width, edge.width, 0.01f)
        assertEquals(pill.height, edge.height, 0.01f)
    }

    @Test
    fun `cluster count flips above the measured control row without moving the marker`() {
        val center = Offset(239f, 133f)
        val controls = Rect(200f, 138f, 344f, 186f)
        val badge = clusterCountBadgeBounds(center, 16f, Size(22f, 18f), Size(350f, 192f), controls, 1f)
        assertTrue(badge.center.y < center.y)
        assertTrue(badge.bottom <= controls.top - 1f)
    }

    @Test
    fun `neighboring cluster counts reserve space in priority order without moving their centers`() {
        val map = Size(350f, 192f)
        val controls = Rect(204f, 145f, 337f, 186f)
        // The narrow phone map's east edge: selected "116" above its nearby "10" cluster.
        val selected = ClusterCountBadge(Offset(322f, 98f), 18f, Size(23f, 18f))
        val neighbor = ClusterCountBadge(Offset(331f, 127f), 16f, Size(18f, 18f))
        val badges = listOf(selected, neighbor)
        val centers = badges.map { it.markerCenter }
        val independent = badges.map { clusterCountBadgeBounds(it.markerCenter, it.markerRadius, it.size, map, controls, 1f) }
        assertTrue(independent[0].overlaps(independent[1]))

        val laidOut = layoutClusterCountBadges(badges, centers, map, controls, 1f, 8f)
        assertEquals(2, laidOut.size)
        assertEquals(layoutClusterCountBadges(listOf(selected), centers, map, controls, 1f, 8f).single(), laidOut[0])
        assertFalse(laidOut[0].overlaps(laidOut[1]))
        for ((badge, position) in badges.zip(laidOut)) {
            assertFalse(controls.overlaps(position))
            assertTrue(position.left >= 1f && position.top >= 1f && position.right <= 349f && position.bottom <= 191f)
            assertEquals(badge.size.width, position.width, 0.01f)
            assertTrue((position.center - badge.markerCenter).getDistance() <= badge.markerRadius * 1.1f)
        }
        assertEquals(listOf(Offset(322f, 98f), Offset(331f, 127f)), centers)
    }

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
