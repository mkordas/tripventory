package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt

/** A compact comparison tile. The same weather loader serves the airport and flight surfaces. */
@Composable
internal fun FlightWeatherTile(code: String, airport: AirportSnapshotEntryDto?, source: AirportWeatherSource, strings: UiStrings, modifier: Modifier = Modifier) {
    Surface(modifier.testTag("flight-detail-weather-$code"), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.55f)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(listOfNotNull(airport?.cityName?.takeIf { it.isNotBlank() }, code).distinct().joinToString(" · "), style = MaterialTheme.typography.labelLarge)
            AutoWeatherLine(code, airport?.latitude, airport?.longitude, source, strings, "flight-weather-reading-$code", render = { weather, loading ->
                if (weather == null) {
                    Text(strings.text(if (loading) UiTextAviation.FLIGHTD_WEATHER_LOADING else UiTextAviation.FLIGHTD_WEATHER_UNAVAILABLE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val inline = maxWidth >= 224.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                        if (inline) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                FlightWeatherTemperature(code, weather)
                                FlightWeatherSecondary(weather, strings, Modifier.weight(1f))
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                FlightWeatherTemperature(code, weather)
                                FlightWeatherSecondary(weather, strings)
                            }
                        }
                    }
                }
            })
        }
    }
}

@Composable
private fun FlightWeatherTemperature(code: String, weather: AirportWeather) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("${weather.temperatureC.roundToInt()}°C", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("flight-weather-temperature-$code"))
        FlightWeatherGlyph(weather.conditionKey)
    }
}

@Composable
private fun FlightWeatherSecondary(weather: AirportWeather, strings: UiStrings, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(strings.text(weather.conditionKey), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${strings.text(UiTextAviation.AIRPORT_WIND)} · ${weather.windKmh.roundToInt()} km/h", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Redundant condition glyph, accompanied by the localized condition text. No external asset or font dependency. */
@Composable
private fun FlightWeatherGlyph(condition: String) {
    val colors = MaterialTheme.colorScheme
    Canvas(Modifier.size(28.dp)) {
        val u = size.minDimension / 32f
        fun point(x: Float, y: Float) = Offset(x * u, y * u)
        if (condition == UiTextAviation.WEATHER_CLEAR) {
            drawCircle(colors.tertiary, 6f * u, point(16f, 16f))
            repeat(8) { i ->
                val angle = i * kotlin.math.PI.toFloat() / 4f
                val direction = Offset(cos(angle), sin(angle))
                drawLine(colors.tertiary, point(16f, 16f) + direction * (10f * u), point(16f, 16f) + direction * (14f * u), 1.8f * u, StrokeCap.Round)
            }
        } else {
            val cloud = Path().apply {
                moveTo(7f * u, 22f * u)
                cubicTo(0f * u, 22f * u, 0f * u, 12f * u, 8f * u, 12f * u)
                cubicTo(10f * u, 3f * u, 23f * u, 3f * u, 24f * u, 12f * u)
                cubicTo(34f * u, 12f * u, 33f * u, 22f * u, 25f * u, 22f * u)
                close()
            }
            drawPath(cloud, colors.onSurfaceVariant)
            when (condition) {
                UiTextAviation.WEATHER_FOG -> drawLine(colors.onSurfaceVariant, point(7f, 27f), point(25f, 27f), 1.6f * u, StrokeCap.Round)
                UiTextAviation.WEATHER_RAIN, UiTextAviation.WEATHER_DRIZZLE -> listOf(9f, 17f, 25f).forEach { x ->
                    drawLine(colors.primary, point(x, 25f), point(x - 2f, 30f), 1.8f * u, StrokeCap.Round)
                }
                UiTextAviation.WEATHER_SNOW -> listOf(9f, 17f, 25f).forEach { x ->
                    drawCircle(colors.onSurface, 1.8f * u, point(x, 28f))
                }
                UiTextAviation.WEATHER_THUNDER -> drawPath(Path().apply {
                    moveTo(17f * u, 20f * u); lineTo(12f * u, 27f * u); lineTo(17f * u, 27f * u)
                    lineTo(14f * u, 32f * u); lineTo(23f * u, 24f * u); lineTo(18f * u, 24f * u); close()
                }, colors.tertiary)
                else -> Unit
            }
        }
    }
}
