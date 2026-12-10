package io.tripventory.compose.map

import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EntityShapeTest {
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
