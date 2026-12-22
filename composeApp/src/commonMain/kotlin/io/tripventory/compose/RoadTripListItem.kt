package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.domain.TravelMode

/** One saved trip: mode badge, name, mode and dates, countries and distance. Kept as compact as the flight list. */
@Composable
internal fun RoadTripListItem(trip: RoadTripDto, strings: UiStrings, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    val mode = TravelMode.fromApi(trip.travelMode)
    val isGps = trip.captureMode == "GPS_RECORDING"
    val name = roadTripDisplayName(trip, strings)
    val meta = listOf(localizedTravelMode(strings, mode), roadTripDateLabel(trip, strings)).filter { it.isNotBlank() }.joinToString(" · ")
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().clickable(onClick = onOpen).testTag("road-trip-item-${trip.id}")
    ) {
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TravelModeBadge(mode)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("road-trip-card-title-${trip.id}"),
                    )
                    Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (trip.status == "RECORDING") RecordingPill(strings)
                if (!isGps) {
                    IconButton(onClick = onEdit, modifier = Modifier.size(48.dp).testTag("road-trip-edit-${trip.id}")) {
                        Icon(Icons.Filled.Edit, contentDescription = strings.text(UiText.EDIT), modifier = Modifier.size(20.dp))
                    }
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(48.dp).testTag("road-trip-delete-${trip.id}")) {
                    Icon(Icons.Filled.Delete, contentDescription = strings.text(UiText.DELETE_TRIP), modifier = Modifier.size(20.dp))
                }
            }
            // The generated title already names both stops for a simple two-city route.
            if (trip.cityStops.size > 2 || (trip.cityStops.size == 2 && (trip.customTitle || trip.cityStops.any { it.transit }))) {
                RoadTripRouteStrip(trip.cityStops, Modifier.fillMaxWidth().padding(end = 8.dp))
            }
            if (trip.countriesVisited.isNotEmpty()) {
                val fresh = if (trip.firstTimeCountries.isNotEmpty()) Modifier.testTag("road-trip-first-time-${trip.id}") else Modifier
                TripCountriesRow(trip, strings, MaterialTheme.typography.bodySmall, Modifier.fillMaxWidth().padding(end = 8.dp).then(fresh), maxLines = 2)
            } else if (isGps) {
                Text(strings.text(UiTextWorld.GPS_POINTS_SAVED, trip.trackPointCount), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            trip.distanceKm?.let { km ->
                Row(Modifier.fillMaxWidth().padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(roadTripDistanceLabel(km, trip.hasPartialDistance(), strings), style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false).testTag("road-trip-distance-${trip.id}"))
                    InfoHint(localizedDistanceMethodology(strings, trip), tag = "road-trip-distance-hint-${trip.id}")
                }
            }
        }
    }
}

@Composable
private fun RecordingPill(strings: UiStrings) {
    Surface(shape = RoundedCornerShape(50), color = Color(0xFFFBDADA), contentColor = Color(0xFF7F1D1D)) {
        Text(strings.text(UiText.PILL_RECORDING).uppercase(), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

/** Takes the place of a deleted card until the undo window closes. */
@Composable
internal fun RoadTripUndoRow(strings: UiStrings, onUndo: () -> Unit) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.inverseSurface, contentColor = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.fillMaxWidth().testTag("road-trip-undo-row")) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(strings.text(UiTextWorld.TRIP_DELETED), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onUndo, modifier = Modifier.testTag("road-trip-undo-delete")) {
                Text(strings.text(UiText.UNDO), color = MaterialTheme.colorScheme.inversePrimary, fontWeight = FontWeight.Bold)
            }
        }
    }
}
