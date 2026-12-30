package io.tripventory.compose.explore

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OneShotLocationRequest
import io.tripventory.compose.OneShotLocationResult
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

internal object UiTextSightMap {
    const val LOCATE = "explore.sight_locate"
    const val LOCATING = "explore.sight_locating"
    const val LOCATE_FAILED = "explore.sight_locate_failed"
    const val CHOOSE_POINT = "explore.sight_choose_point"
    const val POINT_HINT = "explore.sight_point_hint"
    const val POINT = "explore.sight_point"
    const val POINT_DISTANCE = "explore.sight_point_distance"
    const val PREVIOUS = "explore.sight_point_previous"
    const val NEXT = "explore.sight_point_next"
}

private const val LOCATION_TIMEOUT_MS = 12_000L

/** The separately reachable positions of a place: its components when it is serial, otherwise its points. */
internal fun sightNavigationPoints(geometry: EntityGeometryDto): List<GeoPoint> =
    geometry.components.ifEmpty { geometry.points }
        .map { GeoPoint(it.latitude, it.longitude) }.filter { it.isValid }.distinct()

/**
 * Which point the person will be sent to. The position is one explicit reading that lives only while the
 * viewer is open. Once it is known the points are ordered nearest first and the nearest is selected.
 */
internal class SightNavigationState(points: List<GeoPoint>) {
    private val catalogueOrder = points.toList()
    private var selectedDuringLocate = false
    var points by mutableStateOf(catalogueOrder)
        private set
    var origin by mutableStateOf<GeoPoint?>(null)
        private set
    var selected by mutableIntStateOf(if (points.size == 1) 0 else -1)
        private set
    var locating by mutableStateOf(false)
        private set
    var locateFailed by mutableStateOf(false)
        private set

    val selectedPoint: GeoPoint? get() = points.getOrNull(selected)

    fun beginLocate() {
        if (locating) return
        locating = true
        locateFailed = false
        selectedDuringLocate = false
        // A new reading must not present the old position as the current one.
        val choice = selectedPoint
        origin = null
        points = catalogueOrder
        selected = choice?.let(points::indexOf) ?: -1
    }

    fun located(position: GeoPoint?) {
        val choice = selectedPoint
        val current = position?.takeIf { it.isValid }
        val keepChoice = selectedDuringLocate || current == null
        locating = false
        locateFailed = current == null
        origin = current
        points = if (current == null) catalogueOrder
            else catalogueOrder.sortedBy { Geodesic.distanceMeters(current, it) }
        selected = if (keepChoice) choice?.let(points::indexOf) ?: -1 else if (points.isEmpty()) -1 else 0
        selectedDuringLocate = false
    }

    fun step(delta: Int) {
        if (points.isEmpty()) return
        selected = if (selected < 0) (if (delta > 0) 0 else points.lastIndex)
            else (selected + delta).mod(points.size)
        if (locating) selectedDuringLocate = true
    }

    /** Selects the point closest to [tap] within a finger's reach. */
    fun selectNear(camera: MapCameraState, tap: Offset): Boolean {
        val reach = 24f * camera.density
        val index = points.indices.minByOrNull { (camera.project(points[it]) - tap).getDistanceSquared() } ?: return false
        if ((camera.project(points[index]) - tap).getDistance() > reach) return false
        selected = index
        if (locating) selectedDuringLocate = true
        return true
    }
}

@Composable
internal fun SightLocationEffect(
    state: SightNavigationState,
    locate: OneShotLocationRequest,
    camera: MapCameraState,
    maxZoom: Double,
) {
    LaunchedEffect(state, state.locating) {
        if (!state.locating) return@LaunchedEffect
        val pending = CompletableDeferred<OneShotLocationResult>()
        val cancel = locate { pending.complete(it) }
        val sample = try {
            withTimeoutOrNull(LOCATION_TIMEOUT_MS) { pending.await() }?.sample
        } finally {
            cancel()
        }
        val position = sample?.let { GeoPoint(it.latitude, it.longitude) }?.takeIf { it.isValid }
        state.located(position)
        // Show the person and their selected point together. Default to the nearest
        // unless the traveller explicitly chose a different point while waiting.
        val chosen = state.selectedPoint
        if (position != null && chosen != null) {
            camera.fit(GeoBounds.fromPoints(listOf(position, chosen)), padding = 48.dp)
            if (camera.zoom > maxZoom) camera.moveTo(camera.center, maxZoom)
        }
    }
}

