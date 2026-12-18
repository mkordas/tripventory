package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import io.tripventory.shared.api.SightScoreStatus

internal fun SightScoreDimension.labelKey(): String = when (this) {
    SightScoreDimension.WOW -> "sight.score.wow"
    SightScoreDimension.UNIQUENESS -> "sight.score.unique"
    SightScoreDimension.SIGNIFICANCE -> "sight.score.significance"
    SightScoreDimension.ATMOSPHERE -> "sight.score.atmosphere"
    SightScoreDimension.EXPERIENCE -> "sight.score.experience"
}

private val accents = listOf(Color(0xFFE5B65F), Color(0xFFB29BE5), Color(0xFF82AFDD), Color(0xFFDE91B6), Color(0xFF75C9AF))

internal fun SightScore.display(strings: UiStrings, dimension: SightScoreDimension? = null): String =
    strings.decimal(orderedValue(dimension) / 10000.0, 2)

@Composable
internal fun SightScoreBadge(score: SightScore, dimension: SightScoreDimension? = null) {
    val strings = LocalUiStrings.current
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 5.dp), horizontalAlignment = Alignment.End) {
            Text(score.display(strings, dimension), color = MaterialTheme.colorScheme.onSecondaryContainer,
                style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (score.status == SightScoreStatus.PILOT) {
                Text(strings.text("sight.score.pilot"), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

@Composable
internal fun SightScoreProfile(score: SightScore, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    var explanation by remember(score) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().testTag("sight-score-profile"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(strings.text("sight.score.title"), style = MaterialTheme.typography.titleMedium)
                Text(strings.text(if (score.status == SightScoreStatus.PILOT) "sight.score.pilot.note" else "sight.score.editorial"),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            SightScoreBadge(score)
        }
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
        TextButton(onClick = { explanation = !explanation }, modifier = Modifier.testTag("sight-score-explanation")) {
            Text(strings.text("sight.score.method"))
        }
        if (explanation) {
            SightScoreDimension.entries.forEach { dimension ->
                Text("${strings.text(dimension.labelKey())} · ${dimension.weight}% — ${strings.text(dimension.labelKey() + ".help")}",
                    style = MaterialTheme.typography.bodySmall)
            }
            Text(strings.text("sight.score.rationale.en"), style = MaterialTheme.typography.labelMedium)
            Text(score.rationale, style = MaterialTheme.typography.bodyMedium)
            Text(score.source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun SightScoreComparison(leftName: String, left: SightScore, rightName: String, right: SightScore) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().testTag("sight-score-comparison"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text("sight.score.compare"), style = MaterialTheme.typography.titleMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) { Text(leftName, fontWeight = FontWeight.SemiBold); SightScoreBadge(left) }
            Column(Modifier.weight(1f)) { Text(rightName, fontWeight = FontWeight.SemiBold); SightScoreBadge(right) }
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
