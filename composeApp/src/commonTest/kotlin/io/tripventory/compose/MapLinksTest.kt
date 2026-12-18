package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MapLinksTest {
    @Test fun googleMapsPinsTheExactPoint() {
        assertEquals("https://www.google.com/maps/search/?api=1&query=45.9764,7.6586", MapLinks.googleMapsUrl(45.9764, 7.6586))
        assertEquals("https://www.google.com/maps/search/?api=1&query=-24.7625,15.2929", MapLinks.googleMapsUrl(-24.7625, 15.2929))
    }

    @Test fun drivingDirectionsKeepEveryStopAndTheReturnLeg() {
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&travelmode=driving&origin=50%2C19&destination=50%2C19&waypoints=49.5%2C20%7C48%2C18",
            MapLinks.googleDrivingDirectionsUrl(listOf(50.0 to 19.0, 49.5 to 20.0, 48.0 to 18.0, 50.0 to 19.0)),
        )
        assertEquals(
            "https://www.google.com/maps/dir/?api=1&travelmode=driving&origin=50%2C19&destination=49%2C18",
            MapLinks.googleDrivingDirectionsUrl(listOf(50.0 to 19.0, 49.0 to 18.0)),
        )
    }

    @Test fun missingInvalidOrOverlongRoutesAreNotSilentlyShortened() {
        assertNull(MapLinks.googleDrivingDirectionsUrl(emptyList()))
        assertNull(MapLinks.googleDrivingDirectionsUrl(listOf(50.0 to 19.0, 50.0 to 19.0)))
        assertNull(MapLinks.googleDrivingDirectionsUrl(listOf(50.0 to 19.0, Double.NaN to 20.0)))
        assertNull(MapLinks.googleDrivingDirectionsUrl(listOf(50.0 to 19.0, 99.0 to 20.0)))
        assertNull(MapLinks.googleDrivingDirectionsUrl(List(6) { it.toDouble() to 19.0 }))
    }

    @Test fun coordinatesNeverUseScientificNotationOrTrailingZeros() {
        assertEquals("0", MapLinks.coordinate(0.0))
        assertEquals("-90", MapLinks.coordinate(-90.0))
        assertEquals("0.00001", MapLinks.coordinate(0.00001))
        assertEquals("-0.1553", MapLinks.coordinate(-0.1553))
        assertEquals("27.9881", MapLinks.coordinate(27.98810000001))
        assertEquals("45.976", MapLinks.coordinate(45.97639, 3))
        assertEquals("-7.6586", MapLinks.coordinate(-7.65864, 4))
    }

    @Test fun labelsArePercentEncodedAsUtf8() {
        assertEquals("H%C3%B6rnli%20Hut", MapLinks.percentEncode("Hörnli Hut"))
        assertEquals(
            "geo:45.9838,7.6724?q=45.9838,7.6724(H%C3%B6rnli%20Hut)",
            MapLinks.geoUri(45.9838, 7.6724, "Hörnli Hut"),
        )
        assertEquals("https://maps.apple.com/?ll=45.9838,7.6724&q=H%C3%B6rnli%20Hut", MapLinks.appleMapsUrl(45.9838, 7.6724, "Hörnli Hut"))
    }
}
