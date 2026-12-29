package io.tripventory.compose.explore

import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.explore.map.EarthSightGeometry
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.MapNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExploreSightMapTest {
    private fun sight(id: String, lat: Double?, lon: Double?, art: String?) = SightCatalogItemDto(
        catalogEntryId = id, geoEntityId = id, rank = 1, categoryCode = "MOUNTAIN",
        name = id, illustrationAssetKey = art, visited = false, latitude = lat, longitude = lon,
    )

    @Test
    fun searchFitsRegionalContextOnPhoneAndDesktop() {
        val matterhorn = GeoPoint(45.9766, 7.6585)
        for (size in listOf(IntSize(320, 204), IntSize(900, 232))) {
            val camera = MapCameraState()
            camera.updateViewport(size, 1f)
            fitSightSearch(camera, listOf(matterhorn))
            assertEquals(5.0, camera.zoom)
            assertTrue(kotlin.math.abs(camera.center.lat - matterhorn.lat) < 0.000001)
            assertTrue(kotlin.math.abs(camera.center.lon - matterhorn.lon) < 0.000001)
            assertTrue(camera.visibleBounds.north - camera.visibleBounds.south > 5.0)
            fitSightSearch(camera, listOf(matterhorn, GeoPoint(45.99, 7.66)))
            assertTrue(camera.zoom <= 6.0)
            val previous = camera.center to camera.zoom
            fitSightSearch(camera, emptyList())
            assertEquals(previous, camera.center to camera.zoom)
        }
    }

    @Test
    fun viewportResizeDoesNotReframeAnUnchangedSearchAfterTheUserPans() {
        val camera = MapCameraState()
        val mount = GeoPoint(45.97, 7.66)
        val results = listOf(mount)
        camera.updateViewport(IntSize(320, 256), 1f)
        fitChangedSightSearch(camera, "", emptyList(), "matterhorn", results)

        camera.moveTo(GeoPoint(48.0, 10.0), 5.0)
        camera.updateViewport(IntSize(800, 360), 1f)
        val panned = camera.center to camera.zoom
        fitChangedSightSearch(camera, "matterhorn", results, "matterhorn", results)
        assertEquals(panned, camera.center to camera.zoom)

        val newPoint = GeoPoint(48.85, 2.35)
        fitChangedSightSearch(camera, "matterhorn", results, "matterhorn", listOf(newPoint))
        assertTrue(kotlin.math.abs(newPoint.lon - camera.center.lon) < 0.000001)
    }

    @Test
    fun embeddedMapNeverRepeatsTheWorldAtInitialZoomOrAfterResizeAndReset() {
        val camera = MapCameraState(zoom = 1.0, preventRepeatedWorld = true)
        for (size in listOf(IntSize(320, 256), IntSize(976, 360), IntSize(1200, 360))) {
            camera.updateViewport(size, 1f)
            camera.moveTo(GeoPoint(15.0, 0.0), 1.0)
            assertTrue(camera.worldSizePx >= size.width - 0.000001)
            camera.zoomTo(1.0)
            assertTrue(camera.worldSizePx >= size.width - 0.000001)
            assertEquals(camera.minimumZoom, camera.zoom)
        }
        camera.updateViewport(IntSize(1952, 720), 2f)
        camera.moveTo(GeoPoint(15.0, 0.0), 1.0)
        assertTrue(camera.worldSizePx >= 1952 - 0.000001)
        camera.updateViewport(IntSize(320, 256), 1f)
        assertEquals(1.0, camera.zoom)
        camera.moveTo(GeoPoint(15.0, 0.0), 5.0)
        camera.updateViewport(IntSize(976, 360), 1f)
        assertEquals(5.0, camera.zoom)
        val ordinary = MapCameraState(zoom = 1.0)
        ordinary.updateViewport(IntSize(976, 360), 1f)
        assertEquals(1.0, ordinary.zoom)
    }

    @Test
    fun wideOverviewFramesTheNorthernAndSouthernContinentsWithoutWorldCopies() {
        for (width in listOf(520, 768, 976, 1200)) {
            for (density in listOf(1f, 2f)) {
                val camera = MapCameraState(zoom = 1.0, preventRepeatedWorld = true)
                camera.updateViewport(
                    IntSize((width * density).toInt(), (sightOverviewHeightDp(width.toFloat()) * density).toInt()),
                    density,
                )
                resetSightOverview(camera)
                assertTrue(camera.visibleBounds.north >= 84.0, "Greenland must fit at width $width")
                assertTrue(camera.visibleBounds.south <= -57.0, "Patagonia must fit at width $width")
                assertTrue(camera.worldSizePx >= camera.viewportSize.width - 0.000001)
                assertEquals(0.0, camera.center.lon)
                camera.moveTo(GeoPoint(45.0, 8.0), 5.0)
                resetSightOverview(camera)
                assertEquals(camera.minimumZoom, camera.zoom)
                assertTrue(camera.visibleBounds.north >= 84.0)
            }
        }
        assertEquals(256f, sightOverviewHeightDp(326f))
    }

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

    private fun dto(lat: Double, lon: Double) = GeoPointDto(lat, lon)

    private fun framed(shape: SightShape, maxZoom: Double = MapCameraState.MAX_ZOOM): MapCameraState {
        val camera = MapCameraState(preventRepeatedWorld = true)
        camera.updateViewport(IntSize(360, 500), 1f)
        frameSight(camera, shape, maxZoom)
        return camera
    }

    private fun assertVisible(camera: MapCameraState, points: List<GeoPoint>) = points.forEach {
        val at = camera.project(it)
        assertTrue(at.x in 0f..360f && at.y in 0f..500f, "$it is outside the viewport at $at")
    }

    @Test
    fun mountainPointAndCityOutlineFrameTheirOwnGeometry() {
        val mountain = sightShape(EntityGeometryDto(points = listOf(dto(45.9766, 7.6585))))
        assertIs<EarthSightGeometry.Point>(sightFrameGeometry(mountain))
        val close = framed(mountain)
        assertEquals(MapCameraState.SINGLE_POINT_FIT_ZOOM, close.zoom)
        assertVisible(close, mountain.all)
        // Atlas alone is blank close up, so its frame stays at country context.
        assertEquals(6.0, framed(mountain, maxZoom = 6.0).zoom)

        val city = sightShape(EntityGeometryDto(outlines = listOf(listOf(
            dto(41.88, 12.47), dto(41.91, 12.47), dto(41.91, 12.51), dto(41.88, 12.51),
        ))))
        assertIs<EarthSightGeometry.Polygon>(sightFrameGeometry(city))
        assertVisible(framed(city), city.all)
    }

    @Test
    fun islandsAcrossTheSeamAreBoxedRatherThanReadAsHoles() {
        val island = sightShape(EntityGeometryDto(outlines = listOf(
            listOf(dto(-16.9, 179.8), dto(-16.7, 179.9), dto(-16.9, 179.95)),
            listOf(dto(-16.8, -179.9), dto(-16.6, -179.8), dto(-16.8, -179.7)),
        )))
        assertIs<EarthSightGeometry.Bounds>(sightFrameGeometry(island))
        assertVisible(framed(island), island.all)
    }

    @Test
    fun missingOrInvalidGeometryOffersNothingToExpand() {
        val missing = sightShape(EntityGeometryDto())
        val invalid = sightShape(EntityGeometryDto(points = listOf(dto(95.0, 7.0)),
            outlines = listOf(listOf(dto(1.0, 1.0), dto(2.0, 2.0)))))
        for (shape in listOf(missing, invalid)) {
            assertTrue(shape.all.isEmpty())
            assertNull(sightFrameGeometry(shape))
        }
    }
}
