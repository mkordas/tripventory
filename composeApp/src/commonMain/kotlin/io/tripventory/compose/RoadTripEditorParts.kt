package io.tripventory.compose

import io.tripventory.compose.map.TerritoryNames
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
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
internal fun CompactTimeField(value: String, description: String, tag: String, isError: Boolean, emptyLabel: String = "--:--", onChange: (String) -> Unit) {
    val strings = LocalUiStrings.current
    var open by remember { mutableStateOf(false) }
    val chosen = clockParts(value) != null
    Surface(
        onClick = { open = true },
        shape = RoundedCornerShape(50),
        color = if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
        border = if (isError) androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.error) else null,
        modifier = Modifier.heightIn(min = 40.dp).semantics { contentDescription = description }.testTag(tag)
    ) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
            Text(
                if (chosen) formatClock(clockParts(value)!!.first, clockParts(value)!!.second) else emptyLabel,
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
                        if (chosen) TextButton(onClick = { onChange(""); open = false }) { Text(strings.text(UiTextWorld.ROAD_CLEAR_TIME)) }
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
    Surface(shape = RoundedCornerShape(14.dp), color = androidx.compose.ui.graphics.Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("road-trip-live-distance")) {
        Row(Modifier.padding(start = 14.dp, top = 4.dp, bottom = 4.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("≈ ${strings.decimal(shown.roundToInt().toDouble(), 0)} km", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            InfoHint(hint, tag = "road-trip-live-distance-hint")
        }
    }
}

@Composable
internal fun TripPlaceOption(
    place: PlaceDto, strings: UiStrings, previewKm: Double?, keyboardHint: Boolean, enabled: Boolean, onClick: () -> Unit,
) {
    val details = listOfNotNull(
        localizedEntityType(strings, place.entityType),
        previewKm?.let { "+${strings.decimal(it, 0)} km" },
    ).joinToString(" · ")
    Surface(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(12.dp),
        color = if (keyboardHint) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent,
        modifier = Modifier.fillMaxWidth().semantics { role = Role.Button }.testTag("road-trip-city-option-${place.geoEntityId}")
    ) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = if (compactTripLayout()) 5.dp else 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TripPlaceBadge(place.entityType)
            Column(Modifier.weight(1f)) {
                // City-states share the country's name, so both follow the bundled territory translation.
                val country = place.countryName?.let { TerritoryNames.localize(it, strings.language) }
                val translated = TerritoryNames.localize(place.name, strings.language)
                val name = if (translated == country) translated else place.name
                Text("+ " + listOfNotNull(name, country?.takeUnless { it.equals(name, true) }).joinToString(" · "),
                    style = MaterialTheme.typography.titleSmall)
                Text(details, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (keyboardHint) Text("Tab", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
internal fun TripRouteHeading(route: RouteDistance, strings: UiStrings) {
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically
    ) {
        Text(strings.text(UiTextWorld.STOP_ORDER), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        if (route.measuredLegs > 0) LiveDistanceBadge(route, strings, strings.text(UiTextWorld.DISTANCE_STRAIGHT))
    }
}

@Composable
internal fun TripStopLabel(place: PlaceDto, index: Int, leg: Double?, strings: UiStrings, modifier: Modifier, transit: Boolean) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        TripPlaceBadge(place.entityType)
        Column(Modifier.weight(1f)) {
            Text("${index + 1}. ${place.name}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            val detail = listOfNotNull(
                if (transit) strings.text(UiTextWorld.STOP_TRANSIT) else null,
                place.countryName?.takeUnless { it.equals(place.name, true) },
                leg?.let { "+${strings.decimal(it, 0)} km" }
            ).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
