package io.tripventory.compose.explore

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.KeyInputModifierNode
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed as isKeyCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed as isKeyMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.dp
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.compose.motion.MotionForegroundState
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Turns, magnifies and resets [camera] in place, leaving ordinary scrolling to the page. */
internal fun Modifier.scoreRadarGestures(
    camera: RadarCamera, labelRadius: Float, foreground: MotionForegroundState, keyboard: FocusRequester,
): Modifier = this then ScoreRadarGestureElement(camera, labelRadius, foreground, keyboard)

private data class ScoreRadarGestureElement(
    private val camera: RadarCamera,
    private val labelRadius: Float,
    private val foreground: MotionForegroundState,
    private val keyboard: FocusRequester,
) : ModifierNodeElement<ScoreRadarGestureNode>() {
    override fun create() = ScoreRadarGestureNode(camera, labelRadius, foreground, keyboard)

    override fun update(node: ScoreRadarGestureNode) = node.update(camera, labelRadius, foreground, keyboard)

    override fun InspectorInfo.inspectableProperties() {
        name = "scoreRadarGestures"
    }
}

/** What an undecided gesture turned out to be. */
internal enum class RadarClaim { UNDECIDED, CHART, PAGE }

/**
 * One finger belongs to the page unless it clearly starts sideways; from then on it turns both axes.
 * Two fingers and a pressed mouse button have no scrolling meaning, so any deliberate movement counts.
 */
internal fun radarClaim(
    travel: Offset,
    pinchTravel: Float,
    pointers: Int,
    mouse: Boolean,
    touchSlop: Float,
): RadarClaim = when {
    pointers >= 2 ->
        if (pinchTravel > touchSlop || travel.getDistance() > touchSlop) RadarClaim.CHART else RadarClaim.UNDECIDED
    travel.getDistance() <= if (mouse) touchSlop * MOUSE_SLOP_FRACTION else touchSlop -> RadarClaim.UNDECIDED
    mouse || abs(travel.x) > abs(travel.y) * SIDEWAYS_BIAS -> RadarClaim.CHART
    else -> RadarClaim.PAGE
}

/** Browser wheel deltas are pixels and native ones are notches; the clamp gives both a calm step. */
internal fun radarWheelFactor(scrollDelta: Float): Float = exp(-scrollDelta.coerceIn(-3f, 3f) * WHEEL_STEP)

/** Only focused, interactive radars may consume these keys. Other keys stay with the host. */
internal fun RadarCamera.handleRadarKey(key: Key, maxZoom: Float): Boolean = when (key) {
    Key.DirectionLeft -> { orient(yaw - 0.1f, pitch); true }
    Key.DirectionRight -> { orient(yaw + 0.1f, pitch); true }
    Key.DirectionUp -> { orient(yaw, pitch + 0.1f); true }
    Key.DirectionDown -> { orient(yaw, pitch - 0.1f); true }
    Key.Plus, Key.Equals, Key.NumPadAdd -> { magnify(1.12f, maxZoom); true }
    Key.Minus, Key.NumPadSubtract -> { magnify(1f / 1.12f, maxZoom); true }
    Key.MoveHome -> { reset(); true }
    else -> false
}

private const val MOUSE_SLOP_FRACTION = 0.2f
private const val SIDEWAYS_BIAS = 1.2f
private const val WHEEL_STEP = 0.035f

