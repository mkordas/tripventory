package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import io.tripventory.shared.domain.formatDuration
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.isoDayOfWeek
import io.tripventory.shared.api.AirportSnapshotEntryDto
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val WEEKDAYS = listOf(UiTextWorld.WEEKDAY_MON, UiTextWorld.WEEKDAY_TUE, UiTextWorld.WEEKDAY_WED, UiTextWorld.WEEKDAY_THU, UiTextWorld.WEEKDAY_FRI, UiTextWorld.WEEKDAY_SAT, UiTextWorld.WEEKDAY_SUN)

/**
 * Formats the flight's departure header at its recorded precision:
 * - `EXACT_INSTANT` / `DATE_ONLY`: `Mon, Nov 30, 2026`
 * - `MONTH`: `March 2024` (never a fabricated day or weekday)
 * - `YEAR`: `2024` (never a fabricated month, day or weekday)
 */
internal fun flightDateHeader(
    strings: UiStrings,
    localDateTime: String?,
    timePrecision: String = "EXACT_INSTANT",
    departureSpanStart: String? = null,
): String {
    when (timePrecision) {
        "MONTH" -> {
            val raw = departureSpanStart ?: localDateTime ?: return ""
            val month = raw.drop(5).take(2).toIntOrNull()?.takeIf { it in 1..12 } ?: return ""
            val year = raw.take(4)
            return "${strings.monthName(month)} $year"
        }
        "YEAR" -> {
            val raw = departureSpanStart ?: localDateTime ?: return ""
            return raw.take(4)
        }
    }
    if (localDateTime.isNullOrBlank()) return ""
    val date = strings.date(localDateTime.substringBefore('T'))
    val weekday = isoDayOfWeek(localDateTime)?.let { strings.text(WEEKDAYS[it - 1]) }
    return if (weekday == null) date else "$weekday, $date"
}

internal fun shouldShowFlightStatusPill(flight: SavedFlightOption, now: Instant): Boolean {
    if (flight.dateOnly) return false
    val departure = flight.scheduledDepartureInstant?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return false
    val arrival = flight.scheduledArrivalInstant?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return false
    return arrival >= departure && now >= departure && now <= arrival + 48.hours
}

