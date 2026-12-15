package io.tripventory.compose

import io.tripventory.compose.map.FlightRouteViewport
import io.tripventory.shared.domain.GeoCoordinate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FlightDetailSupportTest {
    @Test
    fun `open meteo answer becomes a weather reading`() {
        val weather = parseOpenMeteo("""{"latitude":47.6,"current":{"time":"2026-12-07T10:00","temperature_2m":3.4,"wind_speed_10m":12.2,"weather_code":61}}""")
        assertNotNull(weather)
        assertEquals(3.4, weather.temperatureC)
        assertEquals(UiTextAviation.WEATHER_RAIN, weather.conditionKey)
        assertNull(weather.apparentTemperatureC)
        assertNull(weather.windGustKmh)
        assertNull(weather.humidityPercent)
    }

    @Test
    fun `extra current weather metrics are optional and validated independently`() {
        val weather = assertNotNull(parseOpenMeteo("""{"current":{"temperature_2m":4.0,"wind_speed_10m":12.0,"weather_code":2,"apparent_temperature":1.0,"wind_gusts_10m":22.0,"relative_humidity_2m":84}}"""))
        assertEquals(1.0, weather.apparentTemperatureC)
        assertEquals(22.0, weather.windGustKmh)
        assertEquals(84.0, weather.humidityPercent)
        val invalid = assertNotNull(parseOpenMeteo("""{"current":{"temperature_2m":4.0,"wind_speed_10m":12.0,"weather_code":2,"wind_gusts_10m":-1.0,"relative_humidity_2m":101}}"""))
        assertNull(invalid.windGustKmh)
        assertNull(invalid.humidityPercent)
        val zero = assertNotNull(parseOpenMeteo("""{"current":{"temperature_2m":4.0,"wind_speed_10m":0.0,"weather_code":2,"apparent_temperature":0.0,"wind_gusts_10m":0.0,"relative_humidity_2m":0}}"""))
        assertEquals(0.0, zero.apparentTemperatureC)
        assertEquals(0.0, zero.windGustKmh)
        assertEquals(0.0, zero.humidityPercent)
    }

    @Test
    fun `incomplete or broken weather answers are unavailable`() {
        assertNull(parseOpenMeteo("""{"current":{"wind_speed_10m":5.0}}"""))
        assertNull(parseOpenMeteo("""{"current":{"temperature_2m":4.0,"weather_code":2}}"""))
        assertNull(parseOpenMeteo("""{"current":{"temperature_2m":4.0,"wind_speed_10m":-1.0,"weather_code":2}}"""))
        assertEquals(0.0, parseOpenMeteo("""{"current":{"temperature_2m":4.0,"wind_speed_10m":0.0,"weather_code":2}}""")?.windKmh)
        assertNull(parseOpenMeteo("not json"))
        assertNull(parseOpenMeteo("{}"))
    }

    @Test
    fun `weather codes map to the few named conditions`() {
        assertEquals(UiTextAviation.WEATHER_CLEAR, weatherConditionKey(0))
        assertEquals(UiTextAviation.WEATHER_SNOW, weatherConditionKey(73))
        assertEquals(UiTextAviation.WEATHER_THUNDER, weatherConditionKey(95))
        assertEquals(UiTextAviation.WEATHER_FOG, weatherConditionKey(45))
    }

    @Test
    fun `a short flight zooms in much more than an intercontinental one`() {
        val basel = GeoCoordinate(47.59, 7.53)
        val krakow = GeoCoordinate(50.08, 19.78)
        val newYork = GeoCoordinate(40.64, -73.78)
        val short = FlightRouteViewport.fit(listOf(basel, krakow), 800f, 400f)
        val long = FlightRouteViewport.fit(listOf(krakow, newYork), 800f, 400f)
        assertTrue(short.zoom > long.zoom, "${short.zoom} vs ${long.zoom}")
        assertTrue(long.zoom >= 1f)
        assertEquals(FlightRouteViewport(1f, 0f, 0f), FlightRouteViewport.fit(emptyList(), 800f, 400f))
    }
}
