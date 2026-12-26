package io.tripventory.compose.wrapped

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.toSize
import io.tripventory.compose.globe.*
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import kotlin.math.*

@Stable
internal class WorldmarkMotion {
    var pose by mutableStateOf(GlobeCameraPose(GlobeVector.of(44.0, 10.0), GlobeCameraPose.OVERVIEW_RANGE))
        private set
    var playing by mutableStateOf(true)
    var touching by mutableStateOf(false)
    var zoom by mutableFloatStateOf(1f)
        private set
    var phase by mutableFloatStateOf(0f)
        private set

    private val projection = sqrt((1 + pose.range).pow(2) - 1) / GlobeView.focalFor(1f)
    fun radius(width: Float) = width * 0.46f * zoom
    fun limb(width: Float) = radius(width) * 0.43f
    fun view(size: Size) = GlobeView(pose, size, referencePx = (limb(size.width) * projection).toFloat())

    fun magnify(factor: Float) {
        if (factor.isFinite() && factor > 0) zoom = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
    }

    fun drag(size: Size, delta: Offset) {
        pose = GlobeGestures.drag(view(size), delta.x, delta.y)
    }

    fun advance(seconds: Double) {
        val angle = seconds * PI / 36
        pose = pose.copy(target = GlobeVector.rotate(pose.target, GlobeVector.NORTH, angle))
        phase = (phase + (angle * 3).toFloat()) % (2 * PI).toFloat()
    }

    fun band(width: Float, count: Int) = radius(width) * 0.48f / count

    fun orbit(width: Float, index: Int, count: Int) = radius(width) - (index + 0.5f) * band(width, count)

    fun ringAt(size: Size, point: Offset, count: Int): Int? {
        val delta = point - Offset(size.width / 2, size.height / 2)
        if (count <= 0 || delta.getDistance() <= limb(size.width)) return null
        // Undo the orbit plane's roll and foreshortening. The globe stays spherical.
        val x = delta.x * cos(rollRadians) + delta.y * sin(rollRadians)
        val y = delta.y * cos(rollRadians) - delta.x * sin(rollRadians)
        val distance = hypot(x, y / TILT)
        if (distance > radius(size.width)) return null
        return ((radius(size.width) - distance) / band(size.width, count)).toInt().takeIf { it in 0 until count }
    }

    companion object {
        const val ROLL = -14f
        const val TILT = 0.80f
        private val rollRadians = ROLL * (PI / 180).toFloat()
        // Align the arc origin with screen noon after both transforms.
        val START_ROTATION = atan(-TILT * tan(rollRadians)) * (180 / PI).toFloat()
        const val MIN_ZOOM = 0.8f
        const val MAX_ZOOM = 3.2f
    }
}

@Composable
internal fun RunWorldmarkMotion(motion: WorldmarkMotion, reduced: Boolean, visible: Boolean) {
    val foreground = rememberMotionAppLifecycle()
    LaunchedEffect(reduced) { if (reduced) motion.playing = false }
    LaunchedEffect(visible, motion.playing, motion.touching, foreground.current) {
        if (!visible) return@LaunchedEffect
        val generation = foreground.current.pauseGeneration
        if (!motion.playing || motion.touching || !foreground.canAdvance(generation)) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (foreground.canAdvance(generation)) {
            val now = withFrameNanos { it }
            if (!motion.playing || motion.touching || !foreground.canAdvance(generation)) break
            motion.advance(((now - last) / 1e9).coerceIn(0.0, 0.08))
            last = now
        }
    }
}

internal fun Modifier.worldmarkGestures(motion: WorldmarkMotion, count: Int, label: String, onSelect: (Int) -> Unit) =
    this.testTag("worldmark-globe").semantics { contentDescription = label }
        .pointerInput(motion, count) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                motion.touching = true
                var moved = false
                var travel = Offset.Zero
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.changes.none { it.pressed }) break
                        val pan = event.calculatePan()
                        travel += pan
                        if (!moved && travel.getDistance() < viewConfiguration.touchSlop && event.changes.size == 1) continue
                        moved = true
                        motion.magnify(event.calculateZoom())
                        if (pan != Offset.Zero) motion.drag(size.toSize(), pan)
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                    if (!moved) {
                        val point = down.position
                        val viewport = size.toSize()
                        val ring = motion.ringAt(viewport, point, count)
                        if (ring != null) onSelect(ring)
                        else if ((point - Offset(viewport.width / 2, viewport.height / 2)).getDistance() <= motion.limb(viewport.width)) {
                            motion.playing = !motion.playing
                        }
                    }
                } finally {
                    motion.touching = false
                }
            }
        }
        .pointerInput(motion) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull() ?: continue
                    val dy = change.scrollDelta.y
                    if (dy != 0f) {
                        motion.magnify(if (dy < 0) 1.12f else 1 / 1.12f)
                        change.consume()
                    }
                }
            }
        }
