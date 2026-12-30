package io.tripventory.compose.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.countries.CountryCategorySelection
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.motion.CollectorMotion
import io.tripventory.compose.motion.MotionFrameInput
import io.tripventory.compose.motion.MotionFrameRegistry
import io.tripventory.compose.motion.MotionPreviewClock
import io.tripventory.compose.motion.MotionSafeArea
import io.tripventory.compose.motion.collectorFontFamily
import io.tripventory.compose.motion.export.WrappedMotionExportController
import io.tripventory.compose.motion.export.WrappedMotionExportEnvironment
import io.tripventory.compose.motion.export.WrappedMotionExportPanel
import io.tripventory.compose.motion.map.MotionMapAudience
import io.tripventory.compose.motion.map.MotionMapCountry
import io.tripventory.compose.motion.map.MotionMapSpec
import io.tripventory.compose.motion.motionPreviewLayers
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.motion.scenes.FlagGridScene
import io.tripventory.compose.motion.scenes.HookScene
import io.tripventory.compose.motion.scenes.MotionFlagMeta
import io.tripventory.compose.motion.scenes.MotionFlagMetaSource
import io.tripventory.compose.motion.scenes.MotionMapSpecSource
import io.tripventory.compose.motion.scenes.MotionNumberFormat
import io.tripventory.compose.motion.scenes.MotionRevealMeta
import io.tripventory.compose.motion.scenes.MotionRevealMetaSource
import io.tripventory.compose.motion.scenes.MotionSceneEnvironment
import io.tripventory.compose.motion.scenes.MotionSceneRegistry
import io.tripventory.compose.motion.scenes.MotionSceneText
import io.tripventory.compose.rememberSaveBinaryFile
import io.tripventory.shared.domain.motion.MotionFact
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.story.StoryDuration
import io.tripventory.shared.domain.wrapped.WrappedFormat
import io.tripventory.shared.domain.wrapped.WrappedInput
import kotlin.time.Clock
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

internal enum class WrappedStudioTab { CARDS, VIDEO, EDITORIAL }

internal enum class WrappedAtlasStatus { IDLE, LOADING, READY, FAILED }

internal data class WrappedReducedMotionControl(val selected: Boolean, val enabled: Boolean)

internal fun wrappedReducedMotionControl(requested: Boolean, systemReduced: Boolean) =
    WrappedReducedMotionControl(selected = requested || systemReduced, enabled = !systemReduced)

/** Only report missing geometry after a successful atlas load; failures have their own retry notice. */
internal fun wrappedGeographyNotice(story: WrappedMotionStory, showGeography: Boolean, status: WrappedAtlasStatus, atlasKeys: Set<String>): String? = when {
    !showGeography -> null
    story.preview.geography.isEmpty() -> "motion.geo.unavailable"
    status == WrappedAtlasStatus.READY && story.hasMissingAtlasGeometry(atlasKeys) -> "motion.geo.partialAtlas"
    else -> null
}

internal data class WrappedVideoPreferences(
    val duration: StoryDuration = StoryDuration.SHORT_15S,
    val reduced: Boolean = false,
    val safeZone: Boolean = false,
    val showGeography: Boolean = false,
)

