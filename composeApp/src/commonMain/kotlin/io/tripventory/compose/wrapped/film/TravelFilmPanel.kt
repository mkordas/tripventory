package io.tripventory.compose.wrapped.film

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.UiTextTravelFilm
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.aircraft.AircraftCast
import io.tripventory.compose.aircraft.AircraftFlights
import io.tripventory.compose.aircraft.AircraftMemoryEffect
import io.tripventory.compose.aircraft.AircraftStudio
import io.tripventory.compose.globe.GlobeDetail
import io.tripventory.compose.globe.GlobeGeography
import io.tripventory.compose.flight.journey.UiTextFlightJourney
import io.tripventory.compose.flight.journey.shortKey
import io.tripventory.compose.globe.GlobeImagery
import io.tripventory.compose.globe.GlobeCoasts
import io.tripventory.compose.globe.GlobeCraft
import io.tripventory.compose.globe.GlobeLook
import io.tripventory.compose.globe.LocalGlobeLook
import io.tripventory.compose.globe.GlobePace
import io.tripventory.compose.globe.GlobeRenderer
import io.tripventory.compose.globe.GlobeRing
import io.tripventory.compose.globe.GlobeShaders
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.motion.MotionPreviewClock
import io.tripventory.compose.motion.MotionSafeArea
import io.tripventory.compose.motion.collectorFontFamily
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.atlas_flags
import io.tripventory.compose.resources.geist_black
import io.tripventory.compose.wrapped.StudioDrawer
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.StudioStage
import io.tripventory.compose.wrapped.StudioTransport
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterCard
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.compose.wrapped.rememberFilmValue
import io.tripventory.compose.wrapped.wrappedReducedMotionControl
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmHistory
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.domain.wrapped.TravelFilmLook
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmQuality
import io.tripventory.shared.domain.wrapped.TravelFilmTheme
import io.tripventory.shared.domain.wrapped.TravelFilmTimeline
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.abs
import org.jetbrains.compose.resources.Font

/** Shorter sideways moves are a slip of the finger, not a choice. */
private val SWIPE = 48.dp

