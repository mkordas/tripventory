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

private val daypartAnchors = listOf(0.04f, 0.28f, 0.50f, 0.72f, 0.82f, 0.96f)
private val dayparts = listOf(
    VisitTimeOfDay.DAWN, VisitTimeOfDay.MORNING, VisitTimeOfDay.MIDDAY,
    VisitTimeOfDay.AFTERNOON, VisitTimeOfDay.GOLDEN_HOUR, VisitTimeOfDay.NIGHT,
)

/**
 * Symmetrical qualitative position along the celestial arc (`null` only for `ANY`).
 * Mirror pairs satisfy `dawn + night == 1`, `opening + golden_hour == 1`, `morning + afternoon == 1`,
 * with `midday` dead-center at the zenith `0.50`.
 */
internal fun daypartWayfinderPosition(timing: VisitTimeOfDay): Float? = when (timing) {
    VisitTimeOfDay.DAWN -> 0.04f
    VisitTimeOfDay.OPENING -> 0.18f
    VisitTimeOfDay.MORNING -> 0.28f
    VisitTimeOfDay.MIDDAY -> 0.50f
    VisitTimeOfDay.AFTERNOON -> 0.72f
    VisitTimeOfDay.GOLDEN_HOUR -> 0.82f
    VisitTimeOfDay.NIGHT -> 0.96f
    VisitTimeOfDay.ANY -> null
}

private data class CelestialStyle(
    val core: Color,
    val accent: Color,
    val rim: Color,
    val horizonSun: Boolean,
    val isNight: Boolean,
    val bandStart: Float,
    val bandEnd: Float,
    val bandColors: List<Color>,
)

private fun celestialStyle(timing: VisitTimeOfDay, position: Float?, gold: Color, primary: Color): CelestialStyle = when (timing) {
    VisitTimeOfDay.DAWN, VisitTimeOfDay.OPENING -> {
        val core = Color(0xFFFFF5DF)
        val accent = Color(0xFFF4B963)
        val rim = Color(0xFFE9935B)
        CelestialStyle(
            core = core,
            accent = accent,
            rim = rim,
            horizonSun = true,
            isNight = false,
            bandStart = if (timing == VisitTimeOfDay.OPENING) 0.02f else 0.00f,
            bandEnd = if (timing == VisitTimeOfDay.OPENING) 0.30f else 0.14f,
            bandColors = listOf(rim, accent, gold),
        )
    }
    VisitTimeOfDay.GOLDEN_HOUR -> {
        val core = Color(0xFFFFF0D4)
        val accent = Color(0xFFEDA653)
        val rim = Color(0xFFDF7356)
        CelestialStyle(
            core = core,
            accent = accent,
            rim = rim,
            horizonSun = true,
            isNight = false,
            bandStart = 0.70f,
            bandEnd = 0.98f,
            bandColors = listOf(gold, accent, rim),
        )
    }
    VisitTimeOfDay.MORNING, VisitTimeOfDay.AFTERNOON -> {
        val core = Color(0xFFFFF8E6)
        val accent = Color(0xFFEBC974)
        val rim = Color(0xFFD6A858)
        val t = position ?: 0.50f
        CelestialStyle(
            core = core,
            accent = accent,
            rim = rim,
            horizonSun = false,
            isNight = false,
            bandStart = (t - 0.12f).coerceAtLeast(0f),
            bandEnd = (t + 0.12f).coerceAtMost(1f),
            bandColors = listOf(accent.copy(alpha = 0.7f), core, accent.copy(alpha = 0.7f)),
        )
    }
    VisitTimeOfDay.MIDDAY -> {
        val core = Color(0xFFFFFCEB)
        val accent = Color(0xFFF2D078)
        val rim = Color(0xFFE0B25A)
        CelestialStyle(
            core = core,
            accent = accent,
            rim = rim,
            horizonSun = false,
            isNight = false,
            bandStart = 0.36f,
            bandEnd = 0.64f,
            bandColors = listOf(accent.copy(alpha = 0.75f), core, accent.copy(alpha = 0.75f)),
        )
    }
    VisitTimeOfDay.NIGHT -> CelestialStyle(
        core = Color(0xFFEAF0FF),
        accent = primary,
        rim = Color(0xFF6B7FD7),
        horizonSun = false,
        isNight = true,
        bandStart = 0.86f,
        bandEnd = 1.00f,
        bandColors = listOf(Color(0xFF6B7FD7).copy(alpha = 0.75f), primary, Color(0xFFEAF0FF)),
    )
    VisitTimeOfDay.ANY -> CelestialStyle(
        core = primary,
        accent = primary,
        rim = primary,
        horizonSun = false,
        isNight = false,
        bandStart = 0f,
        bandEnd = 1f,
        bandColors = listOf(primary, primary),
    )
}

