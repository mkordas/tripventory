package io.tripventory.compose.wrapped.film

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.UiTextTravelFilm
import io.tripventory.compose.UiTextYearMap
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.encodePng
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.motion.MotionPreviewClock
import io.tripventory.compose.motion.MotionSafeArea
import io.tripventory.compose.motion.collectorFontFamily
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.atlas_flags
import io.tripventory.compose.resources.geist_black
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.wrapped.StudioDrawer
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.StudioStage
import io.tripventory.compose.wrapped.StudioTransport
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterCard
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.compose.wrapped.rememberFilmValue
import io.tripventory.compose.wrapped.wrappedReducedMotionControl
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmQuality
import io.tripventory.shared.domain.wrapped.YearMapFilmData
import io.tripventory.shared.domain.wrapped.YearMapFilmFile
import io.tripventory.shared.domain.wrapped.YearMapHistory
import io.tripventory.shared.domain.wrapped.YearMapPrivacy
import io.tripventory.shared.domain.wrapped.YearMapTimeline
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.decodeToImageBitmap

private sealed interface YearMapLoad {
    data object Loading : YearMapLoad
    data object Failed : YearMapLoad
    /** [kept]: the server could not be reached, so this is what it said before. */
    data class Ready(val history: YearMapHistory, val kept: Boolean = false) : YearMapLoad
}

/**
 * The years that this account has opened while the Studio is open, in memory only. A lost connection does not take a film away
 * that is already on the screen; an answer of the server that refuses the data does. Nothing is written to the device.
 */
internal class YearMapShelf {
    private val years = HashMap<Int, YearMapHistory>()
    operator fun get(year: Int): YearMapHistory? = years[year]
    suspend fun load(year: Int, read: suspend () -> YearMapHistory): Pair<YearMapHistory?, Boolean> = try {
        read().also { years[year] = it } to false
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        // A refusal, or an answer that no longer fits the map, ends the older film as well. A server that is down or unreachable does not.
        val refused = (e as? ApiCallException)?.let { it.statusCode in 400..499 } ?: (e is IllegalStateException)
        if (refused) years.remove(year)
        years[year] to true
    }
}

/**
 * "My year on the map" inside Wrapped Studio. The countries come from the analytics of the account; the picture is drawn here,
 * with the painter that the exporter uses. What the person hides is taken out of the film before anything is drawn or saved.
 */
