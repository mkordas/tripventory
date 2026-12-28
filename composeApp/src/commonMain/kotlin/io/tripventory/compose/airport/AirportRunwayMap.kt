package io.tripventory.compose.airport

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.airport.RunwayCameraTransform
import io.tripventory.shared.airport.RunwayEndIdentity
import io.tripventory.shared.airport.RunwayOverlay
import io.tripventory.shared.airport.RunwayOverlayGeometry
import io.tripventory.shared.airport.RunwayScreenPoint
import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min

internal object UiTextRunway {
    const val TITLE = "airport.runway.title"
    const val PICK = "airport.runway.pick"
    const val LENGTH = "airport.runway.length"
    const val LENGTH_UNKNOWN = "airport.runway.length_unknown"
    const val SELECTED = "airport.runway.selected"
    const val SIMULATED = "airport.runway.simulated"
    const val RESET = "airport.runway.reset"
    const val MISSING = "airport.runway.missing"
    const val MAP_DESCRIPTION = "airport.runway.map_description"
}

/** One end the traveller can pick: travel runs from this end toward the opposite one. */
internal data class RunwayEndChoice(val runwayId: String, val identity: RunwayEndIdentity)

private val PROBE = RunwayCameraTransform { RunwayScreenPoint(it.lon, it.lat) }

/** Open land strips with a published coordinate pair; nothing is derived from the airport centroid. */
internal fun drawableRunways(runways: List<AirportRunwayDto>): List<AirportRunwayDto> =
    runways.filter { RunwayOverlay.project(it, RunwayEndIdentity.LE, PROBE) != null }

/** Open land strips that cannot be drawn because a position is missing. */
internal fun unmappedRunwayCount(runways: List<AirportRunwayDto>): Int =
    runways.count {
        RunwayOverlay.isDrawableLandRunway(it) && RunwayOverlay.project(it, RunwayEndIdentity.LE, PROBE) == null
    }

/** `07/25`, falling back to whichever designator the source publishes. */
internal fun runwayName(runway: AirportRunwayDto): String =
    listOfNotNull(runway.le.designator, runway.he.designator).filter { it.isNotBlank() }.joinToString("/")
        .ifBlank { runway.runwayId }

/** `airport-runway-end-<ident>`; the row ID disambiguates a designator published twice. */
internal fun runwayEndTag(runways: List<AirportRunwayDto>, runway: AirportRunwayDto, identity: RunwayEndIdentity): String {
    val designator = designatorOf(runway, identity).orEmpty()
    val repeated = runways.flatMap { listOf(it.le.designator, it.he.designator) }.count { it == designator } > 1
    return "airport-runway-end-" + if (repeated) "$designator-${runway.runwayId}" else designator
}

private fun designatorOf(runway: AirportRunwayDto, identity: RunwayEndIdentity): String? =
    (if (identity == RunwayEndIdentity.LE) runway.le else runway.he).designator?.takeIf { it.isNotBlank() }

/**
 * Local north-up metric projection that frames every supplied strip in one view. Longitudes are
 * taken relative to the first end, so an airport astride the antimeridian stays in one piece.
 */
