package io.tripventory.compose

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.log10

/** How far along a log scale a figure sits, 0 to 1; populations and visitor counts span many orders of magnitude. */
internal fun logFraction(value: Long?, low: Double, high: Double): Float {
    if (value == null || value <= 0L) return 0f
    return ((log10(value.toDouble()) - log10(low)) / (log10(high) - log10(low))).toFloat().coerceIn(0.04f, 1f)
}

/**
 * Two side-by-side fact boxes for a country: its population and its yearly visitors. Each shows the figure, counted up when the
 * card opens, over a thin bar on a log scale so a village and a giant are both readable at a glance.
 */
@Composable
internal fun CountryFactsRow(population: Long?, annualVisitors: Long?, accent: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier, tagPrefix: String = "overview-country") {
    val strings = LocalUiStrings.current
    val benchmarks = LocalCountryBenchmarks.current
    val reduced = io.tripventory.compose.common.rememberReducedMotion() || platformPrefersReducedMotion()
    val progress = remember(population, annualVisitors, reduced) { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(progress) {
        if (!reduced) progress.animateTo(1f, tween(900, easing = FastOutSlowInEasing))
    }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FactBox(
            icon = StatIcons.Groups, label = strings.text(UiTextWorld.OVERVIEW_FACT_POPULATION),
            value = population?.let {
                if (it == 0L) "0" else {
                    val displayed = (it * progress.value).toLong().coerceAtLeast(1)
                    if (it < 100_000L) strings.integer(displayed) else strings.compactVisitors(displayed)
                }
            } ?: "–",
            share = benchmarks?.populationShare(population), population = true, fraction = logFraction(population, 10.0, 1.5e9), progress = progress.value, accent = accent,
            modifier = Modifier.weight(1f).testTag("$tagPrefix-population")
        )
        FactBox(
            icon = StatIcons.Luggage, label = strings.text(UiTextWorld.OVERVIEW_FACT_VISITORS),
            value = when {
                annualVisitors == null -> "–"
                annualVisitors < 100 -> "<100"
                else -> strings.compactVisitors((annualVisitors * progress.value).toLong().coerceAtLeast(1))
            },
            share = benchmarks?.visitorShare(annualVisitors), population = false, fraction = logFraction(annualVisitors, 100.0, 1e8), progress = progress.value, accent = accent,
            modifier = Modifier.weight(1f).testTag("$tagPrefix-visitors")
        )
    }
}

/** The bar shows how this country ranks among all countries (its [share]); without the country list it falls back to a log scale. */
@Composable
private fun FactBox(
    icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, value: String, share: Float?, population: Boolean, fraction: Float, progress: Float,
    accent: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val bar = (share ?: fraction).coerceIn(0.03f, 1f) * progress
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.10f)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            androidx.compose.material3.Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.18f))) {
            Box(Modifier.fillMaxWidth(bar).height(4.dp).clip(RoundedCornerShape(50)).background(accent))
        }
        if (share != null) Text(
            rankCaption(strings, share, population),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** The rank in words: the extremes read as "Among the 2% smallest countries", the middle as "More populous than 40% of countries". */
private fun rankCaption(strings: UiStrings, share: Float, population: Boolean): String {
    val low = if (population) UiTextWorld.OVERVIEW_FACT_POP_LOW else UiTextWorld.OVERVIEW_FACT_VIS_LOW
    val high = if (population) UiTextWorld.OVERVIEW_FACT_POP_HIGH else UiTextWorld.OVERVIEW_FACT_VIS_HIGH
    val mid = if (population) UiTextWorld.OVERVIEW_FACT_POP_MID else UiTextWorld.OVERVIEW_FACT_VIS_MID
    return when {
        share <= 0.10f -> strings.text(low, kotlin.math.ceil(share * 100f).toInt().coerceIn(1, 10))
        share >= 0.90f -> strings.text(high, kotlin.math.ceil((1f - share) * 100f).toInt().coerceIn(1, 10))
        else -> strings.text(mid, (share * 100f).toInt().coerceIn(11, 89))
    }
}
