package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Flight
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.isoDayOfWeek
import io.tripventory.shared.api.AirportSnapshotEntryDto

private val WEEKDAYS = listOf(UiText.WEEKDAY_MON, UiText.WEEKDAY_TUE, UiText.WEEKDAY_WED, UiText.WEEKDAY_THU, UiText.WEEKDAY_FRI, UiText.WEEKDAY_SAT, UiText.WEEKDAY_SUN)

/** `Mon, Nov 30, 2026` in the reader's language, from the flight's local departure date. */
internal fun flightDateHeader(strings: UiStrings, localDateTime: String?): String {
    if (localDateTime.isNullOrBlank()) return ""
    val date = strings.date(localDateTime.substringBefore('T'))
    val weekday = isoDayOfWeek(localDateTime)?.let { strings.text(WEEKDAYS[it - 1]) }
    return if (weekday == null) date else "$weekday, $date"
}

/** The curved status label: ARRIVED, SCHEDULED, CANCELLED… */
@Composable
internal fun FlightStatusPill(status: String, strings: UiStrings, modifier: Modifier = Modifier) {
    val (label, container, content) = when (status.uppercase()) {
        "COMPLETED" -> Triple(strings.text(UiText.FLIGHT_PILL_ARRIVED), Color(0xFFD7F0DD), Color(0xFF14532D))
        "PLANNED", "CONFIRMED" -> Triple(strings.text(UiText.FLIGHT_PILL_SCHEDULED), Color(0xFFDCE9FB), Color(0xFF1E3A8A))
        "CANCELLED" -> Triple(localizedFlightStatus(strings, status), Color(0xFFFBDADA), Color(0xFF7F1D1D))
        "DIVERTED" -> Triple(localizedFlightStatus(strings, status), Color(0xFFFDE9C9), Color(0xFF7C3A06))
        else -> Triple(localizedFlightStatus(strings, status), Color(0xFFE5E7EB), Color(0xFF374151))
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
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).testTag("flight-item-${flight.id}")
    ) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(flightDateHeader(strings, departure), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(flight.flightNumber, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                FlightStatusPill(flight.status, strings)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(origin, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Row(Modifier.weight(1f).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
                    Icon(Icons.Filled.Flight, contentDescription = null, modifier = Modifier.padding(horizontal = 4.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
                    HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outline)
                }
                Text(destination, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(cityOf(airports, origin), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(cityOf(airports, destination), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(timeOf(departure), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(timeOf(arrival), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun cityOf(airports: Map<String, AirportSnapshotEntryDto>, iata: String): String =
    airports[iata]?.let { it.cityName?.takeIf(String::isNotBlank) ?: it.name } ?: ""

internal fun timeOf(localDateTime: String?): String =
    localDateTime?.substringAfter('T', "")?.take(5).orEmpty()
