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
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.decodeToImageBitmap

private sealed interface YearMapLoad {
    data object Loading : YearMapLoad
    data object Failed : YearMapLoad
    class Ready(val history: YearMapHistory, val rings: List<WorldMapRing>, val mark: ImageBitmap?) : YearMapLoad
}

/**
 * "My year on the map" inside Wrapped Studio. The countries come from the analytics of the account; the picture is drawn here,
 * with the painter that the exporter uses. What the person hides is taken out of the film before anything is drawn or saved.
 */
@Composable
internal fun YearMapPanel(
    api: TravelDataApi, year: Int?, periods: @Composable () -> Unit,
    saveFile: (fileName: String, mimeType: String, bytes: ByteArray, share: Boolean) -> Boolean, modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val currentYear = remember { Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).year }
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember(year, attempt) { mutableStateOf<YearMapLoad>(YearMapLoad.Loading) }
    // These choices belong to the person and survive another year.
    var privacy by remember { mutableStateOf(YearMapPrivacy()) }
    var locale by remember { mutableStateOf(strings.language.code) }
    var ready by remember { mutableStateOf(strings) }
    LaunchedEffect(year, attempt) {
        if (year == null) return@LaunchedEffect
        load = cancellableRunCatching {
            val rings = WorldMapData.ensureLoaded()
            val mark = cancellableRunCatching { readBundledResourceBytes(YEAR_MAP_MARK).decodeToImageBitmap() }.getOrNull()
            YearMapLoad.Ready(loadYearMap(api, year, currentYear), rings, mark)
        }.getOrDefault(YearMapLoad.Failed)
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
            state is YearMapLoad.Ready && named -> {
                val film = remember(state, privacy) { state.history.film(privacy) }
                val script = remember(state, film) { YearMapScript(film, state.rings) }
                // Another choice is another film: no frame, message or cover of the previous one can stay.
                key(script, ready) {
                    YearMapPlayer(script, YearMapWords(ready), state, privacy, { privacy = it }, locale, { locale = it }, periods, saveFile)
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
    script: YearMapScript, words: YearMapWords, loaded: YearMapLoad.Ready, privacy: YearMapPrivacy, onPrivacy: (YearMapPrivacy) -> Unit,
    locale: String, onLocale: (String) -> Unit, periods: @Composable () -> Unit, saveFile: (String, String, ByteArray, Boolean) -> Boolean,
) {
    val strings = LocalUiStrings.current
    val film = script.film
    val timeline = script.timeline
    val total = timeline.frames(YearMapTimeline.FPS)
    val last = total - 1
    val fonts = TravelFilmFonts(collectorFontFamily(), FontFamily(Font(Res.font.geist_black)), FontFamily(Font(Res.font.atlas_flags)))
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val painter = remember(script, words, measurer, fonts.text, fonts.display, fonts.flags, loaded.mark) { YearMapPainter(script, words, measurer, fonts, loaded.mark) }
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

    val length = "0:" + (timeline.totalMicros / 1_000_000).toString().padStart(2, '0')
    val second by rememberFilmValue(timeline) { frame / YearMapTimeline.FPS }
    val moment by rememberFilmValue(timeline) { timeline.momentAt(timeline.microsAt(frame))?.country }
    val position = moment?.let { c -> listOfNotNull(words.country(c.key), c.month?.let(words::month)).joinToString(", ") } ?: words.year(film)
    val transcript = remember(words, film) { words.transcript(film) }
    val chapters = remember(timeline) { (timeline.moments.map { it.startMicros } + timeline.overviewMicros + timeline.finaleMicros).map { it.toFloat() / timeline.totalMicros } }
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 760.dp
        val room = if (windowHeight > 0.dp) (windowHeight - (if (wide) 360.dp else 352.dp)).coerceAtLeast(if (wide) 480.dp else 300.dp) else 540.dp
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
                if (!opened) Box(Modifier.size(76.dp).background(Color.Black.copy(alpha = 0.55f), CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.35f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(40.dp))
                }
            }
        }

        @Composable
        fun Transport() = StudioTransport(
            tag = "year-map", playing = playing, frame = { frame }, lastFrame = last,
            time = strings.text(UiTextMotion.COUNTER, "0:${second.toString().padStart(2, '0')}", length), position = position, chapters = chapters,
            onToggle = { toggle() }, onSeek = { seek(it) }, onReplay = { opened = true; frame = 0; playing = true },
        )

        @Composable
        fun Details() {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("${strings.text(UiTextYearMap.TITLE)} ${film.year}", style = MaterialTheme.typography.titleLarge)
                Text(words.figures(film).joinToString(" · ") { (n, label) -> "$n $label" }, style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("year-map-summary"))
            }
            if (loaded.history.undated > 0) StudioNote(strings.text(UiTextYearMap.NOTE_UNDATED, loaded.history.undated), "year-map-note-undated", warning = true)
            WrappedFilterCard {
                periods()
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
            YearMapExport(film, words.locale, length, { timeline.closeMicros - 500_000 }, painter, saveFile)
            StudioDrawer(strings.text(UiTextYearMap.TRANSCRIPT), StatIcons.Info, details, "year-map-transcript", { details = !details }) {
                for (line in transcript) Text(line, style = MaterialTheme.typography.bodyMedium)
                if (film.newCount != null) StudioNote(strings.text(UiTextYearMap.NOTE_NEW), "year-map-note-new")
                if (!film.figuresOnly && !film.chronological) StudioNote(strings.text(UiTextYearMap.NOTE_ORDER), "year-map-note-order")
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
private fun YearMapExport(
    film: YearMapFilmData, locale: String, length: String, coverMicros: () -> Long, painter: YearMapPainter, saveFile: (String, String, ByteArray, Boolean) -> Boolean,
) {
    val strings = LocalUiStrings.current
    var output by remember { mutableStateOf(TravelFilmOutput(TravelFilmQuality.ULTRA_HD, 60, motionBlur = false)) }
    var result by remember { mutableStateOf<String?>(null) }
    fun cover(share: Boolean) {
        val bytes = cancellableRunCatching { encodePng(painter.cover(coverMicros())) }.getOrNull()
        val done = bytes != null && saveFile("tripventory-${film.slug}.png", "image/png", bytes, share)
        result = if (done) UiTextYearMap.COVER_SAVED else UiTextTravelFilm.EXPORT_FAILED
    }
    WrappedFilterCard {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { cover(false) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("year-map-save-cover")) { Text(strings.text(UiTextYearMap.SAVE_COVER)) }
            OutlinedButton(onClick = { cover(true) }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("year-map-share-cover")) { Text(strings.text(UiTextYearMap.SHARE_COVER)) }
        }
        WrappedFilterGroup(strings.text(UiTextTravelFilm.EXPORT_QUALITY)) {
            for ((quality, label) in listOf(TravelFilmQuality.FULL_HD to "1080p", TravelFilmQuality.ULTRA_HD to "4K"))
                WrappedChip(label, null, output.quality == quality, "year-map-${label.lowercase()}") { output = output.copy(quality = quality); result = null }
            for (fps in listOf(30, 60)) WrappedChip("$fps fps", null, output.fps == fps, "year-map-$fps") { output = output.copy(fps = fps); result = null }
        }
        val profile = output.profile
        Text(strings.text(UiTextYearMap.PROFILE, "${profile.width} × ${profile.height}", profile.fps, length), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("year-map-profile"))
        OutlinedButton(
            onClick = {
                val bytes = YearMapFilmFile.encode(YearMapFilmFile(locale = locale, film = film, output = output)).encodeToByteArray()
                result = if (saveFile("tripventory-${film.slug}.json", "application/json", bytes, false)) UiTextTravelFilm.EXPORT_SAVED else UiTextTravelFilm.EXPORT_FAILED
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("year-map-save-file"),
        ) {
            Icon(TripventoryIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(strings.text(UiTextTravelFilm.EXPORT_FILE), Modifier.padding(start = 8.dp))
        }
        Text(strings.text(UiTextYearMap.FILE_HELP), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        result?.let { Text(strings.text(it), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("year-map-result").semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}
