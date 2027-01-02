package io.tripventory.compose.timelinefilm

import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.encodePng
import io.tripventory.compose.platformCopyText
import io.tripventory.shared.domain.timeline.TimelineShotRole
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/** A fixed picture of the film that can stand for it. */
internal enum class TimelineCover { MAP, FACT, MEMORY }

/** Real moments of this film: its finished map, its strongest sentence and its first chosen scene. */
internal fun TimelineFilmScript.covers(): Map<TimelineCover, Int> = buildMap {
    put(TimelineCover.MAP, still(plan.shots.indexOfFirst { it.role == TimelineShotRole.FINALE }))
    val scenes = plan.shots.withIndex().filter { it.value.role == TimelineShotRole.SCENE }
    val record = scenes.firstOrNull { it.value.scene?.record != null }
    val memory = scenes.firstOrNull { it.value.scene?.place != null && it.value.scene?.record == null } ?: scenes.firstOrNull { it != record }
    (record ?: scenes.firstOrNull { it != memory })?.let { put(TimelineCover.FACT, still(it.index)) }
    memory?.let { put(TimelineCover.MEMORY, still(it.index)) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimelinePublish(film: TimelineFilm, mark: ImageBitmap?, link: String?, saveFile: (String, String, ByteArray, Boolean) -> Boolean, isCurrent: () -> Boolean) {
    val ui = io.tripventory.compose.LocalUiStrings.current
    fun t(key: String, vararg args: Any?) = ui.text("timeline.ui.$key", *args)
    val scope = rememberCoroutineScope()
    val latestCurrent by rememberUpdatedState(isCurrent)
    var mounted by remember { mutableStateOf(true) }
    DisposableEffect(Unit) { onDispose { mounted = false } }
    fun current() = mounted && latestCurrent()
    val fonts = timelineFonts()
    val measurer = rememberTextMeasurer(cacheSize = 64)
    val painter = remember(film, mark, fonts.text, fonts.display, fonts.flags) { film.apart().let { TimelineFilmPainter(it.script, it.words, it::firstMonth, measurer, fonts, mark, it.photo) } }
    val covers = remember(film) { film.script.covers() }
    var chosen by remember { mutableStateOf(TimelineCover.MAP) }
    var said by remember(film, mark) { mutableStateOf<String?>(null) }
    // Small pictures of the same frames, drawn one at a time so that the page stays awake.
    var small by remember(film, mark) { mutableStateOf<Map<TimelineCover, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(painter) {
        for ((cover, frame) in covers) {
            yield(); if (!current()) return@LaunchedEffect
            val image = ImageBitmap(360, 640).also { painter.draw(Canvas(it), Size(360f, 640f), frame) }
            if (!current()) return@LaunchedEffect
            small = small + (cover to image)
        }
    }
    val cover = chosen.takeIf { it in covers } ?: TimelineCover.MAP
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for (kind in TimelineCover.entries.filter { it in covers }) Column(
            Modifier.weight(1f).selectable(cover == kind, onClick = { chosen = kind }).testTag("timeline-cover-${kind.name.lowercase()}"), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val frame = Modifier.fillMaxWidth().aspectRatio(9f / 16f).clip(RoundedCornerShape(12.dp)).border(if (cover == kind) 3.dp else 1.dp, if (cover == kind) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            small[kind]?.let { Image(it, contentDescription = null, modifier = frame) } ?: androidx.compose.foundation.layout.Box(frame)
            Text(t("cover.${kind.name.lowercase()}"), style = MaterialTheme.typography.labelLarge)
        }
    }
    fun picture(tall: Boolean) = scope.launch {
        val frame = covers.getValue(cover)
        yield()
        if (!current()) return@launch
        val bytes = encodePng(if (tall) painter.cover(frame) else painter.portrait(frame))
        currentCoroutineContext().ensureActive()
        if (!current()) return@launch
        said = if (bytes != null && saveFile("tripventory-${cover.name.lowercase()}-${if (tall) "9x16" else "4x5"}.png", "image/png", bytes, false)) "picture_saved" else "failed"
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { picture(true) }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-save-cover")) { Text(t("save_cover")) }
        OutlinedButton(onClick = { picture(false) }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-save-portrait")) { Text(t("save_portrait")) }
    }
    // Native apps copy through Compose; a browser needs its own call.
    val clipboard = LocalClipboardManager.current
    fun copy(text: String) { if (!current()) return; if (!platformCopyText(text)) clipboard.setText(AnnotatedString(text)); said = "copied" }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (code in listOf("pl", "en")) TextButton(onClick = { scope.launch {
            val language = UiLanguages.fromTag(code)
            UiStrings.ensureLoaded(language)
            currentCoroutineContext().ensureActive()
            if (!current()) return@launch
            copy(TimelineWords(UiStrings(language), film.words.names).description(film.plan))
        } }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-copy-$code")) { Text("${t("copy_text")} ${code.uppercase()}") }
        TextButton(onClick = { copy(film.transcript.joinToString(". ") + ".") }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-copy-alt")) { Text(t("copy_alt")) }
        // The address says nothing about the person: no place, no history, no account.
        if (link != null) TextButton(onClick = { copy(link) }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-copy-link")) { Text(t("copy_link")) }
    }
    said?.let { Text(t(it), modifier = Modifier.testTag("timeline-publish-result").semantics { liveRegion = LiveRegionMode.Polite }) }
}
