package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Weather right now at one airport; [conditionKey] is a UiText key. */
data class AirportWeather(val temperatureC: Double, val windKmh: Double, val conditionKey: String)

fun interface AirportWeatherSource {
    /** null when the weather cannot be fetched (offline, provider down): the page then says so and stays usable. */
    suspend fun current(latitude: Double, longitude: Double): AirportWeather?
}

@Serializable
private data class OpenMeteoResponse(val current: OpenMeteoCurrent? = null)

@Serializable
private data class OpenMeteoCurrent(
    val temperature_2m: Double? = null,
    val wind_speed_10m: Double? = null,
    val weather_code: Int? = null
)

private val weatherJson = Json { ignoreUnknownKeys = true }

/** Parses an Open-Meteo `current` answer; anything incomplete is treated as unavailable. */
internal fun parseOpenMeteo(body: String): AirportWeather? {
    val current = runCatching { weatherJson.decodeFromString<OpenMeteoResponse>(body).current }.getOrNull() ?: return null
    return AirportWeather(
        temperatureC = current.temperature_2m ?: return null,
        windKmh = current.wind_speed_10m ?: 0.0,
        conditionKey = weatherConditionKey(current.weather_code ?: return null)
    )
}

/** WMO weather interpretation codes grouped into the few conditions the page names. */
internal fun weatherConditionKey(code: Int): String = when (code) {
    0 -> UiText.WEATHER_CLEAR
    1, 2, 3 -> UiText.WEATHER_CLOUDY
    45, 48 -> UiText.WEATHER_FOG
    in 51..57 -> UiText.WEATHER_DRIZZLE
    in 61..67, in 80..82 -> UiText.WEATHER_RAIN
    in 71..77, 85, 86 -> UiText.WEATHER_SNOW
    in 95..99 -> UiText.WEATHER_THUNDER
    else -> UiText.WEATHER_CLOUDY
}

/**
 * Open-Meteo (no key, CORS enabled). Only the airport's public coordinates are sent: no account, flight or booking data.
 * It is called only when the user asks for the weather.
 */
internal class OpenMeteoWeatherSource(
    private val client: HttpClient = HttpClient(),
    private val baseUrl: String = "https://api.open-meteo.com"
) : AirportWeatherSource {
    override suspend fun current(latitude: Double, longitude: Double): AirportWeather? = runCatching {
        val body = client.get("$baseUrl/v1/forecast") {
            parameter("latitude", latitude)
            parameter("longitude", longitude)
            parameter("current", "temperature_2m,wind_speed_10m,weather_code")
        }.bodyAsText()
        parseOpenMeteo(body)
    }.getOrNull()
}
