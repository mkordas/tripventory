package io.tripventory.compose.explore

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.ExperienceReliability
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.api.VisitTimeOfDay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private val daypartAnchors = listOf(0.04f, 0.24f, 0.44f, 0.64f, 0.80f, 0.96f)
private val dayparts = listOf(
    VisitTimeOfDay.DAWN, VisitTimeOfDay.MORNING, VisitTimeOfDay.MIDDAY,
    VisitTimeOfDay.AFTERNOON, VisitTimeOfDay.GOLDEN_HOUR, VisitTimeOfDay.NIGHT,
)

/** Qualitative position along the horizon arc for the luminous wayfinder arrow (`null` only for `ANY`). */
internal fun daypartWayfinderPosition(timing: VisitTimeOfDay): Float? = when (timing) {
    VisitTimeOfDay.DAWN -> 0.04f
    VisitTimeOfDay.OPENING -> 0.16f
    VisitTimeOfDay.MORNING -> 0.24f
    VisitTimeOfDay.MIDDAY -> 0.44f
    VisitTimeOfDay.AFTERNOON -> 0.64f
    VisitTimeOfDay.GOLDEN_HOUR -> 0.80f
    VisitTimeOfDay.NIGHT -> 0.96f
    VisitTimeOfDay.ANY -> null
}

