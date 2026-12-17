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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.motion.map.MotionMapAudience
import io.tripventory.compose.motion.map.MotionMapCountry
import io.tripventory.compose.motion.map.MotionMapSpec
import io.tripventory.compose.motion.scenes.MotionFlagMeta
import io.tripventory.compose.motion.scenes.MotionFlagMetaSource
import io.tripventory.compose.motion.scenes.MotionMapSpecSource
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionFrameRegistry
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
    var reduced by remember { mutableStateOf(false) }
    var safeZone by remember { mutableStateOf(false) }
    var showGeography by remember(input) { mutableStateOf(false) }
    var atlas by remember { mutableStateOf<List<WorldMapRing>>(emptyList()) }
    LaunchedEffect(showGeography) {
        if (showGeography && atlas.isEmpty()) {
            atlas = cancellableRunCatching { WorldMapData.ensureLoaded() }.getOrNull().orEmpty()
        }
    }
    val locale = strings.language.code
    val motionFormat = format.toMotion()
    val story = remember(input, year, locale, duration, motionFormat, explorerRankEnabled, rangeMode, showGeography, atlas) {
        if (rangeMode) null else WrappedMotionAssembler.story(input, year, locale, duration, motionFormat, explorerRankEnabled,
            showGeography = showGeography, atlasAvailable = atlas.isNotEmpty())
    }
    val timeline = story?.timeline
    val total = timeline?.totalFrames ?: 0
    var playing by remember(story) { mutableStateOf(false) }
    var frame by remember(story) { mutableIntStateOf(0) }
    var playbackEpoch by remember(story) { mutableIntStateOf(0) }
    val fonts = collectorFontFamily()
    val registry = rememberPreviewRegistry(fonts, story, atlas)
    val motion = if (reduced) CollectorMotion.REDUCED else CollectorMotion.STANDARD
    val unsupported = remember(story, registry, motion) {
        story?.script?.let { script ->
            MotionSceneRegistry.preflight(script.scenes, story.preview.snapshot, script.format, motion, registry)
        }
    }
    LaunchedEffect(playing, story, playbackEpoch, unsupported) {
        if (!playing || total <= 1 || unsupported != null) return@LaunchedEffect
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
        if (total <= 1 || unsupported != null) return
        if (frame >= last) {
            frame = 0
            playbackEpoch++
        }
        playing = !playing
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().testTag("motion-studio")
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || total <= 0 || unsupported != null) return@onKeyEvent false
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
                WrappedChip(strings.text("motion.geo.toggle"), StatIcons.Public, showGeography, "motion-geography") { showGeography = !showGeography }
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
                story == null || timeline == null || total <= 0 || unsupported != null -> {
                    LengthAndPreview()
                    Text(strings.text(UiTextMotion.EMPTY), modifier = Modifier.testTag("motion-empty"))
                }
                else -> {
                    val last = MotionPreviewClock.lastIndex(total)
                    @Composable
                    fun Transport() {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { togglePlay() },
                                modifier = Modifier.testTag(if (playing) "motion-pause" else "motion-play"),
                            ) { Text(strings.text(if (playing) UiTextMotion.PAUSE else UiTextMotion.PLAY)) }
                            OutlinedButton(
                                onClick = { frame = 0; playbackEpoch++; playing = true },
                                modifier = Modifier.testTag("motion-replay"),
                            ) { Text(strings.text(UiTextMotion.REPLAY)) }
                        }
                    }
                    @Composable
                    fun Scrub() {
                        Text(
                            strings.text(UiTextMotion.COUNTER, playbackTime(frame, total), playbackTime(total, total)),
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
                                    contentDescription = strings.text(UiTextMotion.SCRUB)
                                     stateDescription = playbackTime(frame, total)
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
                            MotionPreviewCanvas(story, frame, format, registry, motion, safeZone)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                LengthAndPreview()
                                Notices()
                                Transport()
                                Scrub()
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            MotionPreviewCanvas(story, frame, format, registry, motion, safeZone)
                            Transport()
                        }
                        Scrub()
                        LengthAndPreview()
                        Notices()
                    }
                }
            }
        }
    }
}

private fun playbackTime(frame: Int, total: Int): String {
    val seconds = (if (frame >= MotionPreviewClock.lastIndex(total)) total else frame) / MotionPreviewClock.FPS
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

@Composable
private fun rememberPreviewRegistry(fonts: FontFamily, story: WrappedMotionStory?, atlas: List<WorldMapRing>): MotionFrameRegistry {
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
    return remember(env, story, atlas) {
        val countries = story?.preview?.geography.orEmpty().map { MotionMapCountry(it.mapKey) }
        val flags = story?.flagCountries.orEmpty()
        MotionSceneRegistry.preview(
            env,
            flags = MotionFlagMetaSource { id -> flags[id]?.let { MotionFlagMeta(it.mapKey, it.flagAssetKey, it.flagEmoji, name = it.name) } },
            maps = MotionMapSpecSource { input ->
                if (countries.isEmpty() || story?.script?.privacy?.showNames != true) null
                else MotionMapSpec(MotionMapAudience.PERSONAL_AGGREGATE, countries, redactNames = true, fitToCountries = false)
            },
            rings = { atlas },
        )
    }
}

@Composable
private fun MotionPreviewCanvas(
    story: WrappedMotionStory,
    frame: Int,
    format: WrappedFormat,
    registry: MotionFrameRegistry,
    motion: CollectorMotion,
    safeZone: Boolean,
) {
    val strings = LocalUiStrings.current
    val timeline = story.timeline ?: return
    val script = story.script ?: return
    val snapshot = story.preview.snapshot
    val factIndex = remember(snapshot) { snapshot.facts.associateBy { it.id } }
    val activeScenes = timeline.activeAt(frame)
    val accessibleText = remember(story, activeScenes.map { it.timelineScene.index }, strings) {
        activeScenes.flatMap { active ->
            val scene = active.timelineScene.scene
            listOfNotNull(scene.headlineKeyOrNull?.let { strings.text(it) }) +
                scene.factRefList.mapNotNull { factIndex[it] }.map { fact ->
                    val country = story.flagCountries[fact.id]
                    if (country != null) country.name else {
                        val label = fact.label ?: fact.labelKey?.let { strings.text(it) }.orEmpty()
                        "$label: ${io.tripventory.compose.motion.scenes.MotionNumberFormat.display(fact, script.locale, 1000)}"
                    }
                }
        }.plus(if (activeScenes.any { it.timelineScene.scene is io.tripventory.shared.domain.motion.MotionScene.MapSequence })
            story.preview.geography.map { it.name } else emptyList()).distinct().joinToString(". ")
    }
    val ratio = format.widthPx.toFloat() / format.heightPx
    Box(Modifier.widthIn(max = 260.dp).fillMaxWidth().aspectRatio(ratio).testTag("motion-preview").semantics {
        contentDescription = accessibleText
    }) {
        Canvas(Modifier.fillMaxSize()) {
            drawRect(Color(0xFF06222E))
            val visible = if (motion == CollectorMotion.REDUCED) {
                listOfNotNull(activeScenes.maxByOrNull { it.opacityPermille })
            } else activeScenes
            visible.forEach { active ->
                val resolved = if (motion == CollectorMotion.REDUCED) active.copy(opacityPermille = 1000) else active
                val input = MotionFrameInput.of(resolved, script.format, script.locale, script.seed, snapshot, motion, factIndex)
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
