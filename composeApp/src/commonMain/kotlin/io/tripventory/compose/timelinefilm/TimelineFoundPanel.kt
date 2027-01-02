package io.tripventory.compose.timelinefilm

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.wrapped.StudioNote
import io.tripventory.compose.wrapped.WrappedChip
import io.tripventory.compose.wrapped.WrappedFilterGroup
import io.tripventory.shared.domain.timeline.TimelineCoverage
import io.tripventory.shared.domain.timeline.TimelineEdits
import io.tripventory.shared.domain.timeline.TimelineEvidence
import io.tripventory.shared.domain.timeline.TimelineFacts
import io.tripventory.shared.domain.timeline.TimelineGeo
import io.tripventory.shared.domain.timeline.TimelineMoment
import io.tripventory.shared.domain.timeline.TimelineOrigin
import io.tripventory.shared.domain.timeline.TimelinePlaceKind
import io.tripventory.shared.domain.timeline.TimelinePrivacy
import io.tripventory.shared.domain.timeline.TimelineQuestion
import io.tripventory.shared.domain.timeline.TimelineQuestionKind
import io.tripventory.shared.domain.timeline.TimelineQuestions
import io.tripventory.shared.domain.timeline.TimelineStay
import io.tripventory.shared.domain.timeline.TimelineZone
import kotlinx.datetime.LocalDate

private const val PAGE = 20

internal fun TimelineWords.day(moment: TimelineMoment): String = moment.day?.let { strings.date(LocalDate.fromEpochDays(it).toString()) } ?: text("timeline.ui.date_unknown")
internal fun TimelineWords.monthYear(month: Int) = "${month(month)} ${month / 12}"
private fun TimelineWords.lasting(minutes: Int) = if (minutes < 120) text("timeline.ui.minutes", minutes) else text("timeline.ui.hours", minutes / 60)
private val TimelineStay.daily get() = privacy != null && privacy != TimelinePrivacy.RECENT
private fun TimelineStay.around() = TimelineZone(lat, lon, 2_000.0)

