package io.tripventory.compose.wrapped.film

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import io.tripventory.compose.globe.GlobeDetail
import io.tripventory.compose.globe.GlobeGeography
import io.tripventory.compose.globe.GlobeImagery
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
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterCard
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.compose.wrapped.wrappedReducedMotionControl
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import io.tripventory.shared.domain.wrapped.TravelFilmHistory
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmTimeline
import org.jetbrains.compose.resources.Font
import kotlin.math.roundToInt

/** Rounded up: a film never turns out longer than announced. */
internal fun travelFilmLength(timeline: TravelFilmTimeline): String {
    val seconds = (timeline.totalMicros + 999_999) / 1_000_000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}

private class FilmGlobe(val rings: List<GlobeRing>, val imagery: GlobeImagery?)

/**
 * The Travel film of one year inside Wrapped Studio: every qualifying flight and ferry on the shared globe. The preview draws
 * the frames that the exporter draws; nothing about the journeys leaves the device.
 *
 * @param periods the Studio's own year chips.
 * @param saveFilmFile writes the file for the local exporter; null where this person or device has no exporter.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TravelFilmPanel(
    history: TravelFilmHistory?, year: Int?, periods: @Composable () -> Unit,
    saveFilmFile: ((fileName: String, bytes: ByteArray) -> Boolean)?, modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val film = year?.let { history?.films?.get(it) }?.takeIf { it.legs.isNotEmpty() }
    Column(modifier.fillMaxWidth().testTag("travel-film"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (film != null && history?.routesAvailable == false) {
            WrappedFilterCard { periods() }
            Text(strings.text("flight_map.airspace_unavailable"), modifier = Modifier.testTag("travel-film-no-routes"))
            return@Column
        }
        if (film == null) {
            WrappedFilterCard { periods() }
            Text(strings.text(if (year == null) UiTextTravelFilm.PICK_YEAR else UiTextTravelFilm.EMPTY, year), modifier = Modifier.testTag("travel-film-empty"))
            HistoryNotes(history)
            return@Column
        }
        var globe by remember { mutableStateOf<FilmGlobe?>(null) }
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
        val script = remember(film) { TravelFilmScript(film) }
        key(script) { Player(script, ready, history, periods, saveFilmFile) }
    }
}

@Composable
private fun HistoryNotes(history: TravelFilmHistory?) {
    val strings = LocalUiStrings.current
    val notes = listOfNotNull(
        strings.text(UiTextTravelFilm.UNREAD).takeIf { history == null || !history.flightsAvailable || !history.ferriesAvailable },
        history?.undated?.takeIf { it > 0 }?.let { strings.text(UiTextTravelFilm.NOTE_UNDATED, it) },
    )
    for (note in notes) Text(note, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("travel-film-history-note"))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Player(script: TravelFilmScript, globe: FilmGlobe, history: TravelFilmHistory?, periods: @Composable () -> Unit,
                   saveFilmFile: ((String, ByteArray) -> Boolean)?) {
    val strings = LocalUiStrings.current
    val timeline = script.timeline
    val total = timeline.totalFrames
    val last = total - 1
    val words = remember(strings) { TravelFilmWords(strings) }
    val measurer = rememberTextMeasurer(cacheSize = 192)
    val text = collectorFontFamily()
    val flags = Font(Res.font.atlas_flags)
    val painter = remember(script, words, globe, measurer, text, flags) {
        TravelFilmPainter(script, words, GlobeRenderer(globe.rings), globe.imagery, measurer, TravelFilmFonts(text, FontFamily(flags)))
    }
    var systemReduced by remember { mutableStateOf(platformPrefersReducedMotion()) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[MotionDurationScale] ?: return@LaunchedEffect
        snapshotFlow { scale.scaleFactor }.collect { systemReduced = it == 0f || platformPrefersReducedMotion() }
    }
    var reducedRequested by remember { mutableStateOf(false) }
    var safeZone by remember { mutableStateOf(false) }
    val reduced = wrappedReducedMotionControl(reducedRequested, systemReduced)
    var frame by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    val pace = remember { GlobePace() }

    val lifecycle = rememberMotionAppLifecycle()
    val foreground = lifecycle.current
    var handled by remember(lifecycle) { mutableStateOf(foreground.pauseGeneration) }
    LaunchedEffect(foreground) {
        if (!foreground.inForeground || handled != foreground.pauseGeneration) playing = false
        handled = foreground.pauseGeneration
    }
    LaunchedEffect(playing, lifecycle, handled) {
        if (!playing || !lifecycle.canAdvance(handled)) return@LaunchedEffect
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
    fun seek(to: Int) { playing = false; frame = to.coerceIn(0, last) }
    fun toggle() { if (!playing && frame >= last) frame = 0; playing = !playing }

    val beat by remember { derivedStateOf { timeline.beatAt(timeline.microsAt(frame)) } }
    val second by remember { derivedStateOf { frame / TravelFilmTimeline.FPS } }
    val length = travelFilmLength(timeline)
    val summary = strings.text(UiTextTravelFilm.SUMMARY, script.stats.flights, script.stats.ferries, length)
    val description = listOfNotNull("${strings.text(UiTextTravelFilm.TITLE)} ${script.film.year}", summary, beat?.let { script.describe(it, words) }).joinToString(". ")
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 760.dp
        val room = if (windowHeight > 0.dp) (windowHeight - if (wide) 150.dp else 292.dp).coerceAtLeast(260.dp) else 540.dp
        val width = minOf(if (wide) 400.dp else 340.dp, room * 9f / 16f, if (wide) maxWidth * 0.5f else maxWidth)

        @Composable
        fun Preview() {
            var focused by remember { mutableStateOf(false) }
            Box(
                Modifier.width(width).aspectRatio(9f / 16f).clip(RoundedCornerShape(16.dp)).testTag("travel-film-preview")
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
                    .border(2.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(16.dp)),
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    with(painter) { drawFrame(frame, if (playing) pace.detail else GlobeDetail.FINE, reduced.selected) }
                    if (safeZone) {
                        val safe = MotionSafeArea.REELS_V1.bounds(size)
                        val dim = Color.Black.copy(alpha = 0.5f)
                        drawRect(dim, Offset.Zero, Size(size.width, safe.top))
                        drawRect(dim, Offset(0f, safe.bottom), Size(size.width, size.height - safe.bottom))
                        drawRect(dim, Offset(0f, safe.top), Size(safe.left, safe.height))
                        drawRect(dim, Offset(safe.right, safe.top), Size(size.width - safe.right, safe.height))
                    }
                }
            }
        }

        @Composable
        fun Transport() {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally), itemVerticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { toggle() }, modifier = Modifier.heightIn(min = 48.dp).testTag(if (playing) "travel-film-pause" else "travel-film-play")) {
                        Text(strings.text(if (playing) UiTextMotion.PAUSE else UiTextMotion.PLAY))
                    }
                    Text(strings.text(UiTextMotion.COUNTER, "${second / 60}:${(second % 60).toString().padStart(2, '0')}", length),
                        style = MaterialTheme.typography.labelMedium, modifier = Modifier.testTag("travel-film-counter"))
                    TextButton(onClick = { frame = 0; playing = true }, modifier = Modifier.heightIn(min = 48.dp).testTag("travel-film-replay")) {
                        Text(strings.text(UiTextMotion.REPLAY))
                    }
                }
                val slider = rememberSliderState(value = 0f, trackRange = 0f..last.toFloat())
                LaunchedEffect(slider) { snapshotFlow { frame }.collect { if (slider.value.roundToInt() != it) slider.value = it.toFloat() } }
                Slider(state = slider, onValueChange = { seek(it.roundToInt()) }, modifier = Modifier.fillMaxWidth().testTag("travel-film-scrub").semantics {
                    contentDescription = strings.text(UiTextMotion.SCRUB)
                    stateDescription = beat?.let { script.describe(it, words) } ?: "0:00"
                })
            }
        }

        @Composable
        fun Details() {
            Text(summary, style = MaterialTheme.typography.titleSmall, modifier = Modifier.testTag("travel-film-summary"))
            WrappedFilterCard {
                periods()
                WrappedFilterGroup(strings.text(UiTextMotion.GROUP_PREVIEW)) {
                    WrappedChip(strings.text(UiTextMotion.SAFE_ZONE), StatIcons.Straighten, safeZone, "travel-film-safe-zone") { safeZone = !safeZone }
                    WrappedChip(strings.text(UiTextMotion.REDUCED), StatIcons.Public, reduced.selected, "travel-film-reduced", enabled = reduced.enabled) { reducedRequested = !reducedRequested }
                }
            }
            val film = script.film
            for ((tag, note) in listOfNotNull(
                ("incomplete" to strings.text(UiTextTravelFilm.NOTE_INCOMPLETE, film.incompleteLegs)).takeIf { film.incompleteLegs > 0 },
                ("order" to strings.text(UiTextTravelFilm.NOTE_ORDER)).takeIf { film.approximateOrder },
                ("pace" to strings.text(UiTextTravelFilm.NOTE_PACE)).takeIf { script.timeline.pace < 1.0 },
                ("routes" to strings.text(UiTextTravelFilm.NOTE_ROUTES)).takeIf { script.stats.flights > 0 },
                ("ferry" to strings.text(UiTextTravelFilm.NOTE_FERRY)).takeIf { film.estimatedCrossings },
                ("atlas" to strings.text(UiTextTravelFilm.ATLAS)).takeIf { globe.imagery == null },
            )) Text(note, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("travel-film-note-$tag"))
            HistoryNotes(history)
            Text(strings.text(UiTextTravelFilm.PRIVACY), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("travel-film-privacy"))
            Export(script, words, saveFilmFile)
        }

        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Preview()
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { Transport(); Details() }
        } else Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Preview()
            Transport()
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) { Details() }
        }
    }
}

@Composable
private fun Export(script: TravelFilmScript, words: TravelFilmWords, save: ((String, ByteArray) -> Boolean)?) {
    val strings = LocalUiStrings.current
    if (save == null) {
        Text(strings.text(UiTextTravelFilm.EXPORT_UNAVAILABLE), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("travel-film-no-export"))
        return
    }
    var result by remember { mutableStateOf<String?>(null) }
    var output by remember { mutableStateOf(TravelFilmOutput()) }
    fun choose(next: TravelFilmOutput) { output = next; result = null }
    WrappedFilterCard {
        WrappedFilterGroup(strings.text(UiTextTravelFilm.EXPORT_QUALITY)) {
            WrappedChip("1080p", StatIcons.Straighten, !output.ultraHd, "travel-film-1080p") { choose(output.copy(ultraHd = false)) }
            WrappedChip("4K", StatIcons.Straighten, output.ultraHd, "travel-film-4k") { choose(output.copy(ultraHd = true)) }
            for (fps in listOf(30, 60)) WrappedChip("$fps fps", StatIcons.Timer, output.fps == fps, "travel-film-$fps") { choose(output.copy(fps = fps)) }
            WrappedChip(strings.text(UiTextTravelFilm.EXPORT_BLUR), TripventoryIcons.Flight, output.motionBlur, "travel-film-blur") { choose(output.copy(motionBlur = !output.motionBlur)) }
        }
    }
    OutlinedButton(
        onClick = {
            val bytes = TravelFilmFile.encode(words.locale, script.film, output).encodeToByteArray()
            result = if (save("tripventory-travel-film-${script.film.year}.json", bytes)) UiTextTravelFilm.EXPORT_SAVED else UiTextTravelFilm.EXPORT_FAILED
        },
        modifier = Modifier.heightIn(min = 48.dp).testTag("travel-film-save-file"),
    ) { Text(strings.text(UiTextTravelFilm.EXPORT_FILE)) }
    Text(strings.text(UiTextTravelFilm.EXPORT_HELP), style = MaterialTheme.typography.bodySmall)
    result?.let {
        Text(strings.text(it), style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.testTag("travel-film-export-result").semantics { liveRegion = LiveRegionMode.Polite })
    }
}
