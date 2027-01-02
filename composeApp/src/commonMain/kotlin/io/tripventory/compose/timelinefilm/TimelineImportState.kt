package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import io.tripventory.compose.FlightApi
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.newUuid
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.selectedJourneys
import io.tripventory.compose.story.StoryApi
import io.tripventory.shared.api.ExchangeFile
import io.tripventory.shared.api.ExchangePreview
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.domain.timeline.TimelineImport
import io.tripventory.shared.domain.timeline.TimelineImportVisit
import io.tripventory.shared.domain.timeline.TimelineLeg
import io.tripventory.shared.domain.timeline.TimelineMode
import io.tripventory.shared.domain.timeline.TimelineMoment
import io.tripventory.shared.domain.timeline.TimelinePlaceKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.LocalDate
import kotlin.io.encoding.Base64

/** The signed-in side of the page. Without it everything but the import works the same. */
internal class TimelineAccount(val stories: StoryApi, val travels: TravelDataApi, val flights: FlightApi?, val onSaved: () -> Unit, val onFlights: (() -> Unit)?, val current: () -> Boolean = { true }) {
    var receiptsRevision by mutableIntStateOf(0); private set
    fun recordSaved() { receiptsRevision++; onSaved() }
    suspend fun ensureCurrent() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw CancellationException("Timeline login changed")
    }
}

internal enum class TimelineImportMode { FILM, CHOSEN, ALL }

/** What the account says about one visit. A conflict is an entry of the person without exact days that could be the same visit. */
internal enum class TimelineImportAnswer { NEW, KNOWN, CONFLICT, UNRESOLVED }

internal class TimelineComparison(val preview: ExchangePreview, val visits: List<TimelineImportVisit>, val answers: Map<String, TimelineImportAnswer>, val firstTime: Set<String>, val operationId: String = newUuid()) {
    fun count(answer: TimelineImportAnswer) = answers.values.count { it == answer }
}

/** The receipt and original versions are authoritative and durable on the server. */
internal class TimelineSaved(val operationId: String, val visits: Int, val gained: Map<TimelinePlaceKind, Int>, val kept: Int? = null)

/** The choice for the account. It has its own range and nothing in the film touches it. */
internal class TimelineImportState {
    var mode by mutableStateOf(TimelineImportMode.FILM)
    var from by mutableStateOf<Int?>(null)
    var to by mutableStateOf<Int?>(null)
    var chosen by mutableStateOf<Set<String>>(emptySet())
    /** Flights may be missing, and the person said so. */
    var gapsSeen by mutableStateOf(false)
    var compared by mutableStateOf<TimelineComparison?>(null)
    var saved by mutableStateOf<TimelineSaved?>(null)
    fun reset() { mode = TimelineImportMode.FILM; from = null; to = null; chosen = emptySet(); gapsSeen = false; compared = null; saved = null }
}

/** The save may have reached the server without its answer reaching us. */
internal class TimelineSaveUnknown : Exception()

/** Comparison, save and undo on the existing importer. The file itself never comes here, only the visits that were chosen. */
internal class TimelineImporter(private val account: TimelineAccount, private val operationCurrent: () -> Boolean = { true }) {
    suspend fun ensureCurrent() {
        account.ensureCurrent()
        if (!operationCurrent()) throw CancellationException("Timeline file changed")
    }

    suspend fun compare(visits: List<TimelineImportVisit>, title: (List<TimelineImportVisit>) -> String): TimelineComparison {
        ensureCurrent()
        val english = UiLanguages.fromTag("en")
        TerritoryNames.ensureLoaded(english)
        // The catalogue is asked with its own names, whatever language the person reads.
        val names = TimelinePlaceNames.load(english)
        suspend fun ask(identities: Boolean): ExchangePreview {
            ensureCurrent()
            val text = TimelineImport.exchange(visits, names::name, { TerritoryNames.nameFor(it, english) }, title, identities)
            return account.stories.previewExchange(ExchangeFile("timeline.json", Base64.encode(text.encodeToByteArray()), "application/json")).also { ensureCurrent() }
        }
        // One identity this catalogue does not hold refuses the whole file; names then lead to the same places or to a question.
        val preview = try { ask(true) } catch (e: CancellationException) { throw e } catch (_: Exception) { ask(false) }
        ensureCurrent()
        val existing = account.travels.listVisits()
        ensureCurrent()
        return judge(preview, visits, existing)
    }

