package io.tripventory.compose.timelinefilm

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.wrapped.StudioDrawer
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.shared.domain.timeline.TimelineExif
import io.tripventory.shared.domain.timeline.TimelineFacts
import io.tripventory.shared.domain.timeline.TimelinePhotoFacts
import io.tripventory.shared.domain.timeline.TimelinePhotoMatch
import io.tripventory.shared.domain.timeline.TimelinePhotoPlace
import io.tripventory.shared.domain.timeline.TimelinePhotos
import io.tripventory.shared.domain.timeline.TimelinePlanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal class TimelinePhoto(val id: String, val picture: ImageBitmap, val facts: TimelinePhotoFacts)

internal class TimelinePhotoState {
    var all by mutableStateOf<List<TimelinePhoto>>(emptyList()); private set
    /** Minutes added to the clock of the camera. */
    var shift by mutableIntStateOf(0)
    private var number = 0
    fun add(picture: ImageBitmap, facts: TimelinePhotoFacts) { all = all + TimelinePhoto("photo-${(++number).toString().padStart(3, '0')}", picture, facts) }
    fun remove(id: String) { all = all.filter { it.id != id } }
    fun clear() { all = emptyList(); shift = 0 }
    /** A snapshot, so a film in the making keeps its photos or is made again. */
    fun pictures(): (String) -> ImageBitmap? = all.associate { it.id to it.picture }.let { map -> { id -> map[id] } }
}

