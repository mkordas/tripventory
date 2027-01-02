package io.tripventory.compose.timelinefilm

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.shared.domain.timeline.TimelineChapter
import io.tripventory.shared.domain.timeline.TimelineFacts
import io.tripventory.shared.domain.timeline.TimelineMode
import io.tripventory.shared.domain.timeline.TimelinePlanner
import io.tripventory.shared.domain.timeline.TimelineRhythm
import io.tripventory.shared.domain.timeline.TimelineScene
import io.tripventory.shared.domain.timeline.TimelineSceneKind
import io.tripventory.shared.domain.timeline.TimelineShotRole
import kotlin.math.roundToInt
import kotlin.time.TimeSource
import kotlinx.coroutines.yield

/** Choices that change the film and nothing else. Each of them is one step that can be undone. */
@Composable
internal fun TimelineEditor(desk: TimelineDesk, facts: TimelineFacts, film: TimelineFilm?, mark: ImageBitmap?, ui: TimelineWords, locale: String, onLocale: (String) -> Unit) {
    val strings = LocalUiStrings.current
    val edits = desk.edits
    val history = desk.history ?: return
    val atlas = desk.atlas ?: return
    fun t(key: String, vararg args: Any?) = strings.text("timeline.ui.$key", *args)

    if (film != null) {
        val hooks = film.plan.hooks
        if (hooks.size > 1) WrappedFilterGroup(t("opening")) {
            hooks.forEachIndexed { i, hook -> WrappedChip(ui.hook(hook), null, (edits.opening ?: 0) == i, "timeline-opening-$i") { desk.edit { it.copy(opening = i) } } }
        }
        val versions = remember(history, edits) { TimelinePlanner.versions(history, atlas, edits) }
        if (versions.size > 1) WrappedFilterGroup(t("version")) {
            // Two preferences that give the same scenes are one version, whichever of them is selected.
            val shown = film.plan.scenes.map { it.id }
            for ((emphasis, plan) in versions) WrappedChip(t("version.${emphasis.name.lowercase()}"), null, plan.scenes.map { it.id } == shown, "timeline-version-${emphasis.name.lowercase()}") { desk.edit { it.copy(emphasis = emphasis) } }
        }
    }

    TimelineChapters(desk, facts, ui)

    if (film != null && film.plan.scenes.isNotEmpty()) {
        Text(t("scenes"), style = MaterialTheme.typography.titleSmall)
        if (film.plan.overflow.isNotEmpty()) {
            val names = film.plan.overflow.mapNotNull { id -> desk.finder?.scenes?.firstOrNull { it.id == id } }.joinToString(", ") { ui.caption(it, film.plan, film.script.kind(it)).title }
            StudioNote(t("overflow", names), "timeline-overflow", warning = true)
        }
        val stills = sceneStills(film, mark)
        film.plan.scenes.forEachIndexed { i, scene -> SceneRow(desk, facts, film, ui, scene, i, stills[scene.id]) }
    }
    WrappedFilterGroup(t("transport")) {
        WrappedChip(t("transport_auto"), null, edits.transport, "timeline-transport-auto") { desk.edit { it.copy(transport = true) } }
        WrappedChip(t("transport_none"), null, !edits.transport, "timeline-transport-none") { desk.edit { it.copy(transport = false) } }
    }
    WrappedFilterGroup(t("privacy")) {
        WrappedChip(t("countries_only"), null, edits.countriesOnly, "timeline-countries-only") { desk.edit { it.copy(countriesOnly = !it.countriesOnly) } }
        WrappedChip(t("returns"), null, edits.returns, "timeline-returns") { desk.edit { it.copy(returns = !it.returns) } }
        for (c in facts.allCountries.filter { it.key in facts.countryKeys || it.key in edits.hiddenCountries })
            WrappedChip(ui.country(c.key), null, c.key !in edits.hiddenCountries, "timeline-country-${c.key}") { desk.edit { it.copy(hiddenCountries = if (c.key in it.hiddenCountries) it.hiddenCountries - c.key else it.hiddenCountries + c.key) } }
    }
    if (film != null) {
        // Word for word what the film gives away; nothing else of the file is in it.
        var viewer by remember { mutableStateOf(false) }
        TextButton(onClick = { viewer = !viewer }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-viewer")) { Text(t("as_viewer")) }
        if (viewer) Column(Modifier.testTag("timeline-viewer-lines"), verticalArrangement = Arrangement.spacedBy(4.dp)) { film.transcript.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) } }
    }
    StudioNote(t("privacy_note"), "timeline-privacy")
    Rhythm(desk)
    WrappedFilterGroup(t("language")) {
        for (language in UiLanguages.supported) WrappedChip(language.nativeName, null, locale == language.code, "timeline-language-${language.code}") { onLocale(language.code) }
    }
}

