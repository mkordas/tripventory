package io.tripventory.compose.aircraft

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.OfflineMode
import androidx.compose.ui.unit.dp
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.platformPrefersReducedMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.TimeSource

/** Pixels across an aircraft that is being turned on a fast device. */
private const val MOVING_WIDTH = 620f

/** The bundled aircraft catalogue, or null until it is read. */
@Composable
internal fun rememberAircraftStudio(): AircraftStudio? {
    var studio by remember { mutableStateOf(AircraftStudio.opened) }
    val disconnected by OfflineMode.disconnected.collectAsState()
    LaunchedEffect(disconnected) { if (!disconnected && studio == null) studio = AircraftStudio.open() }
    return studio
}

/** Frees aircraft pictures when the system runs short of memory. One call per screen is enough. */
@Composable
internal fun AircraftMemoryEffect() {
    val scope = rememberCoroutineScope()
    MemoryPressureEffect {
        AircraftThumbnails.clear()
        scope.launch { AircraftStudio.opened?.forget() }
    }
}

/** A still aircraft for a card. It is drawn once at the size of the card and only after the card came into view. */
@Composable
internal fun AircraftPicture(studio: AircraftStudio, appearance: AircraftAppearance, description: String?, modifier: Modifier = Modifier) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var visible by remember { mutableStateOf(false) }
    var image by remember(appearance.key, size) { mutableStateOf(if (size.width > 0) AircraftThumbnails.cached(appearance, size.width, size.height) else null) }
    val disconnected by OfflineMode.disconnected.collectAsState()
    LaunchedEffect(appearance.key, size, visible, disconnected) {
        if (visible && image == null && size.width > 8 && size.height > 8 && !disconnected && !OfflineMode.disconnected.value) {
            val loaded = AircraftThumbnails.load(studio, appearance, size.width, size.height)
            if (!OfflineMode.disconnected.value) image = loaded
        }
    }
    val label = if (description == null) Modifier else Modifier.semantics { contentDescription = description }
    Canvas(modifier.onSizeChanged { size = it }.onVisibilityChanged(minFractionVisible = 0f) { visible = it }.then(label)) {
        image?.let { drawAircraft(it) }
    }
}

private fun DrawScope.drawAircraft(image: ImageBitmap) {
    // A soft shadow far below keeps the aircraft in the air without a floor.
    val wide = size.width * 0.34f
    scale(1f, 0.10f, Offset(center.x, size.height * 0.95f)) {
        drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.30f), Color.Transparent), Offset(center.x, size.height * 0.95f), wide), wide, Offset(center.x, size.height * 0.95f))
    }
    drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium)
}

/**
 * The aircraft of one flight. A sideways drag or the arrow keys turn it, and it always returns to its first pose. While nothing moves, nothing is drawn:
 * the picture is a bitmap that changes only with the angle or the size.
 */
@Composable
internal fun AircraftStage(studio: AircraftStudio, appearance: AircraftAppearance, description: String, turnLeft: String, turnRight: String, modifier: Modifier = Modifier) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var visible by remember { mutableStateOf(false) }
    var focused by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(false) }
    var dragged by remember { mutableFloatStateOf(0f) }
    var shown by remember(appearance.key) { mutableStateOf<ImageBitmap?>(null) }
    val back = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val still = platformPrefersReducedMotion()
    val lifecycle = rememberMotionAppLifecycle()

    fun rest(from: Float) {
        held = false
        scope.launch {
            back.snapTo(from)
            dragged = 0f
            if (still) back.snapTo(0f) else back.animateTo(0f, spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessLow))
        }
    }

    fun turn(degrees: Float) {
        // A key press holds the new angle until focus leaves or the picture is reset, because a key has no release that means "done looking".
        scope.launch { back.snapTo(0f) }
        dragged = (dragged + degrees).coerceIn(-180f, 180f)
    }

    val disconnected by OfflineMode.disconnected.collectAsState()
    if (visible && lifecycle.current.inForeground && !disconnected) LaunchedEffect(appearance.key, size, studio) {
        if (size.width < 8 || size.height < 8) return@LaunchedEffect
        val raster = AircraftRasterizer()
        var spare: AircraftSurface? = null
        var front: AircraftSurface? = null
        var pixels = IntArray(0)
        // Widest picture that keeps up with the finger on this device; it follows the time the last ones took.
        var widest = MOVING_WIDTH
        snapshotFlow { Triple(dragged + back.value, held || back.isRunning, size) }.distinctUntilChanged().conflate().collect { (yaw, moving, area) ->
            // While it moves, fewer and larger pixels keep up with the finger; the last frame is drawn in full.
            val share = if (moving) minOf(1f, widest / area.width) else 1f
            val w = (area.width * share).toInt(); val h = (area.height * share).toInt()
            val next = spare?.takeIf { it.image.width == w && it.image.height == h } ?: AircraftSurface(w, h)
            val began = TimeSource.Monotonic.markNow()
            withContext(Dispatchers.Default) {
                if (pixels.size != w * h) pixels = IntArray(w * h)
                val view = if (yaw == 0f) AircraftView.STILL else AircraftView.orbit(27f + yaw, 11f, 5f * (1 - minOf(1f, kotlin.math.abs(yaw) / 40f)))
                AircraftThumbnails.draw(studio, raster, appearance, view, pixels, w, h, if (moving) 1 else 2)
                next.write(pixels)
            }
            if (moving) {
                val took = began.elapsedNow().inWholeMicroseconds
                if (took > 9_000) widest = (widest * 0.85f).coerceAtLeast(MOVING_WIDTH * 0.45f) else if (took < 5_000) widest = (widest * 1.08f).coerceAtMost(MOVING_WIDTH)
            }
            if (!isActive) return@collect
            spare = front
            front = next
            shown = next.image
        }
    }
    DisposableEffect(appearance.key) { onDispose { dragged = 0f } }

    val outline = MaterialTheme.colorScheme.primary
    Canvas(
        modifier.onSizeChanged { size = it }.onVisibilityChanged(minFractionVisible = 0f) { visible = it }
            .then(if (focused) Modifier.border(2.dp, outline, MaterialTheme.shapes.medium) else Modifier)
            .semantics {
                contentDescription = description
                customActions = listOf(CustomAccessibilityAction(turnLeft) { turn(-45f); true }, CustomAccessibilityAction(turnRight) { turn(45f); true })
            }
            .onFocusChanged { if (focused && !it.isFocused) rest(dragged + back.value); focused = it.isFocused }
            .onKeyEvent { event ->
                val step = when (event.key) { Key.DirectionLeft -> -15f; Key.DirectionRight -> 15f; Key.Escape, Key.MoveHome -> 0f; else -> return@onKeyEvent false }
                if (step == 0f && dragged == 0f) return@onKeyEvent false
                if (event.type == KeyEventType.KeyDown) if (step == 0f) rest(dragged) else turn(step)
                true
            }
            .focusable()
            .draggable(rememberDraggableState { delta -> dragged = (dragged - delta * 0.35f * 1080f / size.width.coerceAtLeast(1)).coerceIn(-180f, 180f) }, Orientation.Horizontal,
                onDragStarted = { held = true; dragged += back.value; back.snapTo(0f) }, onDragStopped = { rest(dragged) })
    ) {
        shown?.let { drawAircraft(it) }
    }
}