@Composable
internal fun WrappedVideoPanel(
    input: WrappedInput,
    year: Int?,
    format: WrappedFormat,
    rangeMode: Boolean,
    explorerRankEnabled: Boolean,
    preferences: WrappedVideoPreferences,
    onPreferencesChange: (WrappedVideoPreferences) -> Unit,
    settings: @Composable () -> Unit,
    accountNamespace: String = "local",
    exportEnvironment: WrappedMotionExportEnvironment? = null,
    hostExportController: WrappedMotionExportController? = null,
    saveExportFile: ((fileName: String, mimeType: String, bytes: ByteArray, share: Boolean) -> Boolean)? = null,
    storyContext: io.tripventory.shared.domain.motion.StoryContext? = null,
    storyApi: io.tripventory.compose.TravelDataApi? = null,
) {
    val strings = LocalUiStrings.current
    val (duration, reduced, safeZone) = preferences
    val showGeography = storyContext == null && preferences.showGeography
    var systemReduced by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[MotionDurationScale] ?: return@LaunchedEffect
        snapshotFlow { scale.scaleFactor }.collect { systemReduced = it == 0f }
    }
    var atlas by remember { mutableStateOf<List<WorldMapRing>>(emptyList()) }
    var atlasStatus by remember { mutableStateOf(WrappedAtlasStatus.IDLE) }
    var atlasAttempt by remember { mutableIntStateOf(0) }
    val preparingGeography = showGeography &&
        (atlasStatus == WrappedAtlasStatus.IDLE || atlasStatus == WrappedAtlasStatus.LOADING)
    LaunchedEffect(showGeography, atlasAttempt) {
        if (showGeography && atlasStatus != WrappedAtlasStatus.READY) {
            atlasStatus = WrappedAtlasStatus.LOADING
            atlas = cancellableRunCatching { WorldMapData.ensureLoaded() }.getOrNull().orEmpty()
            atlasStatus = if (atlas.isEmpty()) WrappedAtlasStatus.FAILED else WrappedAtlasStatus.READY
        }
    }
    val visibleAtlas = remember(atlas, input.motionCoverage.countryDefinition) {
        val selection = CountryCategorySelection(input.motionCoverage.countryDefinition?.categories.orEmpty())
        WorldMapData.visibleRings(includeUkConstituents = selection.includeUkConstituents,
            sourceRings = atlas, expandedGroups = selection.isoExpandedGroups,
            includeDisputedOverlays = selection.includeDisputedOverlays)
    }
    val atlasKeys = remember(visibleAtlas) { visibleAtlas.mapTo(hashSetOf()) { it.countryKey } }
    val locale = strings.language.code
    val motionFormat = format.toMotion()
    val currentYear = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).year }
    val focusManager = LocalFocusManager.current
    var sampleOpen by remember { mutableStateOf(false) }
    var sampleAttempt by remember { mutableIntStateOf(0) }
    val sampleLoad = if (sampleOpen) rememberMiniatureLoad(locale, motionFormat, sampleAttempt) else null
    val sample = (sampleLoad as? MiniatureLoad.Ready)?.preview
    var selectionAttempt by remember(storyContext) { mutableIntStateOf(0) }
    var selection by remember(accountNamespace, storyContext, locale, storyApi, selectionAttempt) {
        mutableStateOf<io.tripventory.shared.domain.motion.MotionFactSnapshot?>(null)
    }
    var selectionFailed by remember(accountNamespace, storyContext, locale, storyApi, selectionAttempt) { mutableStateOf(false) }
    LaunchedEffect(accountNamespace, storyContext, locale, storyApi, selectionAttempt) {
        if (storyContext == null) return@LaunchedEffect
        selection = io.tripventory.compose.cancellableRunCatching {
            val raw = storyApi?.motionExportFacts(null, locale, storyContext.kind.name, storyContext.ref)?.snapshot
                ?: return@cancellableRunCatching null
            io.tripventory.shared.domain.motion.MotionFactValidator.decodeCanonical(raw.toString()).takeIf {
                it.locale == locale && it.purpose == io.tripventory.shared.domain.motion.MotionPurpose.PERSONAL_PRIVATE &&
                    it.privacy == io.tripventory.shared.domain.motion.MotionPrivacyPolicy() &&
                    it.facts.isNotEmpty() && it.facts.all { fact ->
                        fact.scope.kind == io.tripventory.shared.domain.motion.MotionFactScopeKind.CURRENT
                    } && io.tripventory.shared.domain.motion.MotionFactValidator.validate(it).isEmpty()
            }
        }.getOrNull()
        selectionFailed = selection == null
    }
    val personalStory = remember(input, year, locale, duration, motionFormat, explorerRankEnabled, rangeMode, showGeography, atlas, preparingGeography, currentYear, storyContext, selection) {
        if ((storyContext != null && selection == null) || preparingGeography || (rangeMode && storyContext?.kind != io.tripventory.shared.domain.motion.StoryContextKind.SELECTED_ACTIVITIES)) null
        else WrappedMotionAssembler.story(input, year, locale, duration, motionFormat, explorerRankEnabled,
            showGeography = showGeography, atlasAvailable = visibleAtlas.isNotEmpty(), atlasKeys = atlasKeys, currentYear = currentYear,
            storyContext = storyContext, selectedFacts = selection)
    }
    val story = if (sampleOpen) sample?.story else personalStory
    val exportScope = rememberCoroutineScope()
    val defaultSaveFile = rememberSaveBinaryFile()
    val effectiveSaveFile = saveExportFile ?: defaultSaveFile
    // The production host owns the store for the entire app session. A standalone
    // synthetic environment remains available for isolated UI/controller tests.
    val localExportController = remember(exportEnvironment, hostExportController) {
        if (hostExportController == null) exportEnvironment?.let { WrappedMotionExportController(exportScope, it) }
        else null
    }
    val exportController = hostExportController ?: localExportController
    val exportState = exportController?.state?.collectAsState()?.value
        ?.takeIf { exportController?.belongsToAccount(accountNamespace) == true }
    // A mount is one bounded retry if root authorization was offline/unresolved.
    // The controller fast-paths the same authorized or already-in-flight account.
    LaunchedEffect(exportController, accountNamespace) {
        exportController?.syncAccount(accountNamespace)
    }
    DisposableEffect(exportController, localExportController) {
        onDispose {
            if (localExportController != null) localExportController.close()
            else exportController?.cancelRender()
        }
    }
    LaunchedEffect(exportController, accountNamespace, personalStory, motionFormat, year, locale) {
        exportController?.updateSelection(personalStory, motionFormat, year, locale)
    }
    val timeline = story?.timeline
    val total = timeline?.totalFrames ?: 0
    var playing by remember(story) { mutableStateOf(false) }
    var frame by remember(story) { mutableIntStateOf(0) }
    var playbackEpoch by remember(story) { mutableIntStateOf(0) }
    var expandedPreview by remember { mutableStateOf(false) }
    var detailsExpanded by remember(story) { mutableStateOf(false) }
    var settingsExpanded by remember { mutableStateOf(false) }
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }
    val fonts = collectorFontFamily()
    val registry = rememberPreviewRegistry(fonts, story, visibleAtlas, safeZone, sample)
    val reducedControl = wrappedReducedMotionControl(reduced, systemReduced)
    val motion = if (reducedControl.selected) CollectorMotion.REDUCED else CollectorMotion.STANDARD
    val lifecycle = rememberMotionAppLifecycle()
    val foreground = lifecycle.current
    var handledGeneration by remember(lifecycle, story) { mutableStateOf(foreground.pauseGeneration) }
    val unsupported = remember(story, registry, motion) {
        story?.script?.let { script ->
            MotionSceneRegistry.preflight(script.scenes, story.renderSnapshot, script.format, motion, registry)
        }
    }
    LaunchedEffect(lifecycle, foreground, story) {
        if ((!foreground.inForeground || handledGeneration != foreground.pauseGeneration) && playing) {
            playing = false
            playbackEpoch++
        }
        handledGeneration = foreground.pauseGeneration
    }
    LaunchedEffect(playing, story, playbackEpoch, unsupported, lifecycle, foreground, handledGeneration) {
        if (!playing || !lifecycle.canAdvance(handledGeneration) || total <= 1 || unsupported != null) return@LaunchedEffect
        var last = 0L
        var leftover = 0L
        var at = frame
        val epoch = playbackEpoch
        val generation = handledGeneration
        while (playing && epoch == playbackEpoch && lifecycle.canAdvance(generation)) {
            val now = withFrameNanos { it }
            if (!playing || epoch != playbackEpoch || !lifecycle.canAdvance(generation)) break
            if (last == 0L) {
                last = now
                continue
            }
            val (next, rest) = MotionPreviewClock.advanceAdaptive(at, total, now - last, leftover, MotionPreviewClock.FPS)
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
    var keyboardFocused by remember { mutableStateOf(false) }
    var keyboardInitialized by remember { mutableStateOf(false) }
    fun togglePlay() {
        val last = MotionPreviewClock.lastIndex(total)
        if (total <= 1 || unsupported != null) return
        if (frame >= last) {
            frame = 0
            playbackEpoch++
            playing = true
        } else playing = !playing
    }
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("motion-studio")) {
        val sideBySide = maxWidth >= 760.dp
        val mobileRatio = format.widthPx.toFloat() / format.heightPx
        val wideHeight = if (windowHeight > 0.dp) (windowHeight - 400.dp).coerceAtLeast(480.dp) else 640.dp
        val widePreviewWidth = if (expandedPreview) minOf(520.dp, maxWidth * 0.5f) else minOf(420.dp, wideHeight * mobileRatio, maxWidth * 0.42f)
        // Keep a complete portrait frame and transport together on ordinary phone viewports.
        // On very small windows, preserve a useful minimum and allow the page to scroll.
        // The player under the frame is 112 dp high, and iOS keeps up to 96 dp of the window for its own bars.
        val reservedHeight = if (expandedPreview) 314.dp else 352.dp
        val mobileHeight = if (windowHeight > 0.dp) (windowHeight - reservedHeight).coerceAtLeast(160.dp) else 400.dp
        val mobilePreviewWidth = minOf(if (expandedPreview) 340.dp else 306.dp, mobileHeight * mobileRatio, maxWidth)
        @Composable
        fun ReducedControl() {
            WrappedChip(strings.text(UiTextMotion.REDUCED), null, reducedControl.selected, "motion-reduced", enabled = reducedControl.enabled) {
                onPreferencesChange(preferences.copy(reduced = !reduced))
            }
        }
        @Composable
        fun SampleControls() {
            Text(strings.text("motion.mini.note"), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("motion-mini-note"))
            if (sample != null) ReducedControl()
            OutlinedButton(onClick = {
                focusManager.clearFocus(force = true)
                sampleOpen = false
            }, modifier = Modifier.fillMaxWidth().testTag("motion-mini-close")) {
                Text(strings.text("motion.mini.close"))
            }
        }
        @Composable
        fun LengthAndPreview() {
            WrappedFilterGroup(strings.text(UiTextMotion.GROUP_LENGTH)) {
                WrappedChip(strings.text(UiTextMotion.LENGTH_SHORT), null, duration == StoryDuration.SHORT_15S, "motion-length-15") {
                    onPreferencesChange(preferences.copy(duration = StoryDuration.SHORT_15S))
                }
                WrappedChip(strings.text(UiTextMotion.LENGTH_STANDARD), null, duration == StoryDuration.STANDARD_30S, "motion-length-30") {
                    onPreferencesChange(preferences.copy(duration = StoryDuration.STANDARD_30S))
                }
            }
            Text(
                strings.text(UiTextMotion.PRIVACY_STRICTER),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            WrappedFilterGroup(strings.text(UiTextMotion.GROUP_PREVIEW)) {
                if (storyContext == null) WrappedChip(strings.text("motion.geo.toggle"), null, showGeography, "motion-geography") {
                    if (!showGeography && atlasStatus != WrappedAtlasStatus.READY) atlasStatus = WrappedAtlasStatus.LOADING
                    onPreferencesChange(preferences.copy(showGeography = !showGeography))
                }
                WrappedChip(strings.text(UiTextMotion.SAFE_ZONE), null, safeZone, "motion-safe-zone") { onPreferencesChange(preferences.copy(safeZone = !safeZone)) }
                ReducedControl()
            }
            if (showGeography && atlasStatus == WrappedAtlasStatus.FAILED) {
                Text(strings.text("motion.geo.partialAtlas"), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    atlasStatus = WrappedAtlasStatus.LOADING
                    atlasAttempt++
                }, modifier = Modifier.testTag("motion-atlas-retry")) { Text(strings.text(UiText.STATE_RETRY)) }
            }
            if (systemReduced) Text(strings.text("motion.systemReduced"), style = MaterialTheme.typography.labelSmall)
        }
        @Composable
        fun VideoSettings(forceExpanded: Boolean = false, secondaryActions: @Composable () -> Unit = {}) {
            @Composable
            fun Groups() {
                settings()
                LengthAndPreview()
                secondaryActions()
                OutlinedButton(onClick = {
                    focusManager.clearFocus(force = true)
                    expandedPreview = false
                    settingsExpanded = false
                    sampleOpen = true
                }, modifier = Modifier.fillMaxWidth().testTag("motion-mini-open")) {
                    Text(strings.text("motion.mini.open"))
                }
            }
            // Beside the picture there is room for the settings; a phone folds them under it.
            if (forceExpanded || sideBySide) WrappedFilterCard(Modifier.testTag("wrapped-controls")) { Groups() }
            else {
                val state = strings.text(if (settingsExpanded) "motion.settings.close" else "motion.settings.open")
                StudioDrawer(strings.text("motion.settings.open"), TripventoryIcons.Tune, settingsExpanded, "motion-settings-toggle",
                    onToggle = { settingsExpanded = !settingsExpanded }, state = state) {
                    Column(Modifier.fillMaxWidth().testTag("wrapped-controls"), verticalArrangement = Arrangement.spacedBy(14.dp)) { Groups() }
                }
            }
        }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // A small, stable focus target above the preview avoids scrolling a full-height canvas
            // into view. Scope shortcuts to this target, not the slider or focused action buttons.
            @Composable
            fun KeyboardTarget(timeline: io.tripventory.shared.domain.motion.MotionTimeline) {
                Text(
                    strings.text("motion.keysHint"),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (keyboardFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier.testTag("motion-keyboard")
                        .focusRequester(focus)
                        .onFocusChanged { keyboardFocused = it.isFocused }
                        .onKeyEvent { event ->
                            if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                            fun seek(target: Int) {
                                playing = false
                                playbackEpoch++
                                frame = MotionPreviewClock.clamp(target, total)
                            }
                            when (event.key) {
                                Key.Spacebar -> { togglePlay(); true }
                                Key.DirectionRight -> { seek(frame + 10); true }
                                Key.DirectionLeft -> { seek(frame - 10); true }
                                Key.PageDown, Key.PageUp -> {
                                    val index = timeline.scenes.indexOfLast { frame >= it.startFrame + it.overlapFrames }.coerceAtLeast(0)
                                    val target = index + if (event.key == Key.PageDown) 1 else -1
                                    if (target in timeline.scenes.indices) seek(MotionPreviewClock.presentationFrame(timeline, target))
                                    true
                                }
                                Key.MoveHome -> { seek(0); true }
                                Key.MoveEnd -> { seek(MotionPreviewClock.lastIndex(total)); true }
                                else -> false
                            }
                        }
                        .pointerInput(focus) { detectTapGestures { focus.requestFocus() } }
                        .focusable()
                        .border(1.dp, if (keyboardFocused) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else Color.Transparent, RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
                // Entering Video puts keyboard focus at the top; changes to an already-ready
                // story must not steal focus from its setting controls.
                LaunchedEffect(Unit) {
                    if (!keyboardInitialized) {
                        keyboardInitialized = true
                        focus.requestFocus()
                    }
                }
            }
            when {
                sampleLoad == MiniatureLoad.Loading -> {
                    Text(strings.text("motion.geo.preparing"))
                    SampleControls()
                }
                sampleLoad == MiniatureLoad.Failed || (sampleOpen && unsupported != null) -> {
                    Text(strings.text("motion.unsupported"))
                    TextButton(onClick = { focusManager.clearFocus(force = true); sampleAttempt++ }) {
                        Text(strings.text(UiText.STATE_RETRY))
                    }
                    SampleControls()
                }
                !sampleOpen && storyContext != null && selection == null -> {
                    Text(strings.text(if (selectionFailed) UiText.GENERIC_ERROR else UiText.STATE_LOADING))
                    if (selectionFailed) TextButton(onClick = { selectionAttempt++ }) {
                        Text(strings.text(UiText.STATE_RETRY))
                    }
                }
                !sampleOpen && rangeMode && storyContext == null -> {
                    VideoSettings(forceExpanded = true)
                    Text(strings.text(UiTextMotion.JOURNEY_ONLY), modifier = Modifier.testTag("motion-journey"))
                }
                !sampleOpen && preparingGeography -> {
                    Text(strings.text("motion.geo.preparing"), modifier = Modifier.testTag("motion-preparing"))
                    VideoSettings(forceExpanded = true)
                }
                story == null || timeline == null || total <= 0 || unsupported != null -> {
                    VideoSettings(forceExpanded = true)
                    Text(strings.text(if (unsupported == null) UiTextMotion.EMPTY else "motion.unsupported"),
                        modifier = Modifier.testTag("motion-empty"))
                }
                else -> {
                    val last = MotionPreviewClock.lastIndex(total)
                    fun seekTo(target: Int) {
                        playing = false
                        playbackEpoch++
                        frame = target.coerceIn(0, last)
                    }
                    val chapters = remember(timeline) { timeline.scenes.map { it.startFrame.toFloat() / total } }
                    val time by rememberFilmValue(story, total) { playbackTime(frame, total) }
                    @Composable
                    fun PlayerControls(modifier: Modifier = Modifier) = key(story) {
                        StudioTransport(
                            tag = "motion", playing = playing, frame = { frame }, lastFrame = last, modifier = modifier,
                            time = strings.text(UiTextMotion.COUNTER, time, playbackTime(total, total)), position = time, chapters = chapters,
                            onToggle = { togglePlay() }, onSeek = { seekTo(it) },
                            onReplay = { frame = 0; playbackEpoch++; playing = true },
                        ) {
                            if (sample == null) StudioIconAction(if (expandedPreview) TripventoryIcons.Collapse else TripventoryIcons.Expand,
                                strings.text(if (expandedPreview) "motion.preview.compact" else "motion.preview.expand"), "motion-expand") { expandedPreview = !expandedPreview }
                        }
                    }
                    @Composable
                    fun Notices() {
                        val historyNotice = when {
                            story.usesCachedReads && story.preview.incomplete -> "motion.notice.cachedIncomplete"
                            story.usesCachedReads -> UiTextMotion.NOTICE_CACHED
                            story.preview.incomplete -> UiTextMotion.NOTICE_INCOMPLETE
                            else -> null
                        }
                        historyNotice?.let {
                            StudioNote(strings.text(it), "motion-history-notice", warning = true)
                        }
                        wrappedGeographyNotice(story, showGeography, atlasStatus, atlasKeys)?.let { notice ->
                            StudioNote(strings.text(notice), "motion-geography-notice")
                        }
                        if (duration == StoryDuration.STANDARD_30S && story.prefersShortRecap) {
                            Text(strings.text("motion.shortRecommended"), style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = { onPreferencesChange(preferences.copy(duration = StoryDuration.SHORT_15S)) },
                                modifier = Modifier.testTag("motion-use-short")) { Text(strings.text(UiTextMotion.LENGTH_SHORT)) }
                        }
                        if (story.fallback) {
                            StudioNote(strings.text(UiTextMotion.FALLBACK), "motion-fallback")
                        }
                    }
                    @Composable
                    fun SecondaryActions() {
                        TextButton(onClick = { detailsExpanded = !detailsExpanded }, modifier = Modifier.testTag("motion-details-toggle")) {
                            Text(strings.text(if (detailsExpanded) "motion.details.close" else "motion.details.open"))
                        }
                        if (exportState?.visible != true) {
                            StudioNote(strings.text(UiTextMotion.NO_EXPORT), "motion-no-export")
                        }
                    }
                    @Composable
                    fun ExportControls() {
                        val currentExportState = exportState ?: return
                        val controller = exportController ?: return
                        if (!currentExportState.visible) return
                        val exportStory = personalStory ?: return
                        WrappedMotionExportPanel(
                            state = currentExportState,
                            onAcceptLegacyChange = { controller.setLegacyResampleAccepted(it) },
                            onRender = { controller.startRender(exportStory, year, locale, motionFormat, isRetry = false) },
                            onCancel = { controller.cancelRender() },
                            onRetry = { controller.startRender(exportStory, year, locale, motionFormat, isRetry = true) },
                            onSave = { exportScope.launch { controller.deliverArtifact(share = false, effectiveSaveFile) } },
                            onShare = { exportScope.launch { controller.deliverArtifact(share = true, effectiveSaveFile) } },
                            onDelete = { exportScope.launch { controller.deleteManagedArtifact() } },
                        )
                    }
                    @Composable
                    fun Options() {
                        if (sample != null) {
                            SampleControls()
                        } else {
                            ExportControls()
                            VideoSettings { SecondaryActions() }
                            Notices()
                        }
                    }
                    @Composable
                    fun Picture(width: Dp) = MotionPreviewCanvas(story, { frame }, format, registry, motion, safeZone,
                        width, showDetails = detailsExpanded, sample = sample, onClick = { togglePlay() })
                    if (sideBySide) {
                        Row(Modifier.fillMaxWidth().testTag("motion-player"), horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                            StudioStage(widePreviewWidth) {
                                KeyboardTarget(timeline)
                                Picture(widePreviewWidth)
                                PlayerControls()
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(16.dp)) { Options() }
                        }
                    } else {
                        StudioStage(null, Modifier.testTag("motion-player")) {
                            Picture(mobilePreviewWidth)
                            PlayerControls()
                        }
                        Options()
                    }
                }
            }
        }
    }
}

private fun playbackTime(frame: Int, total: Int): String =
    MotionPreviewClock.playbackTime(frame, total, MotionPreviewClock.FPS)

@Composable
private fun rememberPreviewRegistry(
    fonts: FontFamily, story: WrappedMotionStory?, atlas: List<WorldMapRing>, safeZone: Boolean, sample: MiniaturePreview?,
): MotionFrameRegistry {
    val strings = LocalUiStrings.current
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val text = remember(strings) {
        MotionSceneText { key, _ -> strings.text(key).takeUnless { it == key } }
    }
    val env = remember(text, measurer, density, fonts, direction, safeZone) {
        MotionSceneEnvironment(text, measurer, density, fonts, direction, studioLayout = !safeZone)
    }
    return remember(env, story, atlas, sample) {
        if (sample == null) wrappedPreviewRegistry(env, story, atlas)
        else MotionSceneRegistry.miniatures(env, sample.placeFact, sample.drawing, sample.atlasFact, sample.atlas, sample.rings)
    }
}

/** Production assembly shared with the JVM integration test; no user data is fetched here. */
internal fun wrappedPreviewRegistry(
    env: MotionSceneEnvironment, story: WrappedMotionStory?, atlas: List<WorldMapRing>,
): MotionFrameRegistry {
    val countries = story?.mapCountries.orEmpty().map { MotionMapCountry(it.mapKey) }
    val flags = story?.flagCountries.orEmpty()
    val collections = story?.preview?.collections.orEmpty()
    val locale = story?.script?.locale ?: "en"
    val flagSource = MotionFlagMetaSource { id ->
        flags[id]?.takeIf { story?.script?.privacy?.showNames == true }?.let {
            MotionFlagMeta(it.mapKey, it.flagAssetKey, it.flagEmoji, name = it.name)
        }
    }
    return MotionSceneRegistry.previewSlots(
        env,
        flags = flagSource,
        reveal = MotionRevealMetaSource { id ->
            collections[id]?.let {
                val titleKey = when (it.titleKey) {
                    "achievement.family.un193.title" -> "motion.story.collection.un193"
                    "achievement.family.iso249.title" -> "motion.story.collection.iso249"
                    else -> it.titleKey
                }
                MotionRevealMeta(tier = it.tier, title = env.text.resolve(titleKey, locale))
            }
        },
        maps = MotionMapSpecSource { _ ->
            if (countries.isEmpty() || story?.script?.privacy?.showNames != true) null
            else MotionMapSpec(MotionMapAudience.PERSONAL_AGGREGATE, countries, redactNames = true, fitToCountries = false)
        },
        rings = { atlas },
    ).with(hook = HookScene(env, story?.script?.context?.year),
        flagGrid = FlagGridScene(env, flagSource, stampAtlas = { atlas })).registry()
}

/** Composites complete leaf frames; the caller must preflight the story before drawing. */
internal fun DrawScope.drawWrappedMotionFrame(
    story: WrappedMotionStory,
    frame: Int,
    registry: MotionFrameRegistry,
    motion: CollectorMotion,
    factIndex: Map<String, MotionFact>,
) {
    val script = story.script ?: return
    val timeline = story.timeline ?: return
    drawRect(Color(0xFF06222E))
    motionPreviewLayers(timeline.activeAt(frame), motion == CollectorMotion.REDUCED).forEach { (active, opacity) ->
        val resolved = active.copy(opacityPermille = 1000)
        val input = MotionFrameInput.of(resolved, script.format, script.locale, script.seed, story.renderSnapshot, motion, factIndex)
        if (opacity == 1000) registry.draw(this, input)
        else if (opacity > 0) drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(0f, 0f, size.width, size.height), Paint().apply { alpha = opacity / 1000f })
            try {
                registry.draw(this, input)
            } finally {
                canvas.restore()
            }
        }
    }
}