private class ScoreRadarGestureNode(
    private var camera: RadarCamera,
    private var labelRadius: Float,
    private var foreground: MotionForegroundState,
    private var keyboard: FocusRequester,
) : DelegatingNode(), KeyInputModifierNode {
    /** The only frame-clock user. It exists for less than half a second after a flick or a reset. */
    private var settling: Job? = null

    private val drag = delegate(SuspendingPointerInputModifierNode { detectDragPinchAndDoubleTap() })
    private val wheel = delegate(SuspendingPointerInputModifierNode { detectModifiedWheel() })

    fun update(camera: RadarCamera, labelRadius: Float, foreground: MotionForegroundState, keyboard: FocusRequester) {
        if (camera !== this.camera || foreground !== this.foreground) {
            stopSettling()
            drag.resetPointerInputHandler()
            wheel.resetPointerInputHandler()
        }
        this.camera = camera
        this.labelRadius = labelRadius
        this.foreground = foreground
        this.keyboard = keyboard
    }

    override fun onDetach() = stopSettling()

    override fun onPreKeyEvent(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown || !foreground.current.inForeground ||
            event.isKeyCtrlPressed || event.isKeyMetaPressed || event.isAltPressed
        ) return false
        val size = requireLayoutCoordinates().size
        val density = requireDensity()
        val chart = RadarViewport(size.width.toFloat(), size.height.toFloat(), labelRadius, density.density)
        if (!chart.supportsSculpture(density)) return false
        if (!camera.handleRadarKey(event.key, chart.maxZoom)) return false
        stopSettling()
        return true
    }

    override fun onKeyEvent(event: KeyEvent): Boolean = false

    private fun stopSettling() {
        settling?.cancel()
        settling = null
    }

    private fun PointerInputScope.viewport() =
        RadarViewport(size.width.toFloat(), size.height.toFloat(), labelRadius, density)

    private suspend fun PointerInputScope.detectDragPinchAndDoubleTap() {
        var lastTapAt = Long.MIN_VALUE / 2
        var lastTapPosition = Offset.Zero
        var lastTapGeneration = -1L
        awaitEachGesture {
            val down = awaitFirstDown()
            val generation = foreground.current.pauseGeneration
            if (!foreground.canAdvance(generation)) {
                lastTapAt = Long.MIN_VALUE / 2
                return@awaitEachGesture
            }
            val mouse = down.type == PointerType.Mouse
            if (mouse && !currentEvent.buttons.isPrimaryPressed) return@awaitEachGesture
            val chart = viewport()
            if (!chart.supportsSculpture(this)) return@awaitEachGesture

            val slop = viewConfiguration.touchSlop
            val secondTap = generation == lastTapGeneration &&
                down.uptimeMillis - lastTapAt <= viewConfiguration.doubleTapTimeoutMillis &&
                (down.position - lastTapPosition).getDistance() <= DOUBLE_TAP_REACH.toPx()
            lastTapAt = Long.MIN_VALUE / 2
            val velocity = VelocityTracker()
            velocity.addPointerInputChange(down)
            var owned = false
            var pinched = false
            var travel = Offset.Zero
            var pinchTravel = 0f

            while (true) {
                val event = awaitPointerEvent()
                if (!foreground.canAdvance(generation)) {
                    lastTapAt = Long.MIN_VALUE / 2
                    return@awaitEachGesture
                }
                if (event.type == PointerEventType.Scroll) continue
                // Cancelled by the system, or already claimed by someone else.
                if (event.changes.any { it.isConsumed }) return@awaitEachGesture
                val pointers = event.changes.count { it.pressed }
                if (pointers == 0) {
                    val up = event.changes.first()
                    // Web clears focus during a mouse press; request it after release, as the globe does.
                    if (mouse) keyboard.requestFocus()
                    if (owned) {
                        up.consume()
                        velocity.addPointerInputChange(up)
                        if (!pinched) velocity.calculateVelocity().let { glide(it.x, it.y, chart.radius, density) }
                    } else if (!pinched && up.uptimeMillis - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                        if (secondTap) {
                            if (!camera.isCanonical) {
                                up.consume()
                                reset()
                            }
                        } else {
                            lastTapAt = up.uptimeMillis
                            lastTapPosition = up.position
                            lastTapGeneration = generation
                        }
                    }
                    return@awaitEachGesture
                }
                if (pointers >= 2) pinched = true
                var pan = event.calculatePan()
                val zoom = if (pointers >= 2) event.calculateZoom() else 1f
                if (!owned) {
                    travel += pan
                    if (pointers >= 2) pinchTravel += (zoom - 1f) * event.calculateCentroidSize()
                    when (radarClaim(travel, abs(pinchTravel), pointers, mouse, slop)) {
                        RadarClaim.CHART -> {
                            owned = true
                            stopSettling()
                            // Start from the slop boundary so that the object does not jump.
                            val distance = travel.getDistance()
                            val passed = if (mouse) slop * MOUSE_SLOP_FRACTION else slop
                            pan = if (distance > passed) travel * (1f - passed / distance) else Offset.Zero
                        }
                        RadarClaim.PAGE -> return@awaitEachGesture
                        RadarClaim.UNDECIDED -> {
                            // A parent may claim this same event after us; then the gesture is not ours.
                            if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) {
                                return@awaitEachGesture
                            }
                            continue
                        }
                    }
                }
                if (pointers == 1) event.trackPressed(velocity)
                camera.drag(pan.x, pan.y, chart.radius)
                if (zoom != 1f) camera.magnify(zoom, chart.maxZoom)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
        }
    }

    private fun PointerEvent.trackPressed(velocity: VelocityTracker) {
        changes.forEach { if (it.pressed) velocity.addPointerInputChange(it) }
    }

    /** Plain wheel and trackpad scrolling always stay with the page. Browsers report a pinch as Ctrl + wheel. */
    private suspend fun PointerInputScope.detectModifiedWheel() = awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.type != PointerEventType.Scroll || !foreground.current.inForeground) continue
            if (!event.keyboardModifiers.isCtrlPressed && !event.keyboardModifiers.isMetaPressed) continue
            val change = event.changes.firstOrNull() ?: continue
            if (change.isConsumed || change.scrollDelta.y == 0f) continue
            val chart = viewport()
            if (!chart.supportsSculpture(this)) continue
            change.consume()
            stopSettling()
            camera.magnify(radarWheelFactor(change.scrollDelta.y), chart.maxZoom)
        }
    }

    /** Short bounded inertia after a flick. */
    private fun glide(velocityX: Float, velocityY: Float, radius: Float, density: Float) {
        val speed = Offset(velocityX, velocityY).getDistance()
        if (!speed.isFinite() || speed < MIN_GLIDE_SPEED * density) return
        val limit = (MAX_GLIDE_SPEED * density / speed).coerceAtMost(1f) / radius
        val yaw = camera.yaw
        val pitch = camera.pitch
        settle(onReducedMotion = {}) { seconds ->
            val turned = camera.orient(
                yaw + radarInertiaTravel(velocityX * limit, seconds),
                pitch - radarInertiaTravel(velocityY * limit, seconds),
            )
            turned || seconds == 0f
        }
    }

    private fun reset() {
        val yaw = camera.yaw
        val pitch = camera.pitch
        val zoom = camera.zoom
        settle(onReducedMotion = camera::reset) { seconds ->
            camera.returnFrom(yaw, pitch, zoom, seconds / RADAR_SETTLE_SECONDS)
            true
        }
    }

    /** Runs [frame] per display frame until it returns false, time is up, or the chart is out of sight. */
    private fun settle(onReducedMotion: () -> Unit, frame: (seconds: Float) -> Boolean) {
        stopSettling()
        val lifecycle = foreground
        val generation = lifecycle.current.pauseGeneration
        if (!lifecycle.canAdvance(generation)) return
        settling = coroutineScope.launch {
            if (coroutineContext[MotionDurationScale]?.scaleFactor == 0f || platformPrefersReducedMotion()) {
                onReducedMotion()
                return@launch
            }
            // Subscribe only during an active animation, not at rest. The sticky generation also retires
            // this animation when a background/resume pair occurs between two display frames.
            val animation = coroutineContext[Job]!!
            val pauseWatcher = launch {
                snapshotFlow { lifecycle.canAdvance(generation) }.first { !it }
                animation.cancel()
            }
            try {
                val start = withFrameNanos { it }
                var seconds = 0f
                while (lifecycle.canAdvance(generation) && isAttached &&
                    !requireLayoutCoordinates().boundsInWindow().isEmpty
                ) {
                    if (!frame(seconds) || seconds >= RADAR_SETTLE_SECONDS) break
                    val elapsed = withFrameNanos { it - start } / 1_000_000_000f
                    seconds = elapsed.coerceAtMost(RADAR_SETTLE_SECONDS)
                }
            } finally {
                pauseWatcher.cancel()
            }
        }
    }

    private companion object {
        val DOUBLE_TAP_REACH = 48.dp
        /** Speeds in dp per second. */
        const val MIN_GLIDE_SPEED = 160f
        const val MAX_GLIDE_SPEED = 1100f
    }
}
