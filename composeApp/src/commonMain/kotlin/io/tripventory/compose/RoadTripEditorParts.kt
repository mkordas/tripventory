package io.tripventory.compose

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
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

/** A tiny optional HH:MM box; the surrounding row says that times are optional. */
@Composable
internal fun CompactTimeField(value: String, description: String, tag: String, isError: Boolean, onChange: (String) -> Unit) {
    BasicTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface, textAlign = TextAlign.Center),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        modifier = Modifier
            .width(72.dp).height(34.dp)
            .border(1.dp, if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline, RoundedCornerShape(10.dp))
            .semantics { contentDescription = description }
            .testTag(tag),
        decorationBox = { inner ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (value.isEmpty()) Text("--:--", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.outline)
                inner()
            }
        }
    )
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
