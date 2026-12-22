package io.tripventory.compose

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportWeatherDto

/** Current local conditions and optional, separately attributed aviation reports. */
@Composable
internal fun AirportWeatherCard(
    weather: AirportWeatherDto?,
    latitude: Double?,
    longitude: Double?,
    modifier: Modifier = Modifier,
    expandedLayout: Boolean = false
) {
    val strings = LocalUiStrings.current
    val source = rememberAirportWeatherSource()
    var reading by remember(latitude, longitude) { mutableStateOf<AirportWeather?>(null) }
    var loading by remember(latitude, longitude) { mutableStateOf(true) }
    var expanded by remember(latitude, longitude) { mutableStateOf(false) }
    LaunchedEffect(latitude, longitude, source) {
        observeAirportWeather(source, latitude, longitude) {
            reading = it
            loading = false
        }
    }
    Card(
        modifier = modifier.testTag("airport-weather-card"),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = if (expandedLayout) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surface)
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
                WeatherReading(current, strings, expandedLayout)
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
                if (current != null && !expandedLayout) {
                    weatherExtras(current, strings).forEach { extra ->
                        Text("${extra.label}: ${extra.value}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(strings.text(UiTextAviation.AIRPORT_WEATHER_PRIVACY), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private data class WeatherExtra(val label: String, val value: String)

private fun weatherExtras(weather: AirportWeather, strings: UiStrings): List<WeatherExtra> = buildList {
    weather.apparentTemperatureC?.let {
        add(WeatherExtra(strings.text(UiTextAviation.AIRPORT_WEATHER_FEELS_LIKE), "${strings.decimal(it, 0)}°C"))
    }
    weather.windGustKmh?.let {
        add(WeatherExtra(strings.text(UiTextAviation.AIRPORT_WEATHER_GUSTS), "${strings.decimal(it, 0)} km/h"))
    }
    weather.humidityPercent?.let {
        add(WeatherExtra(strings.text(UiTextAviation.AIRPORT_WEATHER_HUMIDITY), "${strings.decimal(it, 0)}%"))
    }
}

/** The fixed icon, gaps and wind padding are included before allocating flexible text space. */
internal fun airportWeatherUsesInline(widthDp: Float, fontScale: Float, conditionTextDp: Float, windTileDp: Float): Boolean =
    widthDp / fontScale.coerceAtLeast(1f) >= 228f && widthDp >= 44f + 8f + conditionTextDp + 8f + windTileDp

@Composable
private fun WeatherReading(weather: AirportWeather, strings: UiStrings, expandedLayout: Boolean) {
    if (expandedLayout) {
        DesktopWeatherReading(weather, strings)
    } else {
        BoxWithConstraints(Modifier.fillMaxWidth().testTag("airport-weather-open-meteo")) {
            val density = LocalDensity.current
            val measurer = rememberTextMeasurer()
            val typography = MaterialTheme.typography
            fun textWidth(text: String, style: TextStyle): Dp = with(density) {
                measurer.measure(AnnotatedString(text), style = style, maxLines = 1, softWrap = false).size.width.toDp()
            }
            val temperatureWidth = textWidth("${strings.decimal(weather.temperatureC, 0)}°C", typography.headlineMedium)
            val longestConditionWord = strings.text(weather.conditionKey).split(' ').maxOf { textWidth(it, typography.bodyMedium) }
            val conditionWidth = maxOf(temperatureWidth, longestConditionWord) + 2.dp
            val windValueWidth = textWidth("${strings.decimal(weather.windKmh, 0)} km/h", typography.titleMedium)
            val windLabelWidth = textWidth(strings.text(UiTextAviation.AIRPORT_WIND), typography.bodyMedium) + 20.dp
            val minimumWindWidth = maxOf(windValueWidth, windLabelWidth) + 26.dp
            // Balanced columns keep wind nearer temperature, but never squeeze either value.
            val rowWidth = minOf(maxWidth, 360.dp)
            val windTileWidth = maxOf(minimumWindWidth, minOf((rowWidth - 8.dp) * 0.46f, rowWidth - 60.dp - conditionWidth))
            if (airportWeatherUsesInline(rowWidth.value, density.fontScale, conditionWidth.value, windTileWidth.value)) {
                Row(Modifier.width(rowWidth), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CurrentCondition(weather, strings, Modifier.weight(1f))
                    Surface(
                        modifier = Modifier.width(windTileWidth),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = MaterialTheme.shapes.medium
                    ) {
                        WindReading(weather, strings, Modifier.padding(horizontal = 12.dp, vertical = 8.dp), showGusts = false)
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    CurrentCondition(weather, strings, Modifier.fillMaxWidth())
                    WindReading(weather, strings, Modifier.fillMaxWidth(), showGusts = false)
                }
            }
        }
    }
}

@Composable
private fun DesktopWeatherReading(weather: AirportWeather, strings: UiStrings) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth().testTag("airport-weather-open-meteo"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        CurrentCondition(weather, strings, Modifier.fillMaxWidth(), hero = true)
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
            WindReading(weather, strings, Modifier.weight(1f), showGusts = true)
            weather.humidityPercent?.let { humidity ->
                Row(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    HumidityIllustration()
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            strings.text(UiTextAviation.AIRPORT_WEATHER_HUMIDITY),
                            style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant
                        )
                        Text(
                            "${strings.decimal(humidity, 0)}%",
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.testTag("airport-weather-humidity")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CurrentCondition(weather: AirportWeather, strings: UiStrings, modifier: Modifier, hero: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val sunny = weather.conditionKey == UiTextAviation.WEATHER_CLEAR && weather.isDay == true
    Row(
        modifier,
        horizontalArrangement = Arrangement.spacedBy(if (hero) 16.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (hero) {
            WeatherIllustration(weather.conditionKey, weather.isDay, iconSize = 64.dp)
        } else {
            Surface(
                color = if (sunny) colors.tertiaryContainer else colors.surfaceContainerHigh,
                shape = MaterialTheme.shapes.medium
            ) {
                WeatherIllustration(weather.conditionKey, weather.isDay, Modifier.padding(6.dp))
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                "${strings.decimal(weather.temperatureC, 0)}°C",
                style = if (hero) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.testTag("airport-weather-temperature")
            )
            Text(strings.text(weather.conditionKey), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            if (hero) {
                weather.apparentTemperatureC?.let { apparent ->
                    Text(
                        "${strings.text(UiTextAviation.AIRPORT_WEATHER_FEELS_LIKE)} ${strings.decimal(apparent, 0)}°C",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        modifier = Modifier.testTag("airport-weather-feels-like")
                    )
                }
            }
        }
    }
}

@Composable
internal fun WindReading(weather: AirportWeather, strings: UiStrings, modifier: Modifier, showGusts: Boolean) {
    val colors = MaterialTheme.colorScheme
    if (showGusts) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
            WindIllustration(24.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(strings.text(UiTextAviation.AIRPORT_WIND), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                Text(
                    "${strings.decimal(weather.windKmh, 0)} km/h",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.testTag("airport-weather-wind")
                )
                weather.windGustKmh?.let { gusts ->
                    Text(
                        "${strings.text(UiTextAviation.AIRPORT_WEATHER_GUSTS)} ${strings.decimal(gusts, 0)} km/h",
                        style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                        modifier = Modifier.testTag("airport-weather-gusts")
                    )
                }
            }
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "${strings.decimal(weather.windKmh, 0)} km/h",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.testTag("airport-weather-wind")
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                WindIllustration(16.dp)
                Text(strings.text(UiTextAviation.AIRPORT_WIND), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun WindIllustration(iconSize: Dp) {
    val color = MaterialTheme.colorScheme.secondary
    Canvas(Modifier.size(iconSize)) {
        listOf(0.25f, 0.5f, 0.75f).forEachIndexed { index, y ->
            val end = if (index == 1) 0.95f else 0.7f
            drawLine(
                color, Offset(size.width * 0.1f, size.height * y),
                Offset(size.width * end, size.height * y), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round
            )
        }
    }
}

@Composable
internal fun HumidityIllustration() {
    val color = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(24.dp)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            val drop = Path().apply {
                moveTo(12f, 2f)
                cubicTo(9f, 7f, 5f, 11f, 5f, 15f)
                cubicTo(5f, 24f, 19f, 24f, 19f, 15f)
                cubicTo(19f, 11f, 15f, 7f, 12f, 2f)
                close()
            }
            drawPath(drop, color)
        }
    }
}

/** Original weather pictograms using the shared theme instead of an icon dependency. */
@Composable
internal fun WeatherIllustration(condition: String, isDay: Boolean?, modifier: Modifier = Modifier, iconSize: Dp = 32.dp) {
    val colors = MaterialTheme.colorScheme
    if (condition == UiTextAviation.WEATHER_UNKNOWN) {
        Icon(StatIcons.Info, contentDescription = null, modifier = modifier.size(iconSize), tint = colors.onSurfaceVariant)
        return
    }
    val clearNight = condition == UiTextAviation.WEATHER_CLEAR && isDay == false
    val iconTag = when {
        clearNight -> "airport-weather-moon"
        condition == UiTextAviation.WEATHER_CLEAR && isDay == true -> "airport-weather-sun"
        else -> "airport-weather-condition-icon"
    }
    Canvas(modifier.size(iconSize).testTag(iconTag)) {
        scale(size.width / 64f, size.height / 64f, pivot = Offset.Zero) {
            if (clearNight) {
                val moon = Path().apply {
                    moveTo(36f, 7f)
                    cubicTo(9f, 6f, 1f, 36f, 17f, 51f)
                    cubicTo(31f, 65f, 53f, 55f, 57f, 37f)
                    cubicTo(36f, 46f, 19f, 22f, 36f, 7f)
                    close()
                }
                drawPath(moon, colors.primary)
                drawCircle(colors.onSurface, 2.5f, Offset(48f, 13f))
                drawCircle(colors.onSurface, 1.5f, Offset(56f, 25f))
            } else if (condition == UiTextAviation.WEATHER_CLEAR && isDay == null) {
                // Clear skies, but the provider did not identify day or night.
                drawCircle(colors.onSurfaceVariant, 17f, Offset(32f, 32f), style = androidx.compose.ui.graphics.drawscope.Stroke(3f))
            } else if (condition == UiTextAviation.WEATHER_CLEAR) {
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
                if (condition == UiTextAviation.WEATHER_CLOUDY) {
                    val backCloud = Path().apply {
                        moveTo(26f, 37f)
                        cubicTo(15f, 37f, 15f, 22f, 28f, 21f)
                        cubicTo(31f, 7f, 51f, 7f, 53f, 22f)
                        cubicTo(65f, 22f, 65f, 38f, 54f, 38f)
                        close()
                    }
                    drawPath(backCloud, colors.primary.copy(alpha = 0.58f))
                    val frontCloud = Path().apply {
                        moveTo(15f, 51f)
                        cubicTo(2f, 51f, 2f, 34f, 15f, 33f)
                        cubicTo(20f, 20f, 38f, 21f, 42f, 35f)
                        cubicTo(58f, 32f, 62f, 51f, 46f, 51f)
                        close()
                    }
                    drawPath(frontCloud, colors.onSurface)
                } else drawPath(cloud, colors.onSurfaceVariant)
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