/** The picture of every scene out of the film itself, drawn one at a time. An older one stays until its next one is ready. */
@Composable
private fun sceneStills(film: TimelineFilm, mark: ImageBitmap?): Map<String, ImageBitmap> {
    val fonts = timelineFonts()
    val measurer = rememberTextMeasurer(cacheSize = 64)
    var stills by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(film, mark, fonts.text, fonts.display, fonts.flags) {
        val own = film.apart()
        val painter = TimelineFilmPainter(own.script, own.words, own::firstMonth, measurer, fonts, mark, own.photo)
        own.plan.shots.forEachIndexed { i, shot ->
            val id = shot.scene?.id ?: return@forEachIndexed
            if (shot.role != TimelineShotRole.SCENE) return@forEachIndexed
            yield()
            stills = stills + (id to ImageBitmap(216, 384).also { painter.draw(Canvas(it), Size(216f, 384f), own.script.still(i)) })
        }
    }
    return stills
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SceneRow(desk: TimelineDesk, facts: TimelineFacts, film: TimelineFilm, ui: TimelineWords, scene: TimelineScene, index: Int, still: ImageBitmap?) {
    val strings = LocalUiStrings.current
    fun t(key: String, vararg args: Any?) = strings.text("timeline.ui.$key", *args)
    var why by remember(scene.id) { mutableStateOf(false) }
    var swap by remember(scene.id) { mutableStateOf(false) }
    var icon by remember(scene.id) { mutableStateOf(false) }
    val said = ui.caption(scene, film.plan, film.script.kind(scene))
    val pinned = scene.id in desk.edits.pinned
    Column(Modifier.fillMaxWidth().testTag("timeline-scene-$index")) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val frame = Modifier.width(72.dp).aspectRatio(9f / 16f).clip(RoundedCornerShape(10.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
            if (still != null) Image(still, contentDescription = null, modifier = frame) else Box(frame)
            Column(Modifier.weight(1f)) {
                Text(listOfNotNull(said.label, said.title, said.detail).joinToString(" · "), style = MaterialTheme.typography.bodyLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    @Composable
                    fun Act(key: String, tag: String, onClick: () -> Unit) = TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-$tag-$index")) { Text(t(key)) }
                    Act(if (pinned) "unpin" else "pin", "pin") { desk.edit { it.copy(pinned = if (pinned) it.pinned - scene.id else it.pinned + scene.id) } }
                    Act("swap", "swap") { swap = !swap }
                    Act("hide", "hide") { desk.edit { it.copy(dropped = it.dropped + scene.id, pinned = it.pinned - scene.id) } }
                    // Another icon is only for a single ride; the chain of a whole day keeps its order.
                    if (scene.proof.size == 1 && (scene.kind == TimelineSceneKind.CROSSING || scene.kind == TimelineSceneKind.TRAIL)) Act("transport", "icon") { icon = !icon }
                    Act("why", "why") { why = !why }
                }
            }
        }
        if (why) Text(strings.text("timeline.why.${scene.why.name.lowercase()}"), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("timeline-why-text-$index"))
        if (swap) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (other in desk.finder?.let { TimelinePlanner.alternatives(facts, it, film.plan, scene.id) }.orEmpty()) {
                val name = ui.caption(other, film.plan, other.place?.let { desk.atlas?.place(it)?.kind })
                WrappedChip(listOfNotNull(name.label, name.title).joinToString(" · "), null, false, "timeline-swap-$index-${other.id}") {
                    // The place in the film stays: the new scene is pinned and the old one leaves.
                    desk.edit { it.copy(dropped = it.dropped + scene.id, pinned = it.pinned - scene.id + other.id) }
                }
            }
        }
        if (icon) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val leg = scene.proof.single()
            val own = leg in desk.edits.icons
            WrappedChip(t("transport_auto"), null, !own, "timeline-icon-$index-auto") { desk.edit { it.copy(icons = it.icons - leg) } }
            WrappedChip(t("transport_none"), null, own && desk.edits.icons[leg] == null, "timeline-icon-$index-none") { desk.edit { it.copy(icons = it.icons + (leg to null)) } }
            for (mode in TimelineMode.entries) WrappedChip(ui.mode(mode), null, own && desk.edits.icons[leg] == mode, "timeline-icon-$index-${mode.name.lowercase()}") { desk.edit { it.copy(icons = it.icons + (leg to mode)) } }
        }
    }
}

