package io.tripventory.compose.explore

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.Icon
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.Icons
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.UiTextAviation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.AttributedCatalogueTextView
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

/** Airports reuse the five stored criteria, but two of them mean something else (TV-1033). */
internal fun SightScoreDimension.airportLabelKey(): String = when (this) {
    SightScoreDimension.SIGNIFICANCE -> UiTextAviation.AIRPORT_SCORE_DISCOVER
    SightScoreDimension.EXPERIENCE -> UiTextAviation.AIRPORT_SCORE_COMFORT
    else -> labelKey()
}

internal fun SightScoreDimension.airportHelpKey(): String = when (this) {
    SightScoreDimension.SIGNIFICANCE -> UiTextAviation.AIRPORT_SCORE_DISCOVER_HELP
    SightScoreDimension.EXPERIENCE -> UiTextAviation.AIRPORT_SCORE_COMFORT_HELP
    else -> helpKey()
}

/** Airport totals are published to two decimals (half-up), e.g. 9.45. */
internal fun SightScore.airportTotal(strings: UiStrings): String =
    strings.decimal(((totalTenThousandths + 50) / 100) / 100.0, 2)

private fun SightScoreDimension.helpKey(): String = when (this) {
    SightScoreDimension.WOW -> UiTextWorld.SIGHT_SCORE_WOW_HELP
    SightScoreDimension.UNIQUENESS -> UiTextWorld.SIGHT_SCORE_UNIQUE_HELP
    SightScoreDimension.SIGNIFICANCE -> UiTextWorld.SIGHT_SCORE_SIGNIFICANCE_HELP
    SightScoreDimension.ATMOSPHERE -> UiTextWorld.SIGHT_SCORE_ATMOSPHERE_HELP
    SightScoreDimension.EXPERIENCE -> UiTextWorld.SIGHT_SCORE_EXPERIENCE_HELP
}



internal fun SightScore.display(strings: UiStrings, dimension: SightScoreDimension? = null): String =
    strings.decimal(displayedTenths(dimension) / 10.0, 1)

/** Rating in a dense place row: the star says what the number is without a second line. */
@Composable
internal fun PlaceScoreTag(score: SightScore, placeId: String) {
    val strings = LocalUiStrings.current
    val value = score.display(strings)
    val label = "${strings.text(UiTextWorld.SIGHT_SCORE_TITLE)} $value"
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.testTag("explore-score-$placeId")
            .clearAndSetSemantics { contentDescription = label }
            .background(colors.primary.copy(alpha = .16f), RoundedCornerShape(7.dp))
            .padding(start = 4.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Star, contentDescription = null, tint = colors.primary, modifier = Modifier.size(12.dp))
        Text(value, style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.Bold, color = colors.onSurface, maxLines = 1)
    }
}