/** Photos the person picks one by one. The device proposes a scene for each, and only a tap puts it there. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimelinePhotoPanel(desk: TimelineDesk, facts: TimelineFacts, film: TimelineFilm, ui: TimelineWords, picker: @Composable ((List<TimelinePhotoFile>) -> Unit) -> (() -> Unit)?, sessionCurrent: () -> Boolean) {
    val strings = LocalUiStrings.current
    fun t(key: String, vararg args: Any?) = strings.text("timeline.ui.$key", *args)
    val scope = rememberCoroutineScope()
    val state = desk.photos
    var busy by remember { mutableStateOf(false) }
    var unread by remember { mutableIntStateOf(0) }
    var open by remember { mutableStateOf(false) }
    var mounted by remember { mutableStateOf(true) }
    var pending by remember { mutableStateOf<(() -> Boolean)?>(null) }
    DisposableEffect(Unit) { onDispose { mounted = false; pending = null } }
    val launchPicker = picker { files ->
        val valid = pending; pending = null
        if (valid != null && valid() && files.isNotEmpty() && !busy) scope.launch {
            busy = true; unread = 0
            try {
                for (file in files.take(TimelinePhotos.MOST - state.all.size)) try {
                    currentCoroutineContext().ensureActive()
                    if (!valid()) return@launch
                    val picture = file.picture(LONGEST)
                    currentCoroutineContext().ensureActive()
                    if (!valid()) return@launch
                    if (picture == null) unread++ else {
                        val head = file.head()
                        currentCoroutineContext().ensureActive()
                        if (!valid()) return@launch
                        state.add(picture, TimelineExif.read(head))
                    }
                } catch (e: CancellationException) { throw e } catch (_: Throwable) { if (valid()) unread++ }
            } finally { if (valid()) busy = false }
        }
    } ?: return
    val choose = {
        if (mounted && !busy && pending == null && sessionCurrent()) {
            val stamp = desk.generationStamp
            pending = { mounted && sessionCurrent() && desk.generationStamp == stamp }
            try { launchPicker() } catch (e: Throwable) { pending = null; throw e }
        }
    }
    val most = TimelinePlanner.photos(film.plan.length)
    StudioDrawer(t("photos"), Icons.Filled.Add, open, "timeline-photos", { open = !open }) {
        StudioNote(t("photos_note", most), "timeline-photos-note")
        OutlinedButton(onClick = choose, enabled = !busy && state.all.size < TimelinePhotos.MOST, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("timeline-photos-choose")) { Text(t("photos_choose", TimelinePhotos.MOST)) }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (unread > 0) StudioNote(t("photos_unread", unread), "timeline-photos-unread", warning = true)
        if (state.all.any { it.facts.clock != null }) WrappedFilterGroup(t("photos_clock"), if (state.shift == 0) null else "${if (state.shift > 0) "+" else "−"}${kotlin.math.abs(state.shift) / 60} h") {
            for (step in listOf(-60, 60)) WrappedChip("${if (step > 0) "+" else "−"}1 h", null, false, "timeline-photos-shift$step") { state.shift = (state.shift + step).coerceIn(-26 * 60, 26 * 60) }
        }
        for (photo in state.all) PhotoRow(desk, facts, film, ui, photo)
        if (film.plan.photos.isNotEmpty()) StudioNote(t("photos_check"), "timeline-photos-check")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhotoRow(desk: TimelineDesk, facts: TimelineFacts, film: TimelineFilm, ui: TimelineWords, photo: TimelinePhoto) {
    val strings = LocalUiStrings.current
    fun t(key: String, vararg args: Any?) = strings.text("timeline.ui.$key", *args)
    val placed = desk.edits.photos[photo.id]
    val proposal = remember(facts, film.plan, photo, desk.photos.shift) { TimelinePhotos.propose(facts, film.plan, photo.facts, desk.photos.shift) }
    fun place(next: TimelinePhotoPlace?) = desk.edit { it.copy(photos = if (next == null) it.photos - photo.id else it.photos + (photo.id to next)) }
    fun title(id: String) = film.plan.scenes.firstOrNull { it.id == id }?.let { ui.caption(it, film.plan, film.script.kind(it)).title } ?: id
    var byHand by remember(photo.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("timeline-${photo.id}"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider()
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(photo.picture, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.size(84.dp))
            Column(Modifier.weight(1f)) {
                val shown = film.plan.photos.values.any { it.first == photo.id }
                Text(if (shown) t("photo_in", title(placed!!.scene)) else if (placed != null) t("photo_waiting") else t("photo_${proposal.match.name.lowercase()}"), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.testTag("timeline-${photo.id}-state"))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (placed == null) {
                for (id in proposal.scenes) WrappedChip(title(id), null, false, "timeline-${photo.id}-use-$id") { place(TimelinePhotoPlace(id)) }
                TextButton(onClick = { byHand = !byHand }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-${photo.id}-hand")) { Text(t("photo_by_hand")) }
            } else {
                WrappedChip(t("photo_whole"), null, placed.whole, "timeline-${photo.id}-whole") { place(placed.copy(whole = !placed.whole)) }
                TextButton(onClick = { place(null) }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-${photo.id}-out")) { Text(t("photo_out")) }
            }
            TextButton(onClick = { place(null); desk.photos.remove(photo.id) }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-${photo.id}-remove")) { Text(t("photo_remove")) }
        }
        if (placed == null && byHand) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (scene in film.plan.scenes.filter { it.id !in proposal.scenes }) WrappedChip(title(scene.id), null, false, "timeline-${photo.id}-to-${scene.id}") { place(TimelinePhotoPlace(scene.id)) }
        }
        if (placed != null && !placed.whole) {
            // The film is drawn again when the finger leaves, so undo has one step and not fifty.
            var focus by remember(placed.focus) { mutableStateOf(placed.focus.toFloat()) }
            val what = t("photo_crop")
            Slider(focus, { focus = it }, onValueChangeFinished = { place(placed.copy(focus = focus.toDouble())) }, modifier = Modifier.fillMaxWidth().testTag("timeline-${photo.id}-crop").semantics { contentDescription = what })
        }
        if (proposal.match == TimelinePhotoMatch.CONFLICT && placed == null) Text(t("photo_conflict_hint"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** The card in the film is 860 × 975; a photo needs no more than this on its longer side. */
private const val LONGEST = 1_440
