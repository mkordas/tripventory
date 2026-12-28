package io.tripventory.compose.fingerprint

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as GraphicsCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.globe.GlobePace
import io.tripventory.compose.globe.GlobeDetail
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.platformPrefersReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.min

/** Share of the shorter side that the radius takes; the rest is air, and room for a tilted stack. */
internal const val FINGERPRINT_FILL = 0.455f

internal fun fingerprintViewport(size: Size, density: Float) =
    FingerprintViewport(size.width / 2, size.height / 2, min(size.width, size.height) * FINGERPRINT_FILL, density)

/** Drives [state] with real time while the app is in the foreground and something moves; otherwise it asks for no frames. */
@Composable
internal fun FingerprintMotion(state: FingerprintViewState, pace: GlobePace? = null) {
    val foreground = rememberMotionAppLifecycle()
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(state, foreground) {
        snapshotFlow { foreground.current }.collectLatest { lifecycle ->
            pace?.resetWindow()
            if (!lifecycle.inForeground) return@collectLatest
            while (foreground.canAdvance(lifecycle.pauseGeneration)) {
                if (!state.isMoving) snapshotFlow { state.isMoving }.first { it }
                state.reducedMotion = coroutineContext[MotionDurationScale]?.scaleFactor == 0f || platformPrefersReducedMotion()
                var last = withFrameNanos { it }
                if (state.step(1f / 60)) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                while (state.isMoving) {
                    val now = withFrameNanos { it }
                    val elapsed = (now - last) / 1e9
                    last = now
                    pace?.record(elapsed)
                    if (state.step(elapsed.toFloat())) haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                }
            }
        }
    }
}

/**
 * The still picture for places that scroll: rendered once, away from the frame, and then only copied. While the state
 * moves, the same renderer draws the same pose live, so the change between the two cannot be seen.
 */
