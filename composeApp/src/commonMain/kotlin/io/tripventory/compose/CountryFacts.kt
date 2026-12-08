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
    val progress = remember(population, annualVisitors) { Animatable(0f) }
    LaunchedEffect(population, annualVisitors) { progress.animateTo(1f, tween(900, easing = FastOutSlowInEasing)) }
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FactBox(
            emoji = "🧑‍🤝‍🧑", label = strings.text(UiText.OVERVIEW_FACT_POPULATION),
            value = population?.let { if (it == 0L) "0" else strings.compactVisitors((it * progress.value).toLong().coerceAtLeast(1)) } ?: "–",
            fraction = logFraction(population, 10.0, 1.5e9) * progress.value, accent = accent,
            modifier = Modifier.weight(1f).testTag("$tagPrefix-population")
        )
        FactBox(
            emoji = "🧳", label = strings.text(UiText.OVERVIEW_FACT_VISITORS),
            value = when {
                annualVisitors == null -> "–"
                annualVisitors < 100 -> "<100"
                else -> strings.compactVisitors((annualVisitors * progress.value).toLong().coerceAtLeast(1))
            },
            fraction = logFraction(annualVisitors, 100.0, 1e8) * progress.value, accent = accent,
            modifier = Modifier.weight(1f).testTag("$tagPrefix-visitors")
        )
    }
}

@Composable
private fun FactBox(emoji: String, label: String, value: String, fraction: Float, accent: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(accent.copy(alpha = 0.10f)).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text("$emoji  $label", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)).background(accent.copy(alpha = 0.18f))) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).clip(RoundedCornerShape(50)).background(accent))
        }
    }
}
