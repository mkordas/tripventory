package io.tripventory.compose.timelinefilm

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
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
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextMotion
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.motion.MotionPreviewClock
import io.tripventory.compose.motion.collectorFontFamily
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.compose.resources.Res
import io.tripventory.compose.resources.atlas_flags
import io.tripventory.compose.resources.geist_black
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.wrapped.StudioDrawer
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.StudioSegment
import io.tripventory.compose.wrapped.StudioSegments
import io.tripventory.compose.wrapped.StudioStage
import io.tripventory.compose.wrapped.StudioTransport
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterCard
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.compose.wrapped.film.TravelFilmFonts
import io.tripventory.compose.wrapped.film.YEAR_MAP_MARK
import io.tripventory.compose.wrapped.rememberFilmValue
import io.tripventory.shared.domain.timeline.TimelineFacts
import io.tripventory.shared.domain.timeline.TimelineJourneys
import io.tripventory.shared.domain.timeline.TimelineLength
import io.tripventory.shared.domain.timeline.TimelinePlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.decodeToImageBitmap

/** Everything the picture is made of, for one plan in one language. Each user of it draws with a painter of its own. */
internal class TimelineFilm(val plan: TimelinePlan, val words: TimelineWords, val scenery: TimelineScenery) {
    val revision: String = "${plan.revision}-${words.strings.language.code}"
    val transcript: List<String> by lazy { words.transcript(plan) }
    fun painter(measurer: TextMeasurer, fonts: TravelFilmFonts, mark: ImageBitmap?) = TimelineFilmPainter(plan, scenery, words, measurer, fonts, mark)
}

@Composable
internal fun timelineFonts() = TravelFilmFonts(collectorFontFamily(), FontFamily(Font(Res.font.geist_black)), FontFamily(Font(Res.font.atlas_flags)))