@Composable
internal fun YearMapPanel(
    api: TravelDataApi, year: Int?, periods: @Composable () -> Unit,
    saveFile: (fileName: String, mimeType: String, bytes: ByteArray, share: Boolean) -> Boolean, modifier: Modifier = Modifier,
    shelf: YearMapShelf = remember(api) { YearMapShelf() },
) {
    val strings = LocalUiStrings.current
    val currentYear = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).year }
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember(year, shelf) { mutableStateOf(year?.let { shelf[it] }?.let { YearMapLoad.Ready(it) } ?: YearMapLoad.Loading) }
    var rings by remember { mutableStateOf<List<WorldMapRing>>(emptyList()) }
    var mark by remember { mutableStateOf<ImageBitmap?>(null) }
    // These choices belong to the person and survive another year.
    var privacy by remember { mutableStateOf(YearMapPrivacy()) }
    var locale by remember { mutableStateOf(strings.language.code) }
    var ready by remember { mutableStateOf(strings) }
    LaunchedEffect(year, attempt) {
        if (year == null) return@LaunchedEffect
        if (load == YearMapLoad.Failed) load = YearMapLoad.Loading
        if (rings.isEmpty()) {
            mark = cancellableRunCatching { readBundledResourceBytes(YEAR_MAP_MARK).decodeToImageBitmap() }.getOrNull()
            rings = cancellableRunCatching { WorldMapData.ensureLoaded() }.getOrDefault(emptyList())
        }
        val (history, kept) = shelf.load(year) { loadYearMap(api, year, currentYear) }
        load = if (history == null || rings.isEmpty()) YearMapLoad.Failed else YearMapLoad.Ready(history, kept)
    }
    var named by remember { mutableStateOf(false) }
    LaunchedEffect(locale) {
        val language = UiLanguages.fromTag(locale)
        cancellableRunCatching { UiStrings.ensureLoaded(language); TerritoryNames.ensureLoaded(language) }
        ready = UiStrings(language)
        named = true
    }
    Column(modifier.fillMaxWidth().testTag("year-map"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val state = load
        when {
            year == null -> { WrappedFilterCard { periods() }; Text(strings.text(UiTextTravelFilm.PICK_YEAR), modifier = Modifier.testTag("year-map-empty")) }
            state == YearMapLoad.Failed -> {
                WrappedFilterCard { periods() }
                Text(strings.text(UiTextYearMap.FAILED), modifier = Modifier.testTag("year-map-failed"))
                TextButton(onClick = { attempt++ }, modifier = Modifier.testTag("year-map-retry")) { Text(strings.text(UiText.STATE_RETRY)) }
            }
            state is YearMapLoad.Ready && !state.history.hasFilm -> {
                WrappedFilterCard { periods() }
                Text(strings.text(UiTextYearMap.EMPTY, year), modifier = Modifier.testTag("year-map-empty"))
                if (state.history.undated > 0) StudioNote(strings.text(UiTextYearMap.NOTE_UNDATED, state.history.undated), "year-map-note-undated", warning = true)
            }
            state is YearMapLoad.Ready && named && rings.isNotEmpty() -> {
                val repeatScript = remember(state.history, privacy.showEarlier, privacy.showTotal, rings) {
                    state.history.repeatCandidate(privacy)?.let { YearMapScript(it, rings) }
                        ?.takeIf { it.timeline.hasReadableRepeatNames() }
                }
                // No invalid repeat selection can reach preview/export, even before an effect runs
                // after switching years or loading fresher history.
                val effectivePrivacy = if (repeatScript == null) privacy.copy(showRepeats = false) else privacy
                LaunchedEffect(repeatScript, privacy.showRepeats) {
                    if (repeatScript == null && privacy.showRepeats) privacy = privacy.copy(showRepeats = false)
                }
                val film = remember(state.history, effectivePrivacy) { state.history.film(effectivePrivacy) }
                val script = remember(film, rings, repeatScript) {
                    if (effectivePrivacy.showRepeats && !effectivePrivacy.figuresOnly && repeatScript != null) repeatScript
                    else YearMapScript(film, rings)
                }
                if (state.kept) {
                    StudioNote(strings.text(UiTextYearMap.KEPT), "year-map-kept", warning = true)
                    TextButton(onClick = { attempt++ }, modifier = Modifier.testTag("year-map-retry")) { Text(strings.text(UiText.STATE_RETRY)) }
                }
                // Another choice is another film: no frame, message or cover of the previous one can stay.
                key(script, ready) {
                    YearMapPlayer(script, rings, mark, YearMapWords(ready), state.history, effectivePrivacy, repeatScript != null, { privacy = it }, locale, { locale = it }, periods, saveFile)
                }
            }
            else -> {
                WrappedFilterCard { periods() }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator()
                    Text(strings.text(UiTextYearMap.PREPARING), modifier = Modifier.testTag("year-map-preparing"))
                }
            }
        }
    }
}

