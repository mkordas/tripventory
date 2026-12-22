package io.tripventory.compose.explore

import io.tripventory.compose.UiTextWorld
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreDimension

internal fun SightScoreDimension.labelKey(): String = when (this) {
    SightScoreDimension.WOW -> UiTextWorld.SIGHT_SCORE_WOW
    SightScoreDimension.UNIQUENESS -> UiTextWorld.SIGHT_SCORE_UNIQUE
    SightScoreDimension.SIGNIFICANCE -> UiTextWorld.SIGHT_SCORE_SIGNIFICANCE
    SightScoreDimension.ATMOSPHERE -> UiTextWorld.SIGHT_SCORE_ATMOSPHERE
    SightScoreDimension.EXPERIENCE -> UiTextWorld.SIGHT_SCORE_EXPERIENCE
}

private fun SightScoreDimension.helpKey(): String = when (this) {
    SightScoreDimension.WOW -> UiTextWorld.SIGHT_SCORE_WOW_HELP
    SightScoreDimension.UNIQUENESS -> UiTextWorld.SIGHT_SCORE_UNIQUE_HELP
    SightScoreDimension.SIGNIFICANCE -> UiTextWorld.SIGHT_SCORE_SIGNIFICANCE_HELP
    SightScoreDimension.ATMOSPHERE -> UiTextWorld.SIGHT_SCORE_ATMOSPHERE_HELP
    SightScoreDimension.EXPERIENCE -> UiTextWorld.SIGHT_SCORE_EXPERIENCE_HELP
}

private val accents = listOf(Color(0xFFE5B65F), Color(0xFFB29BE5), Color(0xFF82AFDD), Color(0xFFDE91B6), Color(0xFF75C9AF))

internal fun SightScore.display(strings: UiStrings, dimension: SightScoreDimension? = null): String =
    strings.decimal(displayedTenths(dimension) / 10.0, 1)

@Composable
internal fun SightScoreBadge(score: SightScore, dimension: SightScoreDimension? = null) {
    val strings = LocalUiStrings.current
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp)) {
        Text(score.display(strings, dimension), modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
internal fun SightScoreProfile(
    score: SightScore,
    modifier: Modifier = Modifier,
    heading: String? = null,
    showSummary: Boolean = true,
) {
    val strings = LocalUiStrings.current
    var explanation by remember(score) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().testTag("sight-score-profile"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showSummary) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(heading ?: strings.text(UiTextWorld.SIGHT_SCORE_TITLE), modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium)
            SightScoreBadge(score)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            ExperienceScorePair(score)
            if (score.hasMaterialRealityGap) {
                Text(
                    strings.text(io.tripventory.compose.UiTextExperience.SCORE_FRICTION_NOTE),
                    style = MaterialTheme.typography.bodySmall,
                    color = io.tripventory.compose.TripventorySemanticColors.warning,
                    modifier = Modifier.testTag("sight-score-reality-gap-note"),
                )
            }
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val sideBySide = maxWidth >= 620.dp
            val bars: @Composable (Modifier) -> Unit = { mod ->
                Column(mod, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SightScoreDimension.entries.forEach { dimension ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(strings.text(dimension.labelKey()), modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelLarge)
                                Text(score.display(strings, dimension), fontWeight = FontWeight.SemiBold)
                            }
                            Surface(Modifier.fillMaxWidth().height(6.dp), shape = RoundedCornerShape(5.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                                Box {
                                    Surface(Modifier.fillMaxWidth(score.criterion(dimension) / 1000f).height(6.dp),
                                        color = accents[dimension.ordinal], shape = RoundedCornerShape(5.dp)) {}
                                }
                            }
                        }
                    }
                }
            }
            if (sideBySide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    SightScoreRadarChart(score)
                    bars(Modifier.weight(1f))
                }
            } else {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    // Keep the summary and method closer on phones. The labeled bars retain
                    // every criterion while the expanded method temporarily replaces the radar.
                    if (!explanation) SightScoreRadarChart(score)
                    bars(Modifier.fillMaxWidth())
                }
            }
        }
        TextButton(onClick = { explanation = !explanation }, modifier = Modifier.testTag("sight-score-explanation")) {
            Text(strings.text(UiTextWorld.SIGHT_SCORE_METHOD))
        }
        if (explanation) {
            Text(strings.text(UiTextWorld.SIGHT_SCORE_EXACT_NOTE), style = MaterialTheme.typography.bodySmall)
            SightScoreDimension.entries.forEach { dimension ->
                Text("${strings.text(dimension.labelKey())} · ${dimension.weight}% — ${strings.text(dimension.helpKey())}",
                    style = MaterialTheme.typography.bodySmall)
            }
            Text(strings.text(UiTextWorld.SIGHT_SCORE_RATIONALE_EN), style = MaterialTheme.typography.labelMedium)
            Text(score.rationale, style = MaterialTheme.typography.bodyMedium)
            Text(score.source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SightScoreComparison(leftName: String, left: SightScore, rightName: String, right: SightScore) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().testTag("sight-score-comparison"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text(UiTextWorld.SIGHT_SCORE_COMPARE), style = MaterialTheme.typography.titleMedium)
        Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                Text(leftName, fontWeight = FontWeight.SemiBold)
                Box(Modifier.testTag("sight-score-total-left")) { SightScoreBadge(left) }
            }
            Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                Text(rightName, fontWeight = FontWeight.SemiBold)
                Box(Modifier.testTag("sight-score-total-right")) { SightScoreBadge(right) }
            }
        }
        SightScoreDimension.entries.forEach { dimension ->
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(left.display(strings, dimension), fontWeight = FontWeight.SemiBold)
                    Text(strings.text(dimension.labelKey()), Modifier.weight(1f).padding(horizontal = 6.dp),
                        style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    Text(right.display(strings, dimension), fontWeight = FontWeight.SemiBold)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                        Surface(Modifier.fillMaxWidth(left.criterion(dimension) / 1000f).height(5.dp),
                            color = accents[dimension.ordinal], shape = RoundedCornerShape(4.dp)) {}
                    }
                    Box(Modifier.weight(1f)) {
                        Surface(Modifier.fillMaxWidth(right.criterion(dimension) / 1000f).height(5.dp),
                            color = MaterialTheme.colorScheme.tertiary, shape = RoundedCornerShape(4.dp)) {}
                    }
                }
            }
        }
    }
}