@Composable
internal fun SightNavigationMarks(camera: MapCameraState, state: SightNavigationState, modifier: Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val selectedColor = MaterialTheme.colorScheme.tertiary
    Canvas(modifier) {
        state.selectedPoint?.let {
            val at = camera.project(it)
            drawCircle(Color.White, 12.dp.toPx(), at)
            drawCircle(selectedColor, 9.dp.toPx(), at)
        }
        state.origin?.let {
            val at = camera.project(it)
            drawCircle(accent.copy(alpha = 0.25f), 18.dp.toPx(), at)
            drawCircle(Color.White, 9.dp.toPx(), at)
            drawCircle(Color(0xFF1E88E5), 6.dp.toPx(), at)
            drawCircle(Color.White, 18.dp.toPx(), at, style = Stroke(1.dp.toPx()))
        }
    }
}

@Composable
internal fun SightNavigationPanel(
    name: String,
    state: SightNavigationState,
    camera: MapCameraState,
    openMap: (Double, Double, String) -> Boolean,
    canCopy: Boolean,
) {
    val strings = LocalUiStrings.current
    val point = state.selectedPoint
    val many = state.points.size > 1
    fun step(delta: Int) {
        state.step(delta)
        state.selectedPoint?.let { camera.moveTo(it, camera.zoom) }
    }
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("sight-point-panel"),
        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (many) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    StepButton("‹", strings.text(UiTextSightMap.PREVIOUS), "sight-point-previous") { step(-1) }
                    Column(
                        Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            if (point == null) strings.text(UiTextSightMap.POINT_HINT)
                            else strings.text(UiTextSightMap.POINT, state.selected + 1, state.points.size),
                            style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("sight-point-title"),
                        )
                        Distance(state.origin, point)
                    }
                    StepButton("›", strings.text(UiTextSightMap.NEXT), "sight-point-next") { step(1) }
                }
            } else {
                Distance(state.origin, point)
            }
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                if (point != null) {
                    Button(
                        onClick = {
                            state.selectedPoint?.let { current ->
                                val label = if (state.points.size > 1) "$name (${state.selected + 1}/${state.points.size})" else name
                                openMap(current.lat, current.lon, label)
                            }
                        },
                        modifier = Modifier.testTag("sight-point-open"),
                    ) { Text(strings.text(UiTextEntity.OPEN_IN_MAPS)) }
                }
                TextButton(
                    onClick = state::beginLocate,
                    enabled = !state.locating,
                    modifier = Modifier.testTag("sight-locate"),
                ) { Text(strings.text(if (state.locating) UiTextSightMap.LOCATING else UiTextSightMap.LOCATE)) }
                if (point != null && canCopy) PlaceCoordinateCopy("sight-point", point.lat, point.lon)
            }
            if (state.locateFailed) {
                Text(
                    strings.text(UiTextSightMap.LOCATE_FAILED), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("sight-locate-failed"),
                )
            }
        }
    }
}

@Composable
private fun Distance(origin: GeoPoint?, point: GeoPoint?) {
    if (origin == null || point == null) return
    val meters = Geodesic.distanceMeters(origin, point)
    val km = if (meters < 10_000) "${(meters / 100).roundToInt() / 10.0}" else "${(meters / 1000).roundToInt()}"
    Text(
        LocalUiStrings.current.text(UiTextSightMap.POINT_DISTANCE, km),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag("sight-point-distance"),
    )
}

@Composable
private fun StepButton(symbol: String, label: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).semantics { contentDescription = label }.testTag(tag)) {
        Text(symbol, style = MaterialTheme.typography.headlineSmall)
    }
}
