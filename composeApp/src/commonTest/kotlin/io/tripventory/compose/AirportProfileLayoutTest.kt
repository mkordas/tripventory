package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AirportProfileLayoutTest {
    @Test
    fun `weather inline accounts for scaled text and long translated labels`() {
        assertTrue(airportWeatherUsesInline(280f, 1f, 60f, 100f))
        assertFalse(airportWeatherUsesInline(280f, 1f, 130f, 110f))
        assertFalse(airportWeatherUsesInline(280f, 2f, 120f, 180f))
        assertFalse(airportWeatherUsesInline(220f, 1f, 40f, 80f))
        assertTrue(airportWeatherUsesInline(600f, 2f, 120f, 180f))
    }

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
