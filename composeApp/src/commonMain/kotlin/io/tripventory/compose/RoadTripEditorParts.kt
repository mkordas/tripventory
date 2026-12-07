package io.tripventory.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import kotlin.math.roundToInt

/** Straight-line distances along an ordered list of places: one value per leg (null when a coordinate is missing) and their sum. */
internal data class RouteDistance(val legsKm: List<Double?>, val totalKm: Double) {
    val measuredLegs: Int get() = legsKm.count { it != null }
}

internal fun routeDistance(places: List<PlaceDto>): RouteDistance {
    val legs = places.zipWithNext { a, b ->
        val aLat = a.latitude; val aLon = a.longitude; val bLat = b.latitude; val bLon = b.longitude
        if (aLat == null || aLon == null || bLat == null || bLon == null) null
        else FlightDistanceCalculator.greatCircleKm(GeoCoordinate(aLat, aLon), GeoCoordinate(bLat, bLon))
    }
    return RouteDistance(legs, legs.sumOf { it ?: 0.0 })
}

/** "HH:MM" from a typed or stored value, or null when it is not a clock time. */
internal fun clockParts(value: String): Pair<Int, Int>? {
    val match = Regex("""^(\d{1,2}):(\d{2})$""").matchEntire(normalizeClockTime(value).trim()) ?: return null
    val hour = match.groupValues[1].toInt(); val minute = match.groupValues[2].toInt()
    return if (hour in 0..23 && minute in 0..59) hour to minute else null
}

internal fun formatClock(hour: Int, minute: Int): String = "${hour.toString().padStart(2, '0')}:${minute.toString().padStart(2, '0')}"

/** A small optional time pill ("--:--" until chosen) that opens the Material time picker; the stored value stays "HH:MM". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CompactTimeField(value: String, description: String, tag: String, isError: Boolean, onChange: (String) -> Unit) {
    val strings = LocalUiStrings.current
    var open by remember { mutableStateOf(false) }
    val chosen = clockParts(value) != null
    Surface(
        onClick = { open = true },
        shape = RoundedCornerShape(50),
        color = if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        border = if (isError) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error) else null,
        modifier = Modifier.height(32.dp).semantics { contentDescription = description }.testTag(tag)
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(
                if (chosen) formatClock(clockParts(value)!!.first, clockParts(value)!!.second) else "--:--",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                color = if (chosen) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1
            )
        }
    }
    if (open) {
        val initial = clockParts(value)
        val state = rememberTimePickerState(initialHour = initial?.first ?: 12, initialMinute = initial?.second ?: 0, is24Hour = true)
        androidx.compose.foundation.text.selection.DisableSelection {
            AlertDialog(
                onDismissRequest = { open = false },
                title = { Text(description) },
                text = { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(state = state) } },
                confirmButton = { TextButton(onClick = { onChange(formatClock(state.hour, state.minute)); open = false }) { Text(strings.text(UiText.COMMON_OK)) } },
                dismissButton = {
                    Row {
                        if (chosen) TextButton(onClick = { onChange(""); open = false }) { Text(strings.text(UiText.ROAD_CLEAR_TIME)) }
                        TextButton(onClick = { open = false }) { Text(strings.text(UiText.COMMON_CANCEL)) }
                    }
                }
            )
        }
    }
}

/** The running total while stops are added; the number counts up to its new value. */
@Composable
internal fun LiveDistanceBadge(distance: RouteDistance, strings: UiStrings, hint: String) {
    val shown by animateFloatAsState(distance.totalKm.toFloat(), tween(500), label = "route-km")
    Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.tertiaryContainer, contentColor = MaterialTheme.colorScheme.onTertiaryContainer, modifier = Modifier.fillMaxWidth().testTag("road-trip-live-distance")) {
        Row(Modifier.padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("≈ ${strings.decimal(shown.roundToInt().toDouble(), 0)} km", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            InfoHint(hint, tag = "road-trip-live-distance-hint")
        }
    }
}

/** Three small facts under the totals: the longest trip, the mode used most, and the year with the most countries. */
@Composable
internal fun RoadTripHighlightsRow(highlights: TripHighlights, strings: UiStrings) {
    val tiles = buildList<Pair<String, String>> {
        highlights.longest?.let { add(strings.text(UiText.ROAD_HL_LONGEST) to "${strings.decimal(it.distanceKm ?: 0.0, 0)} km · ${roadTripDisplayName(it, strings)}") }
        highlights.favouriteMode?.let { add(strings.text(UiText.ROAD_HL_MODE) to strings.text(UiText.ROAD_HL_MODE_VALUE, localizedTravelMode(strings, it), highlights.favouriteModeTrips)) }
        highlights.bestYear?.let { add(strings.text(UiText.ROAD_HL_YEAR) to strings.text(UiText.ROAD_HL_YEAR_VALUE, it, highlights.bestYearCountries)) }
    }
    if (tiles.isEmpty()) return
    androidx.compose.foundation.layout.Column(
        Modifier.fillMaxWidth().padding(top = 8.dp).testTag("road-trip-highlights"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        tiles.forEach { (label, value) ->
            Surface(shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(0.4f))
                    Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, modifier = Modifier.weight(0.6f))
                }
            }
        }
    }
}