@Composable
internal fun TimelineStudio(
    desk: TimelineDesk, account: TimelineAccount?, placesFirst: Boolean, ability: TimelineAbility, recorder: TimelineRecorder?, onSignIn: (() -> Unit)?, link: String?,
    saveFile: (String, String, ByteArray, Boolean) -> Boolean, chooser: @Composable ((TimelineSource?) -> Unit) -> (() -> Unit),
    sessionCurrent: () -> Boolean,
) {
    val strings = LocalUiStrings.current
    val facts = desk.facts ?: return
    var locale by remember { mutableStateOf(strings.language.code) }
    var words by remember { mutableStateOf<TimelineWords?>(null) }
    var mark by remember { mutableStateOf<ImageBitmap?>(null) }
    var scenery by remember { mutableStateOf<TimelineScenery?>(null) }
    LaunchedEffect(locale) {
        val language = UiLanguages.fromTag(locale)
        if (mark == null) mark = cancellableRunCatching { readBundledResourceBytes(YEAR_MAP_MARK).decodeToImageBitmap() }.getOrNull()
        cancellableRunCatching { UiStrings.ensureLoaded(language); TerritoryNames.ensureLoaded(language); TerritoryNames.ensureLoaded(UiLanguages.fromTag("en")) }
        if (scenery == null) scenery = TimelineScenery(TimelineGlobe.load(desk.rings), TimelineModels.load())
        words = TimelineWords(UiStrings(language), TimelinePlaceNames.load(language))
    }
    val spoken = words?.takeIf { it.strings.language.code == UiLanguages.fromTag(locale).code }
    val ground = scenery
    if (spoken == null || ground == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return }
    val plan = desk.plan
    val history = desk.history
    val edits = desk.edits
    val selectedLocale = locale
    val film = remember(plan, spoken, ground) { plan?.let { TimelineFilm(it, spoken, ground) } }
    // Read the live desk as well as Compose's committed render. A clear/redaction
    // must revoke an old encoder even before the next recomposition or effect runs.
    val isCurrent = { sessionCurrent() && desk.history === history && desk.edits === edits && locale == selectedLocale && desk.phase == TimelinePhase.Ready }
    var found by remember { mutableStateOf(placesFirst) }
    var custom by remember { mutableStateOf(false) }
    var publish by remember { mutableStateOf(false) }
    val windowHeight = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.height.toDp() }

    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val wide = maxWidth >= 760.dp
        // Leave space for the full transport on desktop and the duration switch and
        // primary save action on a phone. Small windows and larger text still scroll.
        val room = if (windowHeight > 0.dp)
            (windowHeight - (if (wide) 360.dp else 430.dp)).coerceAtLeast(if (wide) 340.dp else 260.dp)
        else 540.dp
        val width = minOf(if (wide) 420.dp else 360.dp, room * 9f / 16f, if (wide) maxWidth * .42f else maxWidth)

        @Composable
        fun Player() {
            if (film == null) StudioNote(strings.text(
                if (edits.hiddenCountries.isNotEmpty()) "timeline.ui.privacy_empty" else "timeline.ui.problem_empty"
            ), "timeline-empty", warning = true)
            else androidx.compose.runtime.key(film) { TimelinePlayer(film, mark, width, wide) }
        }

        @Composable
        fun Main() {
            if (desk.demo) StudioNote(strings.text("timeline.ui.demo_note"), "timeline-demo-note")
            StudioSegments(listOf(TimelineLength.MINUTE to "minute", TimelineLength.LONG to "long").map { (length, key) ->
                StudioSegment(strings.text("timeline.ui.$key"), null, desk.edits.length == length, "timeline-$key") { desk.edit { it.copy(length = length) } }
            })
            if (plan != null && plan.seconds < plan.length.seconds - 1) StudioNote(strings.text("timeline.ui.shorter", plan.seconds), "timeline-length-note")
            // Saving stays in the first window of a phone, also when the file has more years.
            if (film != null) TimelineSave(film, mark, ability, recorder, isCurrent) { publish = true }
            val years = remember(history) { history?.let(TimelineJourneys::years).orEmpty().asReversed() }
            if (years.size > 1) WrappedFilterGroup(strings.text("timeline.ui.years")) {
                for (year in years) WrappedChip("$year", null, desk.edits.from == year * 12, "timeline-year-$year") { desk.edit { it.ofYear(year) } }
            }
        }

        @Composable
        fun More() {
            if (desk.canUndo) TextButton(onClick = desk::undo, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-undo")) { Text(strings.text("timeline.ui.undo")) }
            @Composable
            fun Findings() = StudioDrawer(strings.text("timeline.ui.found"), Icons.Filled.Search, found, "timeline-found", { found = !found }) { TimelineFindings(desk, facts, TimelineWords(strings, spoken.names), chooser, sessionCurrent) }
            if (placesFirst) Findings()
            StudioDrawer(strings.text("timeline.ui.customise"), TripventoryIcons.Tune, custom, "timeline-customise", { custom = !custom }) {
                TimelineEditor(desk, facts, film, TimelineWords(strings, spoken.names), locale) { locale = it }
            }
            if (!placesFirst) Findings()
            if (film != null) StudioDrawer(strings.text("timeline.ui.publish"), Icons.Filled.Share, publish, "timeline-publish", { publish = !publish }) { androidx.compose.runtime.key(film, mark) { TimelinePublish(film, mark, link, saveFile, isCurrent) } }
            if (!desk.demo) TimelineImportPanel(desk, account, spoken.names, onSignIn)
        }

        if (wide) Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            StudioStage(width) { Player() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) { Main(); More() }
        } else Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
            StudioStage(null) { Player() }
            Main(); More()
        }
    }
}

