package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AirportProfileLayoutTest {
    @Test
    fun `bento is available only when content and scaled text fit`() {
        assertFalse(airportProfileUsesBento(390f, 1f))
        assertFalse(airportProfileUsesBento(719f, 1f))
        assertTrue(airportProfileUsesBento(720f, 1f))
        assertTrue(airportProfileUsesBento(1000f, 1f))
        assertFalse(airportProfileUsesBento(1000f, 1.5f))
        assertFalse(airportProfileUsesBento(1280f, 2f))
        assertTrue(airportProfileUsesBento(1440f, 2f))
        assertFalse(airportProfileUsesBento(600f, 0.8f))
    }
}
