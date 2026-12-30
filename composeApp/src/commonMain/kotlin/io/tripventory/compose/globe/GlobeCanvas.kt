package io.tripventory.compose.globe

import io.tripventory.compose.map.mapPinchRegion
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.map.CountryLabelRegion
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.countryLabelRegions
import io.tripventory.compose.map.loadFlightRouteBasemap
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.atlas_flags
import androidx.compose.ui.text.font.FontFamily
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlin.math.abs
import org.jetbrains.compose.resources.Font

/** Bundled outlines prepared for the sphere once per process: they never change while the app runs. */
internal object GlobeGeography {
    var rings: List<GlobeRing>? = null
        private set
    var labels: List<CountryLabelRegion> = emptyList()
        private set

    suspend fun ensureLoaded(): List<GlobeRing> = rings ?: run {
        val source = loadFlightRouteBasemap()
        withContext(Dispatchers.Default) {
            val visible = WorldMapData.visibleRings(sourceRings = source)
            val prepared = GlobeRings.build(visible)
            labels = countryLabelRegions(visible)
            prepared
        }.also { if (it.isNotEmpty()) rings = it }
    }
}

/**
 * Interactive globe. Draws [scene] and nothing else: it does not know what a flight, a trip or a passport is.
 *
 * Frames are produced only while the camera or the aircraft moves. Drag, flick, pinch, wheel and keyboard work the
 * same on every platform; [onUserMove] tells the owner that a hand ended the current [mode], which is then
 * [GlobeCameraMode.FREE].
 *
 * @param insets area covered by overlays; framing keeps the subject out of it.
 * @param style falls back to Atlas while pictures load and on devices that cannot draw them.
 * @param onStyleUnavailable the pictures could not be loaded, for example offline on Web before their first use.
 * @param scriptPose precomputed pose for [GlobeCameraMode.SCRIPT].
 */