/** The curved status label: ARRIVED, SCHEDULED, CANCELLED… */
@Composable
internal fun FlightStatusPill(status: String, strings: UiStrings, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val (label, container, content) = when (status.uppercase()) {
        "COMPLETED" -> Triple(strings.text(UiTextAviation.FLIGHT_PILL_ARRIVED), colors.secondaryContainer, colors.onSecondaryContainer)
        "PLANNED", "CONFIRMED" -> Triple(strings.text(UiTextAviation.FLIGHT_PILL_SCHEDULED), colors.primaryContainer, colors.onPrimaryContainer)
        "CANCELLED" -> Triple(localizedFlightStatus(strings, status), colors.errorContainer, colors.onErrorContainer)
        "DIVERTED" -> Triple(localizedFlightStatus(strings, status), colors.tertiaryContainer, colors.onTertiaryContainer)
        else -> Triple(localizedFlightStatus(strings, status), colors.surfaceVariant, colors.onSurfaceVariant)
    }
    Surface(shape = RoundedCornerShape(50), color = container, contentColor = content, modifier = modifier.testTag("flight-status-pill")) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

/** History groups by recorded departure. Never pair an actual clock with a scheduled one. */
internal fun flightHistoryTimes(flight: SavedFlightOption): FlightHeaderTimes {
    val times = flightHeaderTimes(flight)
    if (flight.dateOnly || times.actual) return times
    if (flight.actualDepartureLocal.isNullOrBlank() && flight.actualArrivalLocal.isNullOrBlank()) return times
    // Keep a partial observation on its recorded day without borrowing the missing endpoint.
    // Only mark the row header "Actual" when the departure date itself is actual.
    return FlightHeaderTimes(
        flight.actualDepartureLocal,
        flight.actualArrivalLocal,
        true,
        null,
        showBasis = !flight.actualDepartureLocal.isNullOrBlank(),
    )
}

/**
 * One flight in the list, kept deliberately small: date, flight number and status, the two airports with their city names and
 * the local times. Everything else (time zones, aircraft, booking, weather) is on the flight page that a tap opens.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightListItem(
    flight: SavedFlightOption,
    airports: Map<String, AirportSnapshotEntryDto>,
    strings: UiStrings,
    featured: Boolean = false,
    onOpen: () -> Unit
) {
    val origin = flight.originIata ?: flight.routeLabel.substringBefore(' ')
    val destination = flight.actualDestinationIata?.takeIf { flight.status == "DIVERTED" } ?: flight.destinationIata ?: flight.routeLabel.substringAfterLast(' ')
    val times = flightHistoryTimes(flight)
    val departure = times.departure
    val arrival = times.arrival
    val recordedDate = departure ?: flight.scheduledDepartureLocal
    val originCity = cityOf(airports, origin)
    val destinationCity = cityOf(airports, destination)
    val colors = MaterialTheme.colorScheme
    Card(
        shape = if (featured) RoundedCornerShape(22.dp) else MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLow),
        border = BorderStroke(1.dp, if (featured) colors.primary.copy(alpha = .55f) else colors.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).testTag("flight-item-${flight.id}")
    ) {
        val backdrop = if (!featured) Modifier else Modifier.drawBehind {
            drawRect(Brush.linearGradient(listOf(colors.primaryContainer, colors.surfaceContainerLow)))
            // A quiet latitude/longitude grid on the far edge of the ticket.
            val radius = size.height * .88f
            val center = Offset(size.width, size.height * .62f)
            val ink = colors.primary.copy(alpha = .10f)
            val stroke = Stroke(1.dp.toPx())
            for (step in 1..5) {
                val r = radius * step / 5
                drawOval(ink, center - Offset(r, radius), Size(2 * r, 2 * radius), style = stroke)
                if (step < 5) drawOval(ink, center - Offset(radius, r), Size(2 * radius, 2 * r), style = stroke)
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth().then(backdrop)) {
            val wide = maxWidth >= 740.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
            val identity: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (wide) {
                        val date = airlineDepartureDate(recordedDate ?: flight.departureSpanStart)
                        val airline by produceState<ResolvedFlightCarrier?>(null, flight.carrierCode, flight.flightNumber, date) {
                            FlightReferenceNames.ensureLoaded()
                            value = FlightReferenceNames.airlineIdentity(flight.carrierCode, flight.flightNumber, date)
                        }
                        airline?.let { FlightAirlineBrandRow(it, date, it.name, "history-airline-${flight.id}") }
                    }
                    if (!wide) {
                        FlightMeta(
                            if (featured) strings.text("flight.list.next") else flightDateHeader(strings, recordedDate, flight.timePrecision, flight.departureSpanStart),
                            flight.flightNumber.ifBlank { strings.text(UiTextAviation.FLIGHTD_NUMBER_UNKNOWN) },
                            featured,
                        )
                        if (shouldShowFlightStatusPill(flight, Clock.System.now())) FlightStatusPill(flight.status, strings)
                    } else {
                        if (featured) {
                            Text(strings.text("flight.list.next"), style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold, color = colors.tertiary)
                        }
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                                Text(flight.flightNumber.ifBlank { strings.text(UiTextAviation.FLIGHTD_NUMBER_UNKNOWN) },
                                    Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                            }
                            Text(flightDateHeader(strings, recordedDate, flight.timePrecision, flight.departureSpanStart),
                                Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (shouldShowFlightStatusPill(flight, Clock.System.now())) FlightStatusPill(flight.status, strings)
                        }
                    }
                    if (times.showBasis && (departure != null || arrival != null)) {
                        Text(strings.text(if (times.actual) UiTextAviation.FLIGHT_DETAIL_ACTUAL else UiTextAviation.FLIGHT_DETAIL_SCHEDULED),
                            style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                    }
                    FlightFirstTimeMarks(flight, strings)
                    if (flight.dateOnly) {
                        val precisionBadgeKey = when (flight.timePrecision) {
                            "MONTH" -> UiTextAviation.FLIGHTD_MONTH_ONLY_BADGE
                            "YEAR" -> UiTextAviation.FLIGHTD_YEAR_ONLY_BADGE
                            else -> UiTextAviation.FLIGHTD_DATE_ONLY_BADGE
                        }
                        Text(strings.text(precisionBadgeKey), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("flight-date-only-${flight.id}"))
                    }
                }
            }
            val route: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val roomForPath = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 255f
                        val codeStyle = if (featured && roomForPath) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(origin, style = codeStyle, fontWeight = FontWeight.Bold)
                            if (roomForPath) FlightPath(Modifier.weight(1f).padding(horizontal = 12.dp), featured)
                            else Box(Modifier.weight(1f))
                            Text(destination, style = codeStyle, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (originCity.isNotBlank() || destinationCity.isNotBlank()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(originCity, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(destinationCity, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                        }
                    }
                    if (timeOf(departure).isNotBlank() || timeOf(arrival).isNotBlank()) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            val clockStyle = if (featured) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall
                            Text(timeOf(departure), style = clockStyle, fontWeight = FontWeight.SemiBold)
                            Text(timeOf(arrival), style = clockStyle, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            if (wide) {
                Row(
                    Modifier.fillMaxWidth().then(if (featured) Modifier else Modifier.background(Brush.horizontalGradient(listOf(
                        colors.primary.copy(alpha = 0.11f), colors.surfaceContainerLow,
                        colors.secondary.copy(alpha = 0.06f),
                    )))).padding(horizontal = 22.dp, vertical = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    identity(Modifier.weight(0.36f))
                    Box(Modifier.width(1.dp).height(64.dp).background(colors.outlineVariant))
                    HistoryEndpoint(origin, originCity, timeOf(departure), Modifier.weight(0.19f), false)
                    HistoryArc(times.duration, strings, Modifier.weight(0.26f), featured)
                    HistoryEndpoint(destination, destinationCity, timeOf(arrival), Modifier.weight(0.19f), true)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, Modifier.size(20.dp), tint = colors.onSurfaceVariant)
                }
            } else {
                Column(Modifier.padding(horizontal = if (featured) 18.dp else 16.dp,
                    vertical = if (featured) 16.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    identity(Modifier.fillMaxWidth())
                    route(Modifier.fillMaxWidth())
                    if (featured) {
                        HorizontalDivider(Modifier.padding(vertical = 2.dp), color = colors.onSurface.copy(alpha = .18f))
                        FlightMeta(flightDateHeader(strings, recordedDate, flight.timePrecision, flight.departureSpanStart),
                            times.duration?.let { formatDuration(it.minutes) }.orEmpty(), false)
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryEndpoint(code: String, city: String, time: String, modifier: Modifier, arrival: Boolean) {
    Column(modifier, horizontalAlignment = if (arrival) Alignment.End else Alignment.Start) {
        Text(code, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        if (city.isNotBlank()) Text(city, style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (time.isNotBlank()) Text(time, style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun HistoryArc(duration: FlightHeaderDuration?, strings: UiStrings, modifier: Modifier, featured: Boolean) {
    val accent = if (featured) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().height(42.dp), contentAlignment = Alignment.TopCenter) {
            Canvas(Modifier.fillMaxWidth().height(42.dp)) {
                val y = size.height - 5.dp.toPx()
                val inset = 5.dp.toPx()
                val path = Path().apply {
                    moveTo(inset, y)
                    quadraticTo(size.width / 2f, -inset, size.width - inset, y)
                }
                drawPath(path, accent.copy(alpha = 0.7f), style = Stroke(1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
                drawCircle(accent, 4.dp.toPx(), Offset(inset, y), style = Stroke(2.dp.toPx()))
                drawCircle(accent, 4.dp.toPx(), Offset(size.width - inset, y))
            }
            Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer) {
                Icon(TripventoryIcons.Flight, null, Modifier.padding(7.dp).size(20.dp).rotate(90f), tint = accent)
            }
        }
        duration?.let {
            Text(formatDuration(it.minutes), style = MaterialTheme.typography.labelLarge)
            if (it.scheduled) Text(strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightMeta(label: String, value: String, highlight: Boolean) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, modifier = Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelLarge,
            color = if (highlight) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FlightPath(modifier: Modifier, featured: Boolean) {
    val tint = if (featured) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.primary
    Box(modifier.height(if (featured) 36.dp else 22.dp), contentAlignment = Alignment.TopCenter) {
        Canvas(Modifier.matchParentSize()) {
            val rise = if (featured) 14.dp.toPx() else 4.dp.toPx()
            val base = 11.dp.toPx() + rise
            val end = 3.dp.toPx()
            val span = size.width - 2 * end
            if (span < 28.dp.toPx()) return@Canvas
            val steps = (span / 6.dp.toPx()).toInt()
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val x = end + span * t
                if (kotlin.math.abs(x - center.x) < 14.dp.toPx()) continue
                val y = base - 4 * rise * t * (1 - t)
                val terminal = i == 0 || i == steps
                drawCircle(if (terminal) tint else tint.copy(alpha = .65f),
                    if (terminal) end else 1.dp.toPx(), Offset(x, y))
            }
        }
        Icon(TripventoryIcons.Flight, null, Modifier.size(22.dp).rotate(90f), tint = tint)
    }
}

/**
 * The `★` marks of a flight (TV-215), styled like a road trip's first recorded visit `★`: one per eligible country,
 * plus the airport mark when it was the first flight to unlock a rare airport. Renders nothing when there are no marks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightFirstTimeMarks(flight: SavedFlightOption, strings: UiStrings, modifier: Modifier = Modifier, fillWidth: Boolean = true) {
    if (flight.firstTimeCountries.isEmpty() && !flight.firstTimeAirport) return
    FlowRow(modifier.then(if (fillWidth) Modifier.fillMaxWidth() else Modifier).testTag("flight-first-time-${flight.id}"), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        flight.firstTimeCountries.forEach { name ->
            val description = strings.text(UiTextWorld.ROAD_FIRST_TIME, name)
            Text("★ $name", modifier = Modifier.semantics { contentDescription = description },
                style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (flight.firstTimeAirport) {
            Text(strings.text(UiTextAviation.FLIGHT_NEW_AIRPORT), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun cityOf(airports: Map<String, AirportSnapshotEntryDto>, iata: String): String =
    airports[iata]?.let { it.cityName?.takeIf(String::isNotBlank) ?: it.name } ?: ""

internal fun timeOf(localDateTime: String?): String =
    localDateTime?.substringAfter('T', "")?.take(5).orEmpty()
