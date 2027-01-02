package io.tripventory.compose.motion

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.motion.composition.MotionCompositionCanvas
import io.tripventory.compose.motion.composition.MotionCompositionRenderer
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlin.math.roundToInt

/**
 * Shared live vector playback state for v1 (30 fps) and v2 (60 fps) scenes.
 * Seeking and pausing never invent frames; backgrounding pauses cleanly so resume never jumps.
 */
@Stable
internal class MotionPlaybackState(
    val totalFrames: Int,
    val fps: Int = MotionPreviewClock.FPS,
) {
    init {
        require(fps > 0) { "fps must be positive: $fps" }
    }

    var frame by mutableIntStateOf(0)
        private set
    var playing by mutableStateOf(false)
        private set
    var playbackEpoch by mutableIntStateOf(0)
        private set

    val lastFrame: Int get() = MotionPreviewClock.lastIndex(totalFrames)

    fun play() {
        if (totalFrames <= 1) return
        if (frame >= lastFrame) {
            frame = 0
            playbackEpoch++
        }
        playing = true
    }

    fun pause() {
        if (playing) {
            playing = false
            playbackEpoch++
        }
    }

    fun togglePlay() {
        if (playing) pause() else play()
    }

    fun replay() {
        if (totalFrames <= 1) return
        frame = 0
        playbackEpoch++
        playing = true
    }

    fun seek(targetFrame: Int) {
        playing = false
        playbackEpoch++
        frame = MotionPreviewClock.clamp(targetFrame, totalFrames)
    }

    fun step(delta: Int) = seek(frame + delta)

    fun onForegroundChanged(inForeground: Boolean) {
        if (!inForeground) pause()
    }

    internal fun advanceTo(nextFrame: Int) {
        val clamped = MotionPreviewClock.clamp(nextFrame, totalFrames)
        frame = clamped
        if (clamped >= lastFrame) {
            playing = false
        }
    }

    fun timeLabel(): String = MotionPreviewClock.playbackTime(frame, totalFrames, fps)

    fun durationLabel(): String = MotionPreviewClock.playbackTime(totalFrames, totalFrames, fps)
}

/**
 * Drives live vector frames against the host display cadence (`withFrameNanos`), adapting to
 * 60/90/120 Hz or variable refresh rates and pausing automatically when backgrounded.
 */
@Composable
internal fun MotionPlaybackEffect(
    state: MotionPlaybackState,
    lifecycle: MotionForegroundState,
    enabled: Boolean = true,
) {
    val foreground = lifecycle.current
    var handledGeneration by remember(state, lifecycle) { mutableStateOf(foreground.pauseGeneration) }
    LaunchedEffect(state, lifecycle, foreground) {
        if (!foreground.inForeground || handledGeneration != foreground.pauseGeneration) state.pause()
        handledGeneration = foreground.pauseGeneration
    }
    LaunchedEffect(state, state.playing, state.playbackEpoch, lifecycle, foreground, handledGeneration, enabled) {
        if (!state.playing || !lifecycle.canAdvance(handledGeneration) || !enabled || state.totalFrames <= 1) return@LaunchedEffect
        var last = 0L
        var leftover = 0L
        var at = state.frame
        val epoch = state.playbackEpoch
        val generation = handledGeneration
        while (state.playing && epoch == state.playbackEpoch && lifecycle.canAdvance(generation)) {
            val now = withFrameNanos { it }
            if (!state.playing || epoch != state.playbackEpoch || !lifecycle.canAdvance(generation)) break
            if (last == 0L) {
                last = now
                continue
            }
            val (next, rest) = MotionPreviewClock.advanceAdaptive(at, state.totalFrames, now - last, leftover, state.fps)
            leftover = rest
            last = now
            if (next != at) {
                at = next
                state.advanceTo(next)
            }
            if (at >= state.lastFrame) break
        }
    }
}

/** Wasm has no synchronous resource read. Never cache an empty map frame on a cold import. */
@Composable
private fun motionMapReady(accountNamespace: String, renderer: MotionCompositionRenderer): Boolean {
    var ready by remember(accountNamespace, renderer) { mutableStateOf<Boolean?>(if (WorldMapData.isLoaded) true else null) }
    when (ready) {
        null -> {
            LaunchedEffect(accountNamespace, renderer) {
                ready = cancellableRunCatching { WorldMapData.ensureLoaded().isNotEmpty() }.getOrDefault(false)
            }
            LoadingState(tag = "motion-map-loading")
        }
        false -> RetryState(
            recoverableRead = true,
            error = UserFacingError(LocalUiStrings.current.text(UiTextWorld.EXPLORE_MAP_CATALOGUE_UNAVAILABLE)),
            onRetry = { ready = null },
            tag = "motion-map-unavailable", actionTag = "motion-map-retry", quiet = true,
        )
        true -> return true
    }
    return false
}