    /** Looks again right before saving. Returns the new comparison when the history changed and nothing was saved. */
    suspend fun save(shown: TimelineComparison): Pair<TimelineSaved?, TimelineComparison> {
        ensureCurrent()
        val existing = account.travels.listVisits()
        ensureCurrent()
        val now = judge(shown.preview, shown.visits, existing, shown.operationId)
        if (now.answers != shown.answers) return null to judge(shown.preview, shown.visits, existing)
        val fresh = now.answers.filterValues { it == TimelineImportAnswer.NEW }.keys
        val rows = ordered(now.preview, now.visits)
        val included = ExchangePreview(now.preview.journeys.map { j -> j.copy(visits = j.visits.map { v -> v.copy(included = rows[v.clientKey]?.id in fresh) }) }, now.preview.operationId)
        ensureCurrent()
        val request = StoryCommitRequestDto(now.operationId, journeys = included.selectedJourneys())
        // Retry only the same operation. An undone receipt is terminal until the person confirms a fresh comparison.
        val result = try { account.stories.commitTimeline(request) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (e is ApiCallException && e.statusCode == 409) {
                ensureCurrent()
                val latest = account.travels.listVisits()
                ensureCurrent()
                return null to judge(shown.preview, shown.visits, latest)
            }
            try { ensureCurrent(); account.stories.commitTimeline(request) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { throw TimelineSaveUnknown() }
        }
        account.ensureCurrent()
        account.recordSaved()
        ensureCurrent()
        if (result.timelineUndone) {
            val latest = account.travels.listVisits()
            ensureCurrent()
            return null to judge(shown.preview, shown.visits, latest)
        }
        check(result.createdVisitIds.size == fresh.size) { "Timeline commit receipt does not match the confirmed visit count" }
        val gained = now.visits.filter { it.id in now.firstTime && it.id in fresh }.mapNotNull { it.place }.distinctBy { it.id }.groupingBy { it.kind }.eachCount()
        return TimelineSaved(result.operationId, result.createdVisitIds.size, gained) to now
    }

    /** Atomic owner-bound undo. No client-side read/delete race or cascading journey deletion. */
    suspend fun undo(saved: TimelineSaved): TimelineSaved {
        ensureCurrent()
        val result = account.stories.undoTimeline(saved.operationId)
        account.ensureCurrent()
        account.recordSaved()
        ensureCurrent()
        return TimelineSaved(saved.operationId, saved.visits, saved.gained, result.retainedVisits)
    }

    /** Rides that could be flights and have no flight on record within a day of them. */
    suspend fun openFlights(rides: List<TimelineLeg>): Int? {
        ensureCurrent()
        val flightApi = account.flights ?: return null
        val days = flightApi.myFlights().mapNotNull { f -> f.flight.scheduledDeparture.localDateTime.take(10).let { runCatching { LocalDate.parse(it).toEpochDays().toInt() }.getOrNull() } }.toSet()
        ensureCurrent()
        return rides.count { l -> val day = l.start.day ?: (l.start.epoch / TimelineMoment.DAY).toInt(); (-1..1).none { day + it in days } }
    }

    companion object {
        /** The server keeps the order of the rows, so the preview is read by position and never by a name. */
        private fun ordered(preview: ExchangePreview, visits: List<TimelineImportVisit>): Map<String, TimelineImportVisit> {
            val sent = visits.groupBy { it.chapter }.values.flatten()
            val got = preview.journeys.flatMap { it.visits }
            require(got.size == sent.size)
            return got.indices.associate { got[it].clientKey to sent[it] }
        }

        fun judge(preview: ExchangePreview, visits: List<TimelineImportVisit>, existing: List<VisitEpisodeDto>, operationId: String = newUuid()): TimelineComparison {
            val rows = ordered(preview, visits)
            val known = existing.groupBy { it.geoEntityId }
            val taken = HashMap<String, MutableList<Pair<Int?, Int?>>>()
            val first = hashSetOf<String>()
            val answers = preview.journeys.flatMap { it.visits }.associate { v ->
                val visit = rows.getValue(v.clientKey)
                val id = v.geoEntityId
                visit.id to when {
                    id == null || v.needsResolution || visit.firstDay == null -> TimelineImportAnswer.UNRESOLVED
                    else -> known[id].orEmpty().map { against(visit, it) }.let { said -> when {
                        TimelineImportAnswer.KNOWN in said -> TimelineImportAnswer.KNOWN
                        TimelineImportAnswer.CONFLICT in said -> TimelineImportAnswer.CONFLICT
                        // Two rows of this batch can turn out to be one place of the catalogue.
                        taken.getOrPut(id) { mutableListOf() }.any { (a, b) -> meets(visit.firstDay, visit.lastDay, a, b) } -> TimelineImportAnswer.KNOWN
                        else -> { taken.getValue(id) += visit.firstDay to visit.lastDay; if (id !in known) first += visit.id; TimelineImportAnswer.NEW }
                    } }
                }
            }
            return TimelineComparison(preview, visits, answers, first, operationId)
        }

        /** Real returns stay: another time at the same place is a new visit. */
        private fun against(visit: TimelineImportVisit, old: VisitEpisodeDto): TimelineImportAnswer {
            fun day(text: String?) = text?.let { runCatching { LocalDate.parse(it).toEpochDays().toInt() }.getOrNull() }
            val from = day(old.startsOn); val to = day(old.endsOn)
            val first = visit.firstDay ?: return TimelineImportAnswer.CONFLICT
            val last = visit.lastDay ?: first
            // Missing bounds are open, not single-day dates. Match the conservative server predicate.
            if ((from != null && from > last) || (to != null && to < first)) return TimelineImportAnswer.NEW
            return if (from != null && to != null && (old.precision == "EXACT_DAY" || old.precision == "DATE_RANGE")) TimelineImportAnswer.KNOWN else TimelineImportAnswer.CONFLICT
        }
        private fun meets(a: Int?, b: Int?, c: Int?, d: Int?) = a == null || c == null || a <= (d ?: c) && c <= (b ?: a)

        internal fun rides(legs: List<TimelineLeg>) = legs.filter { it.mode == TimelineMode.FLIGHT }
    }
}
