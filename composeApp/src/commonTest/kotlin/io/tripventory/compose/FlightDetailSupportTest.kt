package io.tripventory.compose

import io.tripventory.compose.map.FlightRouteViewport
import io.tripventory.shared.domain.GeoCoordinate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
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
    fun `day night and unknown phase are decoded without guessing`() {
        fun reading(phase: String) = assertNotNull(parseOpenMeteo("""{"current":{"temperature_2m":4.0,"wind_speed_10m":12.0,"weather_code":0$phase}}"""))
        assertEquals(true, reading(",\"is_day\":1").isDay)
        assertEquals(false, reading(",\"is_day\":0").isDay)
        assertNull(reading(",\"is_day\":2").isDay)
        assertNull(reading("").isDay)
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
        for (code in listOf(-1, 4, 52, 62, 76, 97, 100)) assertEquals(UiTextAviation.WEATHER_UNKNOWN, weatherConditionKey(code))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `weather refresh retries after a failure and clears unavailable data`() = runTest {
        val good = AirportWeather(4.0, 12.0, UiTextAviation.WEATHER_CLOUDY)
        val readings = mutableListOf<AirportWeather?>()
        var calls = 0
        val source = AirportWeatherSource { _, _ ->
            when (++calls) {
                1 -> good
                2 -> null
                3 -> {
                    delay(WEATHER_REQUEST_TIMEOUT_MS * 2)
                    good
                }
                else -> good
            }
        }
        val job = backgroundScope.launch { observeAirportWeather(source, 50.0, 19.0, readings::add) }
        runCurrent()
        assertEquals(listOf<AirportWeather?>(good), readings)
        advanceTimeBy(WEATHER_REFRESH_MS)
        runCurrent()
        assertEquals(listOf(good, null), readings)
        advanceTimeBy(WEATHER_REFRESH_MS + WEATHER_REQUEST_TIMEOUT_MS)
        runCurrent()
        assertEquals(listOf(good, null, null), readings)
        advanceTimeBy(WEATHER_REFRESH_MS)
        runCurrent()
        assertEquals(listOf(good, null, null, good), readings)
        job.cancel()
        advanceTimeBy(WEATHER_REFRESH_MS * 2)
        assertEquals(4, calls)
    }

    @Test
    fun `missing airport coordinates never call the weather provider`() = runTest {
        val readings = mutableListOf<AirportWeather?>()
        observeAirportWeather(AirportWeatherSource { _, _ -> error("unexpected request") }, null, 19.0, readings::add)
        assertEquals(listOf<AirportWeather?>(null), readings)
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
