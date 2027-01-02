package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.compose.FlightApi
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
import kotlinx.datetime.LocalDate
import kotlin.io.encoding.Base64

/** The signed-in side of the page. Without it everything but the import works the same. */
internal class TimelineAccount(val stories: StoryApi, val travels: TravelDataApi, val flights: FlightApi?, val onSaved: () -> Unit, val onFlights: (() -> Unit)?)

internal enum class TimelineImportMode { FILM, CHOSEN, ALL }

/** What the account says about one visit. A conflict is an entry of the person without exact days that could be the same visit. */
internal enum class TimelineImportAnswer { NEW, KNOWN, CONFLICT, UNRESOLVED }

internal class TimelineComparison(val preview: ExchangePreview, val visits: List<TimelineImportVisit>, val answers: Map<String, TimelineImportAnswer>, val firstTime: Set<String>) {
    fun count(answer: TimelineImportAnswer) = answers.values.count { it == answer }
}

/** One saved batch, with the version every visit had right after saving. A later change of the person shows by it. */
internal class TimelineSaved(val visits: Int, val gained: Map<TimelinePlaceKind, Int>, val journeys: List<String>, val versions: Map<String, Long>, val kept: Int? = null)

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
internal class TimelineImporter(private val account: TimelineAccount) {
    suspend fun compare(visits: List<TimelineImportVisit>, title: (List<TimelineImportVisit>) -> String): TimelineComparison {
        val english = UiLanguages.fromTag("en")
        TerritoryNames.ensureLoaded(english)
        // The catalogue is asked with its own names, whatever language the person reads.
        val names = TimelinePlaceNames.load(english)
        suspend fun ask(identities: Boolean): ExchangePreview {
            val text = TimelineImport.exchange(visits, names::name, { TerritoryNames.nameFor(it, english) }, title, identities)
            return account.stories.previewExchange(ExchangeFile("timeline.json", Base64.encode(text.encodeToByteArray()), "application/json"))
        }
        // One identity this catalogue does not hold refuses the whole file; names then lead to the same places or to a question.
        val preview = try { ask(true) } catch (e: CancellationException) { throw e } catch (_: Exception) { ask(false) }
        return judge(preview, visits, account.travels.listVisits())
    }

    /** Looks again right before saving. Returns the new comparison when the history changed and nothing was saved. */
    suspend fun save(shown: TimelineComparison): Pair<TimelineSaved?, TimelineComparison> {
        val now = judge(shown.preview, shown.visits, account.travels.listVisits())
        if (now.answers != shown.answers) return null to now
        val fresh = now.answers.filterValues { it == TimelineImportAnswer.NEW }.keys
        val rows = ordered(now.preview, now.visits)
        val included = ExchangePreview(now.preview.journeys.map { j -> j.copy(visits = j.visits.map { v -> v.copy(included = rows[v.clientKey]?.id in fresh) }) }, now.preview.operationId)
        // A batch that was undone keeps its number on the server, which would answer "saved already" and add nothing.
        for (round in 0..9) {
            val request = StoryCommitRequestDto(operationId(now.preview.operationId + round, fresh), journeys = included.selectedJourneys())
            // The same operation never saves twice, so asking once more settles whether the first try arrived.
            val result = try { account.stories.commit(request) } catch (e: CancellationException) { throw e } catch (_: Exception) {
                try { account.stories.commit(request) } catch (e: CancellationException) { throw e } catch (_: Exception) { throw TimelineSaveUnknown() }
            }
            val mine = result.createdVisitIds.toSet()
            val versions = account.travels.listVisits().filter { it.id in mine }.associate { it.id to it.rowVersion }
            if (result.replayed && versions.isEmpty()) continue
            val gained = now.visits.filter { it.id in now.firstTime && it.id in fresh }.mapNotNull { it.place }.distinctBy { it.id }.groupingBy { it.kind }.eachCount()
            account.onSaved()
            return TimelineSaved(fresh.size, gained, result.createdJourneyIds, versions) to now
        }
        throw TimelineSaveUnknown()
    }