@Composable
internal fun FingerprintPreview(layout: FingerprintLayout, state: FingerprintViewState, modifier: Modifier = Modifier, waiting: FingerprintPerformance? = null) {
    FingerprintMotion(state)
    val density = LocalDensity.current.density
    var size by remember { mutableStateOf(IntSize.Zero) }
    val renderer = remember(layout) { FingerprintRenderer(layout) }
    val resting = !state.isMoving
    // Light adds up differently on nothing than on the page, so the still has the page behind it, like the live picture.
    val page = MaterialTheme.colorScheme.background
    // Unseen news stay out of the picture until their reveal begins.
    fun shown() = if (waiting != null && resting) waiting.before(state.pose) else state.pose
    val still by produceState<Pair<FingerprintPose, ImageBitmap>?>(null, layout, size, resting, density, waiting, page) {
        if (!resting || size.width < 2 || size.height < 2) return@produceState
        val pose = shown()
        value = pose to withContext(Dispatchers.Default) { fingerprintStill(layout, pose, size, density, page) }
    }
    Box(modifier.onSizeChanged { size = it }) {
        val image = still?.takeIf { resting && it.first == shown() && it.second.width == size.width && it.second.height == size.height }?.second
        if (image != null) Image(image, contentDescription = null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
        else Canvas(Modifier.fillMaxSize()) {
            // The first still of a screen simply appears; only movement is drawn live.
            if (state.isMoving || still != null) drawFingerprint(renderer, shown(), fingerprintViewport(this.size, density), FingerprintRenderer.MOVING_QUALITY)
        }
    }
}

internal fun fingerprintStill(layout: FingerprintLayout, pose: FingerprintPose, size: IntSize, density: Float, page: Color = Color.Transparent): ImageBitmap {
    val image = ImageBitmap(size.width, size.height)
    val canvas = GraphicsCanvas(image)
    if (page.alpha > 0f) canvas.drawRect(0f, 0f, size.width.toFloat(), size.height.toFloat(), Paint().apply { color = page })
    FingerprintRenderer(layout).draw(canvas, pose, fingerprintViewport(Size(size.width.toFloat(), size.height.toFloat()), density))
    return image
}

internal fun DrawScope.drawFingerprint(renderer: FingerprintRenderer, pose: FingerprintPose, view: FingerprintViewport, quality: Float, pick: Boolean = false) =
    drawIntoCanvas { renderer.draw(it, pose, view, quality = quality, pick = pick) }

/** The piece in the hand: drag, flick, pinch, wheel, double tap, tap on a line, and the same from a keyboard. */
@Composable
internal fun FingerprintCanvas(
    layout: FingerprintLayout,
    state: FingerprintViewState,
    onTap: (layer: Int) -> Unit,
    onStep: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pace = remember(state) { GlobePace() }
    FingerprintMotion(state, pace)
    val density = LocalDensity.current.density
    val renderer = remember(layout) { FingerprintRenderer(layout) }
    val keyboard = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var lastTap by remember { mutableLongStateOf(0L) }
    val latestTap by rememberUpdatedState(onTap)
    val latestStep by rememberUpdatedState(onStep)
    Canvas(
        modifier
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || event.isCtrlPressed || event.isMetaPressed || event.isAltPressed) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionLeft -> state.nudge(0.25f, 0f)
                    Key.DirectionRight -> state.nudge(-0.25f, 0f)
                    Key.DirectionUp -> state.nudge(0f, 0.16f)
                    Key.DirectionDown -> state.nudge(0f, -0.16f)
                    Key.Plus, Key.Equals, Key.NumPadAdd -> state.zoomBy(1.25f)
                    Key.Minus, Key.NumPadSubtract -> state.zoomBy(0.8f)
                    Key.Zero, Key.MoveHome -> state.reset()
                    Key.Spacebar -> state.togglePlay()
                    Key.PageUp, Key.LeftBracket -> latestStep(-1)
                    Key.PageDown, Key.RightBracket -> latestStep(1)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .focusRequester(keyboard)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .pointerInput(state, layout) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val radius = min(size.width, size.height) * FINGERPRINT_FILL
                    val tracker = VelocityTracker()
                    var travelled = androidx.compose.ui.geometry.Offset.Zero
                    var moved = false
                    var pinched = false
                    var up = down.uptimeMillis
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (event.changes.none { it.pressed }) { up = event.changes.firstOrNull()?.uptimeMillis ?: up; break }
                            val pan = event.calculatePan()
                            val zoom = event.calculateZoom()
                            travelled += pan
                            if (event.changes.size > 1) pinched = true
                            event.changes.firstOrNull()?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                            if (!moved && travelled.getDistance() < viewConfiguration.touchSlop && abs(zoom - 1f) < 0.01f) continue
                            if (!moved) state.touch(true)
                            moved = true
                            if (zoom != 1f) event.calculateCentroid().let { state.zoomBy(zoom, it.x - size.width / 2f, it.y - size.height / 2f) }
                            if (pan != androidx.compose.ui.geometry.Offset.Zero) state.drag(pan.x, pan.y, radius)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                        if (down.type == PointerType.Mouse) keyboard.requestFocus()
                        if (!moved && up - down.uptimeMillis < viewConfiguration.longPressTimeoutMillis) {
                            if (up - lastTap < viewConfiguration.doubleTapTimeoutMillis) { lastTap = 0; state.focusOn(-1); state.reset() }
                            else { lastTap = up; latestTap(renderer.hit(down.position.x, down.position.y, 22.dp.toPx())) }
                        }
                    } finally {
                        if (moved) state.release(if (pinched) 0f else tracker.calculateVelocity().x, radius)
                    }
                }
            }
            .pointerInput(state) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        if (event.type != PointerEventType.Scroll || change.scrollDelta.y == 0f) continue
                        state.zoomBy(if (change.scrollDelta.y < 0f) 1.14f else 1 / 1.14f, change.position.x - size.width / 2f, change.position.y - size.height / 2f)
                        change.consume()
                    }
                }
            },
    ) {
        val quality = when {
            !state.isMoving -> FingerprintRenderer.REST_QUALITY
            pace.detail == GlobeDetail.ECONOMY -> FingerprintRenderer.ECONOMY_QUALITY
            else -> FingerprintRenderer.MOVING_QUALITY
        }
        drawFingerprint(renderer, state.pose, fingerprintViewport(size, density), quality, pick = !state.isMoving)
        if (focused) drawRect(Color(0xBF879CF3), style = Stroke(1.dp.toPx()))
    }
}
