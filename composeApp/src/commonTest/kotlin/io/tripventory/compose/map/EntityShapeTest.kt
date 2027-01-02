package io.tripventory.compose.map

import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EntityShapeTest {
    @Test
    fun `a local official component preserves city scale without borrowing the art marker`() {
        val primary = GeoPointDto(41.8902, 12.4922)
        val shape = EntityShape.of(EntityGeometryDto(
            points = listOf(primary), components = listOf(GeoPointDto(41.90, 12.48)),
        ))
        assertNull(shape.singleLandmarkAnchor())
        assertEquals(shape.points.single(), shape.localAnchor())
        for ((w, h) in listOf(318f to 196f, 434f to 248f)) {
            val view = shape.fitViewport(w, h, attractionContext = true)
            assertFits(shape, view, w, h)
            assertTrue(view.zoom > 400f)
        }
    }

    @Test
    fun `curated Taj Mahal and nearby official component use a single landmark anchor`() {
        val shape = EntityShape.of(EntityGeometryDto(
            points = listOf(GeoPointDto(27.1751, 78.0421)),
            components = listOf(GeoPointDto(27.17417, 78.04222)),
        ))
        assertEquals(shape.points.single(), shape.singleLandmarkAnchor())
        assertEquals(2, shape.all.size, "Underlying catalogue coordinates are retained")
    }

    @Test
    fun `one official component can anchor a place but multiple or distant components cannot`() {
        val single = EntityShape.of(EntityGeometryDto(components = listOf(GeoPointDto(48.0, 2.0))))
        assertEquals(single.components.single(), single.singleLandmarkAnchor())
        val distant = EntityShape.of(EntityGeometryDto(points = listOf(GeoPointDto(48.0, 2.0)), components = listOf(GeoPointDto(49.0, 3.0))))
        assertNull(distant.singleLandmarkAnchor())
        val serial = EntityShape.of(EntityGeometryDto(points = listOf(GeoPointDto(48.0, 2.0)),
            components = listOf(GeoPointDto(48.0, 2.0), GeoPointDto(49.0, 3.0))))
        assertNull(serial.singleLandmarkAnchor())
    }

    @Test
    fun `serial place keeps every component point and no outline`() {
        val shape = EntityShape.of(EntityGeometryDto(components = listOf(GeoPointDto(48.0, 2.0), GeoPointDto(49.0, 3.0), GeoPointDto(50.0, 4.0))))
        assertEquals(3, shape.components.size)
        assertTrue(shape.outlines.isEmpty() && shape.points.isEmpty())
    }

    @Test
    fun `polygon crossing the antimeridian stays on one turn of the world`() {
        val ring = listOf(GeoPointDto(-16.0, 179.0), GeoPointDto(-16.0, -179.0), GeoPointDto(-17.0, -179.0), GeoPointDto(-17.0, 179.0))
        val lons = EntityShape.of(EntityGeometryDto(outlines = listOf(ring))).outlines.single().map { it.longitude }
        assertTrue(lons.max() - lons.min() <= 3.0, "ring must not span the world: $lons")
    }

    @Test
    fun `compact multi-point attraction has regional context without an art anchor`() {
        // Synthetic distinct component near the Machu Picchu primary point: it deliberately
        // cannot use the single-glyph shortcut, just like a compact serial attraction.
        val shape = EntityShape.of(EntityGeometryDto(
            points = listOf(GeoPointDto(-13.1631, -72.545)),
            components = listOf(GeoPointDto(-13.16, -72.54), GeoPointDto(-13.15, -72.53)),
        ))
        assertNull(shape.singleLandmarkAnchor())
        val context = shape.fitViewport(318f, 180f, attractionContext = true)
        val close = shape.fitViewport(318f, 180f, attractionContext = false)
        assertTrue(context.zoom in 1f..25f, "Expected regional scale, got ${context.zoom}")
        assertTrue(context.zoom < close.zoom / 3)
        // Entity cards request the local frame for compact groups. Keep every mapped component.
        val detail = shape.fitViewport(318f, 180f, attractionContext = true, closeLinks = true)
        assertTrue(detail.zoom > 400f)
        assertFits(shape, detail, 318f, 180f)
        assertEquals(3, shape.all.size)
        assertFits(shape, context, 318f, 180f)
        // Nearby regional terrain must have room to appear rather than filling the card
        // with only the land color (test a point four degrees west of the attraction).
        val nearby = WorldMapProjection.projectUnwrapped(-76.545, -13.1631)
        assertTrue(nearby.first * 318f * context.zoom + context.translateX in 0f..318f)
    }

    @Test
    fun `attraction outlines and distant serial components retain all vertices in the viewport`() {
        val shape = EntityShape.of(EntityGeometryDto(
            outlines = listOf(listOf(GeoPointDto(-16.0, 179.0), GeoPointDto(-16.0, -179.0),
                GeoPointDto(-17.0, -179.0), GeoPointDto(-17.0, 179.0))),
            components = listOf(GeoPointDto(-14.0, 175.0), GeoPointDto(-20.0, -175.0)),
        ))
        assertNull(shape.singleLandmarkAnchor())
        assertTrue(shape.all.maxOf { it.longitude } - shape.all.minOf { it.longitude } <= 11.0)
        assertFits(shape, shape.fitViewport(318f, 180f, attractionContext = true), 318f, 180f)
    }

    @Test
    fun `single attractions frame their local area on both card widths`() {
        val shape = EntityShape.of(EntityGeometryDto(points = listOf(GeoPointDto(46.5475, 7.9853))))
        for ((width, height) in listOf(318f to 168f, 430f to 248f)) {
            val view = shape.fitViewport(width, height, attractionContext = true)
            assertFits(shape, view, width, height)
            fun x(lon: Double) = WorldMapProjection.projectUnwrapped(lon, 46.5475).first * width * view.zoom + view.translateX
            assertTrue(x(8.25) in 0f..width)
            assertTrue(x(10.0) > width)
        }
    }

    @Test
    fun `local labels use active neighbours on the same turn of the world`() {
        val anchor = EntityShape.of(EntityGeometryDto(points = listOf(GeoPointDto(0.0, 179.8)))).points.single()
        fun entry(id: String, lon: Double) = PlaceSnapshotEntryDto(id, "ATTRACTION", id, latitude = 0.0, longitude = lon)
        val entries = listOf(entry("self", 179.8), entry("across", -179.9), entry("far", 12.0),
            entry("old", 179.7).copy(lifecycleStatus = "RETIRED"), entry("invalid", 180.1))
        val label = nearbyLandmarks(entries, anchor, "self").single()
        assertEquals("across", label.name)
        assertEquals(0.3, label.lon - anchor.longitude, 0.00001)
    }

    @Test
    fun `local labels use the name in the traveller's language`() {
        val anchor = EntityShape.of(EntityGeometryDto(points = listOf(GeoPointDto(0.0, 0.0)))).points.single()
        val entry = PlaceSnapshotEntryDto(
            "near", "ATTRACTION", "Wawel Castle", latitude = 0.0, longitude = 0.1,
            explore = ExploreMetadata(prominence = 1, localizedNames = mapOf("pl" to "Zamek na Wawelu")),
        )
        assertEquals("Zamek na Wawelu", nearbyLandmarks(listOf(entry), anchor, "self", "pl").single().name)
        assertEquals("Wawel Castle", nearbyLandmarks(listOf(entry), anchor, "self", "de").single().name)
    }

    @Test
    fun `close linked canyons fit on a phone without changing the primary point`() {
        val shape = EntityShape.of(EntityGeometryDto(points = listOf(GeoPointDto(36.8578, -111.3722))))
        val view = shape.fitViewport(318f, 168f, attractionContext = true, closeLinks = true)
        val neighbours = EntityShape.of(EntityGeometryDto(points = listOf(
            GeoPointDto(36.8619, -111.3743), GeoPointDto(36.903154, -111.413446),
        )))
        assertFits(shape, view, 318f, 168f)
        assertFits(neighbours, view, 318f, 168f)
        assertTrue(view.zoom > shape.fitViewport(318f, 168f, true).zoom * 3)
        val dense = shape.fitViewport(954f, 504f, attractionContext = true, closeLinks = true)
        assertFits(neighbours, dense, 954f, 504f)
        assertEquals(view.zoom, dense.zoom, 0.1f, "Local framing must be independent of pixel density")
    }

    @Test
    fun `lone place country context and regional hero remain distinct from close framing`() {
        val shape = EntityShape.of(EntityGeometryDto(points = listOf(GeoPointDto(46.5475, 7.9853))))
        val close = shape.fitViewport(318f, 180f, attractionContext = true, closeLinks = true)
        val country = shape.fitViewport(318f, 180f, attractionContext = true, closeLinks = true, countryScale = true)
        val regional = shape.fitViewport(318f, 180f, attractionContext = true, closeLinks = true, regional = true)
        val regionalAlone = shape.fitViewport(318f, 180f, attractionContext = true, closeLinks = true, regional = true, countryScale = true)
        assertTrue(close.zoom > regional.zoom && regional.zoom > country.zoom)
        assertEquals(regional.zoom, regionalAlone.zoom, 0.001f, "Regional hero retains its explicitly selected scale")
        listOf(close, country, regional, regionalAlone).forEach { assertFits(shape, it, 318f, 180f) }
    }

    private fun assertFits(shape: EntityShape, viewport: FlightRouteViewport, width: Float, height: Float) {
        for (point in shape.all) {
            val (nx, ny) = WorldMapProjection.projectUnwrapped(point.longitude, point.latitude)
            val x = nx * width * viewport.zoom + viewport.translateX
            val y = ny * (width / WorldMapProjection.ASPECT_RATIO) * viewport.zoom + viewport.translateY
            assertTrue(x in 0f..width && y in 0f..height, "Vertex outside context viewport: $point")
        }
    }

    @Test
    fun `invalid coordinates are dropped instead of crashing the card`() {
        val shape = EntityShape.of(EntityGeometryDto(points = listOf(GeoPointDto(95.0, 0.0), GeoPointDto(10.0, 20.0))))
        assertEquals(1, shape.points.size)
    }
}
