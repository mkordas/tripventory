package io.tripventory.compose.airport

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.explore.LocalWindow
import io.tripventory.compose.explore.map.AtlasTerritoryOptions
import io.tripventory.compose.explore.map.EarthLayerSession
import io.tripventory.compose.explore.map.ExploreLayer
import io.tripventory.compose.explore.map.LocalSyntheticEarthFixture
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.rememberEarthLayerSession
import io.tripventory.shared.airport.RunwayCameraTransform
import io.tripventory.shared.airport.RunwayEndIdentity
import io.tripventory.shared.airport.RunwayOverlay
import io.tripventory.shared.airport.RunwayOverlayGeometry
import io.tripventory.shared.airport.RunwayReplayOverlay
import io.tripventory.shared.airport.RunwayScreenPoint
import io.tripventory.shared.api.AirportRunwayDto
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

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
    const val MISALIGNED = "airport.runway.misaligned"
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
 * TV-1217 / TV-1233: runway and replay diagram on the airport profile. Reuses the shared Earth
 * basemap, units, labels, and source credit without refitting on layer switch. A choice only
 * highlights a direction for this view; it is never stored and never presented as an assigned runway.
 */
@Composable
internal fun AirportRunwayMap(
    airportId: String,
    runways: List<AirportRunwayDto>,
    replayOverlay: RunwayReplayOverlay? = null,
    controlPoints: List<RunwayControlPoint> = emptyList(),
) {
    val strings = LocalUiStrings.current
    val drawable = remember(runways) { drawableRunways(runways) }
    val missing = remember(runways) { unmappedRunwayCount(runways) }
    if (drawable.isEmpty() && missing == 0) return
    // A new airport or source edition drops the choice.
    var choice by remember(airportId, runways) { mutableStateOf<RunwayEndChoice?>(null) }
    val territories = remember { AtlasTerritoryOptions() }
    val earth = rememberEarthLayerSession(
        active = true,
        windowMode = LocalWindow.current,
        territoryOptions = territories,
        defaultLayer = ExploreLayer.ATLAS,
    )
    val fixture = LocalSyntheticEarthFixture.current
    val initialCenter = remember(drawable) {
        drawable.firstNotNullOfOrNull { runway ->
            val lat = runway.le.latitude ?: return@firstNotNullOfOrNull null
            val lon = runway.le.longitude ?: return@firstNotNullOfOrNull null
            GeoPoint(lat, lon)
        } ?: GeoPoint(0.0, 0.0)
    }
    val camera = remember(airportId, drawable) {
        MapCameraState(center = initialCenter, zoom = 14.0, preventRepeatedWorld = true)
    }
    var fitSnapshot by remember(camera) { mutableStateOf<Pair<GeoPoint, Double>?>(null) }
    val alignment = remember(earth.imageryOn, earth.descriptors, drawable, controlPoints, fixture) {
        if (!earth.imageryOn) {
            RunwayAlignmentReport.aligned(documentedSourceUncertaintyMeters(emptyList()))
        } else {
            val limit = documentedSourceUncertaintyMeters(earth.descriptors)
            val effectiveControls = controlPoints.ifEmpty {
                fixture?.takeIf { it.registrationOffsetMeters > 0.0 }
                    ?.let { syntheticOffsetControlPoints(drawable, it.registrationOffsetMeters) }
                    .orEmpty()
            }
            evaluateRunwayAlignment(drawable, effectiveControls, limit)
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("airport-runways"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    strings.text(UiTextRunway.TITLE),
                    Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                if (drawable.isNotEmpty()) {
                    RunwayZoomButton(Icons.Filled.Add, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_IN), "airport-runway-zoom-in") {
                        camera.moveTo(camera.center, (camera.zoom + 1.5).coerceAtMost(MapCameraState.MAX_ZOOM))
                    }
                    RunwayZoomButton(TripventoryIcons.Remove, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_OUT), "airport-runway-zoom-out") {
                        camera.moveTo(camera.center, (camera.zoom - 1.5).coerceAtLeast(camera.minimumZoom))
                    }
                    RunwayZoomButton(TripventoryIcons.CenterFocusStrong, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_RESET), "airport-runway-zoom-reset") {
                        fitSnapshot?.let { (c, z) -> camera.moveTo(c, z) }
                    }
                }
            }
            val missingNote: @Composable () -> Unit = {
                if (missing > 0) {
                    Text(
                        strings.text(UiTextRunway.MISSING, missing), Modifier.testTag("airport-runway-missing"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (drawable.isEmpty()) {
                missingNote()
                return@Column
            }
            val mapColumn: @Composable () -> Unit = {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RunwayCanvas(
                        runways = drawable,
                        camera = camera,
                        earth = earth,
                        replayOverlay = replayOverlay,
                        suppressOverlay = alignment.suppressOverlay,
                        choice = choice,
                        onFitted = { fitSnapshot = it },
                        onChoose = { choice = it },
                    )
                    if (alignment.suppressOverlay) {
                        Surface(
                            modifier = Modifier.fillMaxWidth().testTag("airport-runway-misaligned")
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.errorContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        ) {
                            Text(
                                strings.text(
                                    UiTextRunway.MISALIGNED,
                                    strings.decimal(alignment.maxResidualMeters, 0),
                                    strings.decimal(alignment.uncertaintyLimitMeters, 0),
                                ),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                    if (earth.imagerySelectable) {
                        Column(Modifier.fillMaxWidth().testTag("airport-runway-layer")) {
                            with(earth) { Controls(camera.zoom) }
                        }
                    }
                }
            }
            val controls: @Composable () -> Unit = {
                RunwayDirection(drawable, choice) { choice = null }
                val longest = drawable.mapNotNull { it.lengthMeters }.maxOfOrNull { it.toDouble() }
                drawable.forEach { runway ->
                    RunwayRow(drawable, runway, longest, choice) { choice = it }
                }
                missingNote()
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth >= 720.dp && LocalDensity.current.fontScale <= 1.25f) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Box(Modifier.weight(1.4f)) { mapColumn() }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { controls() }
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        mapColumn()
                        controls()
                    }
                }
            }
        }
    }
}

