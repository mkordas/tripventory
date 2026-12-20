package io.tripventory.compose.explore

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaceCoordinateCopyTest {
    @Test
    fun onlyActiveAttractionsCanCopyCatalogueCoordinates() {
        assertTrue(canCopyCatalogueCoordinate("ATTRACTION", "ACTIVE"))
        for (entityType in listOf("CITY", "AIRPORT", "COUNTRY", "TERRITORY")) {
            assertFalse(canCopyCatalogueCoordinate(entityType, "ACTIVE"), entityType)
        }
        for (status in listOf("DRAFT", "RETIRED", "ARCHIVED", null)) {
            assertFalse(canCopyCatalogueCoordinate("ATTRACTION", status), status ?: "missing status")
        }
    }

    @Test
    fun formatsPortableDecimalDegrees() {
        assertEquals("41.890251, 12.492373", catalogueCoordinateText(41.8902512, 12.4923733))
        assertEquals("0, -180", catalogueCoordinateText(-0.0, -180.0))
    }

    @Test
    fun rejectsInvalidCoordinates() {
        assertNull(catalogueCoordinateText(Double.NaN, 15.0))
        assertNull(catalogueCoordinateText(90.001, -1.0))
        assertNull(catalogueCoordinateText(1.0, Double.POSITIVE_INFINITY))
    }
}
