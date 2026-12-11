package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals

class MapLinksTest {
    @Test fun googleMapsPinsTheExactPoint() {
        assertEquals("https://www.google.com/maps/search/?api=1&query=45.9764,7.6586", MapLinks.googleMapsUrl(45.9764, 7.6586))
        assertEquals("https://www.google.com/maps/search/?api=1&query=-24.7625,15.2929", MapLinks.googleMapsUrl(-24.7625, 15.2929))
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
