package io.tripventory.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** What one highlight tile shows: the tonal badge, a label, a big number or word, and a small caption. */
private class HighlightTile(
    val tag: String,
    val icon: ImageVector,
    val container: Color,
    val content: Color,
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
                    "road-trip-highlight-longest", TripventoryIcons.Trophy, Color(0xFFFDEBC8), Color(0xFF7C4A03), strings.text(UiTextWorld.ROAD_HL_LONGEST),
                    it.distanceKm ?: 0.0, " km", "", roadTripDisplayName(it, strings)
                )
            )
        }
        highlights.favouriteMode?.let {
            val (container, content) = it.accent()
            add(
                HighlightTile(
                    "road-trip-highlight-mode", it.icon(), container, content, strings.text(UiTextWorld.ROAD_HL_MODE),
                    null, "", localizedTravelMode(strings, it), strings.text(UiTextWorld.ROAD_HL_TRIPS, highlights.favouriteModeTrips)
                )
            )
        }
        highlights.bestYear?.let {
            add(
                HighlightTile(
                    "road-trip-highlight-year", Icons.Filled.DateRange, Color(0xFFD7F0DD), Color(0xFF14532D), strings.text(UiTextWorld.ROAD_HL_YEAR),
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
                    Box(Modifier.size(28.dp).background(tile.container, CircleShape), contentAlignment = Alignment.Center) {
                        Icon(tile.icon, contentDescription = null, tint = tile.content, modifier = Modifier.size(16.dp))
                    }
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
