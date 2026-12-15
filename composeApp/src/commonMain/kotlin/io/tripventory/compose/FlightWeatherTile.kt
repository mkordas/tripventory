package io.tripventory.compose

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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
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
        WeatherIllustration(weather.conditionKey, weather.isDay, iconSize = 28.dp)
    }
}

@Composable
private fun FlightWeatherSecondary(weather: AirportWeather, strings: UiStrings, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(strings.text(weather.conditionKey), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("${strings.text(UiTextAviation.AIRPORT_WIND)} · ${weather.windKmh.roundToInt()} km/h", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