/**
 * The luminous horizon from the original experience guide is qualitative, not a local clock or
 * solar prediction. Every specific daypart (including the rising early-morning `OPENING` band)
 * displays the luminous pointed wayfinder arrow without fabricating a fixed clock hour; `ANY`
 * highlights the full arc.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperienceDaypartChart(timing: VisitTimeOfDay) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val primary = scheme.primary
    val gold = TripventorySemanticColors.achievement
    val horizon = scheme.outlineVariant
    val muted = scheme.onSurfaceVariant
    val selectedPhase = phaseIndex(timing)
    val wayfinderT = daypartWayfinderPosition(timing)
    val isOpening = timing == VisitTimeOfDay.OPENING
    val isSunrise = isOpening || timing == VisitTimeOfDay.DAWN
    val allDay = timing == VisitTimeOfDay.ANY
    val sunriseCore = Color(0xFFFFF4DC)
    val sunriseGold = Color(0xFFF3B562)
    val sunriseWarm = Color(0xFFE88D5A)
    val beacon = when (timing) {
        VisitTimeOfDay.OPENING, VisitTimeOfDay.DAWN -> sunriseGold
        VisitTimeOfDay.GOLDEN_HOUR, VisitTimeOfDay.MIDDAY -> gold
        else -> primary
    }

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("experience-daypart-chart"),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surfaceContainer,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        if (selectedPhase == null && !isOpening) StatIcons.Timer
                        else if (timing == VisitTimeOfDay.NIGHT) StatIcons.DarkMode else ExperienceGlyphs.Sun,
                        contentDescription = null,
                        tint = beacon,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(strings.text(UiTextExperience.DAYPART_CHART), style = MaterialTheme.typography.labelLarge)
                }
                Surface(shape = RoundedCornerShape(50), color = beacon.copy(alpha = 0.16f)) {
                    Row(
                        Modifier.padding(start = 8.dp, end = 10.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (!allDay) {
                            // Miniature rising sun for OPENING/DAWN; luminous beacon for other phases.
                            Canvas(Modifier.size(16.dp).testTag("experience-daypart-pointer")) {
                                if (isSunrise) {
                                    val horizonY = size.height * 0.72f
                                    val sunCenter = Offset(center.x, horizonY)
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            listOf(sunriseGold.copy(alpha = 0.45f), Color.Transparent),
                                            center = sunCenter,
                                            radius = size.minDimension * 0.52f,
                                        ),
                                        radius = size.minDimension * 0.52f,
                                        center = sunCenter,
                                    )
                                    clipRect(bottom = horizonY) {
                                        val rayAngles = listOf(-155.0, -122.0, -90.0, -58.0, -25.0)
                                        val innerR = 4.2.dp.toPx()
                                        val outerR = 6.8.dp.toPx()
                                        rayAngles.forEach { deg ->
                                            val rad = deg * (PI / 180.0)
                                            val sx = sunCenter.x + (cos(rad) * innerR).toFloat()
                                            val sy = sunCenter.y + (sin(rad) * innerR).toFloat()
                                            val ex = sunCenter.x + (cos(rad) * outerR).toFloat()
                                            val ey = sunCenter.y + (sin(rad) * outerR).toFloat()
                                            drawLine(
                                                sunriseGold,
                                                Offset(sx, sy),
                                                Offset(ex, ey),
                                                1.1.dp.toPx(),
                                                cap = StrokeCap.Round,
                                            )
                                        }
                                        drawCircle(sunriseGold, 3.2.dp.toPx(), sunCenter)
                                        drawCircle(sunriseCore, 1.8.dp.toPx(), sunCenter)
                                    }
                                    val halfW = size.width * 0.41f
                                    drawLine(
                                        sunriseGold.copy(alpha = 0.85f),
                                        Offset(center.x - halfW, horizonY),
                                        Offset(center.x + halfW, horizonY),
                                        1.2.dp.toPx(),
                                        cap = StrokeCap.Round,
                                    )
                                } else {
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            listOf(beacon.copy(alpha = 0.42f), Color.Transparent),
                                            center = center,
                                            radius = size.minDimension / 2f,
                                        ),
                                    )
                                    drawCircle(
                                        color = beacon.copy(alpha = 0.78f),
                                        radius = 4.6.dp.toPx(),
                                        center = center,
                                        style = Stroke(1.5.dp.toPx()),
                                    )
                                    drawCircle(
                                        color = lerp(beacon, scheme.onSurface, 0.45f),
                                        radius = 2.2.dp.toPx(),
                                        center = center,
                                    )
                                }
                            }
                        }
                        Text(
                            strings.text(UiTextExperience.timeOfDayKey(timing)),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = beacon,
                        )
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Box(Modifier.fillMaxWidth().testTag("experience-solar-arc")) {
                        val phaseTag = when {
                            wayfinderT != null -> "experience-solar-phase-${timing.name.lowercase()}"
                            allDay -> "experience-solar-all-day"
                            else -> "experience-solar-neutral"
                        }
                        Canvas(
                            Modifier.fillMaxWidth().height(if (effectiveWidth >= 440f) 94.dp else 78.dp)
                                .testTag(phaseTag),
                        ) {
                            val pad = 13.dp.toPx().coerceAtMost(size.width / 2)
                            val span = (size.width - 2 * pad).coerceAtLeast(0f)
                            val base = size.height - 7.dp.toPx()
                            val amplitude = (size.height - 35.dp.toPx()).coerceAtLeast(0f)
                            fun pointAt(t: Float): Offset =
                                Offset(pad + span * t, base - sin(PI * t).toFloat() * amplitude)

                            val arc = Path().apply {
                                moveTo(pad, base)
                                for (i in 1..64) pointAt(i / 64f).let { lineTo(it.x, it.y) }
                            }
                            val atmosphere = Path().apply {
                                addPath(arc)
                                lineTo(pad + span, base)
                                lineTo(pad, base)
                                close()
                            }
                            drawPath(
                                atmosphere,
                                Brush.verticalGradient(
                                    colors = listOf(gold.copy(alpha = 0.20f), primary.copy(alpha = 0.10f), Color.Transparent),
                                    startY = base - amplitude,
                                    endY = base,
                                ),
                            )
                            drawLine(horizon.copy(alpha = 0.8f), Offset(pad, base), Offset(pad + span, base), 1.dp.toPx())
                            drawPath(
                                arc,
                                Brush.horizontalGradient(
                                    colors = listOf(primary.copy(alpha = 0.18f), gold.copy(alpha = 0.28f), primary.copy(alpha = 0.18f)),
                                    startX = pad,
                                    endX = pad + span,
                                ),
                                style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round),
                            )
                            drawPath(
                                arc,
                                Brush.horizontalGradient(
                                    colors = listOf(primary.copy(alpha = 0.78f), gold, primary.copy(alpha = 0.78f)),
                                    startX = pad,
                                    endX = pad + span,
                                ),
                                style = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round),
                            )

                            if (allDay) {
                                drawPath(arc, primary.copy(alpha = 0.20f), style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round))
                                drawPath(arc, primary, style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round))
                            }
                            if (wayfinderT != null && isSunrise) {
                                val point = pointAt(wayfinderT)
                                clipRect(bottom = base + 1.dp.toPx()) {
                                    // Dawn horizon atmospheric bloom.
                                    val bloomR = 48.dp.toPx()
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            listOf(
                                                sunriseWarm.copy(alpha = 0.36f),
                                                sunriseGold.copy(alpha = 0.18f),
                                                Color.Transparent,
                                            ),
                                            center = Offset(point.x, base),
                                            radius = bloomR,
                                        ),
                                        radius = bloomR,
                                        center = Offset(point.x, base),
                                    )
                                    // Illuminated ascending sunrise arc segment.
                                    val startT = if (isOpening) 0.02f else 0.0f
                                    val endT = if (isOpening) 0.28f else 0.14f
                                    val riseBand = Path().apply {
                                        moveTo(pointAt(startT).x, pointAt(startT).y)
                                        for (i in 1..20) {
                                            val t = startT + (endT - startT) * (i / 20f)
                                            pointAt(t).let { lineTo(it.x, it.y) }
                                        }
                                    }
                                    drawPath(
                                        riseBand,
                                        sunriseGold.copy(alpha = 0.28f),
                                        style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round),
                                    )
                                    drawPath(
                                        riseBand,
                                        Brush.horizontalGradient(
                                            listOf(sunriseWarm, sunriseGold, gold),
                                            startX = pointAt(startT).x,
                                            endX = pointAt(endT).x,
                                        ),
                                        style = Stroke(width = 3.4.dp.toPx(), cap = StrokeCap.Round),
                                    )
                                    // Subtle vertical dawn shimmer to the horizon.
                                    drawLine(sunriseGold.copy(alpha = 0.42f), point, Offset(point.x, base), 1.dp.toPx())
                                    // Gossamer tapered sunburst rays fanning upward.
                                    val rayAngles = listOf(-165f, -146f, -127f, -108f, -90f, -72f, -53f, -34f, -15f)
                                    val rayStartR = 8.5.dp.toPx()
                                    rayAngles.forEachIndexed { idx, deg ->
                                        val rad = deg * (PI / 180.0)
                                        val rayEndR = if (idx % 2 == 0) 22.dp.toPx() else 15.dp.toPx()
                                        val start = Offset(
                                            point.x + (cos(rad) * rayStartR).toFloat(),
                                            point.y + (sin(rad) * rayStartR).toFloat(),
                                        )
                                        val end = Offset(
                                            point.x + (cos(rad) * rayEndR).toFloat(),
                                            point.y + (sin(rad) * rayEndR).toFloat(),
                                        )
                                        drawLine(
                                            brush = Brush.linearGradient(
                                                colors = listOf(
                                                    sunriseCore.copy(alpha = 0.65f),
                                                    sunriseGold.copy(alpha = 0.24f),
                                                    Color.Transparent,
                                                ),
                                                start = start,
                                                end = end,
                                            ),
                                            start = start,
                                            end = end,
                                            strokeWidth = if (idx % 2 == 0) 1.25.dp.toPx() else 0.95.dp.toPx(),
                                            cap = StrokeCap.Round,
                                        )
                                    }
                                    // Radiant rising sun disc & incandescent rim.
                                    val coronaR = 19.dp.toPx()
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            listOf(sunriseGold.copy(alpha = 0.56f), Color.Transparent),
                                            center = point,
                                            radius = coronaR,
                                        ),
                                        radius = coronaR,
                                        center = point,
                                    )
                                    val orbR = 6.8.dp.toPx()
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            listOf(sunriseCore, sunriseGold, sunriseWarm.copy(alpha = 0.92f)),
                                            center = point,
                                            radius = orbR,
                                        ),
                                        radius = orbR,
                                        center = point,
                                    )
                                    drawCircle(
                                        color = sunriseCore.copy(alpha = 0.85f),
                                        radius = orbR,
                                        center = point,
                                        style = Stroke(1.dp.toPx()),
                                    )
                                }
                                // Warm horizon reflection gleam right on the baseline.
                                val gleamHalf = 18.dp.toPx()
                                val gleamStart = (point.x - gleamHalf).coerceAtLeast(pad)
                                val gleamEnd = (point.x + gleamHalf).coerceAtMost(pad + span)
                                drawLine(
                                    brush = Brush.horizontalGradient(
                                        listOf(
                                            Color.Transparent,
                                            sunriseGold.copy(alpha = 0.85f),
                                            sunriseCore,
                                            sunriseGold.copy(alpha = 0.85f),
                                            Color.Transparent,
                                        ),
                                        startX = gleamStart,
                                        endX = gleamEnd,
                                    ),
                                    start = Offset(gleamStart, base),
                                    end = Offset(gleamEnd, base),
                                    strokeWidth = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                            }
                            daypartAnchors.forEach { t ->
                                drawCircle(if (allDay) primary else muted.copy(alpha = 0.6f), 2.dp.toPx(), pointAt(t))
                            }
                            if (wayfinderT != null && !isSunrise) {
                                val point = pointAt(wayfinderT)
                                drawLine(beacon.copy(alpha = 0.64f), point, Offset(point.x, base), 1.2.dp.toPx())
                                val radius = 17.dp.toPx()
                                drawCircle(
                                    brush = Brush.radialGradient(
                                        colors = listOf(beacon.copy(alpha = 0.55f), Color.Transparent),
                                        center = point,
                                        radius = radius,
                                    ),
                                    radius = radius,
                                    center = point,
                                )
                                // A luminous, pointed wayfinder aimed at the recommended qualitative phase.
                                val tip = point - Offset(0f, 4.dp.toPx())
                                val pointer = Path().apply {
                                    moveTo(tip.x, tip.y)
                                    lineTo(tip.x - 7.dp.toPx(), tip.y - 10.dp.toPx())
                                    lineTo(tip.x - 2.5.dp.toPx(), tip.y - 10.dp.toPx())
                                    lineTo(tip.x - 2.5.dp.toPx(), tip.y - 21.dp.toPx())
                                    lineTo(tip.x + 2.5.dp.toPx(), tip.y - 21.dp.toPx())
                                    lineTo(tip.x + 2.5.dp.toPx(), tip.y - 10.dp.toPx())
                                    lineTo(tip.x + 7.dp.toPx(), tip.y - 10.dp.toPx())
                                    close()
                                }
                                drawPath(pointer, beacon.copy(alpha = 0.20f), style = Stroke(6.dp.toPx(), join = StrokeJoin.Round))
                                drawPath(
                                    pointer,
                                    Brush.verticalGradient(
                                        listOf(beacon.copy(alpha = 0.52f), beacon, lerp(beacon, scheme.onSurface, 0.55f)),
                                        startY = tip.y - 21.dp.toPx(),
                                        endY = tip.y,
                                    ),
                                )
                                drawPath(pointer, beacon, style = Stroke(0.9.dp.toPx(), join = StrokeJoin.Round))
                                drawCircle(beacon, 5.dp.toPx(), point, style = Stroke(1.6.dp.toPx()))
                                drawCircle(lerp(beacon, scheme.onSurface, 0.65f), 2.4.dp.toPx(), point)
                            }
                        }
                    }
                    val labels = if (effectiveWidth >= 440f) dayparts else listOf(
                        VisitTimeOfDay.DAWN, VisitTimeOfDay.MIDDAY, VisitTimeOfDay.NIGHT,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        labels.forEachIndexed { index, part ->
                            val active = part == timing || allDay
                            Text(
                                strings.text(UiTextExperience.timeOfDayKey(part)),
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (active) primary else muted,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                textAlign = when (index) {
                                    0 -> TextAlign.Start
                                    labels.lastIndex -> TextAlign.End
                                    else -> TextAlign.Center
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Real source-backed 24 h clock intervals: spatial endpoints are exact even for a point. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperienceHourWindowChart(factors: List<ExperienceFactorDto>) {
    val windows = factors.filter {
        !it.stale && it.factState == FactorFactState.PRESENT &&
            it.measurement?.unit == ExperienceMeasureUnit.LOCAL_MINUTE_OF_DAY
    }
    if (windows.isEmpty()) return
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val primary = scheme.primary
    val muted = scheme.onSurfaceVariant

    Surface(
        Modifier.fillMaxWidth().testTag("experience-hour-windows"),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surfaceContainer,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            windows.forEach { factor ->
                val interval = factor.measurement ?: return@forEach
                val elapsed = (interval.maximum - interval.minimum).toInt()
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(ExperienceGlyphs.factor(factor.code), null, Modifier.size(16.dp), tint = primary)
                        Text(strings.text(UiTextExperience.factorKey(factor.code)), style = MaterialTheme.typography.labelLarge)
                    }
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "${formatLocalMinutes(interval.minimum)}–${formatLocalMinutes(interval.maximum)}",
                            style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
                            color = primary,
                            fontWeight = FontWeight.Bold,
                        )
                        if (elapsed in 1..1440) {
                            Surface(shape = RoundedCornerShape(50), color = primary.copy(alpha = 0.12f)) {
                                Text(
                                    formatDurationRange(DurationRangeDto(elapsed, elapsed), strings),
                                    Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = primary,
                                )
                            }
                        }
                    }
                    Canvas(Modifier.fillMaxWidth().height(29.dp)) {
                        val inset = 6.dp.toPx().coerceAtMost(size.width / 2)
                        val width = (size.width - 2 * inset).coerceAtLeast(0f)
                        val center = 11.dp.toPx()
                        val trackHeight = 8.dp.toPx()
                        // Subtle diurnal night-twilight-day-twilight-night orientation along the 24h clock track.
                        drawRoundRect(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color(0xFF1A2238),
                                    Color(0xFF283556),
                                    Color(0xFF3E4E74),
                                    Color(0xFF283556),
                                    Color(0xFF1A2238),
                                ),
                                startX = inset,
                                endX = inset + width,
                            ),
                            Offset(inset, center - trackHeight / 2),
                            Size(width, trackHeight),
                            CornerRadius(trackHeight / 2),
                        )
                        for (hour in 0..24) {
                            val x = inset + width * hour / 24f
                            val startY = center + trackHeight / 2 + 2.dp.toPx()
                            val length = when {
                                hour % 6 == 0 -> 8.dp.toPx()
                                hour % 3 == 0 -> 5.dp.toPx()
                                else -> 3.dp.toPx()
                            }
                            drawLine(
                                muted.copy(alpha = if (hour % 6 == 0) 0.75f else 0.35f),
                                Offset(x, startY), Offset(x, startY + length), 1.dp.toPx(),
                            )
                        }
                        val start = inset + width * (interval.minimum / 1440f).coerceIn(0f, 1f)
                        val end = inset + width * (interval.maximum / 1440f).coerceIn(0f, 1f)
                        if (end > start) {
                            drawLine(primary.copy(alpha = 0.28f), Offset(start, center), Offset(end, center),
                                15.dp.toPx(), cap = StrokeCap.Butt)
                            drawLine(
                                Brush.horizontalGradient(listOf(primary, scheme.onPrimaryContainer), startX = start, endX = end),
                                Offset(start, center), Offset(end, center), trackHeight, cap = StrokeCap.Butt,
                            )
                        }
                        for (x in listOf(start, end).distinct()) {
                            drawLine(scheme.onPrimaryContainer, Offset(x, center - 6.dp.toPx()),
                                Offset(x, center + 6.dp.toPx()), 1.8.dp.toPx(), cap = StrokeCap.Round)
                            drawCircle(primary, 2.dp.toPx(), Offset(x, center))
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth()) {
                        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                        val labels = if (effectiveWidth >= 275f) {
                            listOf("00:00", "06:00", "12:00", "18:00", "24:00")
                        } else listOf("00:00", "12:00", "24:00")
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            labels.forEach { label ->
                                Text(label, style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"), color = muted)
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DurationTelemetryTile(duration: DurationRangeDto, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val primary = scheme.primary
    val muted = scheme.onSurfaceVariant
    val maximum = durationScaleMaximum(duration.maxMinutes)
    val totalHours = (maximum / 60L).toInt()
    Surface(
        modifier.fillMaxWidth().testTag("place-experience-timing"),
        shape = RoundedCornerShape(14.dp),
        color = scheme.surfaceContainer,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(StatIcons.Timer, null, Modifier.size(16.dp), tint = primary)
                    Text(strings.text(UiTextExperience.DURATION), style = MaterialTheme.typography.labelMedium, color = muted)
                }
                Text(formatDurationRange(duration, strings), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            Canvas(Modifier.fillMaxWidth().height(20.dp)) {
                val inset = 5.dp.toPx().coerceAtMost(size.width / 2)
                val width = (size.width - 2 * inset).coerceAtLeast(0f)
                val center = size.height / 2
                val height = 6.dp.toPx()
                drawRoundRect(scheme.surfaceContainerHighest, Offset(inset, center - height / 2),
                    Size(width, height), CornerRadius(height / 2))
                val step = if (totalHours > 12) 2 else 1
                for (tick in 0..totalHours step step) {
                    val x = inset + width * tick / totalHours
                    val length = if (tick == 0 || tick == totalHours / 2 || tick == totalHours) 4.dp.toPx() else 2.dp.toPx()
                    drawLine(muted.copy(alpha = 0.52f), Offset(x, center + height / 2 + 1.dp.toPx()),
                        Offset(x, center + height / 2 + 1.dp.toPx() + length), 1.dp.toPx())
                }
                val start = inset + width * (duration.minMinutes / maximum.toFloat()).coerceIn(0f, 1f)
                val end = inset + width * (duration.maxMinutes / maximum.toFloat()).coerceIn(0f, 1f)
                if (end > start) {
                    drawLine(primary.copy(alpha = 0.25f), Offset(start, center), Offset(end, center),
                        13.dp.toPx(), cap = StrokeCap.Butt)
                    drawLine(
                        Brush.horizontalGradient(listOf(primary, scheme.onPrimaryContainer), startX = start, endX = end),
                        Offset(start, center), Offset(end, center), height, cap = StrokeCap.Butt,
                    )
                }
                for (x in listOf(start, end).distinct()) {
                    drawCircle(primary.copy(alpha = 0.24f), 5.dp.toPx(), Offset(x, center))
                    drawCircle(primary, 3.dp.toPx(), Offset(x, center))
                    drawCircle(scheme.onPrimaryContainer, 1.5.dp.toPx(), Offset(x, center))
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val markers = if (effectiveWidth >= 130f) listOf(0, totalHours / 2, totalHours) else listOf(0, totalHours)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    markers.forEach { hour ->
                        Text(strings.text(UiTextExperience.DURATION_HOURS, hour), style = MaterialTheme.typography.labelSmall, color = muted)
                    }
                }
            }
        }
    }
}

private fun reliabilitySteps(reliability: ExperienceReliability): Int = when (reliability) {
    ExperienceReliability.CONSISTENT -> 4
    ExperienceReliability.SEASONAL -> 3
    ExperienceReliability.WEATHER_DEPENDENT -> 2
    ExperienceReliability.RARE_CONDITIONS -> 1
}

/** Editorial reliability is a qualitative assessment, never an invented numeric confidence score. */
@Composable
internal fun ReliabilityTelemetryTile(reliability: ExperienceReliability, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val accent = when (reliability) {
        ExperienceReliability.CONSISTENT -> TripventorySemanticColors.success
        ExperienceReliability.SEASONAL -> scheme.primary
        ExperienceReliability.WEATHER_DEPENDENT, ExperienceReliability.RARE_CONDITIONS -> TripventorySemanticColors.warning
    }
    val steps = reliabilitySteps(reliability)
    val inactive = scheme.surfaceContainerHighest
    val topAccent = lerp(accent, Color.White, 0.36f)

    Surface(
        modifier.fillMaxWidth().testTag("place-experience-reliability"),
        shape = RoundedCornerShape(14.dp),
        color = scheme.surfaceContainer,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Icon(StatIcons.Shield, null, Modifier.size(16.dp), tint = accent)
                Text(strings.text(UiTextExperience.RELIABILITY_LABEL), style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
            }
            Text(
                strings.text(UiTextExperience.reliabilityKey(reliability)),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                color = accent,
                maxLines = 2,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Canvas(Modifier.fillMaxWidth().height(20.dp)) {
                val gap = 4.dp.toPx()
                val barCount = 4
                val barW = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(0f)
                val heightFractions = listOf(0.45f, 0.63f, 0.81f, 1.0f)
                val corner = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                repeat(barCount) { index ->
                    val left = index * (barW + gap)
                    val barH = size.height * heightFractions[index]
                    val top = size.height - barH
                    if (index < steps && barW > 0f) {
                        val halo = 1.5.dp.toPx()
                        drawRoundRect(
                            color = accent.copy(alpha = 0.22f),
                            topLeft = Offset((left - halo).coerceAtLeast(0f), (top - halo).coerceAtLeast(0f)),
                            size = Size((barW + 2 * halo).coerceAtMost(size.width - (left - halo).coerceAtLeast(0f)), barH + halo),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx()),
                        )
                        drawRoundRect(
                            brush = Brush.verticalGradient(listOf(topAccent, accent), startY = top, endY = size.height),
                            topLeft = Offset(left, top),
                            size = Size(barW, barH),
                            cornerRadius = corner,
                        )
                    } else if (barW > 0f) {
                        drawRoundRect(
                            color = inactive,
                            topLeft = Offset(left, top),
                            size = Size(barW, barH),
                            cornerRadius = corner,
                        )
                    }
                }
            }
        }
    }
}
