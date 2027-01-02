package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Weather right now at one airport; [conditionKey] is a UiText key. */
data class AirportWeather(
    val temperatureC: Double,
    val windKmh: Double,
    val conditionKey: String,
    val apparentTemperatureC: Double? = null,
    val windGustKmh: Double? = null,
    val humidityPercent: Double? = null,
    val isDay: Boolean? = null
)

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
    val weather_code: Int? = null,
    val apparent_temperature: Double? = null,
    val wind_gusts_10m: Double? = null,
    val relative_humidity_2m: Double? = null,
    val is_day: Int? = null
)

private val weatherJson = Json { ignoreUnknownKeys = true }

/** Parses an Open-Meteo `current` answer; anything incomplete is treated as unavailable. */
internal fun parseOpenMeteo(body: String): AirportWeather? {
    val current = runCatching { weatherJson.decodeFromString<OpenMeteoResponse>(body).current }.getOrNull() ?: return null
    return AirportWeather(
        temperatureC = current.temperature_2m?.takeIf { it.isFinite() } ?: return null,
        windKmh = current.wind_speed_10m?.takeIf { it.isFinite() && it >= 0.0 } ?: return null,
        conditionKey = weatherConditionKey(current.weather_code ?: return null),
        apparentTemperatureC = current.apparent_temperature?.takeIf { it.isFinite() },
        windGustKmh = current.wind_gusts_10m?.takeIf { it.isFinite() && it >= 0.0 },
        humidityPercent = current.relative_humidity_2m?.takeIf { it in 0.0..100.0 },
        isDay = when (current.is_day) { 0 -> false; 1 -> true; else -> null }
    )
}

/** WMO weather interpretation codes grouped into the few conditions the page names. */
internal fun weatherConditionKey(code: Int): String = when (code) {
    0 -> UiTextAviation.WEATHER_CLEAR
    1, 2, 3 -> UiTextAviation.WEATHER_CLOUDY
    45, 48 -> UiTextAviation.WEATHER_FOG
    51, 53, 55, 56, 57 -> UiTextAviation.WEATHER_DRIZZLE
    61, 63, 65, 66, 67, 80, 81, 82 -> UiTextAviation.WEATHER_RAIN
    71, 73, 75, 77, 85, 86 -> UiTextAviation.WEATHER_SNOW
    95, 96, 99 -> UiTextAviation.WEATHER_THUNDER
    else -> UiTextAviation.WEATHER_UNKNOWN
}

/**
 * Open-Meteo (no key, CORS enabled). Only the airport's public coordinates are sent: no account, flight or booking data.
 * It is called automatically when a flight or airport page opens; the result is not stored.
 */
internal class OpenMeteoWeatherSource(
    private val client: HttpClient = HttpClient { failLikeNativeWhenRejected() },
    private val baseUrl: String = "https://api.open-meteo.com"
) : AirportWeatherSource {
    override suspend fun current(latitude: Double, longitude: Double): AirportWeather? = try {
        val response = client.get("$baseUrl/v1/forecast") {
            parameter("latitude", latitude)
            parameter("longitude", longitude)
            parameter("current", "temperature_2m,wind_speed_10m,weather_code,apparent_temperature,wind_gusts_10m,relative_humidity_2m,is_day")
            parameter("temperature_unit", "celsius")
            parameter("wind_speed_unit", "kmh")
        }
        if (response.status.value in 200..299) parseOpenMeteo(response.bodyAsText()) else null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    fun close() = client.close()
}

@Composable
internal fun rememberAirportWeatherSource(): AirportWeatherSource {
    val source = remember { OpenMeteoWeatherSource() }
    DisposableEffect(source) { onDispose { source.close() } }
    return source
}

internal const val WEATHER_REFRESH_MS = 15 * 60 * 1000L
internal const val WEATHER_REQUEST_TIMEOUT_MS = 10_000L

/** A failed refresh clears the reading instead of silently presenting old data as current. */
internal suspend fun observeAirportWeather(
    source: AirportWeatherSource,
    latitude: Double?,
    longitude: Double?,
    onReading: (AirportWeather?) -> Unit
) {
    if (latitude == null || longitude == null) {
        onReading(null)
        return
    }
    while (true) {
        val reading = withTimeoutOrNull(WEATHER_REQUEST_TIMEOUT_MS) { source.current(latitude, longitude) }
        currentCoroutineContext().ensureActive()
        onReading(reading)
        delay(WEATHER_REFRESH_MS)
    }
}

/** One "label: 12°C · Clear · wind 8 km/h" line that loads itself from [source] when shown. */
@Composable
internal fun AutoWeatherLine(
    label: String,
    latitude: Double?,
    longitude: Double?,
    source: AirportWeatherSource,
    strings: UiStrings,
    tag: String,
    stacked: Boolean = false,
    render: (@Composable (AirportWeather?, Boolean) -> Unit)? = null
) {
    // null = still loading; a present value with null weather = unavailable.
    var result by remember(latitude, longitude) { mutableStateOf<Pair<AirportWeather?, Boolean>?>(null) }
    val offline = LocalOffline.current
    LaunchedEffect(latitude, longitude, source, offline) {
        if (offline) {
            result = null to true
            return@LaunchedEffect
        }
        result = null
        observeAirportWeather(source, latitude, longitude) { result = it to true }
    }
    val done = result
    if (render != null) {
        render(done?.first, done == null)
        return
    }
    val text = when {
        done == null -> strings.text(UiTextAviation.FLIGHTD_WEATHER_LOADING)
        done.first == null -> strings.text(UiTextAviation.FLIGHTD_WEATHER_UNAVAILABLE)
        else -> strings.text(UiTextAviation.FLIGHTD_WEATHER_LINE, done.first!!.temperatureC.toInt(), strings.text(done.first!!.conditionKey), done.first!!.windKmh.toInt())
    }
    if (stacked) {
        Column(Modifier.testTag(tag), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text,
                style = if (done?.first != null) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                color = if (done?.first != null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    } else {
        Text("$label: $text", modifier = Modifier.testTag(tag))
    }
}
