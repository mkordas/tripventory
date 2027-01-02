package io.tripventory.compose.timelinefilm

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.countNounForm
import io.tripventory.compose.wrapped.StudioDrawer
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.shared.domain.timeline.TimelineImport
import io.tripventory.shared.domain.timeline.TimelineImportVisit
import io.tripventory.shared.domain.timeline.TimelineMoment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate

private const val ROWS = 25

/** The way into the account. Closed and set to "film only" until the person decides otherwise. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TimelineImportPanel(desk: TimelineDesk, account: TimelineAccount?, names: TimelinePlaceNames, onSignIn: (() -> Unit)?) {
    val strings = LocalUiStrings.current
    val ui = remember(strings, names) { TimelineWords(strings, names) }
    fun t(key: String, vararg args: Any?) = strings.text("timeline.ui.$key", *args)
    val history = desk.history ?: return
    val atlas = desk.atlas ?: return
    val state = desk.import
    var open by remember { mutableStateOf(false) }
    StudioDrawer(t("import"), StatIcons.Luggage, open, "timeline-import", { open = !open }) {
        // Only corrected facts and the import's own range matter here.
        val edits = desk.edits
        val visits = remember(history, edits.answers, edits.splits, edits.joins, state.from, state.to) { TimelineImport.visits(history, atlas, edits, state.from, state.to) }
        if (account == null) {
            Text(t("sign_in", remember(visits) { visits.mapNotNull { it.place?.id ?: it.country }.distinct().size }))
            if (onSignIn != null) {
                StudioNote(t("sign_in_keeps"), "timeline-sign-in-keeps")
                OutlinedButton(onClick = onSignIn, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("timeline-sign-in")) { Text(t("go_sign_in")) }
            }
            return@StudioDrawer
        }
        val scope = rememberCoroutineScope()
        val stamp = desk.generationStamp
        val reviewRevision = desk.importRevision
        fun operationCurrent() = account.current() && desk.generationStamp == stamp && desk.history === history && desk.importRevision == reviewRevision
        val importer = remember(account, history, stamp, reviewRevision) { TimelineImporter(account, ::operationCurrent) }
        var busy by remember(account, history, stamp, reviewRevision) { mutableStateOf(false) }
        var said by remember(account, history, stamp, reviewRevision) { mutableStateOf<String?>(null) }
        fun run(failed: String, work: suspend () -> Unit) {
            if (busy || !operationCurrent()) return
            busy = true; said = null
            scope.launch { try { importer.ensureCurrent(); work() } catch (e: CancellationException) { throw e } catch (_: TimelineSaveUnknown) { if (operationCurrent()) said = "import_unknown" } catch (_: Throwable) { if (operationCurrent()) said = failed } finally { if (operationCurrent()) busy = false } }
        }
        Text(t("import_advice"), style = MaterialTheme.typography.bodyMedium)
        val rides = remember(history, state.from, state.to) { TimelineImporter.rides(history.legs).filter { l -> (l.start.month ?: TimelineMoment.monthAt(l.start.epoch)).let { m -> (state.from == null || m >= state.from!!) && (state.to == null || m <= state.to!!) } } }
        // Flight completeness depends on the source/range, not on edited visit answers.
        val flightReader = remember(account, history, stamp) { TimelineImporter(account) { account.current() && desk.generationStamp == stamp && desk.history === history } }
        var flights by remember(rides, account, stamp) { mutableStateOf<Int?>(null) }
        LaunchedEffect(rides, account, history, stamp) { flights = try { flightReader.openFlights(rides) } catch (e: CancellationException) { throw e } catch (_: Exception) { null } }

        WrappedFilterGroup(t("import_title")) {
            for (mode in TimelineImportMode.entries) WrappedChip(t("mode.${mode.name.lowercase()}"), null, state.mode == mode, "timeline-mode-${mode.name.lowercase()}", enabled = !busy) { state.mode = mode; state.compared = null; state.saved = null; state.gapsSeen = false }
        }
        if (state.mode == TimelineImportMode.FILM) return@StudioDrawer
        StudioNote(flights?.let { t("mode.all_note", it) } ?: t("mode.all_unknown"), "timeline-flights-note", warning = state.mode == TimelineImportMode.ALL)
        if (account.onFlights != null && (flights ?: 0) > 0) TextButton(onClick = account.onFlights, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-go-flights")) { Text(t("flights_go")) }

        fun range(from: Int?, to: Int?) = if (from == null && to == null) t("import_range_all") else listOf(from ?: history.first?.let { TimelineMoment.monthAt(it.epoch) }, to ?: history.last?.let { TimelineMoment.monthAt(it.epoch) }).joinToString(" – ") { it?.let(ui::monthYear) ?: "" }
        Text(t("import_range", range(state.from, state.to), range(edits.from, edits.to)), modifier = Modifier.testTag("timeline-import-range"))
        if (state.from != edits.from || state.to != edits.to) TextButton(onClick = { state.from = edits.from; state.to = edits.to; state.compared = null }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-import-film-range")) { Text(t("use_film_range")) }

        val picked = if (state.mode == TimelineImportMode.ALL) visits else visits.filter { it.id in state.chosen }
        if (visits.isEmpty()) { StudioNote(t("import_none"), "timeline-import-none"); return@StudioDrawer }
        if (state.saved == null) {
            if (state.mode == TimelineImportMode.CHOSEN) Row {
                TextButton(onClick = { state.chosen = visits.take(TimelineImport.MOST).mapTo(hashSetOf()) { it.id }; state.compared = null }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-import-all")) { Text(t("import_select_all")) }
                TextButton(onClick = { state.chosen = emptySet(); state.compared = null }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-import-clear")) { Text(t("import_select_none")) }
            }
            var page by remember(visits) { mutableIntStateOf(0) }
            val pages = (visits.size + ROWS - 1) / ROWS
            visits.drop(page * ROWS).take(ROWS).forEach { v ->
                val on = state.mode == TimelineImportMode.ALL || v.id in state.chosen
                VisitRow(ui, v, on, state.compared?.answers?.get(v.id), !busy && state.mode == TimelineImportMode.CHOSEN) { state.chosen = if (on) state.chosen - v.id else state.chosen + v.id; state.compared = null }
            }
            if (pages > 1) Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { page-- }, enabled = page > 0, modifier = Modifier.heightIn(min = 48.dp)) { Text("←") }
                Text("${page + 1} / $pages")
                TextButton(onClick = { page++ }, enabled = page < pages - 1, modifier = Modifier.heightIn(min = 48.dp)) { Text("→") }
            }
            if (state.mode == TimelineImportMode.ALL) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(state.gapsSeen, enabled = !busy, role = Role.Checkbox) { state.gapsSeen = it }.testTag("timeline-gaps-seen"), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(state.gapsSeen, null, enabled = !busy); Text(t("mode.all_confirm"), modifier = Modifier.weight(1f))
            }
        }
        val compared = state.compared
        val saved = state.saved
        when {
            saved?.kept != null -> Text(t("import_undone", saved.kept), modifier = Modifier.testTag("timeline-import-result"))
            saved != null -> {
                Text(t("added", saved.visits), style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("timeline-import-result"))
                if (saved.gained.isNotEmpty()) Text(t("gained", saved.gained.entries.sortedBy { it.key }.joinToString(", ") { (kind, n) -> "${ui.kind(kind)} +$n" }), modifier = Modifier.testTag("timeline-gained"))
                OutlinedButton(onClick = { run("undo_failed") { val undone = importer.undo(saved); importer.ensureCurrent(); state.saved = undone; state.compared = null } }, enabled = !busy, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-import-undo")) { Text(t("import_undo")) }
            }
            compared != null -> {
                val fresh = compared.count(TimelineImportAnswer.NEW)
                Text(t("balance", fresh, compared.count(TimelineImportAnswer.KNOWN), compared.count(TimelineImportAnswer.CONFLICT) + compared.count(TimelineImportAnswer.UNRESOLVED), visits.size - picked.size), modifier = Modifier.testTag("timeline-balance"))
                // Names of what is not added, so that the person can look at them in the account.
                compared.visits.filter { compared.answers[it.id] == TimelineImportAnswer.CONFLICT || compared.answers[it.id] == TimelineImportAnswer.UNRESOLVED }.map { it.name(ui) }.distinct().takeIf { it.isNotEmpty() }
                    ?.let { Text(t("balance_conflicts", it.take(8).joinToString(", ") + if (it.size > 8) " +${it.size - 8}" else ""), style = MaterialTheme.typography.bodySmall) }
                StudioNote(t("balance_note"), "timeline-balance-note")
                Button(onClick = { run("import_unknown") { val (done, now) = importer.save(compared); importer.ensureCurrent(); state.compared = now; if (done == null) said = "import_changed" else state.saved = done } },
                    enabled = !busy && fresh > 0, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("timeline-add-visits")) { Text(strings.text("timeline.ui.add_visits" + countNounForm(strings.language.code, fresh.toLong()), fresh)) }
            }
            else -> {
                if (picked.size > TimelineImport.MOST) StudioNote(t("import_limit", TimelineImport.MOST), "timeline-import-limit", warning = true)
                StudioNote(t("compare_scope", picked.size), "timeline-compare-scope")
                Button(onClick = { run("import_failed") { val comparison = importer.compare(picked) { rows -> ui.title(rows) }; importer.ensureCurrent(); state.compared = comparison } },
                    enabled = !busy && picked.isNotEmpty() && picked.size <= TimelineImport.MOST && (state.mode == TimelineImportMode.CHOSEN || state.gapsSeen), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("timeline-compare")) { Text(t("compare")) }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        said?.let { Text(t(it), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("timeline-import-message").semantics { liveRegion = LiveRegionMode.Polite }) }
    }
}

private fun TimelineImportVisit.name(ui: TimelineWords) = place?.let { ui.place(it.id) } ?: ui.country(country)

/** The same kind of title as a journey the person writes: its countries and its month. */
private fun TimelineWords.title(rows: List<TimelineImportVisit>): String {
    val lands = rows.map { it.country }.distinct()
    return lands.take(3).joinToString(" · ", transform = ::country) + (if (lands.size > 3) " +${lands.size - 3}" else "") + (rows.mapNotNull { it.month }.minOrNull()?.let { ", ${monthYear(it)}" } ?: "")
}

@Composable
private fun VisitRow(ui: TimelineWords, visit: TimelineImportVisit, on: Boolean, answer: TimelineImportAnswer?, enabled: Boolean, onToggle: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() }).testTag("timeline-visit-${visit.id}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Checkbox(on, null, enabled = enabled)
        Column(Modifier.weight(1f)) {
            Text(visit.name(ui))
            fun day(d: Int) = ui.strings.date(LocalDate.fromEpochDays(d).toString())
            val days = visit.firstDay?.let { a -> day(a) + (visit.lastDay?.takeIf { it > a }?.let { " – ${day(it)}" } ?: "") } ?: ui.text("timeline.ui.date_unknown")
            Text("${ui.country(visit.country)} · $days", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (answer != null) Text(ui.text("timeline.ui.answer.${answer.name.lowercase()}"), style = MaterialTheme.typography.labelMedium)
    }
}
