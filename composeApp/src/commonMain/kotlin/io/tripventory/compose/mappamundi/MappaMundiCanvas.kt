package io.tripventory.compose.mappamundi

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.*
import io.tripventory.compose.common.rememberReducedMotion
import io.tripventory.shared.domain.TravelContinent
import kotlin.math.roundToInt
import kotlin.time.TimeSource

@Composable
internal fun continentColors(): Map<String, Color> {
    val theme = MaterialTheme.colorScheme
    return mapOf(
        TravelContinent.AF.name to theme.tertiary,
        TravelContinent.AS.name to theme.error,
        TravelContinent.EU.name to theme.primary,
        TravelContinent.NA.name to TripventorySemanticColors.success,
        TravelContinent.SA.name to TripventorySemanticColors.warning,
        TravelContinent.OC.name to theme.onSecondaryContainer,
        TravelContinent.AN.name to theme.onSurface,
    )
}

private const val WORLD_FIT = 0.94f

/** Zoom 1 fits the whole world. On a tall canvas the resting view closes in on the travelled [frame]. */
internal class MappaCamera {
    var zoom by mutableFloatStateOf(1f)
        private set
    var pan by mutableStateOf(Offset.Zero)
        private set
    var size by mutableStateOf(IntSize.Zero)
        private set
    private var frame: Rect? = null

    fun resize(value: IntSize) {
        size = value
        reset()
    }

    fun frame(value: Rect?) {
        if (value == frame) return
        frame = value
        reset()
    }

    fun reset() {
        val target = frame
        zoom = 1f
        pan = Offset.Zero
        if (target == null || size.width == 0 || size.height == 0) return
        // Use spare height only: never crop the world vertically or push a circle outside.
        val home = minOf(size.height / base, size.width / (target.width * base * WORLD_FIT))
        if (home <= 1f) return
        zoom = home
        pan = clamp(Offset((1f - target.center.x) * scale, 0f), home)
    }

    fun move(factor: Float, focus: Offset = center, delta: Offset = Offset.Zero) {
        val next = (zoom * factor).coerceIn(1f, 16f)
        val change = next / zoom
        val shift = (focus - center) * (1f - change) + pan * change + delta
        pan = clamp(shift, next)
        zoom = next
    }

    private fun clamp(value: Offset, zoom: Float): Offset {
        val x = (base * zoom - center.x).coerceAtLeast(0f)
        val y = (base * zoom / 2f - center.y).coerceAtLeast(0f)
        return Offset(value.x.coerceIn(-x, x), value.y.coerceIn(-y, y))
    }

    private val base get() = minOf(size.width / 2f, size.height.toFloat())
    private val center get() = Offset(size.width / 2f, size.height / 2f)
    val scale get() = base * WORLD_FIT * zoom
    val origin get() = center + pan - Offset(1f, 0.5f) * scale
    fun project(point: Offset) = origin + point * scale
}

@Composable
internal fun MappaZoom(zoom: (Float) -> Unit, fit: () -> Unit) {
    val strings = LocalUiStrings.current
    AtlasButton(TripventoryIcons.Remove, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_OUT), "mappa-out") { zoom(0.7f) }
    AtlasButton(TripventoryIcons.CenterFocusStrong, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_RESET), "mappa-fit", fit)
    AtlasButton(Icons.Default.Add, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_IN), "mappa-in") { zoom(1.45f) }
}

// Opt-in local test probe. Keep draw history outside Compose snapshot state so
// measuring a frame cannot schedule another frame or change camera state.
private class MappaDrawHistory {
    private var lastOrigin: Offset? = null
    private var lastScale: Float? = null

    fun changed(origin: Offset, scale: Float): Boolean {
        val oldOrigin = lastOrigin
        val oldScale = lastScale
        lastOrigin = origin
        lastScale = scale
        return oldOrigin != null && (oldOrigin != origin || oldScale != scale)
    }
}

/** Local-only synchronous draw-stage diagnostics; GPU completion is not inferred from these CPU durations. */
private class MappaProbeFrame {
    private val start = TimeSource.Monotonic.markNow()
    var posesMs = 0.0
    var geometryMs = 0.0
    var overlayMs = 0.0
    var geometryCalls = 0
    fun posesReady() { posesMs = elapsedMs() }
    fun elapsedMs(): Double = start.elapsedNow().inWholeNanoseconds / 1_000_000.0
    fun record() = platformRecordMappaMovingDraw(posesMs, geometryMs, overlayMs, elapsedMs(), geometryCalls)
}

/**
 * Where one country is drawn right now. [lift] is 0 for its true outline on the map and 1 for its own place;
 * [bubble] is 0 for a floating outline and 1 for a circle.
 */
internal class MappaPose(val center: Offset, val radius: Float, val lift: Float, val bubble: Float)

/** One transition between two layouts: the opening, where countries break away from the real map, or a later change. */
internal class MappaMorph(val marks: List<MappaMark>, private val from: Map<String, MappaPose>, still: Boolean) {
    val opening = from.isEmpty()
    val progress = Animatable(if (still || marks.isEmpty()) 1f else 0f)
    private val wave = if (opening) 0.9f else 0.2f
    // A west to east wave lets the eye follow countries as they detach.
    private val turn = marks.sortedWith(compareBy({ it.start.x }, { it.country.key }))
        .mapIndexed { i, mark -> mark.country.key to i.toFloat() / maxOf(1, marks.size - 1) }.toMap()