@Composable
private fun RunwayZoomButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(48.dp).semantics { contentDescription = label }.testTag(tag),
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
    }
}

private fun RunwayEndIdentity.opposite() =
    if (this == RunwayEndIdentity.LE) RunwayEndIdentity.HE else RunwayEndIdentity.LE

/** Compass bearing of travel from the chosen end, used to point the aircraft glyph. */
private fun travelBearing(runway: AirportRunwayDto, from: RunwayEndIdentity): Float {
    val start = if (from == RunwayEndIdentity.LE) runway.le else runway.he
    val end = if (from == RunwayEndIdentity.LE) runway.he else runway.le
    val lat = start.latitude ?: return 0f
    val east = Geodesic.normalizeLon((end.longitude ?: return 0f) - (start.longitude ?: return 0f)) * cos(lat * PI / 180.0)
    val north = (end.latitude ?: return 0f) - lat
    return (atan2(east, north) * 180.0 / PI).toFloat()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunwayDirection(drawable: List<AirportRunwayDto>, choice: RunwayEndChoice?, onReset: () -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val selected = choice?.let { picked -> drawable.firstOrNull { it.runwayId == picked.runwayId } }
    val colors = MaterialTheme.colorScheme
    // A fixed minimum keeps the runway rows from jumping when a direction is chosen.
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (selected == null) colors.surfaceContainerLow else colors.primaryContainer,
    ) {
        Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
            if (selected == null || choice == null) {
                Text(
                    strings.text(UiTextRunway.PICK), style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            } else {
                val from = choice.identity
                FlowRow(
                    Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(colors.primary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            TripventoryIcons.Flight, null,
                            Modifier.size(24.dp).rotate(travelBearing(selected, from)), tint = colors.onPrimary,
                        )
                    }
                    Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                        Text(
                            strings.text(
                                UiTextRunway.SELECTED,
                                designatorOf(selected, from) ?: "?",
                                designatorOf(selected, from.opposite()) ?: "?",
                            ),
                            Modifier.testTag("airport-runway-direction"),
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.onPrimaryContainer,
                        )
                        Text(
                            strings.text(UiTextRunway.SIMULATED), Modifier.testTag("airport-runway-simulated-note"),
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.tertiary,
                        )
                    }
                    TextButton(
                        onClick = { focus.clearFocus(force = true); onReset() },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("airport-runway-reset"),
                        colors = ButtonDefaults.textButtonColors(contentColor = colors.onPrimaryContainer),
                    ) { Text(strings.text(UiTextRunway.RESET)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RunwayRow(
    drawable: List<AirportRunwayDto>,
    runway: AirportRunwayDto,
    longest: Double?,
    choice: RunwayEndChoice?,
    onChoose: (RunwayEndChoice) -> Unit,
) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val active = choice?.runwayId == runway.runwayId
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, if (active) colors.primary else colors.outlineVariant),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(runwayName(runway), style = MaterialTheme.typography.titleMedium)
                    Text(
                        runway.lengthMeters?.let { strings.text(UiTextRunway.LENGTH, strings.decimal(it, 0)) }
                            ?: strings.text(UiTextRunway.LENGTH_UNKNOWN),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                RunwayEndIdentity.entries.forEach { identity ->
                    designatorOf(runway, identity)?.let { designator ->
                        val picked = RunwayEndChoice(runway.runwayId, identity)
                        FilterChip(
                            selected = choice == picked,
                            onClick = { onChoose(picked) },
                            label = {
                                Text(
                                    designator, Modifier.widthIn(min = 28.dp), textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                            },
                            shape = CircleShape,
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = colors.primary, selectedLabelColor = colors.onPrimary,
                            ),
                            modifier = Modifier.heightIn(min = 48.dp).testTag(runwayEndTag(drawable, runway, identity)),
                        )
                    }
                }
            }
            // Relative length, so the strips compare at a glance.
            val length = runway.lengthMeters?.toDouble()
            if (length != null && longest != null && longest > 0.0) {
                Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(colors.outlineVariant)) {
                    Box(
                        Modifier.fillMaxWidth((length / longest).toFloat().coerceIn(0.05f, 1f)).height(4.dp)
                            .clip(CircleShape).background(if (active) colors.primary else colors.outline),
                    )
                }
            }
        }
    }
}