/**
 * Live in-app vector player for prepared MotionScript v2 compositions (60 fps).
 * No MP4 fetch, no native encoder, no codec dependency and no mobile export button (TV-541).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MotionCompositionPlayer(
    renderer: MotionCompositionRenderer,
    accountNamespace: String = "local",
    fps: Int = MotionOutputProfile.NATIVE_FPS,
    modifier: Modifier = Modifier,
    showNoExportNote: Boolean = true,
    previewHeightLimit: Dp? = null,
) {
    if (renderer.needsWorldMap && !motionMapReady(accountNamespace, renderer)) return
    key(accountNamespace, renderer) {
        val strings = LocalUiStrings.current
        val lifecycle = rememberMotionAppLifecycle()
        var systemReduced by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            val scale = coroutineContext[MotionDurationScale] ?: return@LaunchedEffect
            snapshotFlow { scale.scaleFactor }.collect { systemReduced = it == 0f }
        }
        var requestedReduced by remember { mutableStateOf(false) }
        var safeZone by remember { mutableStateOf(false) }
        var detailsExpanded by remember { mutableStateOf(false) }
        val reducedMotion = requestedReduced || systemReduced
        val playback = remember(renderer, fps) { MotionPlaybackState(renderer.totalFrames, fps) }
        MotionPlaybackEffect(playback, lifecycle = lifecycle, enabled = renderer.totalFrames > 0)

        val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
        val ratio = renderer.format.width.toFloat() / renderer.format.height.toFloat()
        val transcript = remember(renderer, playback.frame, reducedMotion) {
            renderer.transcriptAt(playback.frame, reducedMotion).joinToString(". ") { it.text }
        }

        BoxWithConstraints(modifier.fillMaxWidth().testTag("motion-v2-player")) {
            val sideBySide = maxWidth >= 760.dp
            val maximumWidth = previewHeightLimit?.times(ratio)
            val widePreviewWidth = minOf(400.dp, maxWidth * 0.53f, maximumWidth ?: 400.dp)
            val mobileHeight = if (windowHeight > 0.dp) (windowHeight - 292.dp).coerceAtLeast(160.dp) else 400.dp
            val mobilePreviewWidth = minOf(306.dp, mobileHeight * ratio, maxWidth, maximumWidth ?: 306.dp)

            @Composable
            fun PreviewSurface(maxPreviewWidth: Dp) {
                Column(Modifier.widthIn(max = maxPreviewWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(ratio)) {
                        MotionCompositionCanvas(
                            renderer = renderer,
                            frame = playback.frame,
                            reducedMotion = reducedMotion,
                            modifier = Modifier.fillMaxSize().testTag("motion-preview"),
                        )
                        if (safeZone) {
                            Canvas(Modifier.fillMaxSize()) {
                                val safe = MotionSafeArea.REELS_V1.bounds(size)
                                val dim = Color.Black.copy(alpha = 0.45f)
                                drawRect(dim, Offset.Zero, Size(size.width, safe.top))
                                drawRect(dim, Offset(0f, safe.bottom), Size(size.width, size.height - safe.bottom))
                                drawRect(dim, Offset(0f, safe.top), Size(safe.left, safe.height))
                                drawRect(dim, Offset(safe.right, safe.top), Size(size.width - safe.right, safe.height))
                            }
                        }
                    }
                    if (detailsExpanded && transcript.isNotBlank()) {
                        Text(
                            transcript,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("motion-scene-details"),
                        )
                    }
                }
            }

            @Composable
            fun Controls() {
                Column(
                    Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { playback.togglePlay() },
                            modifier = Modifier.testTag(if (playback.playing) "motion-pause" else "motion-play"),
                        ) {
                            Text(strings.text(if (playback.playing) UiTextMotion.PAUSE else UiTextMotion.PLAY))
                        }
                        Text(
                            strings.text(UiTextMotion.COUNTER, playback.timeLabel(), playback.durationLabel()),
                            modifier = Modifier.testTag("motion-counter"),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        TextButton(
                            onClick = { playback.replay() },
                            modifier = Modifier.testTag("motion-replay"),
                        ) {
                            Text(strings.text(UiTextMotion.REPLAY))
                        }
                    }
                    if (playback.lastFrame > 0) {
                        key(renderer) {
                            val sliderState = rememberSliderState(
                                value = playback.frame.toFloat(),
                                trackRange = 0f..playback.lastFrame.toFloat(),
                            )
                            LaunchedEffect(playback.frame) {
                                if (sliderState.value != playback.frame.toFloat()) {
                                    sliderState.value = playback.frame.toFloat()
                                }
                            }
                            Slider(
                                state = sliderState,
                                onValueChange = { value -> playback.seek(value.roundToInt()) },
                                modifier = Modifier.fillMaxWidth().testTag("motion-scrub").semantics {
                                    contentDescription = strings.text(UiTextMotion.SCRUB)
                                    stateDescription = playback.timeLabel()
                                },
                            )
                        }
                    }
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    ) {
                        FilterChip(
                            selected = reducedMotion,
                            enabled = !systemReduced,
                            onClick = { requestedReduced = !requestedReduced },
                            label = { Text(strings.text(UiTextMotion.REDUCED)) },
                            modifier = Modifier.testTag("motion-reduced"),
                        )
                        FilterChip(
                            selected = safeZone,
                            onClick = { safeZone = !safeZone },
                            label = { Text(strings.text(UiTextMotion.SAFE_ZONE)) },
                            modifier = Modifier.testTag("motion-safe-zone"),
                        )
                        TextButton(
                            onClick = { detailsExpanded = !detailsExpanded },
                            modifier = Modifier.testTag("motion-details-toggle"),
                        ) {
                            Text(strings.text(if (detailsExpanded) "motion.details.close" else "motion.details.open"))
                        }
                    }
                    if (systemReduced) {
                        Text(strings.text("motion.systemReduced"), style = MaterialTheme.typography.labelSmall)
                    }
                    if (showNoExportNote) {
                        Text(
                            strings.text(UiTextMotion.NO_EXPORT),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("motion-no-export"),
                        )
                    }
                }
            }

            if (sideBySide) {
                Row(
                    Modifier.align(Alignment.TopCenter).widthIn(max = widePreviewWidth * 2f + 24.dp)
                        .fillMaxWidth().testTag("motion-player"),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    PreviewSurface(widePreviewWidth)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Controls()
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().testTag("motion-player"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PreviewSurface(mobilePreviewWidth)
                    Controls()
                }
            }
        }
    }
}
