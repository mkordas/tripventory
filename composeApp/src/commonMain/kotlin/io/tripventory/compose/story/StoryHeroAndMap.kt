package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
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
    trailingAction: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val accentColor = if (confirmed) TripventorySemanticColors.success else scheme.primary
    val periodText = formatStoryPeriod(time, strings)
    val semanticsHint = when {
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

            Column(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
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
                            Text(flags.joinToString(" "), style = MaterialTheme.typography.titleMedium, letterSpacing = 2.sp)
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineSmall,
                            color = scheme.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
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

                    trailingAction?.invoke()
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
                                color = if (isAssumed) TripventorySemanticColors.warning else scheme.onSurfaceVariant,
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
                                color = if (warn) TripventorySemanticColors.warning else scheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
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
    val unwrappedPins = remember(pins) { unwrapLongitudes(pins.map { GeoCoordinate(it.latitude, it.longitude) }) }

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
                    if (originCoord != null && outboundMode != null) {
                        val start = camera.screenOffset(UnwrappedPoint(originCoord.latitude, originCoord.longitude))
                        val (_, modeTint) = TravelMode.fromStoryApi(outboundMode).accent()
                        drawArcLine(start, center, bend = -28.dp.toPx(), color = modeTint.copy(alpha = 0.9f), dashed = true)
                        drawCircle(modeTint, 4.dp.toPx(), start)
                    }
                    if (returnCoord != null && returnMode != null) {
                        val end = camera.screenOffset(UnwrappedPoint(returnCoord.latitude, returnCoord.longitude))
                        val (_, modeTint) = TravelMode.fromStoryApi(returnMode).accent()
                        drawArcLine(center, end, bend = 28.dp.toPx(), color = modeTint.copy(alpha = 0.9f), dashed = true)
                        drawCircle(modeTint, 4.dp.toPx(), end)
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

                // Screen-space place labels (alternated above/below).
                if (pins.size <= 14) {
                    pinOffsets.forEachIndexed { idx, pt ->
                        val label = pins[idx].label
                        if (label.isBlank()) return@forEachIndexed
                        val layout = textMeasurer.measure(
                            label, labelStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            constraints = Constraints(maxWidth = (size.width * 0.42f).toInt().coerceAtLeast(1))
                        )
                        val gap = 10.dp.toPx()
                        val lx = (pt.x - layout.size.width / 2f).coerceIn(6f, (size.width - layout.size.width - 6f).coerceAtLeast(6f))
                        val ly = (if (idx % 2 == 0) pt.y - gap - layout.size.height else pt.y + gap)
                            .coerceIn(4f, (size.height - layout.size.height - 4f).coerceAtLeast(4f))
                        drawRoundRect(
                            color = labelBg,
                            topLeft = Offset(lx - 5.dp.toPx(), ly - 2.dp.toPx()),
                            size = Size(layout.size.width + 10.dp.toPx(), layout.size.height + 4.dp.toPx()),
                            cornerRadius = CornerRadius(6.dp.toPx())
                        )
                        drawText(layout, topLeft = Offset(lx, ly))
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