internal class RunwayFrame private constructor(
    private val originLon: Double,
    private val longitudeScale: Double,
    private val centreX: Double,
    private val centreY: Double,
    val pixelsPerMeter: Double,
    private val width: Double,
    private val height: Double,
) : RunwayCameraTransform {
    override fun project(point: GeoPoint): RunwayScreenPoint {
        val x = Geodesic.normalizeLon(point.lon - originLon) * longitudeScale
        val y = point.lat * METERS_PER_DEGREE
        return RunwayScreenPoint(
            width / 2 + (x - centreX) * pixelsPerMeter,
            height / 2 - (y - centreY) * pixelsPerMeter,
        )
    }

    /** The longest round distance whose bar is at most [maxPixels] wide. */
    fun scaleMeters(maxPixels: Double): Int =
        SCALE_STEPS.lastOrNull { it * pixelsPerMeter <= maxPixels } ?: SCALE_STEPS.first()

    companion object {
        private const val METERS_PER_DEGREE = Geodesic.EARTH_RADIUS_M * PI / 180.0
        private val SCALE_STEPS = listOf(50, 100, 200, 500, 1000, 2000, 5000)

        fun fit(runways: List<AirportRunwayDto>, width: Double, height: Double, padding: Double): RunwayFrame? {
            val points = runways.flatMap { listOf(it.le, it.he) }.mapNotNull { end ->
                val lat = end.latitude ?: return@mapNotNull null
                val lon = end.longitude ?: return@mapNotNull null
                GeoPoint(lat, lon)
            }
            if (points.isEmpty() || width <= 2 * padding || height <= 2 * padding) return null
            val originLon = points.first().lon
            val scale = METERS_PER_DEGREE * cos(points.first().lat * PI / 180.0)
            val xs = points.map { Geodesic.normalizeLon(it.lon - originLon) * scale }
            val ys = points.map { it.lat * METERS_PER_DEGREE }
            val spanX = (xs.max() - xs.min()).coerceAtLeast(100.0)
            val spanY = (ys.max() - ys.min()).coerceAtLeast(100.0)
            return RunwayFrame(
                originLon, scale, (xs.max() + xs.min()) / 2, (ys.max() + ys.min()) / 2,
                min((width - 2 * padding) / spanX, (height - 2 * padding) / spanY), width, height,
            )
        }
    }
}

