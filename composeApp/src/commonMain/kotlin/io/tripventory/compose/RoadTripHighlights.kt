package io.tripventory.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.Card
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.RoadTripDto
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** What one highlight tile shows: the tonal badge, a label, a big number or word, and a small caption. */
private class HighlightTile(
    val tag: String,
    val icon: ImageVector,
    val label: String,
    val number: Double?,
    val numberSuffix: String,
    val text: String,
    val caption: String
)

/**
 * The achievements strip under the totals: longest trip, most-used mode and best year as Material tonal cards.
 * Each card slides in one after another and its number counts up from zero.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoadTripHighlightsRow(highlights: TripHighlights, strings: UiStrings) {
    val tiles = buildList {
        highlights.longest?.let {
            add(
                HighlightTile(
                    "road-trip-highlight-longest", TripventoryIcons.Trophy, strings.text(UiTextWorld.ROAD_HL_LONGEST),
                    it.distanceKm ?: 0.0, " km", "", roadTripDisplayName(it, strings)
                )
            )
        }
        highlights.favouriteMode?.let {
            add(
                HighlightTile(
                    "road-trip-highlight-mode", it.icon(), strings.text(UiTextWorld.ROAD_HL_MODE),
                    null, "", localizedTravelMode(strings, it), strings.text(UiTextWorld.ROAD_HL_TRIPS, highlights.favouriteModeTrips)
                )
            )
        }
        highlights.bestYear?.let {
            add(
                HighlightTile(
                    "road-trip-highlight-year", Icons.Filled.DateRange, strings.text(UiTextWorld.ROAD_HL_YEAR),
                    null, "", it, strings.text(UiTextWorld.ROAD_HL_COUNTRIES, highlights.bestYearCountries)
                )
            )
        }
    }
    if (tiles.isEmpty()) return
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 10.dp).testTag("road-trip-highlights"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        tiles.forEachIndexed { index, tile -> HighlightCard(tile, strings, index, Modifier.weight(1f).widthIn(min = 150.dp)) }
    }
}

@Composable
private fun HighlightCard(tile: HighlightTile, strings: UiStrings, index: Int, modifier: Modifier) {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(120L * index)
        shown = true
    }
    val progress = remember { Animatable(0f) }
    LaunchedEffect(tile.number) { progress.animateTo(1f, tween(900, delayMillis = 120 * index, easing = FastOutSlowInEasing)) }
    AnimatedVisibility(shown, modifier, enter = fadeIn(tween(350)) + slideInVertically(tween(450, easing = FastOutSlowInEasing)) { it / 3 }) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth().testTag(tile.tag)
        ) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(tile.icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Text(
                        tile.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                }
                val value = tile.number?.let { strings.decimal((it * progress.value).roundToInt().toDouble(), 0) + tile.numberSuffix } ?: tile.text
                Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
                Text(
                    tile.caption, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripStats(trips: List<RoadTripDto>, strings: UiStrings, modifier: Modifier) {
    var expanded by remember { mutableStateOf(false) }
    val countries = trips.flatMap { it.countriesVisited }.toSet().size
    val places = trips.flatMap { trip -> trip.cityStops.map { it.geoEntityId } }.toSet().size
    val summary = roadTripTravelStatsSummary(countries, trips.measuredTripDistanceKm(), strings, trips.any { it.hasIncompleteDistance() })
    Card(modifier.testTag("road-trip-stats"), shape = RoundedCornerShape(16.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        val compact = compactTripLayout()
        val title = strings.text(UiTextWorld.TRAVEL_STATS)
        val counts = strings.text(UiTextWorld.CITY_TRIPS, places, trips.size)
        Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = if (compact) 0.dp else 4.dp)) {
            if (compact) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { expanded = !expanded },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 4.dp, vertical = 6.dp),
                        modifier = Modifier.weight(1f).testTag("road-trip-stats-toggle").semantics { contentDescription = title }) {
                        TripGlyph(TripArt.Stats)
                        FlowRow(Modifier.weight(1f).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(summary, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                        }
                        TripChevron(expanded)
                    }
                }
                if (expanded) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(counts, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
                    InfoHint(strings.text(UiTextWorld.DISTANCE_NOTE), tag = "road-trip-distance-info")
                }
            } else {
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(colors = androidx.compose.material3.ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface), onClick = { expanded = !expanded }, modifier = Modifier.testTag("road-trip-stats-toggle")) {
                            TripGlyph(TripArt.Stats)
                            Text(title, Modifier.padding(horizontal = 6.dp))
                            TripChevron(expanded)
                        }
                        InfoHint(strings.text(UiTextWorld.DISTANCE_NOTE), tag = "road-trip-distance-info")
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                        Text(summary, style = MaterialTheme.typography.titleSmall)
                        Text(counts, style = MaterialTheme.typography.titleSmall)
                    }
                }
            }
            if (expanded) RoadTripHighlightsRow(tripHighlights(trips), strings)
        }
    }
}
