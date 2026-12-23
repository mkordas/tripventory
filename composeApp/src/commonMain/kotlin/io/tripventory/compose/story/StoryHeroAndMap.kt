package io.tripventory.compose.story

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripFlagRow
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.map.InteractiveWorldMapBox
import io.tripventory.compose.map.UnwrappedPoint
import io.tripventory.compose.map.unwrapLongitudes
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.TravelMode
import kotlin.math.sqrt

/** Pin plotted on [StoryJourneyMap]. */
internal data class StoryMapPin(
    val id: String,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val orderRank: Int? = null,
    val isRepeat: Boolean = false
)

/**
 * Destination-led dark-atlas hero header for both Story Review and Saved Journey Detail (§5, §11).
 * Uses shared `MaterialTheme.colorScheme`, `TripventorySemanticColors`, and canonical [PlaceArt].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StoryDestinationHero(
    title: String,
    time: StoryTimeDto,
    orderMode: String,
    flags: List<String>,
    originLabel: String?,
    originSource: String,
    originReason: String?,
    returnLabel: String?,
    confirmed: Boolean,
    leadArtKey: String?,
    leadCategory: CollectibleCategory,
    stopsCount: Int,
    flightsCount: Int,
    showChronologyHint: Boolean = true,
    trailingAction: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val accentColor = if (confirmed) TripventorySemanticColors.success else scheme.primary
    val periodText = formatStoryPeriod(time, strings)
    val semanticsHint = when {
        !showChronologyHint -> null
        time.needsBirthYear -> strings.text(UiTextStory.REVIEW_ASK_BIRTH_TITLE)
        orderMode == "UNORDERED" && stopsCount > 1 -> strings.text(UiTextStory.REVIEW_UNORDERED_NOTE)
        orderMode == "PARTIAL" -> strings.text(UiTextStory.EDITOR_ORDER_PARTIAL)
        time.semantics == "WINDOW" -> strings.text(UiTextStory.HERO_WINDOW)
        else -> null
    }
    val heroBrush = Brush.linearGradient(
        colors = listOf(scheme.surfaceContainerHighest, scheme.surfaceContainerLow, scheme.background)
    )

    Surface(
        shape = MaterialTheme.shapes.large,
        color = Color.Transparent,
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (confirmed) 0.35f else 0.25f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth().background(heroBrush)) {
            // Subtle atlas meridian gridlines behind hero content.
            Canvas(modifier = Modifier.matchParentSize()) {
                val gridColor = accentColor.copy(alpha = 0.06f)
                val vStep = size.width / 6f
                for (i in 1..5) drawLine(gridColor, Offset(vStep * i, 0f), Offset(vStep * i, size.height), strokeWidth = 1f)
                val hStep = size.height / 3f
                for (j in 1..2) drawLine(gridColor, Offset(0f, hStep * j), Offset(size.width, hStep * j), strokeWidth = 1f)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(accentColor.copy(alpha = 0.14f), Color.Transparent),
                        center = Offset(size.width * 0.16f, size.height * 0.45f),
                        radius = size.maxDimension * 0.55f
                    ),
                    radius = size.maxDimension * 0.55f,
                    center = Offset(size.width * 0.16f, size.height * 0.45f)
                )
            }

            BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(18.dp)) {
                val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val stackTrailing = trailingAction != null && effectiveWidth < 360f
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = scheme.surface.copy(alpha = 0.85f),
                            border = BorderStroke(1.dp, scheme.outlineVariant),
                            modifier = Modifier.size(72.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                PlaceArt(
                                    artKey = leadArtKey,
                                    category = leadCategory,
                                    state = if (confirmed) InkState.INKED else InkState.WANT,
                                    size = 60.dp,
                                    darkTheme = true,
                                    plateBackground = false,
                                    contentDescription = title
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (flags.isNotEmpty()) {
                                TripFlagRow(flags, Modifier.testTag("story-hero-flags"), preferStableCountryCodes = true)
                            }
                            Text(
                                text = title,
                                style = MaterialTheme.typography.headlineSmall,
                                color = scheme.onBackground,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.semantics { heading() }
                            )
                            val metaLine = buildList {
                                if (periodText.isNotBlank()) add(periodText)
                                if (stopsCount > 0) add(strings.text(UiTextStory.HERO_PLACES_COUNT, stopsCount))
                                if (flightsCount > 0) add(strings.text(UiTextStory.HERO_FLIGHTS_COUNT, flightsCount))
                            }.joinToString(" · ")
                            if (metaLine.isNotBlank()) {
                                Text(metaLine, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                            }
                        }

                        if (!stackTrailing) {
                            trailingAction?.invoke()
                        }
                    }

                    if (stackTrailing) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            trailingAction?.invoke()
                        }
                    }

                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!originLabel.isNullOrBlank() || !returnLabel.isNullOrBlank()) {
                            val isAssumed = originSource in setOf("INFERRED_BASE", "SAVED_BASE")
                            val routeText = buildString {
                                if (!originLabel.isNullOrBlank()) append(strings.text(UiTextStory.HERO_FROM, originLabel))
                                if (!originLabel.isNullOrBlank() && !returnLabel.isNullOrBlank()) append(" · ")
                                if (!returnLabel.isNullOrBlank()) append(strings.text(UiTextStory.HERO_BACK_TO, returnLabel))
                            }
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (isAssumed) TripventorySemanticColors.warningContainer else scheme.surfaceContainerHighest.copy(alpha = 0.85f),
                                border = BorderStroke(
                                    1.dp,
                                    if (isAssumed) TripventorySemanticColors.warning.copy(alpha = 0.45f) else scheme.outlineVariant
                                )
                            ) {
                                Text(
                                    text = if (isAssumed && !originReason.isNullOrBlank()) "$routeText ${strings.text(UiTextStory.HERO_ASSUMED)}" else routeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isAssumed) TripventorySemanticColors.onWarningContainer else scheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }

                        if (semanticsHint != null) {
                            val warn = orderMode != "ORDERED" || time.needsBirthYear
                            Surface(
                                shape = MaterialTheme.shapes.small,
                                color = if (warn) TripventorySemanticColors.warningContainer else scheme.surfaceContainerHighest.copy(alpha = 0.85f)
                            ) {
                                Text(
                                    text = semanticsHint,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (warn) TripventorySemanticColors.onWarningContainer else scheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Interactive offline world map tailored for Travel Story chronology honesty (§3.7, §7):
 * Built directly on shared [InteractiveWorldMapBox] (reused with `RoadTripMap`).
 * - `UNORDERED`: independent glowing pins ONLY — zero connecting lines, zero numbers.
 * - `PARTIAL`: subtle dashed cluster halo + outbound/return anchor arcs (never stop-to-stop).
 * - `ORDERED`: numbered markers connected by a schematic dashed path.
 */