/** Rounded up: a film never turns out longer than announced. */
internal fun travelFilmLength(timeline: TravelFilmTimeline): String {
    val seconds = (timeline.totalMicros + 999_999) / 1_000_000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

private class FilmGlobe(val rings: List<GlobeRing>, val imagery: GlobeImagery?) {
    /** Kept while the person moves between films, so the geometry is prepared once. Only one player draws at a time. */
    val renderer = GlobeRenderer(rings)
}

/** Choices that belong to the person and not to one film; changing the year or the highlight keeps them. */
@Stable
private class FilmChoices {
    var reduced by mutableStateOf(false)
    var safeZone by mutableStateOf(false)
    var output by mutableStateOf(TravelFilmOutput())
    var about by mutableStateOf(false)
    /** As typed; only a valid Instagram name reaches the picture and the file. */
    var signature by mutableStateOf("")

    /** Set by choosing a highlight and used once by the player that opens for it. */
    var playNext = false
}

/**
 * The Travel film of one year inside Wrapped Studio: every qualifying flight and ferry on the shared globe. The preview draws
 * the frames that the exporter draws; nothing about the journeys leaves the device.
 *
 * @param periods the Studio's own year chips.
 * @param saveFilmFile writes the file that the exporter on a computer turns into an MP4.
 */
@Composable
internal fun TravelFilmPanel(
    history: TravelFilmHistory?, year: Int?, periods: @Composable () -> Unit,
    saveFilmFile: (fileName: String, bytes: ByteArray) -> Boolean, modifier: Modifier = Modifier,
    sourceCurrent: () -> Boolean = { true }, canSave: () -> Boolean = { true },
    /** The person asked for this very film, so it starts by itself unless motion is reduced. */
    autoplay: Boolean = false,
) {
    val strings = LocalUiStrings.current
    val authorizedHistory = history.takeIf { sourceCurrent() }
    val film = year?.let { authorizedHistory?.films?.get(it) }?.takeIf { it.legs.isNotEmpty() }
    Column(modifier.fillMaxWidth().testTag("travel-film"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (film != null && authorizedHistory?.routesAvailable == false) {
            WrappedFilterCard { periods() }
            Text(strings.text("flight_map.airspace_unavailable"), modifier = Modifier.testTag("travel-film-no-routes"))
            return@Column
        }
        if (film == null) {
            WrappedFilterCard { periods() }
            Text(strings.text(if (year == null) UiTextTravelFilm.PICK_YEAR else UiTextTravelFilm.EMPTY, year), modifier = Modifier.testTag("travel-film-empty"))
            HistoryNotes(authorizedHistory)
            return@Column
        }
        var globe by remember { mutableStateOf<FilmGlobe?>(null) }
        val native = remember { travelFilmNativeExporter() }
        val choices = remember { FilmChoices().apply {
            playNext = autoplay
            if (native != null) output = output.copy(motionBlur = false)
        } }
        val look = LocalGlobeLook.current ?: remember { GlobeLook() }
        // Stays when the year changes: the same story of another year, or the whole year when that one has no such story.
        var wanted by remember { mutableStateOf<TravelFilmHighlightKind?>(null) }
        val haptics = LocalHapticFeedback.current
        var failed by remember { mutableStateOf(false) }
        var attempt by remember { mutableIntStateOf(0) }
        LaunchedEffect(strings.language, attempt) {
            failed = false
            cancellableRunCatching { TerritoryNames.ensureLoaded(strings.language) }
            if (globe == null) {
                val rings = cancellableRunCatching { GlobeGeography.ensureLoaded() }.getOrNull().orEmpty()
                if (rings.isEmpty()) failed = true else globe = FilmGlobe(rings, if (GlobeShaders.isSupported) GlobeImagery.load() else null)
            }
        }
        val ready = globe
        if (ready == null) {
            WrappedFilterCard { periods() }
            if (failed) {
                Text(strings.text("motion.unsupported"))
                TextButton(onClick = { attempt++ }, modifier = Modifier.testTag("travel-film-retry")) { Text(strings.text(UiText.STATE_RETRY)) }
            } else Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator()
                Text(strings.text(UiTextTravelFilm.PREPARING), modifier = Modifier.testTag("travel-film-preparing"))
            }
            return@Column
        }
        val highlights = authorizedHistory?.highlights?.get(film.year).orEmpty()
        val selected = highlights.firstOrNull { it.highlight?.kind == wanted } ?: film
        // Films that were already opened keep their prepared camera. Another year or a changed history starts afresh.
        val scripts = remember(film, highlights) { HashMap<TravelFilmHighlightKind?, TravelFilmScript>() }
        val script = scripts.getOrPut(selected.highlight?.kind) { TravelFilmScript(selected) }
        val kinds = listOf(null) + highlights.map { it.highlight?.kind }
        fun choose(kind: TravelFilmHighlightKind?) {
            if (kind == selected.highlight?.kind) return
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            wanted = kind
            choices.playNext = true
        }
        fun step(by: Int) { (kinds.indexOf(selected.highlight?.kind) + by).let { if (it in kinds.indices) choose(kinds[it]) } }
        if (kinds.size > 1) HighlightSelector(kinds, selected.highlight?.kind, ::choose)
        // A new player for every film: nothing of the previous one, such as its frame or a saved message, can appear in the next.
        key(script) {
            val start = remember { choices.playNext.also { choices.playNext = false } }
            Player(script, ready, authorizedHistory, choices, look, start, periods, saveFilmFile, ::step, sourceCurrent, canSave, native)
        }
    }
}

/** How long a film waits for its pictures before it starts with silhouettes. */
private const val CRAFT_WAIT_MS = 1_500L

/** Stories of the year in one row that scrolls sideways. The chosen one is always brought into view. */
@Composable
private fun HighlightSelector(kinds: List<TravelFilmHighlightKind?>, selected: TravelFilmHighlightKind?, onSelect: (TravelFilmHighlightKind?) -> Unit) {
    val strings = LocalUiStrings.current
    Row(
        Modifier.fillMaxWidth().testTag("travel-film-highlights").semantics { contentDescription = strings.text(UiTextTravelFilm.HIGHLIGHT_GROUP) }
            .horizontalScroll(rememberScrollState()).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (kind in kinds) {
            val view = remember { BringIntoViewRequester() }
            LaunchedEffect(selected == kind) { if (selected == kind) view.bringIntoView() }
            Box(Modifier.bringIntoViewRequester(view)) {
                WrappedChip(strings.text(travelFilmHighlightLabel(kind)), null, selected == kind, "travel-film-highlight-${kind?.name?.lowercase() ?: "year"}") { onSelect(kind) }
            }
        }
    }
}

@Composable
private fun HistoryNotes(history: TravelFilmHistory?) {
    val strings = LocalUiStrings.current
    val notes = listOfNotNull(
        strings.text(UiTextTravelFilm.UNREAD).takeIf { history == null || !history.flightsAvailable || !history.ferriesAvailable },
        history?.undated?.takeIf { it > 0 }?.let { strings.text(UiTextTravelFilm.NOTE_UNDATED, it) },
    )
    for (note in notes) StudioNote(note, "travel-film-history-note", warning = true)
}

@Composable
private fun Player(script: TravelFilmScript, globe: FilmGlobe, history: TravelFilmHistory?, choices: FilmChoices, globeLook: GlobeLook, autoplay: Boolean,
                   periods: @Composable () -> Unit, saveFilmFile: (String, ByteArray) -> Boolean, onStep: (Int) -> Unit, sourceCurrent: () -> Boolean, canSave: () -> Boolean, native: TravelFilmNativeExporter?) {
    val strings = LocalUiStrings.current
    val timeline = script.timeline
    val total = timeline.totalFrames
    val last = total - 1
    val words = remember(strings) { TravelFilmWords(strings) }
    val measurer = rememberTextMeasurer(cacheSize = 192)
    val exportMeasurer = rememberTextMeasurer(cacheSize = 192)
    val text = collectorFontFamily()
    val display = Font(Res.font.geist_black)
    var closeUp by remember { mutableStateOf<GlobeImagery.CloseUp?>(null) }
    // The picture is complete without it; the lights of a close film only become sharper.
    LaunchedEffect(script) { if (globe.imagery != null) script.closeUp?.let { closeUp = GlobeImagery.closeUp(it) } }
    var coasts by remember { mutableStateOf<GlobeCoasts?>(null) }
    LaunchedEffect(script) { if (globe.imagery != null && script.nearGround) coasts = GlobeCoasts.load() }
    // Settle both optional asset sources before playback. Neither may replace a vehicle mid-flight.
    val craftSource = LocalFilmCraftSource.current
    val needsCast = remember(script) { script.film.legs.any { it.aircraft != null } }
    var craft by remember(script) { mutableStateOf<GlobeCraft?>(null) }
    var cast by remember(script) { mutableStateOf(AircraftCast.EMPTY) }
    var craftSettled by remember(script) { mutableStateOf(craftSource == null && !needsCast) }
    LaunchedEffect(script, craftSource) {
        if (!craftSettled) {
            coroutineScope {
                val pictures = async { craftSource?.let { source -> withTimeoutOrNull(CRAFT_WAIT_MS) { GlobeCraft.load(script.vehicles, source::read) } } }
                val aircraft = async {
                    if (needsCast) withTimeoutOrNull(CRAFT_WAIT_MS) {
                        cancellableRunCatching { AircraftStudio.open()?.let { AircraftFlights.cast(it, script.film) } }.getOrNull()
                    } else null
                }
                craft = pictures.await()
                cast = aircraft.await() ?: AircraftCast.EMPTY
            }
            craftSettled = true
        }
    }
    AircraftMemoryEffect()
    val flags = FontFamily(Font(Res.font.atlas_flags))
    val signature = TravelFilmFile.signature(choices.signature)
    // A globe without a stage of its own, such as Atlas, leaves the film in its usual night.
    val look = TravelFilmLook(TravelFilmTheme.entries.firstOrNull { it.style == globeLook.style } ?: TravelFilmTheme.NIGHT, globeLook.flags)
    val exportCloseUp = closeUp
    val exportCoasts = coasts
    val exportCraft = craft
    val exportCast = cast
    val painter = remember(script, words, globe, measurer, text, display, closeUp, coasts, craft, cast, signature, flags, look) {
        TravelFilmPainter(script, words, globe.renderer, globe.imagery, measurer, TravelFilmFonts(text, FontFamily(display), flags), closeUp, signature, look, coasts, craft = craft, cast = cast)
    }
    var systemReduced by remember { mutableStateOf(platformPrefersReducedMotion()) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[MotionDurationScale] ?: return@LaunchedEffect
        snapshotFlow { scale.scaleFactor }.collect { systemReduced = it == 0f || platformPrefersReducedMotion() }
    }
    val safeZone = choices.safeZone
    val reduced = wrappedReducedMotionControl(choices.reduced, systemReduced)
    var frame by remember { mutableIntStateOf(0) }
    // Choosing a highlight asks to see it. With reduced motion its finished picture is enough.
    var playing by remember { mutableStateOf(autoplay && !reduced.selected) }
    var opened by remember { mutableStateOf(playing) }
    val pace = remember { GlobePace() }

    val lifecycle = rememberMotionAppLifecycle()
    val foreground = lifecycle.current
    var handled by remember(lifecycle) { mutableStateOf(foreground.pauseGeneration) }
    LaunchedEffect(foreground) {
        if (!foreground.inForeground || handled != foreground.pauseGeneration) playing = false
        handled = foreground.pauseGeneration
    }
    LaunchedEffect(playing, lifecycle, handled, craftSettled) {
        if (!playing || !craftSettled || !lifecycle.canAdvance(handled)) return@LaunchedEffect
        var before = 0L
        var leftover = 0L
        pace.resetWindow()
        while (playing && lifecycle.canAdvance(handled)) {
            val now = withFrameNanos { it }
            if (before != 0L) {
                pace.record((now - before) / 1e9)
                val (next, rest) = MotionPreviewClock.advanceAdaptive(frame, total, now - before, leftover, TravelFilmTimeline.FPS)
                leftover = rest
                frame = next
                if (next >= last) playing = false
            }
            before = now
        }
    }
    fun seek(to: Int) { opened = true; playing = false; frame = to.coerceIn(0, last) }
    fun toggle() { opened = true; if (!playing && frame >= last) frame = 0; playing = !playing }

    val beat by rememberFilmValue(timeline) { timeline.beatAt(timeline.microsAt(frame)) }
    val second by rememberFilmValue(timeline) { frame / TravelFilmTimeline.FPS }
    val length = travelFilmLength(timeline)
    val chapters = remember(timeline) { timeline.beats.map { it.startMicros.toFloat() / timeline.totalMicros } }
    val kind = script.film.highlight?.kind
    val story = remember(script, words) { TravelFilmStory.of(script.film, words) }
    val title = "${strings.text(if (kind == null) UiTextTravelFilm.TITLE else travelFilmHighlightLabel(kind))} ${script.film.year}"
    // Only what the year has: nobody needs to read about zero ferries.
    val summary = if (kind == null) (listOf(UiTextTravelFilm.SUMMARY_FLIGHTS to script.stats.flights, UiTextTravelFilm.SUMMARY_FERRIES to script.stats.ferries,
        UiTextTravelFilm.SUMMARY_HELICOPTERS to script.stats.helicopters).filter { it.second > 0 }.map { (key, n) -> strings.text(key, n) } + strings.text(UiTextTravelFilm.SUMMARY_LENGTH, length)).joinToString(" · ")
        else strings.text(UiTextTravelFilm.HIGHLIGHT_SUMMARY, script.stats.flights, length)
    val description = listOfNotNull(title, story.spoken, summary, beat?.let { script.describe(it, words) }).joinToString(". ")
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 760.dp
        // The picture and its controls stay on one screen together.
        val room = if (windowHeight > 0.dp) (windowHeight - (if (wide) 360.dp else 352.dp) - if (history?.highlights?.get(script.film.year).isNullOrEmpty()) 0.dp else 52.dp).coerceAtLeast(if (wide) 480.dp else 300.dp) else 540.dp
        val width = minOf(if (wide) 420.dp else 340.dp, room * 9f / 16f, if (wide) maxWidth * 0.42f else maxWidth)

        @Composable
        fun Preview() {
            var focused by remember { mutableStateOf(false) }
            val corners = MaterialTheme.shapes.large
            Box(
                Modifier.width(width).aspectRatio(9f / 16f).clip(corners).testTag("travel-film-preview")
                    .semantics { contentDescription = description }
                    .onFocusChanged { focused = it.isFocused }
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.key) {
                            Key.Spacebar -> toggle()
                            Key.DirectionRight -> seek(frame + 15)
                            Key.DirectionLeft -> seek(frame - 15)
                            Key.MoveHome -> seek(0)
                            Key.MoveEnd -> seek(last)
                            else -> return@onKeyEvent false
                        }
                        true
                    }
                    .focusable()
                    .pointerInput(Unit) { detectTapGestures { toggle() } }
                    .pointerInput(Unit) {
                        // The picture is a film, not a map, so a swipe over it can move to the next story.
                        var moved = 0f
                        detectHorizontalDragGestures(onDragStart = { moved = 0f }, onDragEnd = {
                            if (abs(moved) > SWIPE.toPx()) onStep(if (moved < 0) 1 else -1)
                        }) { change, by -> change.consume(); moved += by }
                    }
                    .border(if (focused) 2.dp else 1.dp, if (focused) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f), corners),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    if (!sourceCurrent()) { drawRect(Color.Black); return@Canvas }
                    with(painter) { drawFrame(if (opened) frame else last, if (playing) pace.detail else GlobeDetail.FINE, reduced.selected) }
                    if (safeZone) {
                        val safe = MotionSafeArea.REELS_V1.bounds(size)
                        val dim = Color.Black.copy(alpha = 0.5f)
                        drawRect(dim, Offset.Zero, Size(size.width, safe.top))
                        drawRect(dim, Offset(0f, safe.bottom), Size(size.width, size.height - safe.bottom))
                        drawRect(dim, Offset(0f, safe.top), Size(safe.left, safe.height))
                        drawRect(dim, Offset(safe.right, safe.top), Size(size.width - safe.right, safe.height))
                    }
                }
                // Before the first play the finished map of the year is the poster; the button below does the same and is the spoken one.
                if (!opened) Box(Modifier.size(76.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(40.dp))
                }
            }
        }

        @Composable
        fun Transport() = StudioTransport(
            tag = "travel-film", playing = playing, frame = { frame }, lastFrame = last,
            time = strings.text(UiTextMotion.COUNTER, "${second / 60}:${(second % 60).toString().padStart(2, '0')}", length),
            position = beat?.let { script.describe(it, words) } ?: "0:00", chapters = chapters,
            onToggle = { toggle() }, onSeek = { seek(it) }, onReplay = { opened = true; frame = 0; playing = true },
        )

        @Composable
        fun Details() {
            val film = script.film
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("travel-film-summary"))
            }
            if (film.incompleteLegs > 0) StudioNote(strings.text(UiTextTravelFilm.NOTE_INCOMPLETE, film.incompleteLegs), "travel-film-note-incomplete", warning = true)
            HistoryNotes(history)
            WrappedFilterCard {
                periods()
                WrappedFilterGroup(strings.text(UiTextTravelFilm.LOOK)) {
                    for (theme in TravelFilmTheme.entries) WrappedChip(strings.text(theme.style.shortKey()), null, look.theme == theme, "travel-film-theme-${theme.name.lowercase()}") { globeLook.style = theme.style }
                    WrappedChip(strings.text(UiTextFlightJourney.FLAGS), null, look.flags, "travel-film-flags") { globeLook.flags = !look.flags }
                }
                WrappedFilterGroup(strings.text(UiTextMotion.GROUP_PREVIEW)) {
                    WrappedChip(strings.text(UiTextMotion.SAFE_ZONE), null, safeZone, "travel-film-safe-zone") { choices.safeZone = !safeZone }
                    WrappedChip(strings.text(UiTextMotion.REDUCED), null, reduced.selected, "travel-film-reduced", enabled = reduced.enabled) { choices.reduced = !choices.reduced }
                }
            }
            Export(script, words, choices, look, saveFilmFile, native, { sourceCurrent() && canSave() },
                renderFrames = { output, movieSignature ->
                    // Freeze the selected scene, look and local image assets; do not reuse the preview renderer.
                    val frozenScript = TravelFilmScript(script.film)
                    val workerPainter = TravelFilmPainter(frozenScript, TravelFilmWords(strings), GlobeRenderer(globe.rings),
                        globe.imagery, exportMeasurer, TravelFilmFonts(text, FontFamily(display), flags), exportCloseUp,
                        movieSignature, look, exportCoasts, craft = exportCraft, cast = exportCast)
                    TravelFilmNativeFrames(output, frozenScript.timeline.frames(output.fps), workerPainter) { n ->
                        frozenScript.timeline.microsAt(n, output.fps)
                    }
                }, mediaSettled = craftSettled)
            StudioDrawer(strings.text(UiTextTravelFilm.ABOUT), StatIcons.Info, choices.about, "travel-film-about", { choices.about = !choices.about }) {
                for ((tag, note) in listOfNotNull(
                    ("routes" to strings.text(UiTextTravelFilm.NOTE_ROUTES)).takeIf { script.stats.flights > 0 },
                    ("ferry" to strings.text(UiTextTravelFilm.NOTE_FERRY)).takeIf { film.estimatedCrossings },
                    ("order" to strings.text(UiTextTravelFilm.NOTE_ORDER)).takeIf { film.approximateOrder },
                    ("new" to strings.text(UiTextTravelFilm.HIGHLIGHT_NEW_NOTE)).takeIf { kind == TravelFilmHighlightKind.NEW_PLACES },
                    ("pace" to strings.text(if (kind == null) UiTextTravelFilm.NOTE_PACE else UiTextTravelFilm.HIGHLIGHT_PACE)).takeIf { script.timeline.pace < 1.0 },
                    ("atlas" to strings.text(UiTextTravelFilm.ATLAS)).takeIf { globe.imagery == null },
                    "privacy" to strings.text(if (kind == null) UiTextTravelFilm.PRIVACY else UiTextTravelFilm.HIGHLIGHT_PRIVACY),
                )) StudioNote(note, "travel-film-note-$tag")
            }
        }

        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            StudioStage(width) { Preview(); Transport() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) { Details() }
        } else Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            StudioStage(null) { Preview(); Transport() }
            Details()
        }
    }
}