/** What the file holds and how sure it is. Everything here is for the person and never part of the film. */
@Composable
internal fun TimelineFindings(desk: TimelineDesk, facts: TimelineFacts, ui: TimelineWords, chooser: @Composable ((TimelineSource?) -> Unit) -> (() -> Unit), sessionCurrent: () -> Boolean) {
    val history = desk.history ?: return
    fun t(key: String, vararg args: Any?) = ui.text("timeline.ui.$key", *args)
    // Nothing chosen stands for home, work and weekly places, which would bury the journeys.
    var shown by remember { mutableStateOf<TimelineEvidence?>(TimelineEvidence.STRONG) }
    var page by remember { mutableIntStateOf(0) }
    val considered = remember(facts) { facts.considered.associateBy { it.id } }
    val rows = remember(facts) {
        history.stays.filter { s -> facts.edits.let { e -> (s.start.month ?: TimelineMoment.monthAt(s.start.epoch)).let { m -> (e.from == null || m >= e.from!!) && (e.to == null || m <= e.to!!) } } }
            .map { considered[it.id] ?: it.copy(evidence = TimelineEvidence.SKIPPED) }.sortedByDescending { it.start.epoch }.groupBy { s -> s.evidence.takeIf { !s.daily } }
    }
    val catalogue = facts.claims.filter { it.kind != TimelinePlaceKind.CITY && it.evidence != TimelineEvidence.SKIPPED }

    val recovered = considered.values.count { it.origin == TimelineOrigin.TRACE }
    Text(t("found_recovered", recovered), modifier = Modifier.testTag("timeline-recovered"))
    Text(t("found_catalogue", catalogue.size), modifier = Modifier.testTag("timeline-catalogue"))
    if (recovered > 0 && catalogue.isNotEmpty()) StudioNote(t("found_overlap"), "timeline-overlap")

    TimelineAsk(desk, facts, ui)

    val listed = rows[shown].orEmpty()
    WrappedFilterGroup(t("found")) {
        for (evidence in TimelineEvidence.entries) WrappedChip("${t(evidence.name.lowercase())} · ${rows[evidence].orEmpty().size}", null, shown == evidence, "timeline-list-${evidence.name.lowercase()}") { shown = evidence; page = 0 }
        val daily = rows[null].orEmpty().size
        if (daily > 0) WrappedChip("${t("daily")} · $daily", null, shown == null, "timeline-list-daily") { shown = null; page = 0 }
    }
    if (shown == null) StudioNote(t("daily_note"), "timeline-daily-note")
    val byStay = remember(facts) { facts.claims.flatMap { c -> c.stays.map { it.id to c } }.groupBy({ it.first }, { it.second }) }
    // One page at a time, so a history of years stays light on a phone.
    val pages = (listed.size + PAGE - 1) / PAGE
    listed.drop(page * PAGE).take(PAGE).forEach { StayRow(desk, facts, ui, it, byStay[it.id].orEmpty().map { c -> ui.place(c.id) + if (c.evidence == TimelineEvidence.STRONG) "" else " ?" }) }
    if (pages > 1) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { page-- }, enabled = page > 0, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-list-newer")) { Text("←") }
        Text("${page + 1} / $pages")
        TextButton(onClick = { page++ }, enabled = page < pages - 1, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-list-older")) { Text("→") }
    }
    val refused = history.rejected.values.sum()
    if (refused > 0) StudioNote(t("rejected", refused), "timeline-rejected")
    StudioNote(t("catalogue_note"), "timeline-catalogue-note")

    TimelineScrub(desk, facts, ui) { stay ->
        shown = (considered[stay.id]?.evidence ?: TimelineEvidence.SKIPPED).takeIf { !stay.daily }
        page = (rows[shown].orEmpty().indexOfFirst { it.id == stay.id }.coerceAtLeast(0)) / PAGE
    }
    TimelineCoverageBar(facts, ui)
    if (!desk.demo) TimelineFiles(desk, ui, chooser, sessionCurrent)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StayRow(desk: TimelineDesk, facts: TimelineFacts, ui: TimelineWords, stay: TimelineStay, places: List<String>) {
    fun t(key: String, vararg args: Any?) = ui.text("timeline.ui.$key", *args)
    val answer = desk.edits.answers[stay.id]
    val hidden = desk.edits.hiddenZones.any { it.holds(stay.lat, stay.lon) }
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider()
        Text(listOfNotNull(places.take(3).joinToString(", ").ifEmpty { t("unnamed") }, (facts.countryKey(stay) ?: stay.country)?.let(ui::country)).joinToString(" · "), style = MaterialTheme.typography.bodyLarge)
        Text(listOf(ui.day(stay.start), ui.lasting(stay.minutes)).joinToString(" · ") + if (stay.origin == TimelineOrigin.TRACE) " · " + t("positions", stay.positions) else "", style = MaterialTheme.typography.bodyMedium)
        if (stay.reasons.isNotEmpty()) Text(stay.reasons.joinToString(", ") { ui.text("timeline.reason.${it.name.lowercase()}") }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            WrappedChip(t("yes"), null, answer == true, "timeline-yes-${stay.id}") { desk.edit { it.answering(stay.id, if (answer == true) null else true) } }
            WrappedChip(t("no"), null, answer == false, "timeline-no-${stay.id}") { desk.edit { it.answering(stay.id, if (answer == false) null else false) } }
            TextButton(onClick = { desk.edit { e -> e.copy(hiddenZones = if (hidden) e.hiddenZones.filterNot { it.holds(stay.lat, stay.lon) } else e.hiddenZones + stay.around()) } }, modifier = Modifier.heightIn(min = 48.dp)) { Text(t(if (hidden) "show_area" else "hide_area")) }
        }
    }
}

private fun TimelineEdits.answering(id: String, value: Boolean?) = copy(answers = if (value == null) answers - id else answers + (id to value))

