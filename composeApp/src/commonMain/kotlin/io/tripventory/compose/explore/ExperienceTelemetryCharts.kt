package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.ExperienceReliability
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.api.FactorSeverity
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreDimension
import io.tripventory.shared.experience.MonthWindow
import io.tripventory.shared.experience.SeasonTimingVerdict
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

@Composable
internal fun ExperienceHourRuler(factors: List<ExperienceFactorDto>, modifier: Modifier = Modifier) {
    val windows = factors.filter {
        !it.stale && it.factState == FactorFactState.PRESENT &&
            it.measurement?.unit == ExperienceMeasureUnit.LOCAL_MINUTE_OF_DAY
    }
    if (windows.isEmpty()) return
    val strings = LocalUiStrings.current
    val primary = MaterialTheme.colorScheme.primary
    val gold = TripventorySemanticColors.achievement
    val nightBand = MaterialTheme.colorScheme.surfaceContainerLow
    val daylight = MaterialTheme.colorScheme.surfaceContainerHighest
    val tickColor = MaterialTheme.colorScheme.outlineVariant

    Surface(
        modifier = modifier.fillMaxWidth().testTag("experience-hour-windows"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            windows.forEach { factor ->
                val interval = factor.measurement ?: return@forEach
                val durationMinutes = (interval.maximum - interval.minimum).toInt().coerceAtLeast(1)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    @OptIn(ExperimentalLayoutApi::class)
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(ExperienceGlyphs.factor(factor.code), contentDescription = null, tint = primary, modifier = Modifier.size(16.dp))
                            Text(
                                strings.text(UiTextExperience.factorKey(factor.code)),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                "${formatLocalMinutes(interval.minimum)}–${formatLocalMinutes(interval.maximum)}",
                                style = MaterialTheme.typography.titleMedium,
                                color = primary,
                                fontWeight = FontWeight.Bold,
                            )
                            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
                                Text(
                                    formatDurationRange(DurationRangeDto(durationMinutes.coerceAtMost(1440), durationMinutes.coerceAtMost(1440)), strings),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                        val w = size.width
                        val trackTop = 5.dp.toPx()
                        val trackH = 10.dp.toPx()
                        val trackR = CornerRadius(trackH / 2f, trackH / 2f)

                        // Ambient 24-hour twilight-daylight-dusk gradient track.
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                0.0f to nightBand,
                                0.22f to nightBand,
                                0.30f to daylight,
                                0.50f to gold.copy(alpha = 0.22f),
                                0.72f to daylight,
                                0.84f to nightBand,
                                1.0f to nightBand,
                            ),
                            topLeft = Offset(0f, trackTop),
                            size = Size(w, trackH),
                            cornerRadius = trackR,
                        )

                        // Hourly minor ticks, 3h mid ticks, and 6h major ticks.
                        for (hour in 0..24) {
                            val x = w * (hour / 24f)
                            val major = hour % 6 == 0
                            val mid = hour % 3 == 0
                            drawLine(
                                color = if (major) tickColor else tickColor.copy(alpha = if (mid) 0.55f else 0.32f),
                                start = Offset(x, trackTop + trackH + 2.dp.toPx()),
                                end = Offset(x, trackTop + trackH + (if (major) 8.dp else if (mid) 5.dp else 3.5.dp).toPx()),
                                strokeWidth = (if (major) 1.4.dp else 0.9.dp).toPx(),
                            )
                        }

                        // Active luminous interval capsule.
                        val startX = (interval.minimum / 1440f).coerceIn(0f, 1f) * w
                        val endX = (interval.maximum / 1440f).coerceIn(0f, 1f) * w
                        val minW = 10.dp.toPx()
                        val pillW = max(endX - startX, minW).coerceAtMost(w)
                        val pillX = startX.coerceAtMost(w - pillW)

                        drawRoundRect(
                            color = primary.copy(alpha = 0.26f),
                            topLeft = Offset((pillX - 2.dp.toPx()).coerceAtLeast(0f), trackTop - 3.dp.toPx()),
                            size = Size((pillW + 4.dp.toPx()).coerceAtMost(w), trackH + 6.dp.toPx()),
                            cornerRadius = CornerRadius(trackH, trackH),
                        )
                        drawRoundRect(
                            color = primary,
                            topLeft = Offset(pillX, trackTop),
                            size = Size(pillW, trackH),
                            cornerRadius = trackR,
                        )
                        // Crisp vertical endpoint markers.
                        drawLine(Color(0xFFE0E6FF), Offset(pillX + 2.dp.toPx(), trackTop - 2.dp.toPx()), Offset(pillX + 2.dp.toPx(), trackTop + trackH + 2.dp.toPx()), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
                        if (pillW > 14.dp.toPx()) {
                            drawLine(Color(0xFFE0E6FF), Offset(pillX + pillW - 2.dp.toPx(), trackTop - 2.dp.toPx()), Offset(pillX + pillW - 2.dp.toPx(), trackTop + trackH + 2.dp.toPx()), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        val labels = if (LocalDensity.current.fontScale > 1.4f) listOf("00:00", "12:00", "24:00") else listOf("00:00", "06:00", "12:00", "18:00", "24:00")
                        labels.forEach { label ->
                            Text(label, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f))
                        }
                    }
                }
            }
        }
    }
}