private fun crescentMoonPath(center: Offset, radius: Float): Path = Path().apply {
    val rect = androidx.compose.ui.geometry.Rect(
        left = center.x - radius,
        top = center.y - radius,
        right = center.x + radius,
        bottom = center.y + radius,
    )
    arcTo(rect, startAngleDegrees = -65f, sweepAngleDegrees = -230f, forceMoveTo = true)
    cubicTo(
        center.x - radius * 0.28f, center.y + radius * 0.52f,
        center.x - radius * 0.28f, center.y - radius * 0.52f,
        center.x + radius * 0.42f, center.y - radius * 0.91f,
    )
    close()
}

/**
 * Qualitative celestial horizon arc (not a local clock or solar prediction). Every solar phase uses
 * one unified horological sun language with exact mirror symmetry between sunrise (`OPENING`/`DAWN`)
 * and sunset (`GOLDEN_HOUR`); `NIGHT` renders a crescent moon, and `ANY` illuminates the full arc.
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
    val allDay = timing == VisitTimeOfDay.ANY
    val style = celestialStyle(timing, wayfinderT, gold, primary)
    val beacon = style.accent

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
                        else if (style.isNight) StatIcons.DarkMode else ExperienceGlyphs.Sun,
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
                            // Unified miniature celestial emblem matching the arc marker.
                            Canvas(Modifier.size(16.dp).testTag("experience-daypart-pointer")) {
                                when {
                                    style.horizonSun -> {
                                        val horizonY = size.height * 0.72f
                                        val sunCenter = Offset(center.x, horizonY)
                                        drawCircle(
                                            brush = Brush.radialGradient(
                                                listOf(style.accent.copy(alpha = 0.45f), Color.Transparent),
                                                center = sunCenter,
                                                radius = size.minDimension * 0.52f,
                                            ),
                                            radius = size.minDimension * 0.52f,
                                            center = sunCenter,
                                        )
                                        clipRect(bottom = horizonY) {
                                            val innerR = 4.2.dp.toPx()
                                            val outerR = 6.8.dp.toPx()
                                            listOf(-155.0, -122.0, -90.0, -58.0, -25.0).forEach { deg ->
                                                val rad = deg * (PI / 180.0)
                                                drawLine(
                                                    style.accent,
                                                    Offset(sunCenter.x + (cos(rad) * innerR).toFloat(), sunCenter.y + (sin(rad) * innerR).toFloat()),
                                                    Offset(sunCenter.x + (cos(rad) * outerR).toFloat(), sunCenter.y + (sin(rad) * outerR).toFloat()),
                                                    1.1.dp.toPx(),
                                                    cap = StrokeCap.Round,
                                                )
                                            }
                                            drawCircle(style.accent, 3.2.dp.toPx(), sunCenter)
                                            drawCircle(style.core, 1.8.dp.toPx(), sunCenter)
                                        }
                                        val halfW = size.width * 0.41f
                                        drawLine(
                                            style.accent.copy(alpha = 0.85f),
                                            Offset(center.x - halfW, horizonY),
                                            Offset(center.x + halfW, horizonY),
                                            1.2.dp.toPx(),
                                            cap = StrokeCap.Round,
                                        )
                                    }
                                    style.isNight -> {
                                        drawCircle(
                                            Brush.radialGradient(
                                                listOf(style.accent.copy(alpha = 0.40f), Color.Transparent),
                                                center = center,
                                                radius = size.minDimension * 0.52f,
                                            ),
                                            radius = size.minDimension * 0.52f,
                                            center = center,
                                        )
                                        drawPath(crescentMoonPath(center, 4.8.dp.toPx()), style.core)
                                    }
                                    else -> {
                                        drawCircle(
                                            Brush.radialGradient(
                                                listOf(style.accent.copy(alpha = 0.42f), Color.Transparent),
                                                center = center,
                                                radius = size.minDimension * 0.52f,
                                            ),
                                            radius = size.minDimension * 0.52f,
                                            center = center,
                                        )
                                        val innerR = 4.0.dp.toPx()
                                        val outerR = 6.1.dp.toPx()
                                        for (step in 0 until 8) {
                                            val rad = step * 45.0 * (PI / 180.0)
                                            drawLine(
                                                style.accent,
                                                Offset(center.x + (cos(rad) * innerR).toFloat(), center.y + (sin(rad) * innerR).toFloat()),
                                                Offset(center.x + (cos(rad) * outerR).toFloat(), center.y + (sin(rad) * outerR).toFloat()),
                                                1.0.dp.toPx(),
                                                cap = StrokeCap.Round,
                                            )
                                        }
                                        drawCircle(style.accent, 2.9.dp.toPx(), center)
                                        drawCircle(style.core, 1.6.dp.toPx(), center)
                                    }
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
                                    colors = listOf(gold.copy(alpha = 0.16f), primary.copy(alpha = 0.08f), Color.Transparent),
                                    startY = base - amplitude,
                                    endY = base,
                                ),
                            )
                            drawLine(horizon.copy(alpha = 0.72f), Offset(pad, base), Offset(pad + span, base), 1.dp.toPx())
                            drawPath(
                                arc,
                                Brush.horizontalGradient(
                                    colors = listOf(primary.copy(alpha = 0.14f), gold.copy(alpha = 0.22f), primary.copy(alpha = 0.14f)),
                                    startX = pad,
                                    endX = pad + span,
                                ),
                                style = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round),
                            )
                            drawPath(
                                arc,
                                Brush.horizontalGradient(
                                    colors = listOf(primary.copy(alpha = 0.48f), gold.copy(alpha = 0.68f), primary.copy(alpha = 0.48f)),
                                    startX = pad,
                                    endX = pad + span,
                                ),
                                style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round),
                            )

                            if (allDay) {
                                drawPath(arc, primary.copy(alpha = 0.20f), style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round))
                                drawPath(arc, primary, style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round))
                            }
                            daypartAnchors.forEach { t ->
                                if (wayfinderT == null || kotlin.math.abs(t - wayfinderT) >= 0.09f) {
                                    drawCircle(if (allDay) primary else muted.copy(alpha = 0.55f), 2.dp.toPx(), pointAt(t))
                                }
                            }
                            if (wayfinderT != null) {
                                val point = pointAt(wayfinderT)
                                clipRect(bottom = base + 1.dp.toPx()) {
                                    // Atmospheric horizon bloom.
                                    val bloomR = when {
                                        style.horizonSun -> 48.dp.toPx()
                                        style.isNight -> 42.dp.toPx()
                                        else -> 38.dp.toPx()
                                    }
                                    drawCircle(
                                        brush = Brush.radialGradient(
                                            listOf(
                                                style.rim.copy(alpha = 0.34f),
                                                style.accent.copy(alpha = 0.16f),
                                                Color.Transparent,
                                            ),
                                            center = Offset(point.x, base),
                                            radius = bloomR,
                                        ),
                                        radius = bloomR,
                                        center = Offset(point.x, base),
                                    )
                                    // Illuminated arc band for the active phase.
                                    val activeBand = Path().apply {
                                        moveTo(pointAt(style.bandStart).x, pointAt(style.bandStart).y)
                                        for (i in 1..20) {
                                            val t = style.bandStart + (style.bandEnd - style.bandStart) * (i / 20f)
                                            pointAt(t).let { lineTo(it.x, it.y) }
                                        }
                                    }
                                    drawPath(
                                        activeBand,
                                        style.accent.copy(alpha = 0.28f),
                                        style = Stroke(width = 10.dp.toPx(), cap = StrokeCap.Round),
                                    )
                                    drawPath(
                                        activeBand,
                                        Brush.horizontalGradient(
                                            style.bandColors,
                                            startX = pointAt(style.bandStart).x,
                                            endX = pointAt(style.bandEnd).x,
                                        ),
                                        style = Stroke(width = 3.4.dp.toPx(), cap = StrokeCap.Round),
                                    )
                                    // Subtle vertical shimmer to the horizon.
                                    drawLine(style.accent.copy(alpha = 0.42f), point, Offset(point.x, base), 1.dp.toPx())
                                    if (style.isNight) {
                                        val coronaR = 18.dp.toPx()
                                        drawCircle(
                                            Brush.radialGradient(
                                                listOf(style.accent.copy(alpha = 0.46f), Color.Transparent),
                                                center = point,
                                                radius = coronaR,
                                            ),
                                            radius = coronaR,
                                            center = point,
                                        )
                                        drawPath(crescentMoonPath(point, 6.5.dp.toPx()), style.core)
                                        // Two subtle starlight glints near the moon.
                                        drawCircle(style.core.copy(alpha = 0.85f), 1.2.dp.toPx(), point + Offset(-13.dp.toPx(), -9.dp.toPx()))
                                        drawCircle(style.core.copy(alpha = 0.65f), 0.9.dp.toPx(), point + Offset(-20.dp.toPx(), -2.dp.toPx()))
                                    } else {
                                        // Gossamer tapered sunburst rays.
                                        val rayAngles = when {
                                            style.horizonSun -> listOf(-165f, -146f, -127f, -108f, -90f, -72f, -53f, -34f, -15f)
                                            timing == VisitTimeOfDay.MIDDAY -> (0 until 12).map { it * 30f }
                                            else -> (0 until 8).map { it * 45f }
                                        }
                                        val rayStartR = if (style.horizonSun || timing == VisitTimeOfDay.MIDDAY) 8.5.dp.toPx() else 8.dp.toPx()
                                        rayAngles.forEachIndexed { idx, deg ->
                                            val rad = deg * (PI / 180.0)
                                            val rayEndR = when {
                                                style.horizonSun -> if (idx % 2 == 0) 22.dp.toPx() else 15.dp.toPx()
                                                timing == VisitTimeOfDay.MIDDAY -> if (idx % 2 == 0) 16.dp.toPx() else 11.5.dp.toPx()
                                                else -> if (idx % 2 == 0) 14.5.dp.toPx() else 11.dp.toPx()
                                            }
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
                                                        style.core.copy(alpha = 0.65f),
                                                        style.accent.copy(alpha = 0.24f),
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
                                        // Radiant sun disc & incandescent rim.
                                        val coronaR = 19.dp.toPx()
                                        drawCircle(
                                            brush = Brush.radialGradient(
                                                listOf(style.accent.copy(alpha = 0.56f), Color.Transparent),
                                                center = point,
                                                radius = coronaR,
                                            ),
                                            radius = coronaR,
                                            center = point,
                                        )
                                        val orbR = if (style.horizonSun || timing == VisitTimeOfDay.MIDDAY) 6.8.dp.toPx() else 6.2.dp.toPx()
                                        drawCircle(
                                            brush = Brush.radialGradient(
                                                listOf(style.core, style.accent, style.rim.copy(alpha = 0.92f)),
                                                center = point,
                                                radius = orbR,
                                            ),
                                            radius = orbR,
                                            center = point,
                                        )
                                        drawCircle(
                                            color = style.core.copy(alpha = 0.85f),
                                            radius = orbR,
                                            center = point,
                                            style = Stroke(1.dp.toPx()),
                                        )
                                    }
                                }
                                // Horizon reflection gleam directly on the baseline.
                                val gleamHalf = 18.dp.toPx()
                                val gleamStart = (point.x - gleamHalf).coerceAtLeast(pad)
                                val gleamEnd = (point.x + gleamHalf).coerceAtMost(pad + span)
                                drawLine(
                                    brush = Brush.horizontalGradient(
                                        listOf(
                                            Color.Transparent,
                                            style.accent.copy(alpha = 0.85f),
                                            style.core,
                                            style.accent.copy(alpha = 0.85f),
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
                                color = if (active) beacon else muted,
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