/** At most five questions, each with its place on the map, its reason and what a yes would change. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimelineAsk(desk: TimelineDesk, facts: TimelineFacts, ui: TimelineWords) {
    fun t(key: String, vararg args: Any?) = ui.text("timeline.ui.$key", *args)
    var left by remember(desk.history) { mutableIntStateOf(0) }
    val questions = remember(facts, desk.unsure) { TimelineQuestions.next(facts, desk.unsure) }
    if (left == 0) {
        if (questions.isNotEmpty()) OutlinedButton(onClick = { left = TimelineQuestions.MOST }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("timeline-questions")) { Text(t("questions")) }
        return
    }
    val q = questions.firstOrNull()
    if (q == null) { StudioNote(t("question.done"), "timeline-question-done"); return }
    val atlas = desk.atlas ?: return
    fun name(id: String) = ui.place(id) + (atlas.place(id)?.kind?.let { " (${ui.kind(it)})" } ?: "")
    val several = q.ids.size > 1
    Column(Modifier.fillMaxWidth().testTag("timeline-question"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("${TimelineQuestions.MOST - left + 1} / ${TimelineQuestions.MOST}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(when (q.kind) {
            TimelineQuestionKind.TRANSIT -> t("question.transit") + " " + (q.stay.country?.let(ui::country) ?: "")
            TimelineQuestionKind.COUNTRY -> t("question.country", ui.country(q.id.removePrefix(TimelineFacts.COUNTRY)))
            TimelineQuestionKind.PLACE -> if (several) t("question.which") else t("question.place", name(q.id))
        }, style = MaterialTheme.typography.titleMedium)
        Text("${ui.day(q.stay.start)} · ${ui.lasting(q.stay.minutes)} · " + (q.reasons + q.stay.reasons).joinToString(", ") { ui.text("timeline.reason.${it.name.lowercase()}") }, style = MaterialTheme.typography.bodyMedium)
        TimelineMiniMap(desk.rings, facts.countryKeys, q.stay.lat, q.stay.lon, if (q.kind == TimelineQuestionKind.PLACE) 4.0 else 9.0, true, Modifier.fillMaxWidth().height(140.dp).clip(RoundedCornerShape(12.dp)))
        fun done() { left -= 1 }
        Text(t("question.effect", effect(desk, facts, ui, q, q.id)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("timeline-question-effect"))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (several) for (id in q.ids) OutlinedButton(onClick = { desk.edit { TimelineQuestions.answer(it, q, id) }; done() }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-answer-$id")) { Text(name(id)) }
            else OutlinedButton(onClick = { desk.edit { TimelineQuestions.answer(it, q, q.id) }; done() }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-answer-yes")) { Text(t("yes")) }
            OutlinedButton(onClick = { desk.edit { TimelineQuestions.answer(it, q, null) }; done() }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-answer-no")) { Text(t(if (several) "question.none" else "no")) }
            TextButton(onClick = { desk.unsure += q.ids; done() }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-answer-unsure")) { Text(t("unsure")) }
        }
    }
}

/** The real difference, worked out with the same facts the film uses. */
private fun effect(desk: TimelineDesk, facts: TimelineFacts, ui: TimelineWords, question: TimelineQuestion, yes: String): String {
    val after = TimelineFacts(desk.history!!, desk.atlas!!, TimelineQuestions.answer(desk.edits, question, yes))
    fun line(key: String, a: Int, b: Int) = if (a == b) null else ui.text("timeline.ui.question.before_after", ui.text(key), a, b)
    return (listOfNotNull(line("timeline.noun.countries", facts.countries.size, after.countries.size)) +
        listOf(TimelinePlaceKind.UNESCO, TimelinePlaceKind.ISLAND, TimelinePlaceKind.CITY).mapNotNull { k -> facts.count(k).let { a -> after.count(k).let { b -> if (a == b) null else ui.text("timeline.ui.question.before_after", ui.kind(k), a, b) } } })
        .joinToString(", ").ifEmpty { ui.text("timeline.ui.question.same") }
}

