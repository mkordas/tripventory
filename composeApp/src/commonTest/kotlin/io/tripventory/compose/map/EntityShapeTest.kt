package io.tripventory.compose.map

import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EntityShapeTest {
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