@Composable
private fun MotionPreviewCanvas(
    story: WrappedMotionStory,
    frame: () -> Int,
    format: WrappedFormat,
    registry: MotionFrameRegistry,
    motion: CollectorMotion,
    safeZone: Boolean,
    maxPreviewWidth: Dp,
    showDetails: Boolean,
    sample: MiniaturePreview?,
    onClick: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val timeline = story.timeline ?: return
    val script = story.script ?: return
    val snapshot = story.renderSnapshot
    val factIndex = remember(snapshot) { snapshot.facts.associateBy { it.id } }
    val visibleScenes by rememberFilmValue(story, motion) {
        motionPreviewLayers(timeline.activeAt(frame()), motion == CollectorMotion.REDUCED)
            .filter { it.second > 0 }.map { it.first.timelineScene.scene }
    }
    val accessibleText = if (sample != null) {
        val description by rememberFilmValue(sample, strings, motion) { sample.description(strings, frame(), motion == CollectorMotion.REDUCED) }
        description
    } else remember(story, visibleScenes, strings) {
        visibleScenes.flatMap { scene ->
            if (scene is MotionScene.MapSequence) {
                val heading = strings.text("motion.geo.mapCount")
                val totalFact = scene.factRefList.firstOrNull()?.let { factIndex[it] }
                listOfNotNull(totalFact?.let { "${strings.text(it.labelKey ?: "motion.fact.selectedCountryList")}: ${MotionNumberFormat.display(it, script.locale, 1000)}" },
                    "$heading: ${story.mapCountries.size}",
                    strings.text("motion.geo.recentSubtitle").takeIf { script.context.year != null }) +
                    story.mapCountries.map { it.name }
            } else listOfNotNull(
                if (scene is MotionScene.FlagGrid) strings.text("motion.geo.flagSample") else null,
                script.context.year?.toString()?.takeIf { scene is MotionScene.Hook },
                scene.headlineKeyOrNull?.let { strings.text(it) },
                (scene as? MotionScene.Comparison)?.methodKey?.let { strings.text(it) },
                strings.text("motion.fact.timedFlightsLocal").takeIf { scene is MotionScene.Comparison &&
                    scene.factRefList.any { factIndex[it]?.methodKey == "motion.method.timedFlightsLocal" } },
            ) +
                scene.factRefList.mapNotNull { factIndex[it] }.map { fact ->
                    val country = story.flagCountries[fact.id]
                    if (country != null) country.name else {
                        val collection = story.preview.collections[fact.id]?.titleKey?.let { key -> strings.text(key).takeUnless { it == key } }
                        val label = if (scene is MotionScene.Comparison && scene.methodKey == "motion.compare.flightYears")
                            fact.scope.year?.toString().orEmpty()
                        else collection ?: fact.label ?: fact.labelKey?.let { strings.text(it) }.orEmpty()
                        "$label: ${MotionNumberFormat.display(fact, script.locale, 1000)}"
                    }
                }
        }.distinct().joinToString(". ")
    }
    val ratio = format.widthPx.toFloat() / format.heightPx
    Column(Modifier.widthIn(max = maxPreviewWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val click by rememberUpdatedState(onClick)
        Box(Modifier.fillMaxWidth().aspectRatio(ratio).testTag("motion-preview").semantics {
            if (!showDetails) contentDescription = accessibleText
        }.clip(MaterialTheme.shapes.large).pointerInput(Unit) { detectTapGestures { click() } }
            .border(1.dp, Color.White.copy(alpha = 0.08f), MaterialTheme.shapes.large)) {
            Canvas(Modifier.fillMaxSize()) {
                drawWrappedMotionFrame(story, frame(), registry, motion, factIndex)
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
        if (showDetails && accessibleText.isNotBlank()) {
            Text(accessibleText, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("motion-scene-details"))
        }
    }
}