@Composable
private fun RunwayCanvas(
    runways: List<AirportRunwayDto>,
    camera: MapCameraState,
    earth: EarthLayerSession,
    replayOverlay: RunwayReplayOverlay?,
    suppressOverlay: Boolean,
    choice: RunwayEndChoice?,
    onFitted: (Pair<GeoPoint, Double>) -> Unit,
    onChoose: (RunwayEndChoice) -> Unit,
) {
    val strings = LocalUiStrings.current
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer(cacheSize = 24)
    val labelStyle = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold)
    val smallStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val latestOnChoose by rememberUpdatedState(onChoose)
    val latestOnFitted by rememberUpdatedState(onFitted)
    val hasBasemap = earth.basemapSlot != null
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val height = (maxWidth * 0.78f).coerceIn(240.dp, 380.dp)
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }.toDouble()
        val heightPx = with(density) { height.toPx() }.toDouble()
        // The margin keeps end labels, the north mark and the scale bar inside the canvas.
        val padding = with(density) { 52.dp.toPx() }.toDouble()
        var framed by remember(camera) { mutableStateOf(false) }
        // Fit once per airport/runway set; layer switches never refit the camera.
        LaunchedEffect(camera, widthPx, heightPx, density.density) {
            val w = widthPx.roundToInt()
            val h = heightPx.roundToInt()
            if (w > 0 && h > 0) {
                camera.updateViewport(IntSize(w, h), density.density)
                if (!framed) {
                    fitRunwayCamera(runways, w, h, density.density, padding)?.let { fitted ->
                        camera.moveTo(fitted.first, fitted.second)
                        latestOnFitted(fitted)
                    }
                    framed = true
                }
            }
        }
        val transform = remember(camera) { CameraRunwayTransform(camera) }
        val shapes = remember(runways, camera.center, camera.zoom, camera.viewportSize, choice) {
            if (camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) emptyList()
            else runways.mapNotNull { runway ->
                val identity = choice?.takeIf { it.runwayId == runway.runwayId }?.identity ?: RunwayEndIdentity.LE
                RunwayOverlay.project(runway, identity, transform)
            }
        }
        val projectedReplay = remember(replayOverlay, camera.center, camera.zoom, camera.viewportSize) {
            if (replayOverlay == null || camera.viewportSize.width <= 0 || camera.viewportSize.height <= 0) null
            else projectReplayOverlay(replayOverlay, transform)
        }
        // The label may move away from its physical end to clear another label.
        // Keep the exact painted boxes for pointer input, in draw order.
        val labels = remember(shapes, suppressOverlay) { mutableListOf<Pair<Rect, RunwayEndChoice>>() }
        val frameShape = MaterialTheme.shapes.medium
        Box(
            Modifier.fillMaxWidth().height(height).clip(frameShape)
                .background(Brush.radialGradient(listOf(colors.surfaceContainerHighest, colors.surfaceContainerLowest)))
                .border(1.dp, colors.outlineVariant, frameShape),
        ) {
            earth.basemapSlot?.invoke(camera, Modifier.matchParentSize())
            Canvas(
                Modifier.matchParentSize()
                    .testTag("airport-runway-map")
                    .semantics {
                        contentDescription = strings.text(
                            UiTextRunway.MAP_DESCRIPTION, runways.joinToString(", ", transform = ::runwayName),
                        )
                    }
                    .pointerInput(shapes, suppressOverlay) {
                        detectTapGestures { tap ->
                            if (!suppressOverlay) {
                                nearestRunwayEnd(shapes, tap.x.toDouble(), tap.y.toDouble(), 32.dp.toPx().toDouble(), labels)
                                    ?.let(latestOnChoose)
                            }
                        }
                    },
            ) {
                fun RunwayScreenPoint.offset() = Offset(x.toFloat(), y.toFloat())
                if (!hasBasemap) {
                    drawDotGrid(colors.outline.copy(alpha = 0.22f))
                }
                val casing = colors.surfaceContainerLowest.copy(alpha = 0.88f)
                val ordered = shapes.sortedBy { it.runwayId == choice?.runwayId }
                if (!suppressOverlay) {
                    projectedReplay?.let { replay ->
                        drawReplayOverlay(
                            replay = replay,
                            strokeColor = colors.secondary,
                            casingColor = casing,
                        )
                    }
                    ordered.forEach { shape ->
                        val selected = shape.runwayId == choice?.runwayId
                        drawStrip(
                            shape.centreline.first().offset(), shape.centreline.last().offset(), selected,
                            edge = if (selected) colors.primary else if (hasBasemap) colors.onSurface else colors.outline,
                            surface = if (selected) colors.primary else if (hasBasemap) colors.surfaceContainerHigh else colors.outlineVariant,
                            paint = if (selected) colors.onPrimary else if (hasBasemap) colors.onSurface else colors.onSurfaceVariant,
                            casing = if (hasBasemap) casing else null,
                        )
                        // A displaced threshold gets its own bar, distinct from the physical end of the strip.
                        val start = shape.centreline.first().offset()
                        val end = shape.centreline.last().offset()
                        val across = (end - start).let { Offset(-it.y, it.x) / it.getDistance().coerceAtLeast(1f) }
                        shape.thresholdTicks.forEach { tick ->
                            val at = transform.project(tick.geographic).offset()
                            if ((at - start).getDistance() > 1f && (at - end).getDistance() > 1f) {
                                if (hasBasemap) {
                                    drawLine(
                                        casing, at - across * 9.5.dp.toPx(), at + across * 9.5.dp.toPx(), 5.dp.toPx(),
                                    )
                                }
                                drawLine(
                                    colors.tertiary, at - across * 8.dp.toPx(), at + across * 8.dp.toPx(), 2.5.dp.toPx(),
                                )
                            }
                        }
                    }
                }
                // Scale bar and north mark first, so end labels keep clear of them.
                val meters = transform.scaleMeters(size.width * 0.3)
                val scaleLabelStyle = if (hasBasemap) smallStyle.copy(color = colors.onSurface) else smallStyle
                val scaleText = measurer.measure(
                    strings.text(UiTextRunway.LENGTH, strings.decimal(meters.toDouble(), 0)),
                    scaleLabelStyle,
                )
                val barWidth = (meters * transform.pixelsPerMeter()).toFloat().coerceAtLeast(24.dp.toPx())
                val bar = Offset(14.dp.toPx(), size.height - 18.dp.toPx())
                val barHeight = 4.dp.toPx()
                val scaleAt = Offset(bar.x, bar.y - scaleText.size.height - 4.dp.toPx())
                val scaleRect = Rect(
                    scaleAt,
                    Size(maxOf(scaleText.size.width.toFloat(), barWidth), bar.y + barHeight - scaleAt.y),
                )
                if (hasBasemap) {
                    val padX = 6.dp.toPx()
                    val padY = 4.dp.toPx()
                    val pillTopLeft = Offset((scaleRect.left - padX).coerceAtLeast(2f), (scaleRect.top - padY).coerceAtLeast(2f))
                    val pillSize = Size(scaleRect.width + padX * 2, scaleRect.height + padY * 2)
                    val pillCorner = CornerRadius(6.dp.toPx())
                    drawRoundRect(colors.surfaceContainerLowest.copy(alpha = 0.84f), pillTopLeft, pillSize, pillCorner)
                    drawRoundRect(colors.outlineVariant, pillTopLeft, pillSize, pillCorner, style = Stroke(1.dp.toPx()))
                }
                repeat(4) { index ->
                    drawRect(
                        if (index % 2 == 0) {
                            if (hasBasemap) colors.onSurface else colors.onSurfaceVariant
                        } else {
                            colors.outlineVariant
                        },
                        bar + Offset(barWidth / 4 * index, 0f), Size(barWidth / 4, barHeight),
                    )
                }
                drawText(scaleText, topLeft = scaleAt)
                // North is always up; say so on the drawing, not only to screen readers.
                val north = measurer.measure("N", scaleLabelStyle)
                val compass = Offset(size.width - 24.dp.toPx(), 28.dp.toPx())
                drawCircle(colors.surfaceContainerLowest.copy(alpha = if (hasBasemap) 0.88f else 0.7f), 16.dp.toPx(), compass)
                drawCircle(colors.outlineVariant, 16.dp.toPx(), compass, style = Stroke(1.dp.toPx()))
                drawPath(
                    Path().apply {
                        moveTo(compass.x, compass.y - 12.dp.toPx())
                        lineTo(compass.x + 4.dp.toPx(), compass.y - 4.dp.toPx())
                        lineTo(compass.x - 4.dp.toPx(), compass.y - 4.dp.toPx())
                        close()
                    },
                    colors.tertiary,
                )
                drawText(north, topLeft = compass - Offset(north.size.width / 2f, north.size.height / 2f - 4.dp.toPx()))
                labels.clear()
                if (!suppressOverlay) {
                    val used = mutableListOf(scaleRect, Rect(compass, 16.dp.toPx()))
                    ordered.asReversed().forEach { shape ->
                        val points = shape.markers.associate { it.identity to it.position.offset() }
                        shape.markers.forEach labels@{ marker ->
                            val name = marker.designator?.takeIf { it.isNotBlank() } ?: return@labels
                            val end = points.getValue(marker.identity)
                            val other = points.getValue(marker.identity.opposite())
                            val outward = (end - other).let { it / it.getDistance().coerceAtLeast(1f) }
                            val onRunway = choice?.runwayId == shape.runwayId
                            val starts = onRunway && choice?.identity == marker.identity
                            val label = measurer.measure(
                                name, labelStyle.copy(color = if (starts) colors.onPrimary else colors.onSurface),
                            )
                            val box = Size(
                                maxOf(label.size.width + 16.dp.toPx(), 36.dp.toPx()), label.size.height + 6.dp.toPx(),
                            )
                            // Step further along the strip's own axis until the pill is free.
                            val candidates = (0..3).map { step ->
                                val centre = end + outward * (24.dp.toPx() + step * box.height)
                                Offset(
                                    (centre.x - box.width / 2).coerceIn(2f, (size.width - box.width - 2f).coerceAtLeast(2f)),
                                    (centre.y - box.height / 2).coerceIn(2f, (size.height - box.height - 2f).coerceAtLeast(2f)),
                                )
                            }
                            val topLeft = candidates.firstOrNull { candidate -> used.none { it.overlaps(Rect(candidate, box)) } }
                                ?: candidates.first()
                            val bounds = Rect(topLeft, box)
                            used += bounds
                            labels += bounds to RunwayEndChoice(shape.runwayId, marker.identity)
                            val corner = CornerRadius(box.height / 2)
                            drawRoundRect(
                                if (starts) colors.primary else colors.surfaceContainerLowest.copy(alpha = if (hasBasemap) 0.94f else 0.88f),
                                topLeft, box, corner,
                            )
                            drawRoundRect(
                                if (onRunway) colors.primary else colors.outlineVariant, topLeft, box, corner,
                                style = Stroke(if (onRunway) 1.5.dp.toPx() else 1.dp.toPx()),
                            )
                            drawText(
                                label,
                                topLeft = topLeft + Offset(
                                    (box.width - label.size.width) / 2, (box.height - label.size.height) / 2,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** A faint survey grid gives the diagram depth without imagery. */
private fun DrawScope.drawDotGrid(color: Color) {
    val step = 24.dp.toPx()
    var y = step / 2
    while (y < size.height) {
        var x = step / 2
        while (x < size.width) {
            drawCircle(color, 1.dp.toPx(), Offset(x, y))
            x += step
        }
        y += step
    }
}

/** Draws observed track segments independently so timestamp/coordinate gaps are never bridged. */
private fun DrawScope.drawReplayOverlay(
    replay: ProjectedReplayOverlay,
    strokeColor: Color,
    casingColor: Color,
) {
    val dash = if (replay.isStale) PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx())) else null
    replay.segments.forEach { points ->
        val path = Path()
        points.forEachIndexed { index, pt ->
            val x = pt.x.toFloat()
            val y = pt.y.toFloat()
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(
            path,
            casingColor,
            style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawPath(
            path,
            if (replay.isStale) strokeColor.copy(alpha = 0.78f) else strokeColor,
            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash),
        )
    }
    replay.isolatedPoints.forEach { pt ->
        val center = Offset(pt.x.toFloat(), pt.y.toFloat())
        drawCircle(casingColor, 5.dp.toPx(), center)
        drawCircle(strokeColor, 3.dp.toPx(), center)
    }
}

/** A schematic strip: optional dark casing over imagery, lit edge, surface, threshold bars and centreline/chevrons. */
private fun DrawScope.drawStrip(
    start: Offset,
    end: Offset,
    selected: Boolean,
    edge: Color,
    surface: Color,
    paint: Color,
    casing: Color? = null,
) {
    val length = (end - start).getDistance()
    if (length <= 0f) return
    val along = (end - start) / length
    val across = Offset(-along.y, along.x)
    if (selected) {
        drawLine(edge.copy(alpha = 0.12f), start, end, 38.dp.toPx(), StrokeCap.Round)
        drawLine(edge.copy(alpha = 0.22f), start, end, 26.dp.toPx(), StrokeCap.Round)
    }
    if (casing != null) {
        drawLine(casing, start - along * 2.dp.toPx(), end + along * 2.dp.toPx(), 20.dp.toPx(), StrokeCap.Butt)
    }
    drawLine(edge, start, end, 16.dp.toPx(), StrokeCap.Butt)
    drawLine(surface, start + along * 1.dp.toPx(), end - along * 1.dp.toPx(), 13.dp.toPx(), StrokeCap.Butt)
    listOf(start to along, end to -along).forEach { (threshold, inward) ->
        listOf(-4.2f, -1.4f, 1.4f, 4.2f).forEach { offset ->
            val from = threshold + across * offset.dp.toPx() + inward * 4.dp.toPx()
            drawLine(paint, from, from + inward * 9.dp.toPx(), 1.4.dp.toPx())
        }
    }
    val inset = 20.dp.toPx()
    if (length <= 2 * inset) return
    if (!selected) {
        drawLine(
            paint.copy(alpha = 0.7f), start + along * inset, end - along * inset, 1.2.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 6.dp.toPx())),
        )
        return
    }
    var distance = inset + 6.dp.toPx()
    while (distance < length - inset) {
        val tip = start + along * distance
        val back = tip - along * 6.dp.toPx()
        drawLine(paint, back + across * 3.5.dp.toPx(), tip, 2.dp.toPx(), StrokeCap.Round)
        drawLine(paint, back - across * 3.5.dp.toPx(), tip, 2.dp.toPx(), StrokeCap.Round)
        distance += 18.dp.toPx()
    }
}

/** The end nearest a tap, so crossing strips stay individually selectable at their ends. */
internal fun nearestRunwayEnd(
    shapes: List<RunwayOverlayGeometry>,
    x: Double,
    y: Double,
    radius: Double,
    labels: List<Pair<Rect, RunwayEndChoice>> = emptyList(),
): RunwayEndChoice? = labels.lastOrNull { (bounds, _) ->
    bounds.contains(Offset(x.toFloat(), y.toFloat()))
}?.second ?: shapes.flatMap { shape ->
    shape.markers.filter { !it.designator.isNullOrBlank() }.map { marker ->
        RunwayEndChoice(shape.runwayId, marker.identity) to hypot(marker.position.x - x, marker.position.y - y)
    }
}.filter { it.second <= radius }.minByOrNull { it.second }?.first
