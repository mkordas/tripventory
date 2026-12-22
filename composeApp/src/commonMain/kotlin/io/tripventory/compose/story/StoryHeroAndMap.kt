package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.accent
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.PlaceArt
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.map.FlightRouteViewport
import io.tripventory.compose.map.UnwrappedPoint
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.compose.map.buildProjectedAtlas
import io.tripventory.compose.map.unwrapLongitudes
import io.tripventory.compose.map.worldCopiesFor
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.TravelMode
import kotlin.math.max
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
 * Destination-led dark-atlas hero header for both Story Review and Saved Journey Detail (§5, §6).
 * Uses canonical [PlaceArt] (never stock photos or wrong-place artwork) over a subtle dark meridian canvas.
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
    val strings = io.tripventory.compose.LocalUiStrings.current
    val accentColor = if (confirmed) StoryPalette.Confirmed else StoryPalette.BrandBlue
    val periodText = formatStoryPeriod(time)
    val semanticsHint = when {
        time.needsBirthYear -> strings.text(UiTextStory.REVIEW_ASK_BIRTH_TITLE)
        orderMode == "UNORDERED" && stopsCount > 1 -> strings.text(UiTextStory.REVIEW_UNORDERED_NOTE)
        orderMode == "PARTIAL" -> strings.text(UiTextStory.EDITOR_ORDER_PARTIAL)
        time.semantics == "WINDOW" -> strings.text(UiTextStory.HERO_WINDOW)
        else -> null
    }
    val heroBrush = Brush.linearGradient(
        colors = listOf(
            Color(0xFF1A263D),
            Color(0xFF131B2C),
            StoryPalette.Background
        )
    )

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (confirmed) 0.35f else 0.25f)),
        modifier = modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(heroBrush)
        ) {
            // Subtle atlas meridian gridlines behind hero content.
            Canvas(modifier = Modifier.matchParentSize()) {
                val gridColor = accentColor.copy(alpha = 0.06f)
                val vStep = size.width / 6f
                for (i in 1..5) {
                    drawLine(gridColor, Offset(vStep * i, 0f), Offset(vStep * i, size.height), strokeWidth = 1f)
                }
                val hStep = size.height / 3f
                for (j in 1..2) {
                    drawLine(gridColor, Offset(0f, hStep * j), Offset(size.width, hStep * j), strokeWidth = 1f)
                }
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
                        shape = RoundedCornerShape(16.dp),
                        color = StoryPalette.Surface.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, StoryPalette.SubtleBorder),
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

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (flags.isNotEmpty()) {
                            Text(
                                text = flags.joinToString(" "),
                                style = MaterialTheme.typography.titleMedium,
                                letterSpacing = 2.sp
                            )
                        }
                        Text(
                            text = title,
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onBackground,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val metaLine = buildList {
                            if (periodText.isNotBlank()) add(periodText)
                            if (stopsCount > 0) add(if (stopsCount == 1) "1 place" else "$stopsCount places")
                            if (flightsCount > 0) add(if (flightsCount == 1) "1 flight" else "$flightsCount flights")
                        }.joinToString(" · ")
                        if (metaLine.isNotBlank()) {
                            Text(
                                text = metaLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    trailingAction?.invoke()
                }

                // Origin / return & honest uncertainty row
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!originLabel.isNullOrBlank() || !returnLabel.isNullOrBlank()) {
                        val isAssumed = originSource in setOf("INFERRED_BASE", "SAVED_BASE")
                        val routeText = buildString {
                            if (!originLabel.isNullOrBlank()) append("From $originLabel")
                            if (!originLabel.isNullOrBlank() && !returnLabel.isNullOrBlank()) append(" · ")
                            if (!returnLabel.isNullOrBlank()) append("Back to $returnLabel")
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isAssumed) StoryPalette.WarningContainer else StoryPalette.SurfaceHigh.copy(alpha = 0.85f),
                            border = BorderStroke(
                                1.dp,
                                if (isAssumed) StoryPalette.Warning.copy(alpha = 0.45f) else StoryPalette.SubtleBorder
                            )
                        ) {
                            Text(
                                text = if (isAssumed && !originReason.isNullOrBlank()) "$routeText (assumed)" else routeText,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isAssumed) StoryPalette.Warning else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }

                    if (semanticsHint != null) {
                        val warn = orderMode != "ORDERED" || time.needsBirthYear
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (warn) StoryPalette.WarningContainer else StoryPalette.SurfaceHigh.copy(alpha = 0.85f)
                        ) {
                            Text(
                                text = semanticsHint,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (warn) StoryPalette.Warning else MaterialTheme.colorScheme.onSurfaceVariant,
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
 * Genuine interactive offline world map tailored for Travel Story chronology honesty:
 * - `UNORDERED`: independent glowing pins ONLY — zero connecting lines, zero numbers.
 * - `PARTIAL`: subtle dashed cluster halo around unordered stops + distinct outbound/return anchor arcs (never stop-to-stop).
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

    var allRings by remember { mutableStateOf(WorldMapData.rings) }
    LaunchedEffect(Unit) { if (allRings.isEmpty()) allRings = WorldMapData.ensureLoaded() }

    val land = Color(0xFF263449)
    val ocean = Color(0xFF0A1423)
    val pinAccent = if (confirmed) StoryPalette.Confirmed else StoryPalette.BrandBlue
    val textMeasurer = rememberTextMeasurer()
    val labelStyle = TextStyle(
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color(0xFFEAF0FB)
    )
    val rankStyle = TextStyle(
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        color = Color(0xFF0D1422)
    )
    val labelBg = Color(0xDD0E1929)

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
        "UNORDERED" -> "Map showing ${pins.size} independent places without connecting lines; exact order unknown."
        "PARTIAL" -> "Map showing ${pins.size} places with anchored transport arcs and unordered internal stops."
        else -> "Map showing ${pins.size} ordered places."
    }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = ocean,
        border = BorderStroke(1.dp, StoryPalette.SubtleBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val density = LocalDensity.current
            val widthPx = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
            val heightPx = with(density) { mapHeightDp.dp.toPx() }.coerceAtLeast(1f)
            val viewport = remember(unwrappedAll, widthPx, heightPx) {
                val minLat = unwrappedAll.minOf { it.latitude }
                val maxLat = unwrappedAll.maxOf { it.latitude }
                val minLon = unwrappedAll.minOf { it.longitude }
                val maxLon = unwrappedAll.maxOf { it.longitude }
                val cLat = (minLat + maxLat) / 2.0
                val cLon = (minLon + maxLon) / 2.0
                val halfLat = max((maxLat - minLat) / 2.0, 1.35)
                val halfLon = max((maxLon - minLon) / 2.0, 2.2)
                val framed = listOf(
                    UnwrappedPoint((cLat + halfLat).coerceAtMost(85.0), cLon - halfLon),
                    UnwrappedPoint((cLat - halfLat).coerceAtLeast(-85.0), cLon + halfLon)
                ) + unwrappedAll
                FlightRouteViewport.fitProjected(
                    framed.map { WorldMapProjection.projectUnwrapped(it.longitude, it.latitude) },
                    widthPx,
                    heightPx,
                    maxZoom = 120f
                )
            }
            var userZoom by remember(viewport) { mutableFloatStateOf(1f) }
            var pan by remember(viewport) { mutableStateOf(Offset.Zero) }
            val centre = Offset(widthPx / 2f, heightPx / 2f)
            fun zoomAt(focus: Offset, factor: Float) {
                val next = (userZoom * factor).coerceIn(0.6f, 24f)
                val z = next / userZoom
                pan = (focus - centre) * (1f - z) + pan * z
                userZoom = next
            }
            val zoom = viewport.zoom * userZoom
            val tx = centre.x + userZoom * (viewport.translateX - centre.x) + pan.x
            val ty = centre.y + userZoom * (viewport.translateY - centre.y) + pan.y
            val baseHeight = widthPx / WorldMapProjection.ASPECT_RATIO
            val copies = remember(unwrappedAll) {
                worldCopiesFor(unwrappedAll.minOf { it.longitude }, unwrappedAll.maxOf { it.longitude }).ifEmpty { listOf(0) }
            }
            val atlases = remember(allRings, widthPx, copies) {
                val visible = WorldMapData.visibleRings(sourceRings = allRings)
                copies.map { buildProjectedAtlas(visible, widthPx, baseHeight, lonOffsetDegrees = 360.0 * it) }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(mapHeightDp.dp)
                    .testTag("story-journey-map-${orderMode.lowercase()}")
            ) {
                Canvas(
                    modifier = Modifier
                        .matchParentSize()
                        .clip(RoundedCornerShape(18.dp))
                        .background(ocean)
                        .semantics { contentDescription = mapDesc }
                        .pointerInput(viewport) {
                            detectTransformGestures { focus, panChange, zoomChange, _ ->
                                zoomAt(focus, zoomChange)
                                pan += panChange
                            }
                        }
                        .pointerInput(viewport) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent()
                                    if (event.type == PointerEventType.Scroll) {
                                        val change = event.changes.firstOrNull() ?: continue
                                        zoomAt(change.position, if (change.scrollDelta.y < 0f) 1.25f else 0.8f)
                                        change.consume()
                                    }
                                }
                            }
                        }
                ) {
                    fun screenOffset(p: UnwrappedPoint): Offset {
                        val (nx, ny) = WorldMapProjection.projectUnwrapped(p.longitude, p.latitude)
                        return Offset(nx * widthPx * zoom + tx, ny * baseHeight * zoom + ty)
                    }

                    clipRect {
                        // Draw offline landmasses in world space.
                        withTransform({
                            translate(tx, ty)
                            scale(zoom, zoom, pivot = Offset.Zero)
                        }) {
                            inset(0f, 0f, size.width - widthPx, size.height - baseHeight) {
                                atlases.forEach { atlas ->
                                    atlas.rings.forEach { drawPath(it.path, land) }
                                }
                            }
                        }

                        val pinOffsets = unwrappedPins.map(::screenOffset)

                        // PARTIAL: subtle cluster envelope + outbound/return anchor arcs (NO stop-to-stop lines!).
                        if (orderMode == "PARTIAL" && pinOffsets.size >= 2) {
                            val avgX = pinOffsets.map { it.x }.average().toFloat()
                            val avgY = pinOffsets.map { it.y }.average().toFloat()
                            val center = Offset(avgX, avgY)
                            val radius = pinOffsets.maxOf {
                                val dx = it.x - avgX; val dy = it.y - avgY
                                sqrt(dx * dx + dy * dy)
                            } + 18.dp.toPx()
                            drawCircle(
                                color = StoryPalette.Warning.copy(alpha = 0.08f),
                                radius = radius,
                                center = center
                            )
                            drawCircle(
                                color = StoryPalette.Warning.copy(alpha = 0.45f),
                                radius = radius,
                                center = center,
                                style = Stroke(
                                    width = 1.4.dp.toPx(),
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
                                )
                            )
                            val outboundMode = legs.firstOrNull { it.direction == "OUTBOUND" }?.travelMode
                            val returnMode = legs.firstOrNull { it.direction == "RETURN" }?.travelMode
                            if (originCoord != null && outboundMode != null) {
                                val start = screenOffset(UnwrappedPoint(originCoord.latitude, originCoord.longitude))
                                val (_, modeTint) = TravelMode.fromStoryApi(outboundMode).accent()
                                drawArcLine(start, center, bend = -28.dp.toPx(), color = modeTint.copy(alpha = 0.9f), dashed = true)
                                drawCircle(modeTint, 4.dp.toPx(), start)
                            }
                            if (returnCoord != null && returnMode != null) {
                                val end = screenOffset(UnwrappedPoint(returnCoord.latitude, returnCoord.longitude))
                                val (_, modeTint) = TravelMode.fromStoryApi(returnMode).accent()
                                drawArcLine(center, end, bend = 28.dp.toPx(), color = modeTint.copy(alpha = 0.9f), dashed = true)
                                drawCircle(modeTint, 4.dp.toPx(), end)
                            }
                        }

                        // ORDERED ONLY: dashed schematic line connecting pins in explicit rank order.
                        if (orderMode == "ORDERED" && pinOffsets.size >= 2) {
                            val path = Path().apply {
                                moveTo(pinOffsets.first().x, pinOffsets.first().y)
                                for (i in 1 until pinOffsets.size) lineTo(pinOffsets[i].x, pinOffsets[i].y)
                            }
                            drawPath(
                                path = path,
                                color = pinAccent.copy(alpha = 0.78f),
                                style = Stroke(
                                    width = 2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
                                )
                            )
                        }

                        // Draw pins (independent glowing dots for UNORDERED/PARTIAL; numbered ONLY when ORDERED).
                        pinOffsets.forEachIndexed { idx, pt ->
                            val pin = pins[idx]
                            val radius = if (orderMode == "ORDERED" && pin.orderRank != null) 9.dp.toPx() else 6.dp.toPx()
                            drawCircle(pinAccent.copy(alpha = 0.25f), radius + 5.dp.toPx(), pt)
                            drawCircle(Color(0xFF0A1423), radius + 1.5.dp.toPx(), pt)
                            drawCircle(if (pin.isRepeat) StoryPalette.Warning else pinAccent, radius, pt)
                            if (orderMode == "ORDERED" && pin.orderRank != null) {
                                val rLayout = textMeasurer.measure("${pin.orderRank}", rankStyle)
                                drawText(rLayout, topLeft = Offset(pt.x - rLayout.size.width / 2f, pt.y - rLayout.size.height / 2f))
                            }
                        }

                        // Screen-space place labels (alternated above/below to minimize collisions).
                        if (pins.size <= 14) {
                            pinOffsets.forEachIndexed { idx, pt ->
                                val label = pins[idx].label
                                if (label.isBlank()) return@forEachIndexed
                                val layout = textMeasurer.measure(
                                    label,
                                    labelStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    constraints = Constraints(maxWidth = (size.width * 0.42f).toInt().coerceAtLeast(1))
                                )
                                val gap = 10.dp.toPx()
                                val lx = (pt.x - layout.size.width / 2f).coerceIn(6f, (size.width - layout.size.width - 6f).coerceAtLeast(6f))
                                val ly = (if (idx % 2 == 0) pt.y - gap - layout.size.height else pt.y + gap)
                                    .coerceIn(4f, (size.height - layout.size.height - 4f).coerceAtLeast(4f))
                                drawRoundRect(
                                    color = labelBg,
                                    topLeft = Offset(lx - 5.dp.toPx(), ly - 2.dp.toPx()),
                                    size = androidx.compose.ui.geometry.Size(layout.size.width + 10.dp.toPx(), layout.size.height + 4.dp.toPx()),
                                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(6.dp.toPx())
                                )
                                drawText(layout, topLeft = Offset(lx, ly))
                            }
                        }
                    }
                }

                // Compact chronology legend pill (bottom-left)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = Color(0xD90E1929),
                    border = BorderStroke(1.dp, StoryPalette.SubtleBorder.copy(alpha = 0.7f)),
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp)
                ) {
                    val strings = io.tripventory.compose.LocalUiStrings.current
                    Text(
                        text = when (orderMode) {
                            "UNORDERED" -> strings.text(UiTextStory.MAP_UNORDERED_LEGEND)
                            "PARTIAL" -> strings.text(UiTextStory.MAP_PARTIAL_LEGEND)
                            else -> strings.text(UiTextStory.MAP_ORDERED_LEGEND)
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (orderMode == "ORDERED") MaterialTheme.colorScheme.onSurfaceVariant else StoryPalette.Warning,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }

                // Zoom controls (48 dp targets)
                Column(
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StoryMapButton(Icons.Filled.Add, "Zoom in", "story-map-zoom-in") { zoomAt(centre, 1.5f) }
                    StoryMapButton(TripventoryIcons.Remove, "Zoom out", "story-map-zoom-out") { zoomAt(centre, 1f / 1.5f) }
                    StoryMapButton(TripventoryIcons.CenterFocusStrong, "Reset map", "story-map-zoom-reset") { userZoom = 1f; pan = Offset.Zero }
                }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawArcLine(
    start: Offset,
    end: Offset,
    bend: Float,
    color: Color,
    dashed: Boolean
) {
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

@Composable
private fun StoryMapButton(icon: ImageVector, contentDesc: String, tag: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = StoryPalette.Surface.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, StoryPalette.SubtleBorder),
        modifier = Modifier.size(48.dp).semantics { contentDescription = contentDesc }.testTag(tag)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(16.dp))
        }
    }
}
