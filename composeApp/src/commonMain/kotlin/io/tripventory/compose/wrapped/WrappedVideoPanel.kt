package io.tripventory.compose.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionPreviewClock
import io.tripventory.compose.motion.MotionSafeArea
import io.tripventory.compose.motion.collectorFontFamily
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneRegistry
import io.tripventory.compose.motion.scenes.MotionSceneText
import io.tripventory.shared.domain.motion.story.StoryDuration
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedInput
import kotlin.math.roundToInt

internal enum class WrappedStudioTab { CARDS, VIDEO }

@Composable
internal fun WrappedVideoPanel(
    input: WrappedInput,
    year: Int?,
    format: WrappedFormat,
    rangeMode: Boolean,
    explorerRankEnabled: Boolean,
) {
    val strings = LocalUiStrings.current
    var duration by remember { mutableStateOf(StoryDuration.SHORT_15S) }
    var showNames by remember { mutableStateOf(false) }
    var reduced by remember { mutableStateOf(false) }
    var safeZone by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }
    var frame by remember { mutableIntStateOf(0) }
    val locale = strings.language.code
    val motionFormat = format.toMotion()
    val story = remember(input, year, locale, duration, motionFormat, explorerRankEnabled, rangeMode) {
        if (rangeMode) null else WrappedMotionAssembler.story(input, year, locale, duration, motionFormat, explorerRankEnabled)
    }
    val timeline = story?.timeline
    val total = timeline?.totalFrames ?: 0
    LaunchedEffect(year, duration, motionFormat, rangeMode) {
        playing = false
        frame = 0
    }
    LaunchedEffect(playing, total) {
        if (!playing || total <= 1) return@LaunchedEffect
        var last = 0L
        var leftover = 0L
        var at = frame
        while (true) {
            val now = withFrameNanos { it }
            if (last == 0L) {
                last = now
                continue
            }
            val (next, rest) = MotionPreviewClock.advance(at, total, now - last, leftover)
            leftover = rest
            last = now
            if (next != at) {
                at = next
                frame = next
            }
            if (at >= MotionPreviewClock.lastIndex(total)) {
                playing = false
                break
            }
        }
    }

    val focus = remember { FocusRequester() }
    fun togglePlay() {
        val last = MotionPreviewClock.lastIndex(total)
        if (frame >= last) frame = 0
        playing = !playing
        runCatching { focus.requestFocus() }
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().testTag("motion-studio")
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || total <= 0) return@onKeyEvent false
                val last = MotionPreviewClock.lastIndex(total)
                when (event.key) {
                    Key.Spacebar -> { togglePlay(); true }
                    Key.DirectionRight, Key.PageDown -> { playing = false; frame = MotionPreviewClock.step(frame, total, 10); true }
                    Key.DirectionLeft, Key.PageUp -> { playing = false; frame = MotionPreviewClock.step(frame, total, -10); true }
                    Key.MoveHome -> { playing = false; frame = 0; true }
                    Key.MoveEnd -> { playing = false; frame = last; true }
                    else -> false
                }
            }
            .focusRequester(focus).focusable(),
    ) {
        val sideBySide = maxWidth >= 840.dp
        @Composable
        fun LengthAndPreview() {
            WrappedFilterGroup(strings.text(UiTextMotion.GROUP_LENGTH)) {
                WrappedChip(strings.text(UiTextMotion.LENGTH_SHORT), StatIcons.Timer, duration == StoryDuration.SHORT_15S, "motion-length-15") {
                    duration = StoryDuration.SHORT_15S
                }
                WrappedChip(strings.text(UiTextMotion.LENGTH_STANDARD), StatIcons.Explore, duration == StoryDuration.STANDARD_30S, "motion-length-30") {
                    duration = StoryDuration.STANDARD_30S
                }
            }
            Text(
                strings.text(UiTextMotion.PRIVACY_STRICTER),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WrappedFilterGroup(strings.text(UiTextMotion.GROUP_PREVIEW)) {
                WrappedChip(strings.text(UiTextMotion.PRIVACY_NAMES), StatIcons.Shield, showNames, "motion-privacy-names") { showNames = !showNames }
                WrappedChip(strings.text(UiTextMotion.SAFE_ZONE), StatIcons.Straighten, safeZone, "motion-safe-zone") { safeZone = !safeZone }
                WrappedChip(strings.text(UiTextMotion.REDUCED), StatIcons.Public, reduced, "motion-reduced") { reduced = !reduced }
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when {
                rangeMode -> {
                    LengthAndPreview()
                    Text(strings.text(UiTextMotion.JOURNEY_ONLY), modifier = Modifier.testTag("motion-journey"))
                }
                story == null || timeline == null || total <= 0 -> {
                    LengthAndPreview()
                    Text(strings.text(UiTextMotion.EMPTY), modifier = Modifier.testTag("motion-empty"))
                }
                else -> {
                    val fonts = collectorFontFamily()
                    val last = MotionPreviewClock.lastIndex(total)
                    @Composable
                    fun Transport() {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { togglePlay() },
                                modifier = Modifier.testTag(if (playing) "motion-pause" else "motion-play"),
                            ) { Text(strings.text(if (playing) UiTextMotion.PAUSE else UiTextMotion.PLAY)) }
                            OutlinedButton(
                                onClick = { playing = false; frame = 0 },
                                modifier = Modifier.testTag("motion-replay"),
                            ) { Text(strings.text(UiTextMotion.REPLAY)) }
                        }
                    }
                    @Composable
                    fun Scrub() {
                        Text(
                            strings.text(UiTextMotion.COUNTER, frame + 1, total),
                            modifier = Modifier.testTag("motion-counter"),
                            style = MaterialTheme.typography.labelMedium,
                        )
                        key(total) {
                            val sliderState = rememberSliderState(value = frame.toFloat(), trackRange = 0f..last.toFloat())
                            LaunchedEffect(frame) { if (sliderState.value != frame.toFloat()) sliderState.value = frame.toFloat() }
                            Slider(
                                state = sliderState,
                                onValueChange = { value ->
                                    playing = false
                                    frame = value.roundToInt().coerceIn(0, last)
                                },
                                modifier = Modifier.fillMaxWidth().testTag("motion-scrub").semantics {
                                    stateDescription = strings.text(UiTextMotion.SCRUB)
                                },
                            )
                        }
                    }
                    @Composable
                    fun Notices() {
                        Text(strings.text(UiTextMotion.NO_EXPORT), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("motion-no-export"))
                        if (story.usesCachedReads) {
                            Text(strings.text(UiTextMotion.NOTICE_CACHED), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("motion-cached"))
                        }
                        if (story.fallback) {
                            Text(strings.text(UiTextMotion.FALLBACK), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("motion-fallback"))
                        }
                    }
                    if (sideBySide) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.Top) {
                            Column(Modifier.widthIn(max = 420.dp).weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                MotionPreviewCanvas(story, frame, format, fonts, reduced, safeZone)
                                Scrub()
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                LengthAndPreview()
                                Notices()
                                Transport()
                            }
                        }
                    } else {
                        LengthAndPreview()
                        Notices()
                        Box(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
                            MotionPreviewCanvas(story, frame, format, fonts, reduced, safeZone)
                            // Sit above the global capture FAB on phone (20.dp + 56.dp) plus a little air.
                            Box(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 12.dp, bottom = 88.dp)) {
                                Transport()
                            }
                        }
                        Scrub()
                    }
                }
            }
        }
    }
}