    /** Takes back only this batch. A visit that was changed since stays, and so does everything that was there before. */
    suspend fun undo(saved: TimelineSaved): TimelineSaved {
        val visits = account.travels.listVisits().filter { it.id in saved.versions }
        val kept = visits.filter { it.rowVersion != saved.versions[it.id] }.mapTo(hashSetOf()) { it.activityId }
        val byActivity = visits.associateBy { it.activityId }
        for (journey in account.stories.listJourneys().filter { it.id in saved.journeys }) {
            val members = journey.members.map { it.activityId }
            if (members.none { it in kept }) account.stories.deleteJourney(journey.id, true)
            else {
                account.stories.deleteJourney(journey.id, false)
                members.filter { it !in kept }.mapNotNull { byActivity[it] }.forEach { account.travels.deleteVisit(it.id) }
            }
        }
        account.onSaved()
        return TimelineSaved(saved.visits, saved.gained, emptyList(), emptyMap(), kept.size)
    }

    /** Rides that could be flights and have no flight on record within a day of them. */
    suspend fun openFlights(rides: List<TimelineLeg>): Int {
        val days = account.flights?.myFlights().orEmpty().mapNotNull { f -> f.flight.scheduledDeparture.localDateTime.take(10).let { runCatching { LocalDate.parse(it).toEpochDays().toInt() }.getOrNull() } }.toSet()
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

        fun judge(preview: ExchangePreview, visits: List<TimelineImportVisit>, existing: List<VisitEpisodeDto>): TimelineComparison {
            val rows = ordered(preview, visits)
            val known = existing.groupBy { it.geoEntityId }
            val taken = HashMap<String, MutableList<Pair<Int?, Int?>>>()
            val first = hashSetOf<String>()
            val answers = preview.journeys.flatMap { it.visits }.associate { v ->
                val visit = rows.getValue(v.clientKey)
                val id = v.geoEntityId
                visit.id to when {
                    id == null || v.needsResolution -> TimelineImportAnswer.UNRESOLVED
                    else -> known[id].orEmpty().map { against(visit, it) }.let { said -> when {
                        TimelineImportAnswer.KNOWN in said -> TimelineImportAnswer.KNOWN
                        TimelineImportAnswer.CONFLICT in said -> TimelineImportAnswer.CONFLICT
                        // Two rows of this batch can turn out to be one place of the catalogue.
                        taken.getOrPut(id) { mutableListOf() }.any { (a, b) -> meets(visit.firstDay, visit.lastDay, a, b) } -> TimelineImportAnswer.KNOWN
                        else -> { taken.getValue(id) += visit.firstDay to visit.lastDay; if (id !in known) first += visit.id; TimelineImportAnswer.NEW }
                    } }
                }
            }
            return TimelineComparison(preview, visits, answers, first)
        }

        /** Real returns stay: another time at the same place is a new visit. */
        private fun against(visit: TimelineImportVisit, old: VisitEpisodeDto): TimelineImportAnswer {
            fun day(text: String?) = text?.let { runCatching { LocalDate.parse(it).toEpochDays().toInt() }.getOrNull() }
            val from = day(old.startsOn); val to = day(old.endsOn) ?: from
            if (from == null || visit.firstDay == null) return TimelineImportAnswer.CONFLICT
            if (!meets(visit.firstDay, visit.lastDay, from, to)) return TimelineImportAnswer.NEW
            return if (old.precision == "EXACT_DAY" || old.precision == "DATE_RANGE") TimelineImportAnswer.KNOWN else TimelineImportAnswer.CONFLICT
        }
        private fun meets(a: Int?, b: Int?, c: Int?, d: Int?) = a == null || c == null || a <= (d ?: c) && c <= (b ?: a)

        /** The same choice is the same operation, and another choice from the same comparison is another one. */
        internal fun operationId(preview: String, chosen: Set<String>): String {
            var a = -0x340d631b7bdddcdbL; var b = 0x100000001b3L
            for (c in preview + chosen.sorted().joinToString("|")) { a = (a xor c.code.toLong()) * 0x100000001b3L; b = (b xor c.code.toLong()) * -0x61c8864680b583ebL }
            val hex = (a.toULong().toString(16).padStart(16, '0') + b.toULong().toString(16).padStart(16, '0')).toCharArray()
            hex[12] = '8'; hex[16] = '8'
            return hex.concatToString().let { "${it.substring(0, 8)}-${it.substring(8, 12)}-${it.substring(12, 16)}-${it.substring(16, 20)}-${it.substring(20)}" }
        }
        internal fun rides(legs: List<TimelineLeg>) = legs.filter { it.mode == TimelineMode.FLIGHT }
    }
}