@Composable
internal fun GlobeCanvas(
    scene: GlobeScene,
    camera: GlobeCameraState,
    mode: GlobeCameraMode,
    focus: List<GlobeVector>,
    description: String,
    modifier: Modifier = Modifier,
    insets: PaddingValues = PaddingValues(),
    style: GlobeStyle = GlobeStyle.ATLAS,
    onStyleUnavailable: () -> Unit = {},
    reducedMotion: Boolean = false,
    easeAircraft: Boolean = true,
    scriptPose: GlobeCameraPose? = null,
    onUserMove: () -> Unit = {},
) {
    val foreground = rememberMotionAppLifecycle()
    val palette = style.palette
    // Only pictures of places need the flag glyphs, and only when flags are asked for.
    val flags = if (scene.markers.any { it.flag != null }) FontFamily(Font(Res.font.atlas_flags)) else null
    val text = rememberTextMeasurer()
    var rings by remember { mutableStateOf(GlobeGeography.rings) }
    LaunchedEffect(Unit) { if (rings == null) rings = GlobeGeography.ensureLoaded() }
    // Ocean, light and route appear at once; land joins as soon as the outlines are ready.
    val renderer = remember(rings) { GlobeRenderer(rings.orEmpty(), GlobeGeography.labels) }

    var imagery by remember { mutableStateOf<GlobeImagery?>(null) }
    val latestOnStyleUnavailable by rememberUpdatedState(onStyleUnavailable)
    LaunchedEffect(style) {
        if (style == GlobeStyle.ATLAS || imagery != null) return@LaunchedEffect
        if (!GlobeShaders.isSupported) {
            latestOnStyleUnavailable()
            return@LaunchedEffect
        }
        imagery = GlobeImagery.load()
        if (imagery == null) latestOnStyleUnavailable()
    }

    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(size, insets, density, direction, camera) {
        val full = Size(size.width.toFloat(), size.height.toFloat())
        val safe = with(density) {
            Rect(
                insets.calculateStartPadding(direction).toPx(), insets.calculateTopPadding().toPx(),
                full.width - insets.calculateEndPadding(direction).toPx(), full.height - insets.calculateBottomPadding().toPx(),
            )
        }
        camera.updateViewport(GlobeViewport(full, if (safe.width > full.width * 0.4f && safe.height > full.height * 0.18f) safe else Rect(Offset.Zero, full)))
    }
    LaunchedEffect(mode, camera) { camera.select(mode) }

    val latestScene by rememberUpdatedState(scene)
    val latestFocus by rememberUpdatedState(focus)
    val latestScript by rememberUpdatedState(scriptPose)
    val latestReduced by rememberUpdatedState(reducedMotion)
    val latestEase by rememberUpdatedState(easeAircraft)
    val latestOnUserMove by rememberUpdatedState(onUserMove)
    LaunchedEffect(scene.aircraft, focus, reducedMotion, camera, scriptPose) { camera.wake() }
    val keyboard = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val pace = remember(camera) { GlobePace() }
    DisposableEffect(camera) {
        onDispose { camera.pauseMotion() }
    }
    LaunchedEffect(camera, foreground) {
        var generation = foreground.current.pauseGeneration
        var needsResume = !foreground.current.inForeground
        // collectLatest cancels a suspended frame immediately, even when the frame clock is stopped.
        snapshotFlow { foreground.current }.collectLatest { lifecycle ->
            if (!lifecycle.inForeground || generation != lifecycle.pauseGeneration) {
                camera.pauseMotion()
                pace.resetWindow()
                needsResume = true
                generation = lifecycle.pauseGeneration
            }
            if (!lifecycle.inForeground) return@collectLatest
            val activeGeneration = lifecycle.pauseGeneration
            if (!foreground.canAdvance(activeGeneration)) return@collectLatest
            if (needsResume) {
                // Keep a free pose; fit/track/script use the latest scene without replaying stale easing.
                advance(camera, 0.0, latestScene, latestFocus, true, latestEase, latestScript)
                needsResume = false
            }
            while (foreground.canAdvance(activeGeneration)) {
                if (!camera.isMoving) snapshotFlow { camera.isMoving }.first { it }
                if (!foreground.canAdvance(activeGeneration)) return@collectLatest
                // The platform query is not observable; check it at the start of each moving burst.
                val motionReduced = latestReduced || coroutineContext[MotionDurationScale]?.scaleFactor == 0f ||
                    platformPrefersReducedMotion()
                var last = withFrameNanos { it }
                if (!foreground.canAdvance(activeGeneration)) return@collectLatest
                advance(camera, FIRST_FRAME_SECONDS, latestScene, latestFocus, motionReduced || latestReduced, latestEase, latestScript)
                while (camera.isMoving || camera.isInteracting) {
                    val now = withFrameNanos { it }
                    if (!foreground.canAdvance(activeGeneration)) return@collectLatest
                    val elapsed = ((now - last) / 1e9).coerceAtLeast(0.0)
                    last = now
                    // Measure the preceding moving frame even if a direct drag settled in one step.
                    // A held, stationary finger requests at most one extra frame, then waits for input.
                    pace.record(elapsed)
                    if (!camera.isMoving) break
                    advance(camera, elapsed.coerceAtMost(0.25), latestScene, latestFocus, motionReduced || latestReduced, latestEase, latestScript)
                }
            }
        }
    }

    fun drag(dx: Float, dy: Float) { if (camera.drag(dx, dy)) latestOnUserMove() }
    fun zoom(factor: Double, at: Offset? = null) { if (camera.zoom(factor, at)) latestOnUserMove() }
    Canvas(
        modifier
            .fillMaxSize()
            .clipToBounds()
            .mapPinchRegion()
            .onSizeChanged { size = it }
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || !foreground.current.inForeground ||
                    event.isCtrlPressed || event.isMetaPressed || event.isAltPressed
                ) return@onPreviewKeyEvent false
                val step = with(density) { KEY_STEP_DP * this.density }
                when (event.key) {
                    Key.Plus, Key.Equals, Key.NumPadAdd -> zoom(1.3)
                    Key.Minus, Key.NumPadSubtract -> zoom(1 / 1.3)
                    Key.DirectionLeft -> drag(step, 0f)
                    Key.DirectionRight -> drag(-step, 0f)
                    Key.DirectionUp -> drag(0f, step)
                    Key.DirectionDown -> drag(0f, -step)
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .focusRequester(keyboard)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .semantics { contentDescription = description }
            .pointerInput(camera, foreground) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val generation = foreground.current.pauseGeneration
                    if (!foreground.canAdvance(generation)) return@awaitEachGesture
                    val mouse = down.type == PointerType.Mouse
                    val tracker = VelocityTracker()
                    var moved = false
                    var travelled = Offset.Zero
                    var pinched = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            if (!foreground.canAdvance(generation)) return@awaitEachGesture
                            if (event.changes.none { it.pressed }) break
                            val pan = event.calculatePan()
                            val zoom = event.calculateZoom()
                            travelled += pan
                            if (event.changes.size > 1) pinched = true
                            event.changes.firstOrNull()?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                            if (!moved && travelled.getDistance() < viewConfiguration.touchSlop && abs(zoom - 1f) < 0.01f) continue
                            if (!moved) camera.beginInteraction()
                            moved = true
                            // Pinching a tracked aircraft changes only the distance, however the fingers drift.
                            val tracking = camera.mode == GlobeCameraMode.FOLLOW || camera.mode == GlobeCameraMode.CHASE
                            if (pan != Offset.Zero && !(pinched && tracking)) drag(pan.x, pan.y)
                            if (zoom != 1f) zoom(zoom.toDouble(), event.calculateCentroid())
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                        // Arrow keys and +/- work right after clicking the globe, without finding it with Tab first. Asked for on
                        // release: Compose for Web clears focus once a mouse press has been handled.
                        if (mouse) keyboard.requestFocus()
                        if (moved && !pinched) tracker.calculateVelocity().let { camera.release(Offset(it.x, it.y)) }
                    } finally {
                        if (moved) camera.endInteraction()
                    }
                }
            }
            .pointerInput(camera, foreground) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull() ?: continue
                        if (!foreground.current.inForeground || event.type != PointerEventType.Scroll || change.scrollDelta.y == 0f) continue
                        zoom(if (change.scrollDelta.y < 0f) WHEEL_STEP else 1 / WHEEL_STEP, change.position)
                        change.consume()
                    }
                }
            },
    ) {
        val viewport = camera.viewport
        if (!camera.isReady || viewport.size != this.size) {
            drawRect(palette.space)
            return@Canvas
        }
        val shown = camera.aircraft.takeIf { scene.aircraft != null }
        val frame = if (shown == scene.aircraft) scene else scene.copy(aircraft = shown)
        with(renderer) {
            draw(viewport.view(camera.pose), frame, palette, if (camera.isMoving || camera.isInteracting) pace.detail else GlobeDetail.FINE, text, viewport.safe, style, imagery, flags = flags)
        }
        if (focused) drawRect(palette.brand.copy(alpha = 0.75f), style = Stroke(1.dp.toPx()))
    }
}