@Composable
private fun Export(
    script: TravelFilmScript, words: TravelFilmWords, choices: FilmChoices, look: TravelFilmLook,
    save: (String, ByteArray) -> Boolean, native: TravelFilmNativeExporter?, canSave: () -> Boolean,
    renderFrames: (TravelFilmOutput, String?) -> TravelFilmNativeFrames, mediaSettled: Boolean,
) {
    val strings = LocalUiStrings.current
    // Another look is another file, so an earlier message no longer speaks about it.
    var result by remember(look) { mutableStateOf<String?>(null) }
    val output = choices.output
    val nativeSupported = remember(native, output) { native?.supports(output) == true }
    val scope = rememberCoroutineScope()
    val current by rememberUpdatedState(canSave)
    val selectedLook by rememberUpdatedState(look)
    var renderJob by remember { mutableStateOf<Job?>(null) }
    var percent by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    var handingOff by remember { mutableStateOf(false) }
    fun beginNative(share: Boolean) {
        if (native == null || !nativeSupported || !canSave() || running) return
        val signature = TravelFilmFile.signature(choices.signature)
        val file = TravelFilmFile(locale = words.locale, film = script.film, output = output, signature = signature, look = look)
        // The whole selected film remains local, and publication is explicit.
        val frames = { renderFrames(output, signature) }
        running = true
        handingOff = false
        percent = 0
        result = null
        renderJob = scope.launch {
            try {
                result = if (native.export("tripventory-${file.slug}.mp4", share, { current() && selectedLook == look }, frames, { handingOff = true }) { percent = it })
                    "motion.export.saved_notice" else "motion.export.failed"
            } catch (cancelled: CancellationException) {
                // After an explicit system handoff, the app cannot promise a copy was not created.
                result = if (handingOff) null else "motion.export.cancelled"
                throw cancelled
            } finally { running = false }
        }
    }
    fun choose(next: TravelFilmOutput) { choices.output = next; result = null }
    WrappedFilterCard {
        WrappedFilterGroup(strings.text(UiTextTravelFilm.EXPORT_QUALITY)) {
            for ((quality, label) in listOf(TravelFilmQuality.FULL_HD to "1080p", TravelFilmQuality.QUAD_HD to "2K", TravelFilmQuality.ULTRA_HD to "4K"))
                WrappedChip(label, null, output.quality == quality, "travel-film-${label.lowercase()}", enabled = !running) { choose(output.copy(quality = quality)) }
            for (fps in listOf(30, 60)) WrappedChip("$fps fps", null, output.fps == fps, "travel-film-$fps", enabled = !running) { choose(output.copy(fps = fps)) }
            WrappedChip(strings.text(UiTextTravelFilm.EXPORT_BLUR), null, output.motionBlur, "travel-film-blur", enabled = !running) { choose(output.copy(motionBlur = !output.motionBlur)) }
        }
        OutlinedTextField(choices.signature, { choices.signature = it.take(31); result = null }, Modifier.fillMaxWidth().testTag("travel-film-signature"),
            label = { Text(strings.text(UiTextTravelFilm.SIGNATURE)) }, supportingText = { Text(strings.text(UiTextTravelFilm.SIGNATURE_HELP)) }, singleLine = true,
            enabled = !running, isError = choices.signature.isNotBlank() && TravelFilmFile.signature(choices.signature) == null)
        if (native != null) {
            if (running) {
                Text(strings.text("travelFilm.export.nativeProgress", percent), modifier = Modifier.testTag("travel-film-native-progress").semantics { liveRegion = LiveRegionMode.Polite })
                TextButton(onClick = { renderJob?.cancel() }, enabled = !handingOff, modifier = Modifier.testTag("travel-film-native-cancel")) {
                    Text(strings.text("motion.export.cancel"))
                }
            } else {
                val available = mediaSettled && nativeSupported && canSave()
                Button(onClick = { beginNative(false) }, enabled = available,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("travel-film-native-save")) {
                    Text(strings.text("motion.export.save_video"))
                }
                TextButton(onClick = { beginNative(true) }, enabled = available,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("travel-film-native-share")) {
                    Text(strings.text("motion.export.share_video"))
                }
                if (!nativeSupported) Text(strings.text("travelFilm.export.nativeUnsupported"), Modifier.testTag("travel-film-native-unsupported"))
            }
            StudioNote(strings.text("motion.export.mobile_silent_local_note"), "travel-film-native-local")
            StudioNote(strings.text("motion.export.copy_disclosure"), "travel-film-native-disclosure")
        }
        Button(
            enabled = !running,
            onClick = {
                if (!canSave()) { result = UiTextTravelFilm.EXPORT_FAILED; return@Button }
                val file = TravelFilmFile(locale = words.locale, film = script.film, output = output, signature = TravelFilmFile.signature(choices.signature), look = look)
                val bytes = TravelFilmFile.encode(file).encodeToByteArray()
                result = if (canSave() && save("tripventory-${file.slug}.json", bytes)) UiTextTravelFilm.EXPORT_SAVED else UiTextTravelFilm.EXPORT_FAILED
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("travel-film-save-file"),
        ) {
            Icon(TripventoryIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(strings.text(UiTextTravelFilm.EXPORT_FILE), Modifier.padding(start = 8.dp))
        }
        Text(strings.text(UiTextTravelFilm.EXPORT_HELP), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        result?.let {
            Text(strings.text(it), style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("travel-film-export-result").semantics { liveRegion = LiveRegionMode.Polite })
        }
    }
}
