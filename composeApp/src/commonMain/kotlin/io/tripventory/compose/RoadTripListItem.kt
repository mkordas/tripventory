package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.unit.sp
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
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
internal fun RoadTripListItem(trip: RoadTripDto, strings: UiStrings, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, locallyRecording: Boolean = false) {
    val mode = TravelMode.fromApi(trip.travelMode)
    val isGps = trip.captureMode == "GPS_RECORDING"
    val name = roadTripDisplayName(trip, strings)
    val meta = listOf(localizedTravelMode(strings, mode), roadTripDateLabel(trip, strings)).filter { it.isNotBlank() }.joinToString(" · ")
    Card(
        onClick = onOpen,
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("road-trip-item-${trip.id}")
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 680.dp && androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.25f
            val compact = maxWidth < 600.dp
            val flags = trip.countryFlags.filter { it.isNotBlank() }
            // A flag-only row cannot show which country earns the recorded-first star.
            val useFlags = trip.firstTimeCountries.isEmpty() && compact && flags.size in 1..3 && maxWidth >= 280.dp &&
                androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.15f
            val flowFreshDistance = !wide && compact && trip.countriesVisited.isNotEmpty() && trip.firstTimeCountries.isNotEmpty() &&
                androidx.compose.ui.platform.LocalDensity.current.fontScale <= 1.25f
            val distance: @Composable () -> Unit = {
                trip.distanceKm?.let { km ->
                    Row(Modifier.widthIn(max = 220.dp).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TripGlyph(TripArt.Route)
                        Text(roadTripDistanceLabel(km, trip.hasPartialDistance(), strings), style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false).testTag("road-trip-distance-${trip.id}"))
                        InfoHint(localizedDistanceMethodology(strings, trip), tag = "road-trip-distance-hint-${trip.id}")
                    }
                }
            }
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    TravelModeBadge(mode, size = if (compact) 34 else 38, tonal = true)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (wide) distance()
                    if (isGps && locallyRecording) RecordingPill(strings)
                    TripMoreMenu("road-trip-options-${trip.id}", name) { close ->
                        if (!isGps) DropdownMenuItem(text = { Text(strings.text(UiText.EDIT)) },
                            leadingIcon = { TripGlyph(TripArt.Edit) }, onClick = { close(); onEdit() },
                            modifier = Modifier.testTag("road-trip-edit-${trip.id}"))
                        DropdownMenuItem(text = { Text(strings.text(UiText.DELETE_TRIP)) },
                            leadingIcon = { TripGlyph(TripArt.Bin) }, onClick = { close(); onDelete() },
                            modifier = Modifier.testTag("road-trip-delete-${trip.id}"))
                    }
                }
                // The generated title already names both stops for a simple two-city route.
                if (trip.cityStops.size > 2 || (trip.cityStops.size == 2 && (trip.customTitle || trip.cityStops.any { it.transit }))) {
                    RoadTripRouteStrip(trip.cityStops, Modifier.fillMaxWidth().padding(end = 8.dp))
                }
                if (trip.countriesVisited.isNotEmpty()) {
                    val fresh = if (trip.firstTimeCountries.isNotEmpty()) Modifier.testTag("road-trip-first-time-${trip.id}") else Modifier
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (useFlags) {
                            TripFlagRow(flags, modifier = Modifier.weight(1f).then(fresh).clearAndSetSemantics {
                                text = AnnotatedString(trip.countriesVisited.joinToString())
                            }, emojiSize = 15.sp)
                            distance()
                        } else TripCountriesRow(trip, strings, MaterialTheme.typography.bodySmall,
                            Modifier.weight(1f).padding(end = 6.dp).then(fresh),
                            // Preserve route order, but never cap a row that carries a first-visit star.
                            maxLines = if (trip.firstTimeCountries.isEmpty()) 2 else Int.MAX_VALUE,
                            trailingContent = { if (flowFreshDistance) distance() })
                    }
                }
                if (isGps) {
                    Text(strings.text(UiTextWorld.GPS_POINTS_SAVED, trip.trackPointCount), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("road-trip-points-${trip.id}"))
                }
                if (!wide && !flowFreshDistance && (!useFlags || trip.countriesVisited.isEmpty())) distance()
            }
        }
    }
}

@Composable
private fun RecordingPill(strings: UiStrings) {
    Surface(shape = RoundedCornerShape(50), color = Color(0xFFFBDADA), contentColor = Color(0xFF7F1D1D), modifier = Modifier.testTag("road-trip-recording-pill")) {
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