/** Watches real frame intervals and settles once on what the device can sustain; it never goes back and forth. */
internal class GlobePace {
    private var frames = 0
    private var total = 0.0
    var detail: GlobeDetail by mutableStateOf(GlobeDetail.MOVING)
        private set

    fun record(seconds: Double) {
        // The frame loop checks the sticky foreground generation before recording an interval.
        if (detail == GlobeDetail.ECONOMY || !seconds.isFinite() || seconds <= 0.0) return
        total += seconds
        if (++frames < WINDOW) return
        if (total / frames > SLOW_FRAME_SECONDS) detail = GlobeDetail.ECONOMY
        resetWindow()
    }

    /** Do not mix partial measurements across a real lifecycle discontinuity. Keep the chosen tier. */
    fun resetWindow() {
        frames = 0
        total = 0.0
    }

    companion object {
        const val WINDOW = 20
        /** Slower than about 27 frames per second. */
        const val SLOW_FRAME_SECONDS = 0.037
    }
}

private fun advance(
    camera: GlobeCameraState,
    seconds: Double,
    scene: GlobeScene,
    focus: List<GlobeVector>,
    reducedMotion: Boolean,
    easeAircraft: Boolean,
    script: GlobeCameraPose?,
) = camera.step(seconds, scene.aircraft, focus, reducedMotion, easeAircraft, script)

private const val FIRST_FRAME_SECONDS = 1.0 / 60
private const val KEY_STEP_DP = 56f
private const val WHEEL_STEP = 1.2