/** Balanced compact telemetry tile showing typical visit duration on a calibrated 0–6h scale. */
@Composable
internal fun DurationTelemetryTile(duration: DurationRangeDto, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val primary = MaterialTheme.colorScheme.primary
    val primaryLight = Color(0xFFA8B8FF)
    val track = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    val tickColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
    val (start, end) = durationScaleSpan(duration.minMinutes, duration.maxMinutes)

    Surface(
        modifier = modifier.testTag("place-experience-timing"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(StatIcons.Timer, contentDescription = null, tint = primary, modifier = Modifier.size(14.dp))
                Text(strings.text(UiTextExperience.DURATION), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(formatDurationRange(duration, strings), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)
            Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                val w = size.width
                val barH = 6.dp.toPx()
                val barTop = (size.height - barH) / 2f
                val r = CornerRadius(barH / 2f, barH / 2f)

                drawRoundRect(track, Offset(0f, barTop), Size(w, barH), r)
                for (hour in 0..6) {
                    val x = (w * (hour / 6f)).coerceIn(0.8.dp.toPx(), w - 0.8.dp.toPx())
                    val major = hour % 3 == 0
                    val tickBottom = barTop + barH + if (major) 4.dp.toPx() else 2.5.dp.toPx()
                    drawLine(
                        color = if (major) tickColor.copy(alpha = 0.65f) else tickColor,
                        start = Offset(x, barTop + barH + 1.dp.toPx()),
                        end = Offset(x, tickBottom),
                        strokeWidth = if (major) 1.2.dp.toPx() else 0.8.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                val sx = (w * start).coerceIn(0f, w)
                val ex = (w * end).coerceIn(sx, w)
                val spanW = (ex - sx).coerceAtLeast(10.dp.toPx()).coerceAtMost(w)
                val spanX = sx.coerceAtMost(w - spanW)
                drawRoundRect(
                    color = primary.copy(alpha = 0.24f),
                    topLeft = Offset((spanX - 1.5.dp.toPx()).coerceAtLeast(0f), barTop - 2.5.dp.toPx()),
                    size = Size((spanW + 3.dp.toPx()).coerceAtMost(w - (spanX - 1.5.dp.toPx()).coerceAtLeast(0f)), barH + 5.dp.toPx()),
                    cornerRadius = CornerRadius(barH, barH),
                )
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = listOf(primary, primaryLight),
                        startX = spanX,
                        endX = spanX + spanW,
                    ),
                    topLeft = Offset(spanX, barTop),
                    size = Size(spanW, barH),
                    cornerRadius = r,
                )
                val capTop = barTop - 1.5.dp.toPx()
                val capBottom = barTop + barH + 1.5.dp.toPx()
                drawLine(Color(0xFFE8EEFF), Offset(spanX + 1.dp.toPx(), capTop), Offset(spanX + 1.dp.toPx(), capBottom), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
                if (spanW > 12.dp.toPx()) {
                    drawLine(Color(0xFFE8EEFF), Offset(spanX + spanW - 1.dp.toPx(), capTop), Offset(spanX + spanW - 1.dp.toPx(), capBottom), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("0h", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f))
                Text("3h", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f))
                Text("6h+", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f))
            }
        }
    }
}

