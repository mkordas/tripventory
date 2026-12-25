package io.tripventory.compose.explore.map

import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EarthSightFrameTest {
    private val insets = EarthSightSafeInsets(left = 16.dp, top = 48.dp, right = 16.dp, bottom = 24.dp)
    private val padding = 0.12 * 600

    @Test
    fun `polygon building keeps every approved vertex inside safe padding`() {
        val vertices = listOf(
            GeoPoint(48.8582, 2.2938),
            GeoPoint(48.8586, 2.2940),
            GeoPoint(48.8584, 2.2945),
            GeoPoint(48.8582, 2.2938),
        )
        val camera = MapCameraState(GeoPoint(0.0, 0.0), zoom = 2.0).apply {
            updateViewport(IntSize(800, 600))
        }

        val frame = camera.frameEarthSight(EarthSightGeometry.Polygon(listOf(vertices)), insets)

        assertTrue(frame != null, "approved building polygon should frame")
        assertTrue(
            frame.zoom <= MapCameraState.MAX_ZOOM,
            "building should respect the camera maximum, zoom=${frame.zoom}",
        )
        vertices.map(camera::project).forEach { point ->
            assertTrue(point.x >= 16f + padding, "left safe padding violated: $point")
            assertTrue(point.x <= 784f - padding, "right safe padding violated: $point")
            assertTrue(point.y >= 48f + padding, "top safe padding violated: $point")
            assertTrue(point.y <= 576f - padding, "bottom safe padding violated: $point")
        }
    }

    @Test
    fun `bounds for a large park keep corners visible and respect source zoom`() {
        val yellowstone = GeoBounds(south = 44.0, west = -111.0, north = 45.0, east = -109.0)
        val camera = MapCameraState(GeoPoint(0.0, 0.0), zoom = 2.0).apply {
            updateViewport(IntSize(800, 600))
        }

        val frame = camera.frameEarthSight(
            EarthSightGeometry.Bounds(yellowstone),
            insets,
            sourceMaxZoom = 6.5,
        )

        assertTrue(frame != null, "approved park bounds should frame")
        assertTrue(frame.zoom <= 6.5, "source zoom cap violated: ${frame.zoom}")
        listOf(
            GeoPoint(yellowstone.south, yellowstone.west),
            GeoPoint(yellowstone.south, yellowstone.east),
            GeoPoint(yellowstone.north, yellowstone.west),
            GeoPoint(yellowstone.north, yellowstone.east),
        ).map(camera::project).forEach { point ->
            assertTrue(point.x >= 16f + padding, "left safe padding violated: $point")
            assertTrue(point.x <= 784f - padding, "right safe padding violated: $point")
            assertTrue(point.y >= 48f + padding, "top safe padding violated: $point")
            assertTrue(point.y <= 576f - padding, "bottom safe padding violated: $point")
        }
    }

    @Test
    fun `island polygon uses the shortest span across the antimeridian`() {
        val vertices = listOf(
            GeoPoint(-17.0, 179.0),
            GeoPoint(-16.0, 179.5),
            GeoPoint(-17.0, -179.0),
            GeoPoint(-17.0, 179.0),
        )
        val camera = MapCameraState(GeoPoint(0.0, 0.0), zoom = 2.0).apply {
            updateViewport(IntSize(800, 600))
        }

        val frame = camera.frameEarthSight(EarthSightGeometry.Polygon(listOf(vertices)), insets)

        assertTrue(frame != null, "antimeridian island should frame")
        assertTrue(abs(MapCameraState.shortestLongitudeDelta(frame.center.lon, 180.0)) < 0.1, "center=${frame.center.lon}")
        vertices.map(camera::project).forEach { point ->
            assertTrue(point.x >= 16f + padding, "left safe padding violated: $point")
            assertTrue(point.x <= 784f - padding, "right safe padding violated: $point")
            assertTrue(point.y >= 48f + padding, "top safe padding violated: $point")
            assertTrue(point.y <= 576f - padding, "bottom safe padding violated: $point")
        }
    }

    @Test
    fun `point only record uses detail zoom capped by source`() {
        val point = GeoPoint(41.8902, 12.4922)
        val camera = MapCameraState(GeoPoint(0.0, 0.0), zoom = 2.0).apply {
            updateViewport(IntSize(800, 600))
        }

        val frame = camera.frameEarthSight(
            EarthSightGeometry.Point(point),
            insets,
            sourceMaxZoom = 12.25,
        )

        assertTrue(frame != null, "valid point should frame")
        assertEquals(12.25, frame.zoom)
        assertEquals(12.25, camera.zoom)
        val projected = camera.project(point)
        assertEquals(400f, projected.x, 0.01f)
        assertEquals(312f, projected.y, 0.01f)
    }

    @Test
    fun `approximately one metre square polygon remains valid geometry`() {
        val vertices = listOf(
            GeoPoint(0.0, 0.0),
            GeoPoint(0.0, 0.000008983153),
            GeoPoint(0.000008983153, 0.000008983153),
            GeoPoint(0.000008983153, 0.0),
            GeoPoint(0.0, 0.0),
        )
        val camera = MapCameraState(GeoPoint(0.0, 0.0), zoom = 2.0).apply {
            updateViewport(IntSize(800, 600))
        }

        val frame = camera.frameEarthSight(EarthSightGeometry.Polygon(listOf(vertices)), insets)

        assertTrue(frame != null, "small valid polygon should frame")
        vertices.map(camera::project).forEach { point ->
            assertTrue(point.x >= 16f + padding, "left safe padding violated: $point")
            assertTrue(point.x <= 784f - padding, "right safe padding violated: $point")
            assertTrue(point.y >= 48f + padding, "top safe padding violated: $point")
            assertTrue(point.y <= 576f - padding, "bottom safe padding violated: $point")
        }
    }

    @Test
    fun `asymmetric safe insets center height and width limiting bounds`() {
        val asymmetricInsets = EarthSightSafeInsets(left = 64.dp, top = 48.dp, right = 16.dp, bottom = 24.dp)
        val limitingBounds = listOf(
            GeoBounds(south = -0.53, west = -0.5, north = 0.53, east = 0.5),
            GeoBounds(south = -0.53, west = -5.0, north = 0.53, east = 5.0),
        )

        limitingBounds.forEach { bounds ->
            val camera = MapCameraState(GeoPoint(0.0, 0.0), zoom = 2.0).apply {
                updateViewport(IntSize(800, 600))
            }
            val frame = camera.frameEarthSight(EarthSightGeometry.Bounds(bounds), asymmetricInsets)

            assertTrue(frame != null, "limiting bounds should frame: $bounds")
            listOf(
                GeoPoint(bounds.south, bounds.west),
                GeoPoint(bounds.south, bounds.east),
                GeoPoint(bounds.north, bounds.west),
                GeoPoint(bounds.north, bounds.east),
            ).map(camera::project).forEach { point ->
                assertTrue(point.x >= 135.9f, "left safe padding violated: $point")
                assertTrue(point.x <= 712.1f, "right safe padding violated: $point")
                assertTrue(point.y >= 119.9f, "top safe padding violated: $point")
                assertTrue(point.y <= 504.1f, "bottom safe padding violated: $point")
            }
        }
    }

    @Test
    fun `polygon with a contained hole frames all shell and hole vertices`() {
        val shell = listOf(
            GeoPoint(0.0, 0.0),
            GeoPoint(0.0, 10.0),
            GeoPoint(10.0, 10.0),
            GeoPoint(10.0, 0.0),
            GeoPoint(0.0, 0.0),
        )
        val hole = listOf(
            GeoPoint(4.0, 4.0),
            GeoPoint(4.0, 6.0),
            GeoPoint(6.0, 6.0),
            GeoPoint(6.0, 4.0),
            GeoPoint(4.0, 4.0),
        )
        val camera = MapCameraState(GeoPoint(0.0, 0.0), zoom = 2.0).apply {
            updateViewport(IntSize(800, 600))
        }

        val frame = camera.frameEarthSight(EarthSightGeometry.Polygon(listOf(shell, hole)), insets)

        assertTrue(frame != null, "polygon with a valid hole should frame")
        (shell + hole).map(camera::project).forEach { point ->
            assertTrue(point.x >= 16f + padding, "left safe padding violated: $point")
            assertTrue(point.x <= 784f - padding, "right safe padding violated: $point")
            assertTrue(point.y >= 48f + padding, "top safe padding violated: $point")
            assertTrue(point.y <= 576f - padding, "bottom safe padding violated: $point")
        }
    }

    @Test
    fun `invalid geometry never changes the camera`() {
        val invalid = listOf(
            EarthSightGeometry.Point(GeoPoint(91.0, 0.0)),
            EarthSightGeometry.Bounds(GeoBounds(south = 44.0, west = -111.0, north = 43.0, east = -109.0)),
            EarthSightGeometry.Polygon(listOf(listOf(GeoPoint(0.0, 0.0), GeoPoint(1.0, 1.0)))),
            EarthSightGeometry.Polygon(
                listOf(listOf(GeoPoint(12.0, 34.0), GeoPoint(12.0, 34.0), GeoPoint(12.0, 34.0)))
            ),
            EarthSightGeometry.Polygon(
                listOf(listOf(GeoPoint(0.0, 0.0), GeoPoint(1.0, 1.0), GeoPoint(2.0, 2.0)))
            ),
            EarthSightGeometry.Bounds(GeoBounds(south = 10.0, west = 20.0, north = 10.0, east = 21.0)),
            EarthSightGeometry.Polygon(
                listOf(
                    listOf(
                        GeoPoint(0.0, 0.0),
                        GeoPoint(0.0, 4.0),
                        GeoPoint(4.0, 4.0),
                        GeoPoint(3.0, 0.0),
                        GeoPoint(4.0, 0.0),
                        GeoPoint(0.0, 0.0),
                    )
                )
            ),
            EarthSightGeometry.Polygon(
                listOf(
                    listOf(
                        GeoPoint(0.0, 0.0),
                        GeoPoint(0.0, 10.0),
                        GeoPoint(10.0, 10.0),
                        GeoPoint(10.0, 0.0),
                        GeoPoint(0.0, 0.0),
                    ),
                    listOf(
                        GeoPoint(20.0, 20.0),
                        GeoPoint(20.0, 21.0),
                        GeoPoint(21.0, 21.0),
                        GeoPoint(21.0, 20.0),
                        GeoPoint(20.0, 20.0),
                    ),
                )
            ),
        )
        invalid.forEach { geometry ->
            val camera = MapCameraState(GeoPoint(10.0, 20.0), zoom = 3.0).apply {
                updateViewport(IntSize(800, 600))
            }

            assertNull(camera.frameEarthSight(geometry, insets))
            assertEquals(GeoPoint(10.0, 20.0), camera.center)
            assertEquals(3.0, camera.zoom)
        }
    }

    @Test
    fun `geometry too large for the minimum camera zoom returns null without moving`() {
        val camera = MapCameraState(GeoPoint(10.0, 20.0), zoom = 3.0).apply {
            updateViewport(IntSize(800, 600))
        }

        assertNull(camera.frameEarthSight(EarthSightGeometry.Bounds(GeoBounds.WORLD), insets))
        assertEquals(GeoPoint(10.0, 20.0), camera.center)
        assertEquals(3.0, camera.zoom)
    }

    @Test
    fun `embedded map rejects frames below its minimum zoom without changing the camera`() {
        val camera = MapCameraState(
            center = GeoPoint(10.0, 20.0),
            zoom = 3.0,
            preventRepeatedWorld = true,
        ).apply {
            updateViewport(IntSize(800, 600))
        }

        assertNull(camera.frameEarthSight(EarthSightGeometry.Point(GeoPoint(12.0, 34.0)), sourceMaxZoom = 1.5))
        assertEquals(GeoPoint(10.0, 20.0), camera.center)
        assertEquals(3.0, camera.zoom)
    }

    @Test
    fun `asymmetric safe area cannot split a geometry across primary world copies`() {
        val camera = MapCameraState(GeoPoint(10.0, 20.0), zoom = 3.0).apply {
            updateViewport(IntSize(800, 400))
        }
        val geometry = EarthSightGeometry.Bounds(GeoBounds(-1.0, -90.0, 1.0, 90.0))
        val asymmetric = EarthSightSafeInsets(left = 400.dp)
        assertNull(EarthSightFraming.fit(geometry, 800, 400, 1f, asymmetric))
        assertNull(camera.frameEarthSight(geometry, asymmetric))
        assertEquals(GeoPoint(10.0, 20.0), camera.center)
        assertEquals(3.0, camera.zoom)
    }

    @Test
    fun `source capped frame shifts toward the primary world when a centered fit would wrap`() {
        val camera = MapCameraState().apply { updateViewport(IntSize(1000, 400)) }
        val geometry = EarthSightGeometry.Bounds(GeoBounds(-1.0, -60.0, 1.0, 60.0))
        val frame = camera.frameEarthSight(geometry, EarthSightSafeInsets(left = 400.dp), sourceMaxZoom = 1.0)
        assertTrue(frame != null)
        assertEquals(1.0, frame.zoom)
        val west = camera.project(GeoPoint(0.0, -60.0)).x
        val east = camera.project(GeoPoint(0.0, 60.0)).x
        assertTrue(west >= 448f && east <= 952f)
        assertEquals((512.0 / 3.0).toFloat(), east - west, 0.01f)
    }

    @Test
    fun `closed whole world winding is not an approved planar sight polygon`() {
        val vertices = listOf(
            GeoPoint(0.0, 0.0), GeoPoint(10.0, 120.0), GeoPoint(10.0, -120.0), GeoPoint(0.0, 0.0),
        )
        assertNull(EarthSightFraming.fit(EarthSightGeometry.Polygon(listOf(vertices)), 1600, 800, 1f))
        assertNull(EarthSightFraming.fit(EarthSightGeometry.Polygon(listOf(vertices.dropLast(1))), 1600, 800, 1f))
    }

    @Test
    fun `dateline hole and equivalent seam closure remain visible in dense portrait`() {
        val shell = listOf(
            GeoPoint(-18.0, 180.0), GeoPoint(-18.0, -178.0), GeoPoint(-14.0, -178.0),
            GeoPoint(-14.0, 178.0), GeoPoint(-18.0, 178.0), GeoPoint(-18.0, -180.0),
        )
        val hole = listOf(
            GeoPoint(-17.0, 179.0), GeoPoint(-17.0, -179.0), GeoPoint(-15.0, -179.0),
            GeoPoint(-15.0, 179.0), GeoPoint(-17.0, 179.0),
        )
        val camera = MapCameraState().apply { updateViewport(IntSize(720, 1440), density = 2f) }
        val frame = camera.frameEarthSight(EarthSightGeometry.Polygon(listOf(shell, hole)), insets)
        assertTrue(frame != null)
        val margin = 0.12 * 720
        (shell + hole).map(camera::project).forEach { point ->
            assertTrue(point.x >= 32 + margin - 0.01 && point.x <= 720 - 32 - margin + 0.01)
            assertTrue(point.y >= 96 + margin - 0.01 && point.y <= 1440 - 48 - margin + 0.01)
        }
    }

    @Test
    fun `polar limit is unavailable rather than a silently flattened sight`() {
        val camera = MapCameraState(GeoPoint(10.0, 20.0), zoom = 3.0).apply {
            updateViewport(IntSize(800, 600))
        }
        val impossible = listOf(
            EarthSightGeometry.Point(GeoPoint(90.0, 12.0)),
            EarthSightGeometry.Point(GeoPoint(Geodesic.MAX_MERCATOR_LAT, 12.0)),
            EarthSightGeometry.Bounds(GeoBounds(85.1, 0.0, 86.0, 1.0)),
        )
        impossible.forEach { geometry ->
            assertNull(EarthSightFraming.fit(geometry, 800, 600, 1f, insets))
            assertNull(camera.frameEarthSight(geometry, insets))
            assertEquals(GeoPoint(10.0, 20.0), camera.center)
            assertEquals(3.0, camera.zoom)
        }
        val nearPole = GeoPoint(84.9, 12.0)
        val frame = camera.frameEarthSight(EarthSightGeometry.Point(nearPole), insets, sourceMaxZoom = 10.0)
        assertTrue(frame != null)
        assertEquals(10.0, frame.zoom)
        assertTrue(camera.project(nearPole).y in 120f..504f)
    }

}
