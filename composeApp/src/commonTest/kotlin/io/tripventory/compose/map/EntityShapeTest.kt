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
    fun `invalid coordinates are dropped instead of crashing the card`() {
        val shape = EntityShape.of(EntityGeometryDto(points = listOf(GeoPointDto(95.0, 0.0), GeoPointDto(10.0, 20.0))))
        assertEquals(1, shape.points.size)
    }
}
