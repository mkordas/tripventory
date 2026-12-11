package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.explore.ActionPill
import io.tripventory.compose.explore.CountrySideTicks
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.WhenPicker
import io.tripventory.compose.explore.fromVisit
import io.tripventory.compose.explore.pickSummary
import io.tripventory.shared.api.EntityRefDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.CheckInDates
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/**
 * Edit sheet for one visit (TV-216, redesigned): a modal card with a header, a scrolling body and a pinned action bar.
 * The date uses the same tap-only [WhenPicker] as *Mark visited* (a year, then a month, a day and a last day; "Not sure when"
 * clears it), so there are no nested dialogs, pop-ups or typed dates. Notes, and, for border sights, tick boxes for every
 * country the visit counts for (a multi-country visit). A stale `row_version` (HTTP 409) shows a reload prompt.
 */
@Composable
internal fun VisitEditSheet(
    api: TravelDataApi,
    entry: VisitTimelineEntryDto,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    /** Render in the page, right where it was opened, instead of as a pop-up (the Entity Card: a pop-up there crashed and opened slowly on Compose Web). */
    inline: Boolean = false
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val episodeId = VisitEditLogic.episodeId(entry) ?: return
    val today = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) }
    var rowVersion by remember { mutableStateOf<Long?>(null) }
    var stored by remember { mutableStateOf(CheckInDates("UNKNOWN", null, null)) }
    var initialPick by remember { mutableStateOf(WhenPick.fromVisit(entry.precision, entry.startsOn, entry.endsOn)) }
    var pick by remember { mutableStateOf(initialPick) }
    val focus = LocalFocusManager.current
    var notes by remember { mutableStateOf(entry.notes.orEmpty()) }
    var sideRefs by remember { mutableStateOf(emptyList<EntityRefDto>()) }
    var initialSides by remember { mutableStateOf(emptySet<String>()) }
    var sides by remember { mutableStateOf(emptySet<String>()) }
    var stale by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    suspend fun load() {
        busy = true
        runCatching { api.listVisits().firstOrNull { it.id == episodeId } }
            .onSuccess { fresh ->
                if (fresh == null) error = strings.text(UiTextVisitEdit.FAILED) else {
                    rowVersion = fresh.rowVersion
                    stored = CheckInDates(fresh.precision, fresh.startsOn, fresh.endsOn)
                    initialPick = WhenPick.fromVisit(fresh.precision, fresh.startsOn, fresh.endsOn)
                    pick = initialPick
                    notes = fresh.notes.orEmpty()
                    stale = false; error = null
                }
            }
            .onFailure { error = strings.text(UiTextVisitEdit.FAILED) }
        // Saving is possible as soon as the visit is loaded; the country list below arrives on its own (best effort: no list, no section).
        busy = false
        runCatching { api.entityDetail(entry.geoEntityId) }.getOrNull()?.let { detail ->
            sideRefs = detail.countrySides.takeIf { it.size > 1 }.orEmpty()
            initialSides = detail.visits.firstOrNull { it.id == episodeId }?.countrySideIds.orEmpty().toSet()
            sides = initialSides
        }
    }
    LaunchedEffect(episodeId) { load() }

    val loaded = rowVersion != null
    val dates = VisitEditLogic.resolveDates(pick, initialPick, stored, today)
    val sidesInvalid = sideRefs.isNotEmpty() && initialSides.isNotEmpty() && sides.isEmpty()
    val canSave = loaded && !busy && !stale && dates != null && !sidesInvalid

    fun save() {
        val version = rowVersion ?: return
        val chosen = dates ?: return
        // A focused node must not be removed from the page while it still holds focus (Compose Web throws 'layouts are not part of the same hierarchy').
        focus.clearFocus(force = true)
        busy = true; error = null
        scope.launch {
            val request = VisitEditLogic.buildRequest(version, chosen, notes, if (sideRefs.isNotEmpty() && sides != initialSides) sides.toList() else null)
            runCatching { api.updateVisit(episodeId, request) }
                .onSuccess { onSaved() }
                .onFailure { failure -> if (VisitEditLogic.isStale(failure)) stale = true else error = strings.text(UiTextVisitEdit.FAILED) }
            busy = false
        }
    }

    val sheet: @Composable (Modifier) -> Unit = { frame ->
        Surface(
            shape = RoundedCornerShape(if (inline) 24.dp else 28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = if (inline) 2.dp else 6.dp, modifier = frame.testTag("visit-edit-sheet")
        ) {
            Column {
                Row(Modifier.padding(start = 24.dp, end = 8.dp, top = 20.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(strings.text(UiTextVisitEdit.TITLE), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                        Text(entry.placeName, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.testTag("visit-edit-close")) {
                        Icon(StatIcons.Close, contentDescription = strings.text(UiTextVisitEdit.CLOSE), modifier = Modifier.size(22.dp))
                    }
                }
                Box(Modifier.fillMaxWidth()) {
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth()) else HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Column(
                    (if (inline) Modifier else Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())).padding(horizontal = 24.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(22.dp)
                ) {
                    if (!loaded && error == null) Text(strings.text(UiTextVisitEdit.LOADING), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!loaded && error != null) OutlinedButton(onClick = { scope.launch { load() } }, modifier = Modifier.testTag("visit-edit-retry")) {
                        Text(strings.text(UiTextVisitEdit.RELOAD))
                    }

                    SheetSection(strings.text(UiTextVisitEdit.WHEN), StatIcons.CalendarMonth) {
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                    Text(
                                        pickSummary(pick, "", strings.text(UiTextVisitEdit.NOT_SURE), strings::shortMonthName),
                                        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.testTag("visit-edit-summary")
                                    )
                                    if (pick.year == null) Text(
                                        strings.text(UiTextVisitEdit.UNKNOWN_HINT), style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                                    )
                                }
                                TextButton(
                                    onClick = { focus.clearFocus(force = true); pick = WhenPick() }, enabled = pick.year != null,
                                    modifier = Modifier.testTag("visit-edit-clear-date")
                                ) {
                                    Text(strings.text(UiTextVisitEdit.NOT_SURE))
                                }
                            }
                        }
                        WhenPicker(pick, { pick = it }, today, tagPrefix = "visit-edit", showToday = false)
                    }

                    SheetSection(strings.text(UiTextVisitEdit.NOTES), null) {
                        OutlinedTextField(
                            notes, { notes = it.take(2000) }, minLines = 3, maxLines = 6, shape = RoundedCornerShape(16.dp),
                            supportingText = { Text("${notes.length}/2000", modifier = Modifier.fillMaxWidth()) },
                            modifier = Modifier.fillMaxWidth().testTag("visit-edit-notes")
                        )
                    }

                    if (sideRefs.isNotEmpty()) SheetSection(strings.text(UiTextVisitEdit.COUNTRY_SIDE), StatIcons.Place) {
                        Text(strings.text(UiTextVisitEdit.COUNTRY_HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        CountrySideTicks(sideRefs, sides) { id -> sides = if (id in sides) sides - id else sides + id }
                    }

                    if (stale) Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.errorContainer, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(strings.text(UiTextVisitEdit.STALE), color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.testTag("visit-edit-stale"))
                            OutlinedButton(onClick = { scope.launch { load() } }, modifier = Modifier.testTag("visit-edit-reload")) { Text(strings.text(UiTextVisitEdit.RELOAD)) }
                        }
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("visit-edit-error")) }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 24.dp, top = 12.dp, bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.testTag("visit-edit-cancel")) { Text(strings.text(UiText.COMMON_CANCEL)) }
                    ActionPill(
                        text = if (busy) strings.text(UiText.SAVING) else strings.text(UiTextVisitEdit.SAVE), icon = StatIcons.Check, filled = true,
                        enabled = canSave, solid = true, onClick = ::save, modifier = Modifier.testTag("visit-edit-save")
                    )
                }
            }
        }
    }
    if (inline) sheet(Modifier.fillMaxWidth())
    else Dialog(onDismissRequest = { if (!busy) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        sheet(Modifier.padding(16.dp).widthIn(max = 560.dp).fillMaxWidth().heightIn(max = 700.dp))
    }
}

@Composable
private fun SheetSection(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
        }
        content()
    }
}

/** Shown right after a delete; *Undo* restores the visit's activity from Trash. */
@Composable
internal fun VisitUndoRow(strings: UiStrings, placeName: String, onUndo: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface, modifier = Modifier.fillMaxWidth().testTag("visit-undo-row")
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${strings.text(UiTextVisitEdit.DELETED)} · $placeName", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onUndo, modifier = Modifier.testTag("visit-undo-delete")) {
                Text(strings.text(UiText.UNDO), color = MaterialTheme.colorScheme.inversePrimary, fontWeight = FontWeight.Bold)
            }
        }
    }
}