@Composable
private fun YearMapPlayer(
    script: YearMapScript, rings: List<WorldMapRing>, mark: ImageBitmap?, words: YearMapWords, history: YearMapHistory, privacy: YearMapPrivacy, repeatAvailable: Boolean, onPrivacy: (YearMapPrivacy) -> Unit,
    locale: String, onLocale: (String) -> Unit, periods: @Composable () -> Unit, saveFile: (String, String, ByteArray, Boolean) -> Boolean,
) {
    val strings = LocalUiStrings.current
    val film = script.film
    val timeline = script.timeline
    val total = timeline.frames(YearMapTimeline.FPS)
    val last = total - 1
    val fonts = TravelFilmFonts(collectorFontFamily(), FontFamily(Font(Res.font.geist_black)), FontFamily(Font(Res.font.atlas_flags)))
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val painter = remember(script, words, measurer, fonts.text, fonts.display, fonts.flags, mark) { YearMapPainter(script, words, measurer, fonts, mark) }
    val exportMeasurer = rememberTextMeasurer(cacheSize = 64)
    var systemReduced by remember { mutableStateOf(platformPrefersReducedMotion()) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[MotionDurationScale] ?: return@LaunchedEffect
        snapshotFlow { scale.scaleFactor }.collect { systemReduced = it == 0f || platformPrefersReducedMotion() }
    }
    var wantsReduced by remember { mutableStateOf(false) }
    val reduced = wrappedReducedMotionControl(wantsReduced, systemReduced)
    var safeZone by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    // The finished poster stands until the first play.
    val poster = remember(timeline) { (timeline.closeMicros * YearMapTimeline.FPS / 1_000_000L).toInt() - YearMapTimeline.FPS / 2 }
    var frame by remember { mutableIntStateOf(0) }
    var opened by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }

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
        while (playing && lifecycle.canAdvance(handled)) {
            val now = withFrameNanos { it }
            if (before != 0L) {
                val (next, rest) = MotionPreviewClock.advanceAdaptive(frame, total, now - before, leftover, YearMapTimeline.FPS)
                leftover = rest
                frame = next
                if (next >= last) { playing = false; opened = false }
            }
            before = now
        }
    }
    fun seek(to: Int) { opened = true; playing = false; frame = to.coerceIn(0, last) }
    fun toggle() { if (!playing && (!opened || frame >= last)) frame = 0; opened = true; playing = !playing }

    fun clock(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    val length = clock((timeline.totalMicros / 1_000_000).toInt())
    val second by rememberFilmValue(timeline) { frame / YearMapTimeline.FPS }
    val moment by rememberFilmValue(timeline) { timeline.momentAt(timeline.microsAt(frame))?.country }
    val position = moment?.let { c -> listOfNotNull(words.country(c.key), c.month?.let(words::month)).joinToString(", ") } ?: words.year(film)
    val transcript = remember(words, film) { words.transcript(film) }
    val chapters = remember(timeline) { (timeline.sights.map { it.startMicros } + timeline.overviewMicros + timeline.finaleMicros).map { it.toFloat() / timeline.totalMicros } }
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 760.dp
        val room = if (windowHeight > 0.dp) (windowHeight - (if (wide) 416.dp else 400.dp)).coerceAtLeast(if (wide) 480.dp else 300.dp) else 540.dp
        val width = minOf(if (wide) 420.dp else 340.dp, room * 9f / 16f, if (wide) maxWidth * 0.42f else maxWidth)

        @Composable
        fun Preview() {
            var focused by remember { mutableStateOf(false) }
            val corners = MaterialTheme.shapes.large
            Box(
                Modifier.width(width).aspectRatio(9f / 16f).clip(corners).testTag("year-map-preview")
                    .semantics { contentDescription = transcript.joinToString(". ") }
                    .onFocusChanged { focused = it.isFocused }
                    .onKeyEvent { event ->
                        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                        when (event.key) {
                            Key.Spacebar -> toggle()
                            Key.DirectionRight -> seek(frame + 15)
                            Key.DirectionLeft -> seek(frame - 15)
                            Key.MoveHome -> seek(0)
                            Key.MoveEnd -> seek(poster)
                            else -> return@onKeyEvent false
                        }
                        true
                    }
                    .focusable()
                    .pointerInput(Unit) { detectTapGestures { toggle() } }
                    .border(if (focused) 2.dp else 1.dp, if (focused) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.08f), corners),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    val micros = timeline.microsAt(if (opened) frame else poster)
                    with(painter) { picture(micros, reduced.selected) }
                    if (safeZone) {
                        val safe = MotionSafeArea.REELS_V1.bounds(size)
                        val dim = Color.Black.copy(alpha = 0.5f)
                        drawRect(dim, Offset.Zero, Size(size.width, safe.top))
                        drawRect(dim, Offset(0f, safe.bottom), Size(size.width, size.height - safe.bottom))
                        drawRect(dim, Offset(0f, safe.top), Size(safe.left, safe.height))
                        drawRect(dim, Offset(safe.right, safe.top), Size(size.width - safe.right, safe.height))
                    }
                }
                // Below the signature, where the film keeps room for the buttons of Instagram: it covers neither the map nor a figure.
                if (!opened) Box(Modifier.align(BiasAlignment(0f, 0.86f)).size(56.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(30.dp))
                }
            }
        }

        @Composable
        fun Transport() = StudioTransport(
            tag = "year-map", playing = playing, frame = { frame }, lastFrame = last,
            time = strings.text(UiTextMotion.COUNTER, clock(second), length), position = position, chapters = chapters,
            onToggle = { toggle() }, onSeek = { seek(it) }, onReplay = { opened = true; frame = 0; playing = true },
        )

        @Composable
        fun Details() {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${strings.text(UiTextYearMap.TITLE)} ${film.year}", style = MaterialTheme.typography.titleLarge)
                Text(words.figures(film).joinToString(" · ") { it.spoken }, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("year-map-summary"))
            }
            if (history.undated > 0) StudioNote(strings.text(UiTextYearMap.NOTE_UNDATED, history.undated), "year-map-note-undated", warning = true)
            WrappedFilterCard {
                periods()
                WrappedFilterGroup(strings.text(UiTextYearMap.GROUP_COUNTRIES)) {
                    val able = repeatAvailable && !privacy.figuresOnly
                    WrappedChip(strings.text(UiTextYearMap.ONCE), null, !(able && privacy.showRepeats), "year-map-once", enabled = !privacy.figuresOnly) { onPrivacy(privacy.copy(showRepeats = false)) }
                    WrappedChip(strings.text(UiTextYearMap.REPEATS), null, able && privacy.showRepeats, "year-map-repeats", enabled = able) { onPrivacy(privacy.copy(showRepeats = true)) }
                }
                if (!privacy.figuresOnly) StudioNote(strings.text(when { history.repeats.isEmpty() -> UiTextYearMap.NOTE_NO_REPEATS; !repeatAvailable -> UiTextYearMap.NOTE_REPEAT_LIMIT; else -> UiTextYearMap.NOTE_REPEATS }), "year-map-note-repeats")
                WrappedFilterGroup(strings.text(UiTextYearMap.GROUP_SHOW)) {
                    WrappedChip(strings.text(UiTextYearMap.SHOW_EARLIER), null, privacy.showEarlier && !privacy.figuresOnly, "year-map-earlier", enabled = !privacy.figuresOnly) { onPrivacy(privacy.copy(showEarlier = !privacy.showEarlier)) }
                    WrappedChip(strings.text(UiTextYearMap.SHOW_TOTAL), null, privacy.showTotal, "year-map-total") { onPrivacy(privacy.copy(showTotal = !privacy.showTotal)) }
                    WrappedChip(strings.text(UiTextYearMap.SHOW_FIGURES), null, privacy.figuresOnly, "year-map-figures") { onPrivacy(privacy.copy(figuresOnly = !privacy.figuresOnly)) }
                }
                WrappedFilterGroup(strings.text(UiTextYearMap.GROUP_LANGUAGE)) {
                    for (language in UiLanguages.supported) WrappedChip(language.nativeName, null, locale == language.code, "year-map-language-${language.code}") { onLocale(language.code) }
                }
                WrappedFilterGroup(strings.text(UiTextMotion.GROUP_PREVIEW)) {
                    WrappedChip(strings.text(UiTextMotion.SAFE_ZONE), null, safeZone, "year-map-safe-zone") { safeZone = !safeZone }
                    WrappedChip(strings.text(UiTextMotion.REDUCED), null, reduced.selected, "year-map-reduced", enabled = reduced.enabled) { wantsReduced = !wantsReduced }
                }
                StudioNote(strings.text(when {
                    film.figuresOnly -> UiTextYearMap.PRIVACY_FIGURES
                    else -> UiTextYearMap.PRIVACY
                }), "year-map-privacy")
                if (film.earlier.isNotEmpty()) StudioNote(strings.text(UiTextYearMap.PRIVACY_EARLIER), "year-map-privacy-earlier")
            }
            YearMapExport(film, words.locale, length, wide, { timeline.closeMicros - 500_000 }, painter, saveFile) { output ->
                // A map and a painter of its own: the encoder works beside the preview and must not share their paths.
                val own = YearMapScript(film, rings)
                val drawn = YearMapPainter(own, words, exportMeasurer, fonts, mark)
                FilmVideoFrames(output, own.timeline.frames(output.fps), { own.timeline.microsAt(it, output.fps) }) { canvas, size, micros -> drawn.draw(canvas, size, micros) }
            }
            StudioDrawer(strings.text(UiTextYearMap.TRANSCRIPT), StatIcons.Info, details, "year-map-transcript", { details = !details }) {
                for (line in transcript) Text(line, style = MaterialTheme.typography.bodyMedium)
                if (film.newCount != null) StudioNote(strings.text(UiTextYearMap.NOTE_NEW), "year-map-note-new")
                if (!film.figuresOnly && history.approximateOrder) StudioNote(strings.text(UiTextYearMap.NOTE_ORDER), "year-map-note-order")
            }
        }

        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            StudioStage(width, modifier = Modifier.testTag("year-map-stage")) { Preview(); Transport() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) { Details() }
        } else Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            StudioStage(null, modifier = Modifier.testTag("year-map-stage")) { Preview(); Transport() }
            Details()
        }
    }
}