@Composable
private fun TimelinePlayer(film: TimelineFilm, mark: ImageBitmap?, width: androidx.compose.ui.unit.Dp, wide: Boolean) {
    val strings = LocalUiStrings.current
    val plan = film.plan
    val last = plan.pictures - 1
    val fonts = timelineFonts()
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val painter = remember(film, measurer, fonts.text, fonts.display, fonts.flags, mark) { film.painter(measurer, fonts, mark) }
    val reduced = remember { platformPrefersReducedMotion() }
    // The finished line stands until the first play.
    val poster = (TimelinePlan.HOOK - 12) * TimelineLength.PICTURES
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
                val (next, rest) = MotionPreviewClock.advanceAdaptive(frame, plan.pictures, now - before, leftover, TimelineLength.RATE)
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
    val second by rememberFilmValue(plan) { frame / TimelineLength.RATE }
    val title by rememberFilmValue(plan) { (frame / TimelineLength.PICTURES).let { now -> plan.titles.indexOfLast { now - TimelinePlan.HOOK - TimelinePlan.REWIND >= it.from }.takeIf { now < plan.finale } } ?: -1 }
    val position = remember(title, film) { plan.titles.getOrNull(title)?.let { t -> (t.lands.map(film.words::land) + listOfNotNull(t.town?.let(film.words::place))).joinToString(" · ") } ?: "${plan.year}" }
    var focused by remember { mutableStateOf(false) }
    val corners = MaterialTheme.shapes.large
    Box(
        Modifier.width(width).aspectRatio(9f / 16f).clip(corners).testTag("timeline-preview")
            .semantics { contentDescription = film.words.spoken(plan) }
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.Spacebar -> toggle()
                    Key.DirectionRight -> seek(frame + TimelineLength.RATE / 2)
                    Key.DirectionLeft -> seek(frame - TimelineLength.RATE / 2)
                    Key.MoveHome -> seek(0)
                    Key.MoveEnd -> seek(last)
                    else -> return@onKeyEvent false
                }
                true
            }
            .focusable()
            .pointerInput(Unit) { detectTapGestures { toggle() } }
            .border(if (focused) 2.dp else 1.dp, if (focused) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = .08f), corners),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) { with(painter) { picture((if (opened) frame else poster) / TimelineLength.PICTURES.toDouble(), reduced) } }
    }
    StudioTransport(
        tag = "timeline", playing = playing, frame = { frame }, lastFrame = last,
        time = strings.text(UiTextMotion.COUNTER, clock(second), clock(plan.seconds)), position = position,
        chapters = remember(plan) { plan.chapters.map { it.toFloat() / plan.frames } },
        onToggle = { toggle() }, onSeek = { seek(it) }, onReplay = { opened = true; frame = 0; playing = true },
        modifier = if (wide) Modifier else Modifier.width(maxOf(width, 320.dp)),
    )
}

/** Saving and sharing. One film is made once and belongs to exactly one revision; any change of the film withdraws it. */
/** Render identity and operation ticket are distinct. A late encoder must never own a new operation. */
internal class TimelineExportFence {
    private var ticket: Any? = null
    fun begin(): Any? = if (ticket != null) null else Any().also { ticket = it }
    fun owns(operation: Any): Boolean = ticket === operation
    fun finish(operation: Any) { if (owns(operation)) ticket = null }
    fun invalidate() { ticket = null }
}

private data class TimelineVideoReceipt(
    val film: TimelineFilm, val mark: ImageBitmap?, val recorder: TimelineRecorder, val video: TimelineVideo,
)

