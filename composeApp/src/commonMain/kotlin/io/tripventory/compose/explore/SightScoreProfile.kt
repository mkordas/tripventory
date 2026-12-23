package io.tripventory.compose.explore

import io.tripventory.compose.UiTextWorld
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.Canvas
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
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
    personalInterests: Set<io.tripventory.shared.experience.TravelerInterestPreset> = emptySet(),
    preferredCurrency: String? = null,
    onTogglePersonalInterest: ((io.tripventory.shared.experience.TravelerInterestPreset) -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    var explanation by remember(score) { mutableStateOf(false) }
    var showFitDialog by remember(score) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().testTag("sight-score-profile"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (showSummary) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(heading ?: strings.text(UiTextWorld.SIGHT_SCORE_TITLE), modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium)
            Box(Modifier.testTag("sight-score-ranked-total")) { SightScoreBadge(score) }
        }
        if (onTogglePersonalInterest != null) {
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
        if (explanation) {
            Text(strings.text(UiTextWorld.SIGHT_SCORE_EXACT_NOTE), style = MaterialTheme.typography.bodySmall)
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
            val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val wide = effectiveWidth >= 504f
            val accents = scoreAxisAccents()
            val summary: @Composable () -> Unit = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            Text(strings.text(dimension.labelKey()), modifier = Modifier.weight(1f),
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
                        ScoreRadar(score, accents, Modifier.weight(1f), height = 248.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) { criteria() }
                    }
                    summary()
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!explanation) {
                        ScoreRadar(score, accents, Modifier.fillMaxWidth(), height = 208.dp)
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

/** Restore the original five data-visualization accents, calibrated for either theme. */
@Composable
private fun scoreAxisAccents(): List<Color> {
    val scheme = MaterialTheme.colorScheme
    val contrast = if (scheme.surface.luminance() > 0.5f) 0.40f else 0.08f
    return listOf(
        Color(0xFFE5B65F), Color(0xFFB29BE5), Color(0xFF82AFDD), Color(0xFFDE91B6), Color(0xFF75C9AF),
    ).map { lerp(it, scheme.onSurface, contrast) }
}

/** Axes follow the order of the adjacent labelled rows, clockwise from the top. */
@Composable
private fun ScoreRadar(score: SightScore, accents: List<Color>, modifier: Modifier, height: Dp) {
    val scheme = MaterialTheme.colorScheme
    val brand = scheme.primary
    val grid = scheme.onSurfaceVariant.copy(alpha = 0.24f)
    val values = SightScoreDimension.entries.map { score.criterion(it) / 1000f }
    val measurer = rememberTextMeasurer()
    val axisStyle = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurface, fontWeight = FontWeight.Bold)
    val labels = values.indices.map { measurer.measure((it + 1).toString(), axisStyle) }
    Canvas(modifier.height(height).testTag("sight-score-radar")) {
        val labelRadius = labels.maxOf { maxOf(it.size.width, it.size.height) } / 2f + 4.dp.toPx()
        val radius = (size.minDimension / 2f - labelRadius * 2f - 10.dp.toPx()).coerceAtLeast(1f)
        fun vertex(index: Int, ratio: Float): Offset {
            val theta = index * 2 * kotlin.math.PI / values.size
            return center + Offset(kotlin.math.sin(theta).toFloat(), -kotlin.math.cos(theta).toFloat()) * (radius * ratio)
        }
        fun polygon(scale: (Int) -> Float) = Path().apply {
            values.indices.forEach { index ->
                val pt = vertex(index, scale(index))
                if (index == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
            }
            close()
        }

        // Quiet atmospheric field and a precise four-ring calibration grid.
        drawPath(polygon { 1f }, Brush.radialGradient(
            listOf(brand.copy(alpha = 0.04f), brand.copy(alpha = 0.12f)), center, radius,
        ))
        for (ring in 1..4) {
            drawPath(polygon { ring / 4f }, grid, style = Stroke(if (ring == 4) 1.4.dp.toPx() else 0.8.dp.toPx()))
        }
        values.indices.forEach { drawLine(grid, center, vertex(it, 1f), 0.8.dp.toPx()) }

        val trace = polygon { values[it] }
        drawPath(trace, Brush.radialGradient(
            listOf(brand.copy(alpha = 0.07f), brand.copy(alpha = 0.28f)), center, radius,
        ))
        // Facets and luminous edges retain the exact radii; no smoothing or score inflation.
        values.indices.forEach { index ->
            val next = (index + 1) % values.size
            val start = vertex(index, values[index])
            val end = vertex(next, values[next])
            val facet = Path().apply {
                moveTo(center.x, center.y)
                lineTo(start.x, start.y)
                lineTo(end.x, end.y)
                close()
            }
            drawPath(facet, Brush.radialGradient(
                listOf(Color.Transparent, accents[index].copy(alpha = 0.23f)), center, radius,
            ))
            if ((start - end).getDistance() > 0.5f) {
                val edge = Brush.linearGradient(listOf(accents[index], accents[next]), start, end)
                drawLine(brand.copy(alpha = 0.17f), start, end, 7.dp.toPx(), cap = StrokeCap.Round)
                drawLine(edge, start, end, 2.4.dp.toPx(), cap = StrokeCap.Round)
            }
        }
        values.forEachIndexed { index, value ->
            val point = vertex(index, value)
            val accent = accents[index]
            val glow = 11.dp.toPx()
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = 0.50f), Color.Transparent), point, glow),
                radius = glow, center = point)
            drawCircle(accent, 4.8.dp.toPx(), point)
            drawCircle(lerp(accent, scheme.onSurface, 0.70f), 2.2.dp.toPx(), point)
        }
        labels.forEachIndexed { index, label ->
            val anchor = vertex(index, 1f + (labelRadius + 6.dp.toPx()) / radius)
            drawCircle(accents[index].copy(alpha = 0.19f), labelRadius, anchor)
            drawCircle(accents[index].copy(alpha = 0.65f), labelRadius, anchor, style = Stroke(0.8.dp.toPx()))
            drawText(label, topLeft = anchor - Offset(label.size.width / 2f, label.size.height / 2f))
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