@Composable
internal fun StoryJourneyMap(
    pins: List<StoryMapPin>,
    legs: List<StoryLegDraftDto>,
    orderMode: String,
    confirmed: Boolean,
    originCoord: GeoCoordinate? = null,
    returnCoord: GeoCoordinate? = null,
    mapHeightDp: Int = 228,
    modifier: Modifier = Modifier
) {
    if (pins.isEmpty()) return
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val ocean = scheme.surfaceContainerLowest
    val land = scheme.surfaceContainerHighest
    val pinAccent = if (confirmed) TripventorySemanticColors.success else scheme.primary
    val warnAccent = TripventorySemanticColors.warning
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
    val rankStyle = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold, color = scheme.background)
    val labelBg = ocean.copy(alpha = 0.86f)

    val coordsForFraming = remember(pins, originCoord, returnCoord, orderMode) {
        buildList {
            pins.forEach { add(GeoCoordinate(it.latitude, it.longitude)) }
            if (orderMode == "PARTIAL" || orderMode == "ORDERED") {
                originCoord?.let(::add)
                returnCoord?.let(::add)
            }
        }
    }
    val unwrappedAll = remember(coordsForFraming) { unwrapLongitudes(coordsForFraming) }
    val unwrappedPins = remember(unwrappedAll, pins.size) { unwrappedAll.take(pins.size) }
    val hasEndpointsInFraming = orderMode == "PARTIAL" || orderMode == "ORDERED"
    val unwrappedOrigin = if (hasEndpointsInFraming && originCoord != null) unwrappedAll.getOrNull(pins.size) else null
    val unwrappedReturn = if (hasEndpointsInFraming && returnCoord != null) {
        unwrappedAll.getOrNull(pins.size + if (originCoord != null) 1 else 0)
    } else null

    val mapDesc = when (orderMode) {
        "UNORDERED" -> strings.text(UiTextStory.MAP_UNORDERED_LEGEND)
        "PARTIAL" -> strings.text(UiTextStory.MAP_PARTIAL_LEGEND)
        else -> strings.text(UiTextStory.MAP_ORDERED_LEGEND)
    }

    Surface(
        shape = MaterialTheme.shapes.large,
        color = ocean,
        border = BorderStroke(1.dp, scheme.outlineVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Box(Modifier.fillMaxWidth()) {
            InteractiveWorldMapBox(
                framingPoints = unwrappedAll,
                description = mapDesc,
                height = mapHeightDp.dp,
                mapTestTag = "story-journey-map-${orderMode.lowercase()}",
                cornerRadius = 22.dp,
                oceanColor = ocean,
                landColor = land,
                controlsAlignment = Alignment.TopEnd,
                zoomStepFactor = 1.5f,
                zoomInTag = "story-map-zoom-in",
                zoomOutTag = "story-map-zoom-out",
                resetTag = "story-map-zoom-reset",
                alwaysShowReset = true
            ) { camera ->
                val pinOffsets = unwrappedPins.map(camera::screenOffset)

                // PARTIAL: cluster envelope + outbound/return anchor arcs (NO stop-to-stop lines!).
                if (orderMode == "PARTIAL" && pinOffsets.size >= 2) {
                    val avgX = pinOffsets.map { it.x }.average().toFloat()
                    val avgY = pinOffsets.map { it.y }.average().toFloat()
                    val center = Offset(avgX, avgY)
                    val radius = pinOffsets.maxOf {
                        val dx = it.x - avgX; val dy = it.y - avgY
                        sqrt(dx * dx + dy * dy)
                    } + 18.dp.toPx()
                    drawCircle(warnAccent.copy(alpha = 0.08f), radius, center)
                    drawCircle(
                        warnAccent.copy(alpha = 0.45f), radius, center,
                        style = Stroke(width = 1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
                    )
                    val outboundMode = legs.firstOrNull { it.direction == "OUTBOUND" }?.travelMode
                    val returnMode = legs.firstOrNull { it.direction == "RETURN" }?.travelMode
                    if (unwrappedOrigin != null && outboundMode != null) {
                        val start = camera.screenOffset(unwrappedOrigin)
                        val mode = TravelMode.fromStoryApi(outboundMode)
                        val (badgeBg, badgeFg) = mode.accent()
                        val routeColor = if (mode == TravelMode.UNKNOWN) badgeFg else badgeBg
                        drawArcLine(start, center, bend = -28.dp.toPx(), color = routeColor.copy(alpha = 0.92f), dashed = true)
                        drawCircle(routeColor, 4.dp.toPx(), start)
                    }
                    if (unwrappedReturn != null && returnMode != null) {
                        val end = camera.screenOffset(unwrappedReturn)
                        val mode = TravelMode.fromStoryApi(returnMode)
                        val (badgeBg, badgeFg) = mode.accent()
                        val routeColor = if (mode == TravelMode.UNKNOWN) badgeFg else badgeBg
                        drawArcLine(center, end, bend = 28.dp.toPx(), color = routeColor.copy(alpha = 0.92f), dashed = true)
                        drawCircle(routeColor, 4.dp.toPx(), end)
                    }
                }

                // ORDERED ONLY: schematic dashed line connecting ranked pins in explicit order.
                if (orderMode == "ORDERED" && pinOffsets.size >= 2) {
                    val orderedPoints = pins.zip(pinOffsets)
                        .sortedBy { it.first.orderRank ?: Int.MAX_VALUE }
                        .map { it.second }
                    val path = Path().apply {
                        moveTo(orderedPoints.first().x, orderedPoints.first().y)
                        for (i in 1 until orderedPoints.size) lineTo(orderedPoints[i].x, orderedPoints[i].y)
                    }
                    drawPath(
                        path = path,
                        color = pinAccent.copy(alpha = 0.78f),
                        style = Stroke(
                            width = 2.dp.toPx(), cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
                        )
                    )
                }

                // Pins (independent dots for UNORDERED/PARTIAL; numbered ONLY when ORDERED).
                pinOffsets.forEachIndexed { idx, pt ->
                    val pin = pins[idx]
                    val radius = if (orderMode == "ORDERED" && pin.orderRank != null) 9.dp.toPx() else 6.dp.toPx()
                    drawCircle(pinAccent.copy(alpha = 0.25f), radius + 5.dp.toPx(), pt)
                    drawCircle(ocean, radius + 1.5.dp.toPx(), pt)
                    drawCircle(if (pin.isRepeat) warnAccent else pinAccent, radius, pt)
                    if (orderMode == "ORDERED" && pin.orderRank != null) {
                        val rLayout = textMeasurer.measure("${pin.orderRank}", rankStyle)
                        drawText(rLayout, topLeft = Offset(pt.x - rLayout.size.width / 2f, pt.y - rLayout.size.height / 2f))
                    }
                }

                // Screen-space place labels with concise names and collision avoidance.
                if (pins.size <= 14) {
                    val placedBoxes = mutableListOf<androidx.compose.ui.geometry.Rect>()
                    val pinReserve = 10.dp.toPx()
                    val pinBoxes = pinOffsets.map {
                        androidx.compose.ui.geometry.Rect(it.x - pinReserve, it.y - pinReserve, it.x + pinReserve, it.y + pinReserve)
                    }
                    val padX = 5.dp.toPx()
                    val padY = 2.dp.toPx()
                    val gap = 10.dp.toPx()
                    val legendReserve = 34.dp.toPx()
                    val rightControlsReserve = 64.dp.toPx()
                    val controlsHeightReserve = 176.dp.toPx()
                    pinOffsets.forEachIndexed { idx, pt ->
                        val raw = pins[idx].label
                        if (raw.isBlank()) return@forEachIndexed
                        val label = shortStoryMapLabel(raw)
                        val layout = textMeasurer.measure(
                            label, labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            constraints = Constraints(maxWidth = (size.width * 0.40f).toInt().coerceAtLeast(1))
                        )
                        val w = layout.size.width + padX * 2f
                        val h = layout.size.height + padY * 2f
                        val maxX = (size.width - w - 6f).coerceAtLeast(6f)
                        val maxY = (size.height - h - legendReserve).coerceAtLeast(4f)
                        val safeLeftMaxX = (size.width - rightControlsReserve - w - 4f).coerceAtLeast(6f)
                        val candidates = listOf(
                            Offset((pt.x - w / 2f).coerceIn(6f, maxX), (pt.y - gap - h).coerceIn(4f, maxY)),
                            Offset((pt.x - w / 2f).coerceIn(6f, maxX), (pt.y + gap).coerceIn(4f, maxY)),
                            Offset((pt.x - gap - w).coerceIn(6f, maxX), (pt.y - h / 2f).coerceIn(4f, maxY)),
                            Offset((pt.x + gap).coerceIn(6f, maxX), (pt.y - h / 2f).coerceIn(4f, maxY)),
                            Offset((pt.x - w / 2f).coerceIn(6f, maxX), (pt.y - gap - h * 2.2f).coerceIn(4f, maxY)),
                            Offset((pt.x - w / 2f).coerceIn(6f, maxX), (pt.y + gap + h * 1.2f).coerceIn(4f, maxY)),
                            Offset((pt.x - gap - w).coerceIn(6f, safeLeftMaxX), pt.y.coerceIn(4f, maxY))
                        )
                        fun hitsControls(cand: Offset) =
                            cand.x + w > size.width - rightControlsReserve && cand.y < controlsHeightReserve
                        val chosen = candidates.firstOrNull { cand ->
                            val rect = androidx.compose.ui.geometry.Rect(cand.x, cand.y, cand.x + w, cand.y + h)
                            !hitsControls(cand) &&
                                placedBoxes.none { it.overlaps(rect) } &&
                                pinBoxes.none { it.overlaps(rect) }
                        } ?: candidates.firstOrNull { cand ->
                            val rect = androidx.compose.ui.geometry.Rect(cand.x, cand.y, cand.x + w, cand.y + h)
                            !hitsControls(cand) && placedBoxes.none { it.overlaps(rect) }
                        } ?: candidates.firstOrNull { !hitsControls(it) } ?: candidates.last()
                        placedBoxes += androidx.compose.ui.geometry.Rect(chosen.x, chosen.y, chosen.x + w, chosen.y + h)
                        drawRoundRect(
                            color = labelBg,
                            topLeft = chosen,
                            size = Size(w, h),
                            cornerRadius = CornerRadius(6.dp.toPx())
                        )
                        drawText(layout, topLeft = Offset(chosen.x + padX, chosen.y + padY))
                    }
                }
            }

            // Chronology legend pill (bottom-left)
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = ocean.copy(alpha = 0.86f),
                border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.7f)),
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
            ) {
                Text(
                    text = mapDesc,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (orderMode == "ORDERED") scheme.onSurfaceVariant else warnAccent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}

private fun DrawScope.drawArcLine(start: Offset, end: Offset, bend: Float, color: Color, dashed: Boolean) {
    val mid = Offset((start.x + end.x) / 2f, (start.y + end.y) / 2f + bend)
    val path = Path().apply {
        moveTo(start.x, start.y)
        quadraticTo(mid.x, mid.y, end.x, end.y)
    }
    drawPath(
        path = path,
        color = color,
        style = Stroke(
            width = 2.4.dp.toPx(),
            cap = StrokeCap.Round,
            pathEffect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())) else null
        )
    )
}

/** Concise map pin label keeping the recognizable core name (full official title stays on place cards). */
internal fun shortStoryMapLabel(raw: String): String {
    var s = raw.trim()
    for (prefix in listOf("Historic Centre of ", "Historic Center of ", "Historic City of ", "Old Town of ")) {
        if (s.startsWith(prefix, ignoreCase = true) && s.length > prefix.length) {
            s = s.substring(prefix.length).trim()
            break
        }
    }
    s = s.substringBefore(',').substringBefore(" and its ").substringBefore(" (").trim()
    return if (s.length <= 20) s else s.take(19).trimEnd() + "…"
}