@Composable
private fun TimelineSave(film: TimelineFilm, mark: ImageBitmap?, ability: TimelineAbility, recorder: TimelineRecorder?, isCurrent: () -> Boolean, onSaved: () -> Unit) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val fonts = timelineFonts()
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val latestFilm by rememberUpdatedState(film)
    val latestMark by rememberUpdatedState(mark)
    val latestRecorder by rememberUpdatedState(recorder)
    val latestAbility by rememberUpdatedState(ability)
    val latestCurrent by rememberUpdatedState(isCurrent)
    val latestSaved by rememberUpdatedState(onSaved)
    val fence = remember { TimelineExportFence() }
    var mounted by remember { mutableStateOf(true) }
    var video by remember { mutableStateOf<TimelineVideoReceipt?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var making by remember { mutableStateOf<Any?>(null) }
    var handingOff by remember { mutableStateOf(false) }
    var percent by remember { mutableIntStateOf(0) }
    var said by remember { mutableStateOf<String?>(null) }
    fun matches(receipt: TimelineVideoReceipt) = mounted && latestAbility == TimelineAbility.YES && latestCurrent() &&
        receipt.film === latestFilm && receipt.mark === latestMark && receipt.recorder === latestRecorder
    fun revoke() {
        fence.invalidate(); making = null; handingOff = false; job?.cancel(); job = null
        video?.video?.release(); video = null
    }
    LaunchedEffect(film, mark, recorder, ability) {
        if (making != null || handingOff || video?.let { !matches(it) } == true) { revoke(); said = "stale" }
    }
    DisposableEffect(Unit) { onDispose { mounted = false; revoke() } }
    val name = "tripventory-${film.plan.year}-${film.plan.seconds}s.mp4"

    fun make(then: suspend (TimelineVideo, () -> Boolean) -> Unit) {
        val maker = recorder ?: return
        fun current() = mounted && latestAbility == TimelineAbility.YES && latestCurrent() &&
            latestFilm === film && latestMark === mark && latestRecorder === maker
        if (!current()) return
        val ticket = fence.begin() ?: return
        val cached = video?.takeIf(::matches)
        said = null; percent = 0
        if (cached == null) making = ticket else handingOff = true
        fun valid() = fence.owns(ticket) && current()
        job = scope.launch {
            var unclaimed: TimelineVideo? = null
            try {
                val output = if (cached != null) cached.video else {
                    val painter = film.painter(measurer, fonts, mark)
                    val made = maker.record(film.plan.pictures, { n, canvas -> painter.film(canvas, n) }) { if (valid()) percent = it }
                    unclaimed = made
                    currentCoroutineContext().ensureActive()
                    if (!valid()) return@launch
                    video?.video?.release()
                    video = TimelineVideoReceipt(film, mark, maker, made)
                    unclaimed = null
                    said = "ready"
                    made
                }
                currentCoroutineContext().ensureActive()
                if (!valid()) return@launch
                making = null; handingOff = true
                then(output, ::valid)
            } catch (e: CancellationException) {
                if (valid()) said = "cancelled"
                throw e
            } catch (_: Throwable) {
                if (valid()) said = "failed"
            } finally {
                unclaimed?.release()
                if (fence.owns(ticket)) {
                    fence.finish(ticket); making = null; handingOff = false; job = null
                }
            }
        }
    }

    WrappedFilterCard {
        if (ability == TimelineAbility.NO) StudioNote(strings.text("timeline.ui.unable"), "timeline-unable", warning = true)
        else if (making != null) {
            LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth())
            Text(strings.text("timeline.ui.making", percent), modifier = Modifier.testTag("timeline-making"))
            OutlinedButton(onClick = { revoke(); said = "cancelled" }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("timeline-making-cancel")) { Text(strings.text("timeline.ui.cancel")) }
        } else {
            Button(onClick = { make { output, valid ->
                val saved = output.save(name, valid)
                if (valid()) said = if (saved) { latestSaved(); "saved" } else "failed"
            } }, enabled = ability == TimelineAbility.YES && !handingOff, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("timeline-save")) {
                Text(strings.text("timeline.ui.save"), style = MaterialTheme.typography.titleMedium)
            }
            // A share sheet opens only right after a tap, so a film that is still to be made is announced and shared with the next tap.
            val ready = video?.takeIf(::matches)?.video
            if (ready == null || ready.canShare) OutlinedButton(onClick = { if (ready != null) make { output, valid -> output.share(name, valid) } else make { _, _ -> } }, enabled = ability == TimelineAbility.YES && !handingOff, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("timeline-share")) { Text(strings.text("timeline.ui.share")) }
        }
        said?.let { key ->
            val megabytes = video?.takeIf(::matches)?.video?.bytes?.let { " " + (it / 1_048_576.0).let { v -> "${(v * 10).toInt() / 10.0} MB" } } ?: ""
            Text(strings.text("timeline.ui.$key") + if (key == "ready" || key == "saved") megabytes else "", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("timeline-result").semantics { liveRegion = LiveRegionMode.Polite })
        }
        Text("MP4 · 1080 × 1920 · ${film.plan.seconds} s", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("timeline-profile"))
    }
}