/** The name of a journey: its countries, a place when there is only one country, and its month. */
internal fun TimelineWords.chapter(facts: TimelineFacts, chapter: TimelineChapter): String {
    val abroad = chapter.countries.filter { it !in facts.history.homeCountries }.ifEmpty { chapter.countries }
    val what = if (abroad.size == 1) listOfNotNull(country(abroad.single()), chapter.places.firstOrNull()?.let(::place)) else abroad.take(3).map(::country)
    val m = chapter.stays.first().month
    return (what.joinToString(" · ") + if (abroad.size > 3) " +${abroad.size - 3}" else "") + (m?.let { ", ${month(it)} ${it / 12}" } ?: "")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimelineChapters(desk: TimelineDesk, facts: TimelineFacts, ui: TimelineWords) {
    val strings = LocalUiStrings.current
    fun t(key: String, vararg args: Any?) = strings.text("timeline.ui.$key", *args)
    val edits = desk.edits
    val years = remember(desk.history) { desk.history!!.stays.map { io.tripventory.shared.domain.timeline.TimelineMoment.monthAt(it.start.epoch) / 12 }.distinct().sorted() }
    if (years.size > 1) WrappedFilterGroup(t("years")) {
        WrappedChip(t("all"), null, edits.from == null && edits.to == null, "timeline-years-all") { desk.edit { it.copy(from = null, to = null, chapter = null) } }
        for (year in years) WrappedChip("$year", null, edits.from == year * 12 && edits.to == year * 12 + 11, "timeline-year-$year") { desk.edit { it.copy(from = year * 12, to = year * 12 + 11, chapter = null) } }
    }
    var most by remember { mutableStateOf(12) }
    if (facts.chapters.size > 1) WrappedFilterGroup(t("chapters"), "${facts.chapters.size}") {
        WrappedChip(t("all"), null, edits.chapter == null, "timeline-chapter-all") { desk.edit { it.copy(chapter = null) } }
        facts.chapters.takeLast(most).forEachIndexed { i, c -> WrappedChip(ui.chapter(facts, c), null, edits.chapter == c.id, "timeline-chapter-$i") { desk.edit { it.copy(chapter = if (it.chapter == c.id) null else c.id) } } }
        if (facts.chapters.size > most) TextButton(onClick = { most += 24 }, modifier = Modifier.testTag("timeline-chapters-more")) { Text(t("show_more", facts.chapters.size - most)) }
    }
    val chapter = facts.chapters.firstOrNull { it.id == edits.chapter } ?: return
    val before = facts.chapters.getOrNull(facts.chapters.indexOf(chapter) - 1)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (before != null) TextButton(onClick = { desk.edit { it.copy(joins = it.joins + chapter.id, splits = it.splits - chapter.id, chapter = before.id) } }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-join")) { Text(t("join")) }
        // Splitting is offered where the country changes: those are the places where people begin another journey.
        chapter.stays.zipWithNext().filter { (a, b) -> facts.countryKey(a) != facts.countryKey(b) }.distinctBy { it.second.id }.take(6).forEach { (_, next) ->
            TextButton(onClick = { desk.edit { it.copy(splits = it.splits + next.id, joins = it.joins - next.id) } }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-split-${next.id}")) { Text("${t("split")}: ${facts.countryKey(next)?.let(ui::country) ?: ""}") }
        }
    }
}

/** A tempo for a sound that is added later. Tapping measures it; the film itself stays silent. */
@Composable
private fun Rhythm(desk: TimelineDesk) {
    val strings = LocalUiStrings.current
    fun t(key: String, vararg args: Any?) = strings.text("timeline.ui.$key", *args)
    val now = desk.edits.rhythm
    var taps by remember { mutableStateOf(emptyList<TimeSource.Monotonic.ValueTimeMark>()) }
    WrappedFilterGroup(t("rhythm"), now?.let { "${it.bpm.roundToInt()} BPM" }, now != null) {
        WrappedChip(t("rhythm_off"), null, now == null, "timeline-rhythm-off") { taps = emptyList(); desk.edit { it.copy(rhythm = null) } }
        for (bpm in listOf(90, 100, 120, 128)) WrappedChip("$bpm BPM", null, now?.bpm == bpm.toDouble(), "timeline-rhythm-$bpm") { desk.edit { it.copy(rhythm = TimelineRhythm(bpm.toDouble(), now?.shiftMillis ?: 0)) } }
        WrappedChip(t("tap"), null, false, "timeline-rhythm-tap") {
            val mark = TimeSource.Monotonic.markNow()
            taps = (if (taps.lastOrNull()?.let { (mark - it).inWholeMilliseconds > 2_000 } == true) emptyList() else taps).takeLast(7) + mark
            if (taps.size >= 4) {
                // The middle gap, so one late finger does not change the tempo.
                val gap = taps.zipWithNext { a, b -> (b - a).inWholeMilliseconds }.sorted().let { it[it.size / 2] }
                val bpm = 60_000.0 / gap.coerceAtLeast(1)
                if (bpm in 40.0..220.0) desk.edit { it.copy(rhythm = TimelineRhythm(bpm.roundToInt().toDouble(), it.rhythm?.shiftMillis ?: 0)) }
            }
        }
        if (now != null) for (step in listOf(-50, 50)) TextButton(onClick = { desk.edit { it.copy(rhythm = now.copy(shiftMillis = (now.shiftMillis + step).coerceIn(-1_000, 1_000))) } }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-rhythm-shift$step")) {
            Text("${t("beat_shift")} ${if (step > 0) "+" else "−"}50 ms")
        }
    }
}