/** The whole time of the file under one finger. It is not the time of the film, which leaves most of it out. */
@Composable
private fun TimelineScrub(desk: TimelineDesk, facts: TimelineFacts, ui: TimelineWords, onList: (TimelineStay) -> Unit) {
    fun t(key: String, vararg args: Any?) = ui.text("timeline.ui.$key", *args)
    val stays = remember(facts) { facts.considered.filter { it.evidence == TimelineEvidence.STRONG } }
    if (stays.size < 2) return
    // The moment stays when something above changes the list.
    var at by remember(desk.history) { mutableFloatStateOf(1f) }
    val first = stays.first().start.epoch; val last = stays.last().start.epoch
    val now = first + ((last - first) * at.toDouble()).toLong()
    val index = stays.binarySearchBy(now) { it.start.epoch }.let { if (it >= 0) it else -it - 2 }.coerceIn(0, stays.lastIndex)
    val stay = stays[index]
    val arrival = remember(facts) { facts.countries.associate { it.key to it.first.start.epoch } }
    val lit = arrival.filterValues { it <= stay.start.epoch }.keys
    val leg = facts.history.legs.lastOrNull { it.start.epoch <= stay.start.epoch && it.end.epoch <= stay.start.epoch + TimelineMoment.HOUR }
    val month = stay.start.month ?: TimelineMoment.monthAt(stay.start.epoch)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(t("scrub"), style = MaterialTheme.typography.titleSmall)
        TimelineMiniMap(desk.rings, lit, stay.lat, stay.lon, 60.0, true, Modifier.fillMaxWidth().height(200.dp).clip(RoundedCornerShape(12.dp)))
        val line = listOfNotNull(ui.monthYear(month), facts.countryKey(stay)?.let(ui::country), leg?.mode?.let(ui::mode), t("scrub_counter", lit.size)).joinToString(" · ")
        Text(line, modifier = Modifier.testTag("timeline-scrub-now"))
        Slider(value = at, onValueChange = { at = it }, modifier = Modifier.fillMaxWidth().testTag("timeline-scrub").semantics { contentDescription = line })
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { desk.edit { it.copy(from = month, to = it.to?.takeIf { end -> end >= month }, chapter = null) } }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("timeline-start-here")) { Text(t("start_here")) }
            TextButton(onClick = { desk.edit { it.copy(to = month, from = it.from?.takeIf { start -> start <= month }, chapter = null) } }, modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("timeline-end-here")) { Text(t("end_here")) }
        }
        val silent = month in facts.edits.hiddenMonths
        TextButton(onClick = { desk.edit { it.copy(hiddenMonths = if (silent) it.hiddenMonths - month else it.hiddenMonths + month) } }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-hide-month")) { Text(t(if (silent) "show_month" else "hide_month")) }
        TextButton(onClick = { onList(stay) }, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-scrub-list")) { Text(t("scrub_list")) }
        StudioNote(t("scrub_note"), "timeline-scrub-note")
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimelineCoverageBar(facts: TimelineFacts, ui: TimelineWords) {
    fun t(key: String, vararg args: Any?) = ui.text("timeline.ui.$key", *args)
    val months = facts.history.coverage
    if (months.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    fun tone(c: TimelineCoverage): Color = when (c) { TimelineCoverage.DETAILED -> colors.primary; TimelineCoverage.VISITS -> colors.primary.copy(alpha = .6f); TimelineCoverage.WEAK -> colors.tertiary.copy(alpha = .6f); TimelineCoverage.NONE -> colors.surfaceVariant }
    // The height tells the same as the colour.
    fun part(c: TimelineCoverage) = when (c) { TimelineCoverage.DETAILED -> 1f; TimelineCoverage.VISITS -> .7f; TimelineCoverage.WEAK -> .4f; TimelineCoverage.NONE -> .12f }
    Column(Modifier.fillMaxWidth().testTag("timeline-coverage"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(t("coverage"), style = MaterialTheme.typography.titleSmall)
        val said = TimelineCoverage.entries.joinToString(", ") { c -> "${t("coverage.${c.name.lowercase()}")}: ${months.count { it.coverage == c }}" }
        Row(Modifier.fillMaxWidth().height(36.dp).semantics { contentDescription = said }, verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(if (months.size > 60) 0.dp else 2.dp)) {
            for (m in months) Box(Modifier.weight(1f).fillMaxHeight(part(m.coverage)).background(tone(m.coverage)))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { Text(ui.monthYear(months.first().month), style = MaterialTheme.typography.labelSmall); Text(ui.monthYear(months.last().month), style = MaterialTheme.typography.labelSmall) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (c in TimelineCoverage.entries) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).background(tone(c))); Text("${t("coverage.${c.name.lowercase()}")} · ${months.count { it.coverage == c }}", style = MaterialTheme.typography.labelMedium)
            }
        }
        StudioNote(t("coverage_note"), "timeline-coverage-note")
        // Far apart and nothing recorded between them: something carried the person there.
        val jumps = facts.considered.filter { it.evidence == TimelineEvidence.STRONG }.zipWithNext().count { (a, b) ->
            !TimelineGeo.within(a.lat, a.lon, b.lat, b.lon, 500_000.0) && facts.history.legs.none { it.end.epoch > a.end.epoch && it.start.epoch < b.start.epoch && it.meters > 300_000 }
        }
        if (jumps > 0) StudioNote(t("gap_note", jumps), "timeline-gaps")
    }
}

@Composable
private fun TimelineFiles(desk: TimelineDesk, ui: TimelineWords, chooser: @Composable ((TimelineSource?) -> Unit) -> (() -> Unit), sessionCurrent: () -> Boolean) {
    fun t(key: String, vararg args: Any?) = ui.text("timeline.ui.$key", *args)
    val choose = guardedTimelineChooser(desk, sessionCurrent, chooser, desk::add)
    if (desk.files.size > 1) desk.files.forEachIndexed { i, file ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            fun month(epoch: Long?) = epoch?.let { ui.monthYear(TimelineMoment.monthAt(it)) } ?: ""
            Text("${t("source", i + 1)} · ${month(file.first)} – ${month(file.last)}", modifier = Modifier.weight(1f))
            TextButton(onClick = { desk.detach(i) }, enabled = !desk.adding, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-detach-$i")) { Text(t("detach")) }
        }
    }
    val addition = desk.addition
    when {
        desk.adding -> CircularProgressIndicator(Modifier.size(28.dp))
        addition != null -> Column(Modifier.testTag("timeline-addition")) {
            Text(t("add_preview", addition.newMonths, addition.repeated, addition.conflicts))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = desk::accept, modifier = Modifier.heightIn(min = 48.dp).testTag("timeline-add-accept")) { Text(t("add_accept")) }
                TextButton(onClick = desk::refuse, modifier = Modifier.heightIn(min = 48.dp)) { Text(t("cancel")) }
            }
        }
        else -> OutlinedButton(onClick = choose, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("timeline-add-file")) { Text(t("add_file")) }
    }
    if (desk.addedTwice) StudioNote(t("add_same"), "timeline-add-same")
    desk.addingProblem?.let { StudioNote(t("problem_${it.name.lowercase()}"), "timeline-add-problem", warning = true) }
}
