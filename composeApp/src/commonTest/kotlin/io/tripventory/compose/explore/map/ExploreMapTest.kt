package io.tripventory.compose.explore.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.frameWindow
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.MapNode
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExploreMapTest {

    private fun camera(
        lat: Double = 20.0,
        lon: Double = 0.0,
        zoom: Double = 4.0,
        width: Int = 800,
        height: Int = 600,
        density: Float = 1f,
    ): MapCameraState = MapCameraState(GeoPoint(lat, lon), zoom).apply {
        updateViewport(IntSize(width, height), density)
    }

    @Test
    fun windowFrameSeparatesNearbySightAndObserverWithoutClippingEither() {
        val cam = camera(width = 350, height = 340)
        val observer = GeoPoint(27.18, 78.0)
        val sight = GeoPoint(27.18, 78.05)
        cam.frameWindow(observer, sight)
        val a = cam.project(observer)
        val b = cam.project(sight)
        assertTrue((a - b).getDistance() > 40f)
        for (marker in listOf(a, b)) {
            assertTrue(marker.x in 72f..278f && marker.y in 72f..268f)
        }
        assertTrue(cam.zoom <= 11.0)
    }

    @Test
    fun serialComponentDoesNotInterceptTheTouchSlopOfAnOverlapCluster() {
        val cam = camera(zoom = 16.0)
        val point = GeoPoint(20.0, 0.0)
        val overlap = MapNode.Cluster(
            key = "overlap",
            lat = point.lat,
            lon = point.lon,
            total = 2,
            been = 0,
            want = 0,
            topPlaceId = "serial",
            bounds = GeoBounds(20.0, 0.0, 20.0, 0.0),
            memberIds = listOf("serial", "other"),
            isOverlap = true,
        )
        // This touches the 24dp circle just outside the 44dp focus target;
        // it must behave like a touch inside the cluster's semantic button.
        val tap = cam.project(point) + Offset(23f, 0f)
        val components = listOf(0 to cam.unproject(tap + Offset(4f, 0f)))
        assertTrue(hitsSerialComponent(tap, components, cam, 14f))
        val hit = hitTestMapNode(tap, listOf(overlap), cam, 24f, 24f)
        assertEquals(overlap, hit)
        val actions = mutableListOf<String>()
        val onAuxiliaryTap = {
            val componentHit = hitsSerialComponent(tap, components, cam, 14f)
            if (componentHit) actions += "component"
            componentHit
        }

        repeat(2) { dispatchSingleMapTap(hit, onAuxiliaryTap) { actions += "overlap" } }
        assertEquals(listOf("overlap", "overlap"), actions)

        actions.clear()
        val regular = MapNode.Place("regular", point)
        dispatchSingleMapTap(regular, onAuxiliaryTap) { actions += "regular" }
        dispatchSingleMapTap(null, onAuxiliaryTap) { actions += "unexpected" }
        dispatchSingleMapTap(regular, { hitsSerialComponent(tap + Offset(30f, 0f), components, cam, 14f) }) { actions += "regular" }
        assertEquals(listOf("component", "component", "regular"), actions)
    }

    @Test
    fun serialComponentHitUsesProjectedCircleAndIncludesBoundary() {
        val cam = camera(zoom = 16.0)
        val point = GeoPoint(20.0, 0.0)
        val center = cam.project(point)
        val components = listOf(0 to point)
        assertTrue(hitsSerialComponent(center + Offset(14f, 0f), components, cam, 14f))
        assertFalse(hitsSerialComponent(center + Offset(15f, 0f), components, cam, 14f))
        assertFalse(hitsSerialComponent(center + Offset(10f, 11f), components, cam, 14f))
        assertFalse(hitsSerialComponent(center, emptyList(), cam, 14f))
    }

    @Test
    fun projectAndUnprojectRoundTripAcrossLatitudesAndZooms() {
        val cam = camera(lat = 48.8566, lon = 2.3522, zoom = 6.0)
        val samples = listOf(
            GeoPoint(48.8566, 2.3522),
            GeoPoint(52.2297, 21.0122),
            GeoPoint(0.0, 0.0),
            GeoPoint(-33.8688, 151.2093),
            GeoPoint(64.1466, -21.9426),
            GeoPoint(-54.8019, -68.3030),
        )
        for (p in samples) {
            val offset = cam.project(p)
            val back = cam.unproject(offset)
            assertTrue(abs(back.lat - p.lat) < 1e-3, "lat round-trip failed for $p -> $back")
            val lonDiff = abs(MapCameraState.shortestLongitudeDelta(p.lon, back.lon))
            assertTrue(lonDiff < 1e-3, "lon round-trip failed for $p -> $back")
        }
    }

    @Test
    fun horizontalWrapAcrossAntimeridianIsContinuous() {
        val cam = camera(lat = -17.7, lon = 179.0, zoom = 6.0)
        val westOfDateLine = GeoPoint(-17.7, 178.0)
        val eastOfDateLine = GeoPoint(-17.7, -179.0)

        val pWest = cam.project(westOfDateLine)
        val pEast = cam.project(eastOfDateLine)

        // -179° is 2° east of camera center (179°), while 178° is 1° west of center.
        assertTrue(pWest.x < cam.viewportCenter.x, "178°E should project west of 179°E center")
        assertTrue(pEast.x > cam.viewportCenter.x, "179°W should project east of 179°E center")
        assertTrue(abs(pEast.x - pWest.x) < 250f, "points 3° apart across ±180° must stay adjacent")

        // Round-trip across ±180°
        val back = cam.unproject(pEast)
        assertTrue(abs(back.lat - eastOfDateLine.lat) < 1e-3)
        assertTrue(abs(MapCameraState.shortestLongitudeDelta(eastOfDateLine.lon, back.lon)) < 1e-3)

        // Visible bounds cross the antimeridian (west > east)
        val bounds = cam.visibleBounds
        assertTrue(bounds.crossesAntimeridian, "expected antimeridian-crossing bounds, got $bounds")
        assertTrue(bounds.contains(westOfDateLine))
        assertTrue(bounds.contains(eastOfDateLine))

        // Panning east past +180° wraps cleanly to negative longitude
        cam.panBy(Offset(-200f, 0f))
        assertTrue(cam.center.lon < 0.0 && cam.center.lon >= -180.0, "expected wrapped negative lon, got ${cam.center.lon}")

        // Panning west past -180° wraps cleanly back to positive longitude
        cam.panBy(Offset(200f, 0f))
        assertTrue(cam.center.lon > 170.0 && cam.center.lon <= 180.0, "expected wrapped positive lon, got ${cam.center.lon}")

        // World copies cover both sides of the antimeridian
        val copies = visibleWorldCopies(cam, cam.viewportSize.width.toFloat())
        assertTrue(copies.contains(0) && (copies.contains(1) || copies.contains(-1)), "copies=$copies")
    }

    @Test
    fun fitBoundsAcrossAntimeridianCentersAndContainsCorners() {
        val cam = camera(lat = 0.0, lon = 0.0, zoom = 2.0, width = 800, height = 600)
        // Fiji (177°E) to Samoa (171°W): 12° longitude span crossing ±180°
        val fijiSamoa = GeoBounds(south = -21.0, west = 177.0, north = -13.0, east = -171.0)
        cam.fit(fijiSamoa, padding = 24.dp)

        // Center should be near ±180° (177 + 6 = 183 -> -177°), NOT near 3°E!
        val distToExpectedLon = abs(MapCameraState.shortestLongitudeDelta(cam.center.lon, -177.0))
        assertTrue(distToExpectedLon < 0.5, "expected center near -177°, got ${cam.center.lon}")
        assertTrue(cam.zoom > 4.0, "expected zoomed in for 12° span, got ${cam.zoom}")

        val visible = cam.visibleBounds
        assertTrue(visible.contains(-21.0, 177.0), "SW corner must be visible in $visible")
        assertTrue(visible.contains(-13.0, -171.0), "NE corner must be visible in $visible")
    }

    @Test
    fun fitNormalBoundsRespectsPadding() {
        val cam = camera(width = 800, height = 600)
        val europe = GeoBounds(south = 42.0, west = -5.0, north = 55.0, east = 20.0)
        cam.fit(europe, padding = 40.dp)

        val sw = cam.project(GeoPoint(europe.south, europe.west))
        val ne = cam.project(GeoPoint(europe.north, europe.east))
        assertTrue(sw.x >= 39f && ne.x <= 761f, "horizontal padding violated: sw=$sw ne=$ne")
        assertTrue(ne.y >= 39f && sw.y <= 561f, "vertical padding violated: sw=$sw ne=$ne")
    }

    @Test
    fun zoomClampsToPinnedRange() {
        val low = MapCameraState(GeoPoint(0.0, 0.0), zoom = -5.0)
        assertEquals(MapCameraState.MIN_ZOOM, low.zoom)

        val high = MapCameraState(GeoPoint(0.0, 0.0), zoom = 99.0)
        assertEquals(MapCameraState.MAX_ZOOM, high.zoom)

        val nan = MapCameraState(GeoPoint(0.0, 0.0), zoom = Double.NaN)
        assertEquals(MapCameraState.DEFAULT_ZOOM, nan.zoom)

        val cam = camera(zoom = 1.5)
        cam.zoomTo(0.1)
        assertEquals(MapCameraState.MIN_ZOOM, cam.zoom)
        assertFalse(cam.zoomTo(0.1), "clamped zoom should report no change")

        cam.zoomTo(25.0)
        assertEquals(MapCameraState.MAX_ZOOM, cam.zoom)
        assertFalse(cam.zoomBy(2.0), "zooming past MAX_ZOOM should report no change")
    }

    @Test
    fun keyboardAndWheelControlsMoveAndZoomAroundPointer() {
        assertEquals(MapKeyboardAction.PAN_UP, mapKeyToAction(Key.DirectionUp))
        assertEquals(MapKeyboardAction.PAN_DOWN, mapKeyToAction(Key.DirectionDown))
        assertEquals(MapKeyboardAction.PAN_LEFT, mapKeyToAction(Key.DirectionLeft))
        assertEquals(MapKeyboardAction.PAN_RIGHT, mapKeyToAction(Key.DirectionRight))
        assertEquals(MapKeyboardAction.ZOOM_IN, mapKeyToAction(Key.Plus))
        assertEquals(MapKeyboardAction.ZOOM_IN, mapKeyToAction(Key.Equals))
        assertEquals(MapKeyboardAction.ZOOM_OUT, mapKeyToAction(Key.Minus))
        assertNull(mapKeyToAction(Key.A))

        val cam = camera(lat = 40.0, lon = 10.0, zoom = 5.0)
        val initialLat = cam.center.lat
        val initialLon = cam.center.lon

        assertTrue(cam.applyKeyboardAction(MapKeyboardAction.PAN_UP))
        assertTrue(cam.center.lat > initialLat)
        assertTrue(cam.applyKeyboardAction(MapKeyboardAction.PAN_RIGHT))
        assertTrue(cam.center.lon > initialLon)
        assertTrue(cam.applyKeyboardAction(MapKeyboardAction.ZOOM_IN))
        assertEquals(6.0, cam.zoom, 1e-6)
        assertTrue(cam.applyKeyboardAction(MapKeyboardAction.ZOOM_OUT))
        assertEquals(5.0, cam.zoom, 1e-6)

        // Wheel scroll up zooms in while anchoring the pointer's geographic coordinate.
        val pointer = Offset(200f, 150f)
        val geoBefore = cam.unproject(pointer)
        assertTrue(cam.applyWheelScroll(-1f, pointer))
        assertTrue(cam.zoom > 5.0)
        val geoAfter = cam.unproject(pointer)
        assertTrue(abs(geoAfter.lat - geoBefore.lat) < 1e-2, "wheel zoom must anchor pointer lat")
        assertTrue(abs(MapCameraState.shortestLongitudeDelta(geoBefore.lon, geoAfter.lon)) < 1e-2)

        // Wheel scroll down zooms out.
        val zoomBeforeOut = cam.zoom
        assertTrue(cam.applyWheelScroll(1f, pointer))
        assertTrue(cam.zoom < zoomBeforeOut)
    }

    @Test
    fun settleFiresOncePerGestureEndAndOnIntegerZoomChange() {
        val cam = camera(lat = 45.0, lon = 15.0, zoom = 4.2)
        val tracker = MapSettleTracker()
        val settles = mutableListOf<Pair<GeoBounds, Int>>()
        val record: (GeoBounds, Int) -> Unit = { b, z -> settles.add(b to z) }

        tracker.seedInitial(cam.visibleBounds, cam.integerZoom)

        // 50 pan frames at the same integer zoom: zero settle calls during pan
        repeat(50) {
            cam.panBy(Offset(3f, -1f))
            tracker.onInteractionFrame(cam.visibleBounds, cam.integerZoom, record)
        }
        assertEquals(0, settles.size, "panning must not fire per-frame settle queries")

        // Gesture ends: fires exactly once
        tracker.onGestureEnd(cam.visibleBounds, cam.integerZoom, record)
        assertEquals(1, settles.size, "gesture end must fire settle once")

        // Calling onGestureEnd again with no change does not duplicate
        tracker.onGestureEnd(cam.visibleBounds, cam.integerZoom, record)
        assertEquals(1, settles.size, "duplicate gesture end without movement must not refire")

        // Crossing integer zoom from 4 -> 5 during pinch fires once
        cam.zoomTo(4.8)
        tracker.onInteractionFrame(cam.visibleBounds, cam.integerZoom, record)
        assertEquals(1, settles.size, "fractional zoom within same integer bucket must not fire")

        cam.zoomTo(5.1)
        tracker.onInteractionFrame(cam.visibleBounds, cam.integerZoom, record)
        assertEquals(2, settles.size, "crossing integer zoom must fire once")
        assertEquals(5, settles.last().second)

        // Lifting finger right after integer-zoom settle without further change does not double-fire
        tracker.onGestureEnd(cam.visibleBounds, cam.integerZoom, record)
        assertEquals(2, settles.size)
    }

    @Test
    fun twoThousandNodesPanWithoutPerFrameQuery() {
        val cam = camera(lat = 20.0, lon = 0.0, zoom = 3.0, width = 1000, height = 700)
        val nodes = List(2_000) { i ->
            val lat = -60.0 + (i % 120) * 1.0
            val lon = -180.0 + ((i * 37) % 360) * 1.0
            MapNode.Place(id = "place-$i", anchor = GeoPoint(lat, lon))
        }
        val tracker = MapSettleTracker()
        var queryCount = 0
        tracker.seedInitial(cam.visibleBounds, cam.integerZoom)

        repeat(60) {
            cam.panBy(Offset(-4f, 1.5f))
            tracker.onInteractionFrame(cam.visibleBounds, cam.integerZoom) { _, _ -> queryCount++ }
            val visible = visiblePositionedNodes(
                orderedNodes = nodes,
                camera = cam,
                viewportWidthPx = cam.viewportSize.width.toFloat(),
                viewportHeightPx = cam.viewportSize.height.toFloat(),
                selectedId = null,
            )
            assertTrue(visible.isNotEmpty())
        }
        assertEquals(0, queryCount, "panning 2,000 nodes must not trigger per-frame queries")

        tracker.onGestureEnd(cam.visibleBounds, cam.integerZoom) { _, _ -> queryCount++ }
        assertEquals(1, queryCount, "gesture end triggers exactly one query")
    }

    @Test
    fun focusOrderFollowsProminenceAndEveryNodeHasContentDescription() {
        val cam = camera(lat = 48.0, lon = 10.0, zoom = 4.0)
        val nLow = MapNode.Place("low", GeoPoint(48.0, 10.0))
        val nTop = MapNode.Place("top", GeoPoint(48.5, 10.5))
        val nCluster = MapNode.Cluster(
            key = "4/8/5",
            lat = 47.5,
            lon = 9.5,
            total = 12,
            been = 4,
            want = 2,
            topPlaceId = "mid",
            bounds = GeoBounds(47.0, 9.0, 48.0, 10.0),
        )
        val metaMap = mapOf<MapNode, MapNodeMetadata>(
            nLow to MapNodeMetadata(name = "Quiet Chapel", prominence = 900, inkState = InkState.GHOST),
            nTop to MapNodeMetadata(name = "Eiffel Tower", prominence = 1, inkState = InkState.INKED),
            nCluster to MapNodeMetadata(name = "Alps Highlights", prominence = 50),
        )

        val ordered = orderNodesByProminence(listOf(nLow, nCluster, nTop)) { metaMap[it] }
        assertEquals(listOf(nTop, nCluster, nLow), ordered)

        val visible = visiblePositionedNodes(
            orderedNodes = ordered,
            camera = cam,
            viewportWidthPx = cam.viewportSize.width.toFloat(),
            viewportHeightPx = cam.viewportSize.height.toFloat(),
            selectedId = "top",
            nodeMetadata = { metaMap[it] },
        )
        assertEquals(listOf(nTop, nCluster, nLow), visible.map { it.node })
        for (item in visible) {
            assertTrue(item.description.isNotBlank(), "node ${item.node} missing contentDescription")
        }
        assertTrue(visible[0].description.contains("Eiffel Tower"))
        assertTrue(visible[0].description.contains("selected"))
        assertTrue(visible[1].description.contains("12 places"))
        assertTrue(visible[1].description.contains("4 visited"))

        // Hit-testing returns the tapped node
        val tapOnTop = cam.project(GeoPoint(48.5, 10.5))
        val hit = hitTestMapNode(tapOnTop, ordered, cam, placeHitRadiusPx = 18f, clusterHitRadiusPx = 24f)
        assertNotNull(hit)
        assertEquals(nTop, hit)
    }

    @Test
    fun selectedMarkerWinsOnlyOnEqualDistanceNotAtAnotherMarkersCenter() {
        val cam = camera(zoom = 8.0)
        val center = cam.project(GeoPoint(20.0, 0.0))
        val selected = MapNode.Place("selected", cam.unproject(center + Offset(16f, 0f)))
        val nearest = MapNode.Place("nearest", cam.unproject(center))
        assertEquals(nearest, hitTestMapNode(center, listOf(selected, nearest), cam, 24f, 24f, "selected"))
        val tied = MapNode.Place("tied", nearest.anchor)
        assertEquals(tied, hitTestMapNode(center, listOf(nearest, tied), cam, 24f, 24f, "tied"))
        assertEquals(nearest, hitTestMapNode(center, listOf(nearest, tied), cam, 24f, 24f))
    }

    @Test
    fun basemapFallsBackToAtlasBelowZoomFourOrWhenOsmUnavailable() {
        assertEquals(Basemap.ATLAS, resolveEffectiveBasemap(Basemap.ATLAS, zoom = 10.0, osmAvailable = true))
        assertEquals(Basemap.ATLAS, resolveEffectiveBasemap(Basemap.OSM, zoom = 3.4, osmAvailable = true))
        assertEquals(Basemap.ATLAS, resolveEffectiveBasemap(Basemap.OSM, zoom = 10.0, osmAvailable = false))
        assertEquals(Basemap.OSM, resolveEffectiveBasemap(Basemap.OSM, zoom = 3.5, osmAvailable = true))
        assertEquals(Basemap.OSM, resolveEffectiveBasemap(Basemap.OSM, zoom = 4.0, osmAvailable = true))
    }

    @Test
    fun frameProjectionMatchesSinglePointAcrossDateLineAndRefreshesBetweenFrames() {
        val cam = camera(lat = -17.7, lon = 179.0, zoom = 5.5, density = 2f)
        val points = listOf(GeoPoint(-17.7, -179.9), GeoPoint(-17.7, 178.0), GeoPoint(85.0, 0.0))
        val before = points.map(cam::project)
        val firstFrame = cam.projector()
        assertEquals(before, points.map(firstFrame))

        cam.moveTo(GeoPoint(52.0, 21.0), 8.0)
        cam.updateViewport(IntSize(390, 844), 1f)
        val after = points.map(cam::project)
        assertFalse(before == after)
        assertEquals(after, points.map(cam.projector()))
        assertEquals(before, points.map(firstFrame))
    }
}