    fun pose(mark: MappaMark): MappaPose {
        val own = (progress.value * (1 + wave) - wave * turn.getValue(mark.country.key)).coerceIn(0f, 1f)
        val t = FastOutSlowInEasing.transform(own)
        val bubble = if (mark.bubble) 1f else 0f
        val old = from[mark.country.key] ?: MappaPose(mark.start, 0f, 0f, bubble)
        fun mix(a: Float, b: Float) = a + (b - a) * t
        return MappaPose(lerp(old.center, mark.center, t), mix(old.radius, mark.radius), mix(old.lift, 1f), mix(old.bubble, bubble))
    }
}

private class MorphHistory {
    private var last: MappaMorph? = null
    fun next(marks: List<MappaMark>, still: Boolean): MappaMorph {
        val from = last?.let { old -> old.marks.associate { it.country.key to old.pose(it) } }.orEmpty()
        return MappaMorph(marks, from, still).also { last = it }
    }
}

@Composable
internal fun MappaMundiCanvas(
    world: MappaWorld,
    marks: List<MappaMark>,
    labels: Map<String, String>,
    values: Map<String, String>,
    showDots: Boolean,
    selected: String?,
    camera: MappaCamera,
    aspect: Float,
    onSelect: (String) -> Unit,
) {
    val drawHistory = remember(camera) {
        if (platformMappaDrawProbeEnabled()) MappaDrawHistory() else null
    }
    val reduced = rememberReducedMotion() || platformPrefersReducedMotion()
    val history = remember(world) { MorphHistory() }
    val morph = remember(history, marks) {
        androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { history.next(marks, reduced) }
    }
    val progress = morph.progress
    remember(camera, marks) { camera.also { it.frame(marks.frame()) } }
    LaunchedEffect(morph, reduced) {
        if (reduced) progress.snapTo(1f)
        else if (progress.value < 1f) progress.animateTo(1f, tween(if (morph.opening) 2000 else 750, easing = LinearEasing))
    }
    val art = rememberMappaArt(world, marks, values)
    val backdrop = remember(camera) { MappaBackdrop() }
    val background = MaterialTheme.colorScheme.background
    val select by rememberUpdatedState(onSelect)
    val target = with(LocalDensity.current) { 24.dp.roundToPx() }
    Box(Modifier.fillMaxWidth().aspectRatio(aspect).clipToBounds().onSizeChanged(camera::resize)
        .testTag("mappa-canvas")
        .pointerInput(camera) {
            detectTransformGestures { focus, pan, zoom, _ -> camera.move(zoom, focus, pan) }
        }
        .pointerInput(camera) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull() ?: continue
                    if (change.scrollDelta.y != 0f) {
                        camera.move(if (change.scrollDelta.y < 0f) 1.2f else 1f / 1.2f, change.position)
                        change.consume()
                    }
                }
            }
        }
        .pointerInput(camera, morph, target) {
            detectTapGestures { point ->
                // Prefer an actual hit to a neighbouring microstate's expanded touch target.
                val hit = marks.map { mark ->
                    val pose = morph.pose(mark)
                    val distance = (camera.project(pose.center) - point).getDistance()
                    val radius = pose.radius * camera.scale
                    val shape = world.shapes[mark.country.key]
                    val touched = mark.bubble || shape == null || radius <= 0f || (point - camera.project(pose.center)).let {
                        shape.contains(it.x / radius, it.y / radius)
                    }
                    mark to when {
                        !touched -> if (distance <= target) distance else Float.POSITIVE_INFINITY
                        distance <= radius -> distance - radius
                        distance <= target -> distance
                        else -> Float.POSITIVE_INFINITY
                    }
                }.minByOrNull { it.second }
                if (hit != null && hit.second.isFinite()) select(hit.first.country.key)
            }
        }) {
        Canvas(Modifier.matchParentSize()) {
            val unit = camera.scale
            val origin = camera.origin
            val probe = if (drawHistory?.changed(origin, unit) == true) MappaProbeFrame() else null
            val poses = marks.map(morph::pose)
            probe?.posesReady()
            val key = if (progress.value == 1f) listOf(art, size, unit, showDots, selected) else null
            val calm = if (marks.firstOrNull()?.bubble != false) 0f
                else poses.fold(0f) { sum, pose -> sum + pose.lift } / poses.size
            backdrop.draw(this, key, origin, background, content = { at ->
                val stageStart = probe?.elapsedMs()
                with(art) {
                    drawWorld(at, unit, calm, showDots)
                    drawMarks(marks, poses, selected, at, unit)
                }
                if (probe != null && stageStart != null) {
                    probe.geometryMs += probe.elapsedMs() - stageStart
                    probe.geometryCalls++
                }
            }, overlay = { at ->
                val stageStart = probe?.elapsedMs()
                with(art) { drawFloatingLabels(marks, poses, at, unit) }
                if (probe != null && stageStart != null) probe.overlayMs += probe.elapsedMs() - stageStart
            })
            probe?.record()
        }
        // Semantics follow the map without remeasuring text or rerunning the solver during a gesture.
        val settled by remember(progress) { derivedStateOf { progress.value == 1f } }
        if (settled) marks.forEach { mark ->
            val key = mark.country.key
            Box(Modifier.offset {
                val p = camera.project(mark.center)
                IntOffset(p.x.roundToInt() - target, p.y.roundToInt() - target)
            }.size(48.dp).testTag("mappa-circle-$key").semantics {
                contentDescription = labels.getValue(key)
                role = Role.Button
                onClick { select(key); true }
            })
        }
    }
}
