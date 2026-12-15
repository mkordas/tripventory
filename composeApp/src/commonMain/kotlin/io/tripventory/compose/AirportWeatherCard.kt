package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportWeatherDto
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Current local conditions and optional, separately attributed aviation reports. */
@Composable
internal fun AirportWeatherCard(weather: AirportWeatherDto?, latitude: Double?, longitude: Double?) {
    val strings = LocalUiStrings.current
    val source = remember { OpenMeteoWeatherSource() }
    var reading by remember(latitude, longitude) { mutableStateOf<AirportWeather?>(null) }
    var loading by remember(latitude, longitude) { mutableStateOf(true) }
    var expanded by remember(latitude, longitude) { mutableStateOf(false) }
    LaunchedEffect(latitude, longitude, source) {
        val result = if (latitude != null && longitude != null) source.current(latitude, longitude) else null
        currentCoroutineContext().ensureActive()
        reading = result
        loading = false
    }
    Card(
        modifier = Modifier.fillMaxWidth().testTag("airport-weather-card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(strings.text(UiTextAviation.FLIGHTD_WEATHER_TITLE), style = MaterialTheme.typography.titleMedium)
                    Text(
                        strings.text(UiTextAviation.AIRPORT_WEATHER_CURRENT),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconToggleButton(
                    checked = expanded, onCheckedChange = { expanded = it },
                    modifier = Modifier.testTag("airport-weather-details-toggle")
                ) {
                    Icon(
                        StatIcons.Info,
                        contentDescription = strings.text(UiTextAviation.AIRPORT_WEATHER_DETAILS),
                        tint = if (expanded) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            val current = reading
            if (current != null) {
                WeatherReading(current, strings)
            } else {
                Text(
                    strings.text(if (loading) UiTextAviation.FLIGHTD_WEATHER_LOADING else UiTextAviation.FLIGHTD_WEATHER_UNAVAILABLE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (expanded) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                weather?.let { AviationReport(it, strings) }
                if (weather == null) {
                    Text(strings.text(UiTextAviation.AIRPORT_WEATHER_UNAVAILABLE), style = MaterialTheme.typography.bodySmall)
                }
                Text("Open-Meteo", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (current != null) {
                    weatherExtras(current, strings).forEach { extra ->
                        Text("${extra.label}: ${extra.value}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(strings.text(UiTextAviation.AIRPORT_WEATHER_PRIVACY), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private data class WeatherExtra(val label: String, val value: String, val tag: String)

private fun weatherExtras(weather: AirportWeather, strings: UiStrings): List<WeatherExtra> = buildList {
    weather.apparentTemperatureC?.let {
        add(WeatherExtra(strings.text(UiTextAviation.AIRPORT_WEATHER_FEELS_LIKE), "${strings.decimal(it, 0)}°C", "feels-like"))
    }
    weather.windGustKmh?.let {
        add(WeatherExtra(strings.text(UiTextAviation.AIRPORT_WEATHER_GUSTS), "${strings.decimal(it, 0)} km/h", "gusts"))
    }
    weather.humidityPercent?.let {
        add(WeatherExtra(strings.text(UiTextAviation.AIRPORT_WEATHER_HUMIDITY), "${strings.decimal(it, 0)}%", "humidity"))
    }
}

@Composable
private fun WeatherReading(weather: AirportWeather, strings: UiStrings) {
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("airport-weather-open-meteo")) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale
        val extras = if (effectiveWidth >= 560f) weatherExtras(weather, strings) else emptyList()
        if (effectiveWidth >= 228f) {
            // Keep the main reading and wind together even in a very wide explorer card.
            // Expand only for real extra measurements, never for placeholder tiles.
            val preferredWidth = (344 + extras.size * 156).dp
            Row(
                Modifier.widthIn(max = preferredWidth).fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CurrentCondition(weather, strings, Modifier.weight(1.65f))
                WindMetric(weather, strings, Modifier.weight(1f), expanded = extras.isNotEmpty())
                extras.forEach { extra ->
                    WeatherMetric(
                        value = extra.value, label = extra.label, tag = "airport-weather-${extra.tag}",
                        modifier = Modifier.weight(1f), expanded = true
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CurrentCondition(weather, strings, Modifier.fillMaxWidth())
                WindMetric(weather, strings, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CurrentCondition(weather: AirportWeather, strings: UiStrings, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val sunny = weather.conditionKey == UiTextAviation.WEATHER_CLEAR
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Surface(
            color = if (sunny) colors.tertiaryContainer else colors.surfaceContainerHigh,
            shape = MaterialTheme.shapes.medium
        ) {
            WeatherIllustration(weather.conditionKey, Modifier.padding(6.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "${strings.decimal(weather.temperatureC, 0)}°C",
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.testTag("airport-weather-temperature")
            )
            Text(strings.text(weather.conditionKey), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun WindMetric(weather: AirportWeather, strings: UiStrings, modifier: Modifier, expanded: Boolean = false) {
    WeatherMetric(
        value = "${strings.decimal(weather.windKmh, 0)} km/h",
        label = strings.text(UiTextAviation.AIRPORT_WIND),
        tag = "airport-weather-wind",
        modifier = modifier,
        expanded = expanded,
        wind = true
    )
}

/** Same hierarchy for every measurement: value above, bodyMedium label below. */
@Composable
private fun WeatherMetric(value: String, label: String, tag: String, modifier: Modifier, expanded: Boolean, wind: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Surface(modifier = modifier, color = colors.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                value,
                style = if (expanded) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                modifier = Modifier.testTag(tag)
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (wind) {
                    Canvas(Modifier.size(16.dp)) {
                        listOf(0.25f, 0.5f, 0.75f).forEachIndexed { index, y ->
                            val end = if (index == 1) 0.95f else 0.7f
                            drawLine(colors.secondary, Offset(size.width * 0.1f, size.height * y),
                                Offset(size.width * end, size.height * y), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                        }
                    }
                }
                Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

/** Original weather pictograms using the shared theme instead of an icon dependency. */
@Composable
private fun WeatherIllustration(condition: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Canvas(modifier.size(32.dp)) {
        scale(size.width / 64f, size.height / 64f, pivot = Offset.Zero) {
            if (condition == UiTextAviation.WEATHER_CLEAR) {
                drawCircle(colors.tertiary, 13f, Offset(32f, 32f))
                val rays = listOf(Offset(0f, 1f), Offset(1f, 0f), Offset(0.707f, 0.707f), Offset(-0.707f, 0.707f))
                rays.forEach { ray ->
                    for (sign in listOf(-1f, 1f)) {
                        val direction = ray * sign
                        drawLine(colors.tertiary, Offset(32f, 32f) + direction * 19f,
                            Offset(32f, 32f) + direction * 26f, 3f, StrokeCap.Round)
                    }
                }
            } else {
                val cloud = Path().apply {
                    moveTo(17f, 39f)
                    cubicTo(2f, 39f, 2f, 19f, 17f, 19f)
                    cubicTo(22f, 3f, 45f, 6f, 46f, 22f)
                    cubicTo(62f, 20f, 65f, 39f, 49f, 39f)
                    close()
                }
                drawPath(cloud, colors.onSurfaceVariant)
                when (condition) {
                    UiTextAviation.WEATHER_FOG -> {
                        for (y in listOf(46f, 54f)) drawLine(colors.onSurfaceVariant, Offset(12f, y), Offset(52f, y), 3f, StrokeCap.Round)
                    }
                    UiTextAviation.WEATHER_DRIZZLE, UiTextAviation.WEATHER_RAIN -> {
                        for (x in listOf(20f, 32f, 44f)) {
                            val end = if (condition == UiTextAviation.WEATHER_DRIZZLE) 50f else 57f
                            drawLine(colors.primary, Offset(x, 44f), Offset(x - 5f, end), 3f, StrokeCap.Round)
                        }
                    }
                    UiTextAviation.WEATHER_SNOW -> {
                        for (x in listOf(20f, 32f, 44f)) {
                            drawLine(colors.onSurface, Offset(x - 4f, 51f), Offset(x + 4f, 51f), 2f, StrokeCap.Round)
                            drawLine(colors.onSurface, Offset(x, 47f), Offset(x, 55f), 2f, StrokeCap.Round)
                            drawLine(colors.onSurface, Offset(x - 3f, 48f), Offset(x + 3f, 54f), 1.5f, StrokeCap.Round)
                        }
                    }
                    UiTextAviation.WEATHER_THUNDER -> drawPath(Path().apply {
                        moveTo(34f, 39f)
                        lineTo(23f, 51f)
                        lineTo(32f, 51f)
                        lineTo(29f, 62f)
                        lineTo(43f, 46f)
                        lineTo(34f, 46f)
                        close()
                    }, colors.tertiary)
                    else -> Unit
                }
            }
        }
    }
}

@Composable
private fun AviationReport(weather: AirportWeatherDto, strings: UiStrings) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(strings.text(UiTextAviation.AIRPORT_WEATHER), style = MaterialTheme.typography.titleSmall)
        val facts = buildList {
            weather.temperatureC?.let { add("${strings.decimal(it, 0)}°C") }
            weather.flightCategory?.let { add(it) }
            weather.windSpeedKnots?.let { speed ->
                val direction = weather.windDirectionDegrees?.let { "${it.toString().padStart(3, '0')}° " }.orEmpty()
                add("${strings.text(UiTextAviation.AIRPORT_WIND)} $direction$speed kt")
            }
            weather.visibilityStatuteMiles?.let { add("${strings.text(UiTextAviation.AIRPORT_VISIBILITY)} $it SM") }
        }
        if (facts.isNotEmpty()) Text(facts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        weather.observedAt?.let { Text("${strings.text(UiTextAviation.AIRPORT_OBSERVED)} ${strings.dateTime(it)}", style = MaterialTheme.typography.labelSmall) }
        weather.metarRaw?.let { Text("METAR · $it", style = MaterialTheme.typography.bodySmall) }
        weather.tafRaw?.let { Text("TAF · $it", style = MaterialTheme.typography.bodySmall) }
        Text("NOAA Aviation Weather", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