/**
 * What can leave the app. The cover is always there. A video is offered only where this device really makes one; otherwise the
 * size and the frame rate stand with the project for a computer, so nothing here promises a video that the phone cannot make.
 */
@Composable
private fun YearMapExport(
    film: YearMapFilmData, locale: String, length: String, wide: Boolean, coverMicros: () -> Long, painter: YearMapPainter,
    saveFile: (String, String, ByteArray, Boolean) -> Boolean, frames: (TravelFilmOutput) -> FilmVideoFrames,
) {
    val strings = LocalUiStrings.current
    val exporter = LocalFilmVideoExporter.current
    // Leaving the film, changing what it shows or changing the account ends this scope and the unfinished video with it.
    val scope = rememberCoroutineScope()
    var output by remember { mutableStateOf(TravelFilmOutput(TravelFilmQuality.ULTRA_HD, 60, motionBlur = false)) }
    var result by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var percent by remember { mutableIntStateOf(0) }
    var handing by remember { mutableStateOf(false) }
    var computer by remember { mutableStateOf(wide) }
    fun cover(share: Boolean) {
        val bytes = cancellableRunCatching { encodePng(painter.cover(coverMicros())) }.getOrNull()
        val done = bytes != null && saveFile("tripventory-${film.slug}.png", "image/png", bytes, share)
        result = if (done) UiTextYearMap.COVER_SAVED else UiTextTravelFilm.EXPORT_FAILED
    }
    fun video(share: Boolean) {
        val target = exporter ?: return
        if (job != null || !target.supports(output)) return
        val chosen = output
        result = null; percent = 0; handing = false
        job = scope.launch {
            try {
                val own = coroutineContext[Job]
                val done = target.export("tripventory-${film.slug}.mp4", share, { own?.isActive == true }, { frames(chosen) }, { handing = true }) { percent = it }
                result = if (done) "motion.export.saved_notice" else "motion.export.failed"
            } catch (e: CancellationException) {
                // After the handover nobody can promise that no copy exists.
                result = if (handing) null else "motion.export.cancelled"
                throw e
            } catch (_: Exception) {
                result = "motion.export.failed"
            } finally {
                job = null
            }
        }
    }

    @Composable
    fun Profile() {
        WrappedFilterGroup(strings.text(UiTextTravelFilm.EXPORT_QUALITY)) {
            for ((quality, label) in listOf(TravelFilmQuality.FULL_HD to "1080p", TravelFilmQuality.ULTRA_HD to "4K"))
                WrappedChip(label, null, output.quality == quality, "year-map-${label.lowercase()}", enabled = job == null) { output = output.copy(quality = quality); result = null }
            for (fps in listOf(30, 60)) WrappedChip("$fps fps", null, output.fps == fps, "year-map-$fps", enabled = job == null) { output = output.copy(fps = fps); result = null }
        }
        val profile = output.profile
        Text(strings.text(UiTextYearMap.PROFILE, "${profile.width} × ${profile.height}", profile.fps, length), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("year-map-profile"))
    }

    WrappedFilterCard {
        if (exporter != null) {
            Profile()
            if (job != null) {
                Text(strings.text(UiTextYearMap.VIDEO_PROGRESS, percent), modifier = Modifier.testTag("year-map-video-progress").semantics { liveRegion = LiveRegionMode.Polite })
                OutlinedButton(onClick = { job?.cancel() }, enabled = !handing, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("year-map-video-cancel")) { Text(strings.text("motion.export.cancel")) }
            } else {
                val able = remember(exporter, output) { exporter.supports(output) }
                Button(onClick = { video(false) }, enabled = able, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("year-map-save-video")) { Text(strings.text("motion.export.save_video")) }
                OutlinedButton(onClick = { video(true) }, enabled = able, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("year-map-share-video")) { Text(strings.text("motion.export.share_video")) }
                if (!able) Text(strings.text(UiTextYearMap.VIDEO_UNSUPPORTED), style = MaterialTheme.typography.bodySmall)
            }
            StudioNote(strings.text("motion.export.mobile_silent_local_note"), "year-map-video-local")
        }
        @Composable
        fun Covers(save: Modifier, share: Modifier) {
            val first = save.heightIn(min = 48.dp).testTag("year-map-save-cover")
            if (exporter == null) Button(onClick = { cover(false) }, modifier = first) { Text(strings.text(UiTextYearMap.SAVE_COVER)) }
            else OutlinedButton(onClick = { cover(false) }, modifier = first) { Text(strings.text(UiTextYearMap.SAVE_COVER)) }
            OutlinedButton(onClick = { cover(true) }, modifier = share.heightIn(min = 48.dp).testTag("year-map-share-cover")) { Text(strings.text(UiTextYearMap.SHARE_COVER)) }
        }
        // Large text keeps whole words: the two buttons then stand under each other.
        if (LocalDensity.current.fontScale > 1.3f) Covers(Modifier.fillMaxWidth(), Modifier.fillMaxWidth())
        else Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Covers(Modifier.weight(1f), Modifier.weight(1f)) }
        result?.let { Text(strings.text(it), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("year-map-result").semantics { liveRegion = LiveRegionMode.Polite }) }
    }
    StudioDrawer(strings.text(UiTextYearMap.COMPUTER), TripventoryIcons.Download, computer, "year-map-computer", { computer = !computer }) {
        if (exporter == null) Profile()
        OutlinedButton(
            onClick = {
                result = try {
                    val bytes = YearMapFilmFile.encode(YearMapFilmFile(locale = locale, film = film, output = output)).encodeToByteArray()
                    if (saveFile("tripventory-${film.slug}.json", "application/json", bytes, false)) UiTextYearMap.PROJECT_SAVED else UiTextTravelFilm.EXPORT_FAILED
                } catch (_: IllegalArgumentException) {
                    UiTextTravelFilm.EXPORT_FAILED
                }
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("year-map-save-file"),
        ) { Text(strings.text(UiTextYearMap.SAVE_PROJECT)) }
        Text(strings.text(UiTextYearMap.FILE_HELP), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