/** Balanced compact telemetry tile showing reliability with a 4-pip ascending signal gauge. */
@Composable
internal fun ReliabilityTelemetryTile(reliability: ExperienceReliability, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val level = reliabilitySignalLevel(reliability)
    val accent = when (reliability) {
        ExperienceReliability.CONSISTENT -> TripventorySemanticColors.success
        ExperienceReliability.SEASONAL -> MaterialTheme.colorScheme.primary
        ExperienceReliability.WEATHER_DEPENDENT, ExperienceReliability.RARE_CONDITIONS -> TripventorySemanticColors.warning
    }
    val inactive = MaterialTheme.colorScheme.surfaceContainerHighest

    Surface(
        modifier = modifier.testTag("place-experience-reliability"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(StatIcons.Shield, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                Text(strings.text(UiTextExperience.RELIABILITY_LABEL), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(strings.text(UiTextExperience.reliabilityKey(reliability)), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                val gap = 3.dp.toPx()
                val segW = (size.width - gap * 3f) / 4f
                val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                for (i in 0..3) {
                    drawRoundRect(
                        color = if (i < level) accent else inactive,
                        topLeft = Offset(i * (segW + gap), 0f),
                        size = Size(segW.coerceAtLeast(2f), size.height),
                        cornerRadius = r,
                    )
                }
            }
            Text("$level / 4", fontSize = 9.sp, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.68f))
        }
    }
}

/** Compact 4-bar ascending signal meter paired with factor severity text. */
@Composable
internal fun ImpactSignalMeter(severity: FactorSeverity, accent: Color, modifier: Modifier = Modifier) {
    val level = impactSignalLevel(severity)
    val inactive = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Canvas(modifier.size(width = 22.dp, height = 13.dp)) {
        val gap = 2.dp.toPx()
        val barW = (size.width - gap * 3f) / 4f
        for (i in 0..3) {
            val h = size.height * (0.32f + i * 0.22f)
            drawRoundRect(
                color = if (i < level) accent else inactive,
                topLeft = Offset(i * (barW + gap), size.height - h),
                size = Size(barW.coerceAtLeast(1.5f), h),
                cornerRadius = CornerRadius(1.5.dp.toPx(), 1.5.dp.toPx()),
            )
        }
    }
}

/** Dual 240° radial arc gauges comparing Intrinsic appeal vs Visit reality. */
@Composable
internal fun ExperienceScoreGauges(score: SightScore, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val intrinsicTint = TripventorySemanticColors.achievement
    val realityTint = if (score.hasMaterialRealityGap) TripventorySemanticColors.warning else TripventorySemanticColors.success
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val gapTenths = (score.realityGapTenThousandths + 500) / 1000

    Surface(
        modifier = modifier.fillMaxWidth().testTag("sight-score-reality-split"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                RadialGaugeDial(
                    label = strings.text(UiTextExperience.SCORE_INTRINSIC),
                    valueText = strings.decimal(score.displayedIntrinsicTenths / 10.0, 1),
                    fraction = (score.displayedIntrinsicTenths / 100f).coerceIn(0f, 1f),
                    tint = intrinsicTint,
                    track = trackColor,
                    modifier = Modifier.weight(1f),
                )
                RadialGaugeDial(
                    label = strings.text(UiTextExperience.SCORE_REALISTIC),
                    valueText = strings.decimal(score.displayedRealisticTenths / 10.0, 1),
                    fraction = (score.displayedRealisticTenths / 100f).coerceIn(0f, 1f),
                    tint = realityTint,
                    track = trackColor,
                    modifier = Modifier.weight(1f),
                )
            }
            if (score.hasMaterialRealityGap) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    Surface(shape = RoundedCornerShape(50), color = TripventorySemanticColors.warning.copy(alpha = 0.16f)) {
                        Text(
                            "–${strings.decimal(gapTenths / 10.0, 1)}",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = TripventorySemanticColors.warning,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RadialGaugeDial(
    label: String,
    valueText: String,
    fraction: Float,
    tint: Color,
    track: Color,
    modifier: Modifier = Modifier,
    diameter: Dp = 84.dp,
) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
            Canvas(Modifier.size(diameter)) {
                val stroke = 8.dp.toPx()
                val inset = stroke / 2f
                val arcSize = Size(size.width - stroke, size.height - stroke)
                drawArc(
                    color = track,
                    startAngle = 150f,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                )
                if (fraction > 0f) {
                    drawArc(
                        color = tint,
                        startAngle = 150f,
                        sweepAngle = 240f * fraction.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round),
                    )
                }
            }
            Text(valueText, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = tint)
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/** 5-axis radar pentagon visualizing the 5 [SightScoreDimension] values with concentric rings. */
@Composable
internal fun SightScoreRadarChart(score: SightScore, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val dims = SightScoreDimension.entries
    Box(modifier.size(168.dp).testTag("sight-score-radar"), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(168.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxR = size.minDimension * 0.42f

            fun vertex(index: Int, radiusFraction: Float): Offset {
                val angle = -PI / 2.0 + index * (2.0 * PI / dims.size)
                return Offset(
                    center.x + (cos(angle) * maxR * radiusFraction).toFloat(),
                    center.y + (sin(angle) * maxR * radiusFraction).toFloat(),
                )
            }

            // Concentric guide rings.
            listOf(0.33f, 0.66f, 1.0f).forEach { ring ->
                val p = Path().apply {
                    val v0 = vertex(0, ring)
                    moveTo(v0.x, v0.y)
                    for (i in 1 until dims.size) {
                        val v = vertex(i, ring)
                        lineTo(v.x, v.y)
                    }
                    close()
                }
                drawPath(p, gridColor, style = Stroke(width = if (ring == 1f) 1.4.dp.toPx() else 0.8.dp.toPx()))
            }

            // Radial spokes.
            dims.indices.forEach { i ->
                drawLine(gridColor.copy(alpha = 0.55f), center, vertex(i, 1f), strokeWidth = 0.8.dp.toPx())
            }

            // Data polygon.
            val dataPath = Path().apply {
                dims.forEachIndexed { idx, dim ->
                    val v = vertex(idx, radarVertexFraction(score.criterion(dim)))
                    if (idx == 0) moveTo(v.x, v.y) else lineTo(v.x, v.y)
                }
                close()
            }
            drawPath(dataPath, primary.copy(alpha = 0.24f))
            drawPath(dataPath, primary, style = Stroke(width = 2.dp.toPx(), join = StrokeJoin.Round))

            // Dimension-colored vertex dots.
            dims.forEachIndexed { idx, dim ->
                val v = vertex(idx, radarVertexFraction(score.criterion(dim)))
                drawCircle(SightDimensionChartAccents[idx], radius = 4.dp.toPx(), center = v)
                drawCircle(Color(0xFF101522), radius = 1.6.dp.toPx(), center = v)
            }
        }
    }
}

/** Personal fit radial dial paired with the normalized 5-dimension interest weight ribbon. */
@Composable
internal fun PersonalFitGaugeCard(
    personalTenths: Int,
    baselineScore: SightScore?,
    weights: List<Int>,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val baselineTenths = baselineScore?.displayedTenths(null)
    val delta = baselineTenths?.let { personalTenths - it }

    Surface(
        modifier = modifier.fillMaxWidth().testTag("experience-personal-fit-gauge"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(72.dp)) {
                        val stroke = 7.dp.toPx()
                        val inset = stroke / 2f
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        drawArc(track, 150f, 240f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                        drawArc(
                            primary,
                            150f,
                            240f * (personalTenths / 100f).coerceIn(0f, 1f),
                            false,
                            Offset(inset, inset),
                            arcSize,
                            style = Stroke(stroke, cap = StrokeCap.Round),
                        )
                    }
                    Text(strings.decimal(personalTenths / 10.0, 1), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = primary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        strings.text(UiTextExperience.PERSONAL_SCORE, strings.decimal(personalTenths / 10.0, 1)),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    if (delta != null && delta != 0) {
                        val sign = if (delta > 0) "+" else "–"
                        val absVal = abs(delta)
                        val deltaColor = if (delta > 0) TripventorySemanticColors.success else TripventorySemanticColors.warning
                        Surface(shape = RoundedCornerShape(50), color = deltaColor.copy(alpha = 0.16f)) {
                            Text(
                                "$sign${strings.decimal(absVal / 10.0, 1)}",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = deltaColor,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    // Normalized 5-segment weight ribbon.
                    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                        val total = weights.sum().coerceAtLeast(1).toFloat()
                        val gap = 2.dp.toPx()
                        var cursor = 0f
                        weights.forEachIndexed { idx, w ->
                            if (w > 0) {
                                val segW = ((w / total) * (size.width - gap * (weights.size - 1))).coerceAtLeast(2.dp.toPx())
                                drawRoundRect(
                                    color = SightDimensionChartAccents.getOrElse(idx) { primary },
                                    topLeft = Offset(cursor, 0f),
                                    size = Size(segW.coerceAtMost((size.width - cursor).coerceAtLeast(0f)), size.height),
                                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                                )
                                cursor += segW + gap
                            }
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        SightScoreDimension.entries.forEachIndexed { idx, dim ->
                            val pct = weights.getOrElse(idx) { 0 }
                            if (pct > 0) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                    Box(Modifier.size(6.dp).background(SightDimensionChartAccents[idx], CircleShape))
                                    Text("${strings.text(dim.labelKey())} $pct%", fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** True vertical column histogram for WOW Calendar monthly place counts. */
@Composable
internal fun ExperienceCalendarHistogram(counts: List<Int>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val maximum = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
    val peak = counts.maxOrNull() ?: 0
    val primary = MaterialTheme.colorScheme.primary
    val success = TripventorySemanticColors.success
    val muted = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)

    Surface(
        modifier = modifier.fillMaxWidth().testTag("experience-calendar-month-chart"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(strings.text(UiTextExperience.CALENDAR_COUNTS), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = when {
                    effectiveWidth >= 600f -> 12
                    effectiveWidth >= 300f -> 6
                    else -> 4
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..12).chunked(columns).forEach { line ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            line.forEach { month ->
                                val count = counts.getOrElse(month - 1) { 0 }
                                val chosen = selected == month
                                val ratio = if (count <= 0) 0f else (count.toFloat() / maximum).coerceIn(0.12f, 1f)
                                val barTint = when {
                                    chosen -> primary
                                    count == peak && count > 0 -> success
                                    count > 0 -> success.copy(alpha = 0.65f)
                                    else -> muted
                                }
                                Surface(
                                    onClick = { onSelect(month) },
                                    modifier = Modifier.weight(1f).heightIn(min = 70.dp).testTag("experience-month-$month"),
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = if (chosen) BorderStroke(1.5.dp, primary) else null,
                                ) {
                                    Column(
                                        Modifier.padding(horizontal = 3.dp, vertical = 5.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            strings.integer(count.toLong()),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (chosen) MaterialTheme.colorScheme.onPrimaryContainer else if (count > 0) success else muted,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Canvas(Modifier.fillMaxWidth().height(38.dp)) {
                                            val h = size.height
                                            val barW = (size.width * 0.48f).coerceIn(6.dp.toPx().coerceAtMost(size.width), 22.dp.toPx().coerceAtMost(size.width))
                                            val left = (size.width - barW) / 2f
                                            // Subtle calibration gridlines (max / mid / baseline).
                                            drawLine(muted.copy(alpha = 0.14f), Offset(0f, 1f), Offset(size.width, 1f), strokeWidth = 0.8f)
                                            drawLine(muted.copy(alpha = 0.16f), Offset(0f, h * 0.5f), Offset(size.width, h * 0.5f), strokeWidth = 0.8f)
                                            drawLine(muted.copy(alpha = 0.34f), Offset(0f, h - 1f), Offset(size.width, h - 1f), strokeWidth = 1f)
                                            if (ratio > 0f) {
                                                val fillH = (h * ratio).coerceAtLeast(4.dp.toPx())
                                                val top = h - fillH
                                                val cr = CornerRadius(5.dp.toPx(), 5.dp.toPx())
                                                drawRoundRect(
                                                    brush = Brush.verticalGradient(
                                                        colors = listOf(barTint, barTint.copy(alpha = 0.36f)),
                                                        startY = top,
                                                        endY = h,
                                                    ),
                                                    topLeft = Offset(left, top),
                                                    size = Size(barW, fillH),
                                                    cornerRadius = cr,
                                                )
                                            }
                                        }
                                        Text(
                                            strings.shortMonthName(month),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = 10.sp,
                                            color = if (chosen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            softWrap = false,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Compact 12-month sparkline inside WOW Calendar place rows highlighting the selected month. */
@Composable
internal fun MiniSeasonSparkline(summary: ExperienceSummaryDto, selectedMonth: Int, modifier: Modifier = Modifier) {
    val primary = MaterialTheme.colorScheme.primary
    val success = TripventorySemanticColors.success
    val warning = TripventorySemanticColors.warning
    val muted = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    Canvas(modifier.width(60.dp).height(14.dp)) {
        val gap = 1.5.dp.toPx()
        val barW = ((size.width - gap * 11f) / 12f).coerceAtLeast(1.5f)
        for (month in 1..12) {
            val verdict = MonthWindow.assessVisitMonths(summary.bestMonthsMask, summary.avoidMonthsMask, setOf(month))
            val isSelected = month == selectedMonth
            val h = when (verdict) {
                SeasonTimingVerdict.PEAK_WINDOW -> size.height
                SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> size.height * 0.6f
                else -> size.height * 0.22f
            }
            val color = when {
                isSelected -> primary
                verdict == SeasonTimingVerdict.PEAK_WINDOW -> success.copy(alpha = 0.85f)
                verdict == SeasonTimingVerdict.AVOID_WINDOW || verdict == SeasonTimingVerdict.MIXED_CAUTION -> warning.copy(alpha = 0.8f)
                else -> muted
            }
            val x = (month - 1) * (barW + gap)
            drawRoundRect(
                color = color,
                topLeft = Offset(x, size.height - h),
                size = Size(barW, h),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
            )
        }
    }
}