@Composable
private fun MotionPreviewCanvas(
    story: WrappedMotionStory,
    frame: Int,
    format: WrappedFormat,
    fonts: FontFamily,
    reduced: Boolean,
    safeZone: Boolean,
) {
    val strings = LocalUiStrings.current
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val text = remember(strings) {
        MotionSceneText { key, _ -> strings.text(key).takeUnless { it == key } }
    }
    val env = remember(text, measurer, density, fonts, direction) {
        MotionSceneEnvironment(text, measurer, density, fonts, direction)
    }
    val registry = remember(env) { MotionSceneRegistry.preview(env) }
    val timeline = story.timeline ?: return
    val script = story.script ?: return
    val snapshot = story.preview.snapshot
    val motion = if (reduced) CollectorMotion.REDUCED else CollectorMotion.STANDARD
    val ratio = format.widthPx.toFloat() / format.heightPx
    BoxWithConstraints(Modifier.widthIn(max = 420.dp).fillMaxWidth().aspectRatio(ratio).testTag("motion-preview")) {
        Canvas(Modifier.fillMaxSize()) {
            timeline.activeAt(frame).forEach { active ->
                val input = MotionFrameInput.of(active, script.format, script.locale, script.seed, snapshot, motion)
                registry.draw(this, input)
            }
            if (safeZone) {
                val safe = MotionSafeArea.REELS_V1.bounds(size)
                val dim = Color.Black.copy(alpha = 0.45f)
                drawRect(dim, Offset.Zero, Size(size.width, safe.top))
                drawRect(dim, Offset(0f, safe.bottom), Size(size.width, size.height - safe.bottom))
                drawRect(dim, Offset(0f, safe.top), Size(safe.left, safe.height))
                drawRect(dim, Offset(safe.right, safe.top), Size(size.width - safe.right, safe.height))
            }
        }
    }
}