/**
 * TV-1217: offline runway diagram on the airport profile. A choice only highlights a direction for
 * this view; it is never stored and never presented as an assigned runway.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AirportRunwayMap(airportId: String, runways: List<AirportRunwayDto>) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val drawable = remember(runways) { drawableRunways(runways) }
    val missing = remember(runways) { unmappedRunwayCount(runways) }
    if (drawable.isEmpty() && missing == 0) return
    // A new airport or source edition drops the choice.
    var choice by remember(airportId, runways) { mutableStateOf<RunwayEndChoice?>(null) }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("airport-runways"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                strings.text(UiTextRunway.TITLE), Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
            )
            if (drawable.isNotEmpty()) {
                RunwayCanvas(drawable, choice) { choice = it }
                val selected = choice?.let { picked -> drawable.firstOrNull { it.runwayId == picked.runwayId } }
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) {
                    if (selected == null) {
                        Text(
                            strings.text(UiTextRunway.PICK), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        val from = choice!!.identity
                        val to = if (from == RunwayEndIdentity.LE) RunwayEndIdentity.HE else RunwayEndIdentity.LE
                        FlowRow(
                            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                                Text(
                                    strings.text(
                                        UiTextRunway.SELECTED,
                                        designatorOf(selected, from) ?: "?", designatorOf(selected, to) ?: "?",
                                    ),
                                    Modifier.testTag("airport-runway-direction"),
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    strings.text(UiTextRunway.SIMULATED), Modifier.testTag("airport-runway-simulated-note"),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                            TextButton(
                                onClick = { focus.clearFocus(force = true); choice = null },
                                modifier = Modifier.heightIn(min = 48.dp).testTag("airport-runway-reset"),
                            ) { Text(strings.text(UiTextRunway.RESET)) }
                        }
                    }
                }
                drawable.forEach { runway ->
                    FlowRow(
                        Modifier.widthIn(max = 420.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(runwayName(runway), style = MaterialTheme.typography.titleSmall)
                            Text(
                                runway.lengthMeters?.let { strings.text(UiTextRunway.LENGTH, strings.decimal(it, 0)) }
                                    ?: strings.text(UiTextRunway.LENGTH_UNKNOWN),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        RunwayEndIdentity.entries.forEach { identity ->
                            designatorOf(runway, identity)?.let { designator ->
                                val picked = RunwayEndChoice(runway.runwayId, identity)
                                FilterChip(
                                    selected = choice == picked,
                                    onClick = { choice = picked },
                                    label = { Text(designator) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                        .testTag(runwayEndTag(drawable, runway, identity)),
                                )
                            }
                        }
                    }
                }
            }
            if (missing > 0) {
                Text(
                    strings.text(UiTextRunway.MISSING, missing), Modifier.testTag("airport-runway-missing"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RunwayCanvas(
    runways: List<AirportRunwayDto>,
    choice: RunwayEndChoice?,
    onChoose: (RunwayEndChoice) -> Unit,
) {
    val strings = LocalUiStrings.current
    val measurer = rememberTextMeasurer(cacheSize = 24)
    val labelStyle = MaterialTheme.typography.labelMedium.copy(
        color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold,
    )
    val scaleStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val strip = MaterialTheme.colorScheme.outline
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val accent = MaterialTheme.colorScheme.primary
    val plate = MaterialTheme.colorScheme.surfaceContainerHigh
    val latestOnChoose by rememberUpdatedState(onChoose)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val height = (maxWidth * 0.62f).coerceIn(220.dp, 320.dp)
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.toDouble()
        val heightPx = with(density) { height.toPx() }.toDouble()
        // The margin keeps end labels and the scale bar inside the canvas.
        val padding = with(density) { 40.dp.toPx() }.toDouble()
        val frame = remember(runways, widthPx, heightPx, padding) {
            RunwayFrame.fit(runways, widthPx, heightPx, padding)
        } ?: return@BoxWithConstraints
        val shapes = remember(runways, frame, choice) {
            runways.mapNotNull { runway ->
                val identity = choice?.takeIf { it.runwayId == runway.runwayId }?.identity ?: RunwayEndIdentity.LE
                RunwayOverlay.project(runway, identity, frame)
            }
        }
        Canvas(
            Modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(12.dp)).background(plate)
                .testTag("airport-runway-map")
                .semantics {
                    contentDescription = strings.text(
                        UiTextRunway.MAP_DESCRIPTION, runways.joinToString(", ", transform = ::runwayName),
                    )
                }
                .pointerInput(shapes) {
                    detectTapGestures { tap ->
                        nearestRunwayEnd(shapes, tap.x.toDouble(), tap.y.toDouble(), 28.dp.toPx().toDouble())
                            ?.let(latestOnChoose)
                    }
                },
        ) {
            fun RunwayScreenPoint.offset() = Offset(x.toFloat(), y.toFloat())
            val ordered = shapes.sortedBy { it.runwayId == choice?.runwayId }
            ordered.forEach { shape ->
                val selected = shape.runwayId == choice?.runwayId
                val color = if (selected) accent else strip
                shape.outline?.let { corners ->
                    val path = Path()
                    corners.forEachIndexed { index, corner ->
                        val point = corner.offset()
                        if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
                    }
                    path.close()
                    drawPath(path, color)
                }
                // A minimum stroke keeps a narrow or unknown-width strip visible.
                drawLine(
                    color, shape.centreline.first().offset(), shape.centreline.last().offset(),
                    if (selected) 5.dp.toPx() else 3.dp.toPx(), StrokeCap.Butt,
                )
                shape.thresholdTicks.filter { it.from != it.to }.forEach { tick ->
                    drawLine(plate, tick.from.offset(), tick.to.offset(), 2.dp.toPx())
                }
                if (selected) {
                    val start = shape.centreline.first().offset()
                    val end = shape.centreline.last().offset()
                    val length = (end - start).getDistance()
                    if (length > 0f) {
                        val along = (end - start) / length
                        val across = Offset(-along.y, along.x)
                        listOf(0.35f, 0.65f).forEach { fraction ->
                            val tip = start + (end - start) * fraction + along * 7.dp.toPx()
                            val back = tip - along * 14.dp.toPx()
                            val arrow = Path().apply {
                                moveTo(tip.x, tip.y)
                                (back + across * 8.dp.toPx()).let { lineTo(it.x, it.y) }
                                (back - across * 8.dp.toPx()).let { lineTo(it.x, it.y) }
                                close()
                            }
                            drawPath(arrow, accent)
                        }
                    }
                    drawCircle(accent, 9.dp.toPx(), start, style = Stroke(2.dp.toPx()))
                }
            }
            // Scale bar first, so end labels keep clear of it.
            val meters = frame.scaleMeters(size.width * 0.3)
            val scaleText = measurer.measure(strings.text(UiTextRunway.LENGTH, strings.decimal(meters.toDouble(), 0)), scaleStyle)
            val barStart = Offset(12.dp.toPx(), size.height - 12.dp.toPx())
            val barEnd = barStart + Offset((meters * frame.pixelsPerMeter).toFloat(), 0f)
            drawLine(ink, barStart, barEnd, 2.dp.toPx())
            listOf(barStart, barEnd).forEach { drawLine(ink, it, it - Offset(0f, 5.dp.toPx()), 2.dp.toPx()) }
            val scaleAt = Offset(barStart.x, barStart.y - scaleText.size.height - 5.dp.toPx())
            drawText(scaleText, topLeft = scaleAt)
            // North is always up; say so on the drawing, not only to screen readers.
            val north = measurer.measure("N ↑", scaleStyle)
            val northAt = Offset(size.width - north.size.width - 12.dp.toPx(), 10.dp.toPx())
            drawText(north, topLeft = northAt)
            val used = mutableListOf(
                Rect(scaleAt, Size(maxOf(scaleText.size.width.toFloat(), barEnd.x - barStart.x), barStart.y - scaleAt.y)),
                Rect(northAt, Size(north.size.width.toFloat(), north.size.height.toFloat())),
            )
            ordered.asReversed().forEach { shape ->
                val points = shape.markers.associate { it.identity to it.position.offset() }
                shape.markers.forEach labels@{ marker ->
                    val name = marker.designator?.takeIf { it.isNotBlank() } ?: return@labels
                    val end = points.getValue(marker.identity)
                    val other = points.getValue(
                        if (marker.identity == RunwayEndIdentity.LE) RunwayEndIdentity.HE else RunwayEndIdentity.LE,
                    )
                    val outward = (end - other).let { it / it.getDistance().coerceAtLeast(1f) }
                    val label = measurer.measure(name, labelStyle)
                    val box = Size(label.size.width.toFloat(), label.size.height.toFloat())
                    // The chosen start carries a ring; its label sits clear of it.
                    val ringed = choice == RunwayEndChoice(shape.runwayId, marker.identity)
                    val gap = if (ringed) 24.dp.toPx() else 16.dp.toPx()
                    // Step further along the strip's own axis until the label is free.
                    val topLeft = (0..3).map { step ->
                        val centre = end + outward * (gap + step * box.height)
                        Offset(
                            (centre.x - box.width / 2).coerceIn(2f, (size.width - box.width - 2f).coerceAtLeast(2f)),
                            (centre.y - box.height / 2).coerceIn(2f, (size.height - box.height - 2f).coerceAtLeast(2f)),
                        )
                    }.let { candidates ->
                        candidates.firstOrNull { candidate -> used.none { it.overlaps(Rect(candidate, box)) } }
                            ?: candidates.first()
                    }
                    used += Rect(topLeft, box)
                    drawText(label, topLeft = topLeft)
                }
            }
        }
    }
}

/** The end nearest a tap, so crossing strips stay individually selectable at their ends. */
internal fun nearestRunwayEnd(
    shapes: List<RunwayOverlayGeometry>,
    x: Double,
    y: Double,
    radius: Double,
): RunwayEndChoice? = shapes.flatMap { shape ->
    shape.markers.filter { !it.designator.isNullOrBlank() }.map { marker ->
        RunwayEndChoice(shape.runwayId, marker.identity) to hypot(marker.position.x - x, marker.position.y - y)
    }
}.filter { it.second <= radius }.minByOrNull { it.second }?.first
