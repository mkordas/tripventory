package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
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
    onOpen: () -> Unit
) {
    val origin = flight.originIata ?: flight.routeLabel.substringBefore(' ')
    val destination = flight.actualDestinationIata?.takeIf { flight.status == "DIVERTED" } ?: flight.destinationIata ?: flight.routeLabel.substringAfterLast(' ')
    val departure = (flight.actualDepartureLocal ?: flight.scheduledDepartureLocal)
    val arrival = (flight.actualArrivalLocal ?: flight.scheduledArrivalLocal)
    val originCity = cityOf(airports, origin)
    val destinationCity = cityOf(airports, destination)
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).testTag("flight-item-${flight.id}")
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            val identity: @Composable (Modifier) -> Unit = { modifier ->
                Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                            Text(flight.flightNumber.ifBlank { strings.text(UiTextAviation.FLIGHTD_NUMBER_UNKNOWN) },
                                Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        }
                        Text(flightDateHeader(strings, departure, flight.timePrecision, flight.departureSpanStart),
                            Modifier.padding(vertical = 3.dp), style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (shouldShowFlightStatusPill(flight, Clock.System.now())) FlightStatusPill(flight.status, strings)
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
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(origin, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                        Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
                            Row(Modifier.widthIn(max = 200.dp), verticalAlignment = Alignment.CenterVertically) {
                                HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                                Icon(TripventoryIcons.Flight, contentDescription = null, modifier = Modifier.padding(horizontal = 6.dp).size(20.dp).rotate(90f), tint = MaterialTheme.colorScheme.primary)
                                HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f))
                            }
                        }
                        Text(destination, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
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
                            Text(timeOf(departure), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(timeOf(arrival), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            if (maxWidth >= 640.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    identity(Modifier.weight(0.38f))
                    route(Modifier.weight(0.62f))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    identity(Modifier.fillMaxWidth())
                    route(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/**
 * The `★` marks of a flight (TV-215), styled like a road trip's first-time `★`: one per country this flight reached first,
 * plus the airport mark when it was the first flight to unlock a rare airport. Renders nothing when there are no marks.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightFirstTimeMarks(flight: SavedFlightOption, strings: UiStrings, modifier: Modifier = Modifier, fillWidth: Boolean = true) {
    if (flight.firstTimeCountries.isEmpty() && !flight.firstTimeAirport) return
    FlowRow(modifier.then(if (fillWidth) Modifier.fillMaxWidth() else Modifier).testTag("flight-first-time-${flight.id}"), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        flight.firstTimeCountries.forEach { name ->
            Text("★ $name", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.tertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
