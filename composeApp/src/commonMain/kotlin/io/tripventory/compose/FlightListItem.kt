package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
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
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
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
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).testTag("flight-item-${flight.id}")
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(flightDateHeader(strings, departure, flight.timePrecision, flight.departureSpanStart), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    flight.flightNumber.ifBlank { strings.text(UiTextAviation.FLIGHTD_NUMBER_UNKNOWN) },
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold
                )
                val reading = LocalPulseSession.current?.get(flight)
                val gate = if (reading != null && reading.fresh(pulseClock())) reading.gate else null
                if (gate != null) {
                    Text(strings.text(UiTextAviation.AIRPORT_GATE) + " " + gate, style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("pulse-list-gate"))
                } else if (shouldShowFlightStatusPill(flight, Clock.System.now())) FlightStatusPill(flight.status, strings)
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
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(origin, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Row(Modifier.weight(1f).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
                    Icon(TripventoryIcons.Flight, contentDescription = null, modifier = Modifier.padding(horizontal = 4.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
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
            FlightVisitLabel("★ $name", modifier = Modifier.semantics { contentDescription = description },
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold), maxLines = 1)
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

// Keep the localized star in accessible text even while Wasm fallback fonts are loading.
@Composable
internal fun FlightVisitLabel(label: String, modifier: Modifier, style: TextStyle, maxLines: Int = Int.MAX_VALUE) {
    val color = MaterialTheme.colorScheme.tertiary
    val text = buildAnnotatedString {
        if (label.startsWith("★")) appendInlineContent("visit", "★")
        append(label.removePrefix("★"))
    }
    Text(text, modifier = modifier, style = style, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis,
        inlineContent = mapOf("visit" to InlineTextContent(Placeholder(1.em, 1.em, PlaceholderVerticalAlign.TextCenter)) {
            Icon(Icons.Filled.Star, contentDescription = null, tint = color)
        }))
}