@Composable
internal fun SightScoreBadge(score: SightScore, dimension: SightScoreDimension? = null, airport: Boolean = false) {
    val strings = LocalUiStrings.current
    val largeAirportTotal = airport && dimension == null && LocalDensity.current.fontScale >= 1.5f
    val scale = LocalDensity.current.fontScale
    // In the stacked large-text airport header the full card width is available.
    // A minimum width alone can leave a centered paragraph laid out at the available
    // width while its measured text box is smaller. Use that available width rather
    // than guessing an intrinsic width or reducing the chosen font scale.
    val numberBounds = if (largeAirportTotal) Modifier.fillMaxWidth()
        .heightIn(min = (32 * scale).dp) else Modifier
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(12.dp)) {
        Text(if (airport && dimension == null) score.airportTotal(strings) else score.display(strings, dimension),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp).then(numberBounds),
            textAlign = TextAlign.Center,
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
    personalInterests: Set<io.tripventory.shared.experience.TravelerInterestPreset> = emptySet(),
    preferredCurrency: String? = null,
    onTogglePersonalInterest: ((io.tripventory.shared.experience.TravelerInterestPreset) -> Unit)? = null,
    airport: Boolean = false,
) {
    val strings = LocalUiStrings.current
    var explanation by remember(score) { mutableStateOf(false) }
    var showFitDialog by remember(score) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().testTag("sight-score-profile"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showSummary) {
            val title = heading ?: strings.text(UiTextWorld.SIGHT_SCORE_TITLE)
            if (airport && LocalDensity.current.fontScale >= 1.5f) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Box(Modifier.testTag("sight-score-ranked-total")) { SightScoreBadge(score, airport = airport) }
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    Box(Modifier.testTag("sight-score-ranked-total")) { SightScoreBadge(score, airport = airport) }
                }
            }
        }
        if (!airport && onTogglePersonalInterest != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(strings.text(io.tripventory.compose.UiTextExperience.PERSONAL_FIT),
                    modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                if (personalInterests.isEmpty()) {
                    PersonalFitAdjustEmblem(0, "sight-score-personal-fit", onClick = { showFitDialog = true })
                } else {
                    PersonalScorePill(score, personalInterests, "sight-score-personal-fit",
                        onClick = { showFitDialog = true })
                }
            }
        }
        if (showFitDialog && onTogglePersonalInterest != null) {
            PersonalFitDetailDialog(
                title = strings.text(io.tripventory.compose.UiTextExperience.PERSONAL_FIT),
                score = score,
                personalInterests = personalInterests,
                preferredCurrency = preferredCurrency,
                onToggleInterest = onTogglePersonalInterest,
                onDismiss = { showFitDialog = false },
            )
        }
        // The note promises one-decimal rounding, which airport totals do not use.
        if (explanation && !airport) {
            Text(strings.text(UiTextWorld.SIGHT_SCORE_EXACT_NOTE), style = MaterialTheme.typography.bodySmall)
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val wide = effectiveWidth >= 504f
            val accents = scoreAxisAccents()
            // Intrinsic and realistic-visit summaries describe attractions, not airports.
            val summary: @Composable () -> Unit = {
                if (!airport) Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
            }
            val criteria: @Composable () -> Unit = {
                SightScoreDimension.entries.forEach { dimension ->
                    val accent = accents[dimension.ordinal]
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            // The number and accent match the chart axis; color is never the only cue.
                            Box(
                                Modifier.size((20 * LocalDensity.current.fontScale.coerceAtLeast(1f)).dp)
                                    .background(accent.copy(alpha = 0.16f), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text((dimension.ordinal + 1).toString(), style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold)
                            }
                            Text(strings.text(if (airport) dimension.airportLabelKey() else dimension.labelKey()), modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelLarge)
                            Text(score.display(strings, dimension), style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                                fontWeight = FontWeight.Bold)
                        }
                        Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
                            val criterion = score.criterion(dimension)
                            if (criterion > 0) {
                                Box(Modifier.fillMaxWidth(criterion / 1000f).height(5.dp)
                                    .clip(CircleShape)
                                    .background(Brush.horizontalGradient(listOf(accent.copy(alpha = 0.56f), accent))))
                            }
                        }
                    }
                }
            }
            if (wide) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ScoreRadar(score, accents, Modifier.weight(1f), height = 248.dp,
                            gestureHint = strings.text(UiTextWorld.SIGHT_SCORE_RADAR_MOUSE))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) { criteria() }
                    }
                    summary()
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!explanation) {
                        ScoreRadar(score, accents, Modifier.fillMaxWidth(), height = 208.dp,
                            gestureHint = strings.text(UiTextWorld.SIGHT_SCORE_RADAR_TOUCH))
                        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) { criteria() }
                        summary()
                    } else {
                        summary()
                        criteria()
                    }
                }
            }
        }
        val focus = LocalFocusManager.current
        TextButton(onClick = { focus.clearFocus(force = true); explanation = !explanation }, modifier = Modifier.testTag("sight-score-explanation")) {
            Text(strings.text(UiTextWorld.SIGHT_SCORE_METHOD))
        }
        if (explanation) {
            SightScoreDimension.entries.forEach { dimension ->
                val label = strings.text(if (airport) dimension.airportLabelKey() else dimension.labelKey())
                val help = strings.text(if (airport) dimension.airportHelpKey() else dimension.helpKey())
                Text("$label · ${dimension.weight}% — $help",
                    style = MaterialTheme.typography.bodySmall)
            }
            score.explanationFor(strings.language.code)?.let { copy ->
                Column(Modifier.fillMaxWidth().testTag("score-public-explanation"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val label = if (copy.locale == "en") UiTextWorld.SIGHT_SCORE_RATIONALE_EN else UiTextWorld.SIGHT_SCORE_RATIONALE
                    Text(strings.text(label), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    AttributedCatalogueTextView(content = copy, tagPrefix = "score-rationale")
                }
            }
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
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.SpaceBetween) {
                Text(leftName, fontWeight = FontWeight.SemiBold)
                Box(Modifier.testTag("sight-score-total-left")) { SightScoreBadge(left) }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.SpaceBetween) {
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
                            color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(4.dp)) {}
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

@Composable
internal fun ScorePreview(score: SightScore) {
    val tone = MaterialTheme.colorScheme.primary
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        SightScoreBadge(score)
        Canvas(Modifier.width(38.dp).height(14.dp)) {
            val dimensions = SightScoreDimension.entries
            val points = dimensions.mapIndexed { index, axis ->
                Offset(2.dp.toPx() + (size.width - 4.dp.toPx()) * index / dimensions.lastIndex,
                    2.dp.toPx() + (size.height - 4.dp.toPx()) * (1f - score.criterion(axis) / 1000f))
            }
            points.forEach { point ->
                drawLine(tone.copy(alpha = 0.3f), point, Offset(point.x, size.height), 3.dp.toPx())
                drawCircle(tone, 1.5.dp.toPx(), point)
            }
            points.zipWithNext().forEach { (start, end) -> drawLine(tone, start, end, 1.5.dp.toPx()) }
        }
    }
}
