package io.tripventory.compose

import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.DiscoveryPromptDto
import io.tripventory.shared.api.GpxPreviewDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.domain.intelligence.DiscoveryPromptKind
import kotlinx.datetime.LocalDate

/** Presentation rules for Discovery Inbox prompts (TV-256, Tier C: questions, never facts). */
object DiscoveryPromptLogic {
    fun kindOf(prompt: DiscoveryPromptDto): DiscoveryPromptKind? = DiscoveryPromptKind.entries.firstOrNull { it.name == prompt.kind }

    /** Only connection prompts can be answered in place, through the existing stay override. */
    fun canAnswerStay(prompt: DiscoveryPromptDto): Boolean =
        kindOf(prompt) == DiscoveryPromptKind.BORDERLINE_LAYOVER || kindOf(prompt) == DiscoveryPromptKind.DATE_ONLY_LAYOVER

    /** "7 h 20 min" / "2 d 3 h" style, language neutral. */
    fun duration(minutes: Int): String {
        if (minutes >= 1_440) {
            val days = minutes / 1_440
            val hoursLeft = minutes % 1_440 / 60
            return if (hoursLeft == 0) "$days d" else "$days d $hoursLeft h"
        }
        val hours = minutes / 60
        val rest = minutes % 60
        return if (rest == 0) "$hours h" else "$hours h $rest min"
    }

    /** A piece of a prompt sentence: plain words, an airport mention, or the sight's name. */
    sealed interface Segment {
        data class Words(val text: String) : Segment
        data class Airport(val iata: String) : Segment
        data class Sight(val name: String, val sightId: String?, val unesco: Boolean = false) : Segment
    }

    private const val OPEN = '\u0001'
    private const val CLOSE = '\u0002'

    fun message(strings: UiStrings, prompt: DiscoveryPromptDto): String = render(strings, prompt) { _, value -> value }

    /**
     * The sentence split into words, airport mentions and the sight name, so the UI can draw the last two as tappable chips.
     * The translated sentence decides the order; the arguments are only swapped in.
     */
    fun segments(strings: UiStrings, prompt: DiscoveryPromptDto): List<Segment> {
        val marked = render(strings, prompt) { role, value -> "$OPEN${role.code}$value$CLOSE" }
        return parseSegments(marked, prompt)
    }

    /** Short supporting context for a sight displayed as the title, not a long inline chip. */
    fun nearbyContextSegments(strings: UiStrings, prompt: DiscoveryPromptDto): List<Segment> {
        val args = prompt.args
        val airport = "$OPEN${ArgRole.AIRPORT.code}${args.getOrElse(1) { "?" }}$CLOSE"
        return parseSegments(
            strings.text(UiTextDiscovery.NEARBY_CONTEXT, duration(args.getOrNull(3)?.toIntOrNull() ?: 0), args.getOrElse(2) { "?" }, airport),
            prompt
        )
    }

    /** Only identical, explicit flight intervals can share a heading. Never group by airport alone. */
    data class NearbyInterval(val flightId: String, val nextFlightId: String, val airport: String, val minutes: Int)

    fun nearbyInterval(prompt: DiscoveryPromptDto): NearbyInterval? {
        if (kindOf(prompt) != DiscoveryPromptKind.NEARBY_WONDER) return null
        val next = prompt.nextFlightId ?: return null
        val airport = prompt.args.getOrNull(1)?.takeIf { it.isNotBlank() } ?: return null
        val minutes = prompt.args.getOrNull(3)?.toIntOrNull()?.takeIf { it >= 0 } ?: return null
        return NearbyInterval(prompt.flightId, next, airport, minutes)
    }

    fun nearbyDistanceSegments(strings: UiStrings, prompt: DiscoveryPromptDto): List<Segment> {
        val airport = "$OPEN${ArgRole.AIRPORT.code}${prompt.args.getOrElse(1) { "?" }}$CLOSE"
        return parseSegments(strings.text(UiTextDiscovery.NEARBY_DISTANCE, prompt.args.getOrElse(2) { "?" }, airport), prompt)
    }

    private fun parseSegments(marked: String, prompt: DiscoveryPromptDto): List<Segment> {
        val result = mutableListOf<Segment>()
        var cursor = 0
        while (cursor < marked.length) {
            val open = marked.indexOf(OPEN, cursor)
            if (open < 0) { result += Segment.Words(marked.substring(cursor)); break }
            if (open > cursor) result += Segment.Words(marked.substring(cursor, open))
            val close = marked.indexOf(CLOSE, open)
            if (close < 0) { result += Segment.Words(marked.substring(open + 1)); break }
            val value = marked.substring(open + 2, close)
            result += if (marked[open + 1] == ArgRole.AIRPORT.code) Segment.Airport(value) else Segment.Sight(value, prompt.sightId, prompt.unesco)
            cursor = close + 1
        }
        return result
    }

    private enum class ArgRole(val code: Char) { AIRPORT('A'), SIGHT('S'), PLAIN('P') }

    private fun render(strings: UiStrings, prompt: DiscoveryPromptDto, mark: (ArgRole, String) -> String): String {
        val args = prompt.args
        fun arg(i: Int) = args.getOrElse(i) { "?" }
        fun airport(i: Int) = mark(ArgRole.AIRPORT, arg(i))
        return when (kindOf(prompt)) {
            DiscoveryPromptKind.BORDERLINE_LAYOVER ->
                strings.text(UiTextDiscovery.BORDERLINE_LAYOVER, airport(0), duration(arg(1).toIntOrNull() ?: 0))
            DiscoveryPromptKind.DATE_ONLY_LAYOVER -> strings.text(UiTextDiscovery.DATE_ONLY_LAYOVER, airport(0), arg(1))
            DiscoveryPromptKind.OPEN_JAW_GAP -> strings.text(UiTextDiscovery.OPEN_JAW_GAP, airport(0), airport(1), arg(2))
            DiscoveryPromptKind.NEARBY_WONDER -> strings.text(
                if (prompt.unesco) UiTextDiscovery.NEARBY_WONDER_UNESCO else UiTextDiscovery.NEARBY_WONDER, mark(ArgRole.SIGHT, arg(0)), airport(1), arg(2), duration(arg(3).toIntOrNull() ?: 0)
            )
            null -> ""
        }
    }

    /** An open-jaw gap (landed at one airport, left from another) is settled by adding what happened in between. */
    fun canFillGap(prompt: DiscoveryPromptDto): Boolean = kindOf(prompt) == DiscoveryPromptKind.OPEN_JAW_GAP

    /** A trip between the two airports of an open-jaw gap can be prefilled only when both are known (TV-289). */
    fun canAddAirportTrip(prompt: DiscoveryPromptDto): Boolean = canFillGap(prompt) && prompt.airportIds.size == 2

    /** The arrival airport, then the departure airport, as road trip stops for a trip between airports (TV-289). Nothing is saved here. */
    fun airportTripStops(prompt: DiscoveryPromptDto): List<PlaceDto> = prompt.airportIds.mapIndexed { i, id ->
        PlaceDto(geoEntityId = id, entityType = "AIRPORT", name = prompt.args.getOrElse(i) { id }, lifecycleStatus = "ACTIVE")
    }

    /** The pin of a sight: its category, or the UNESCO mark for a World Heritage Site without a finer category. */
    fun pinOf(prompt: DiscoveryPromptDto): CollectibleCategory {
        val category = CollectibleCategory.fromPlaceCode(prompt.sightCategory)
        return when {
            category != null && category != CollectibleCategory.LANDMARK -> category
            prompt.unesco -> CollectibleCategory.UNESCO
            else -> CollectibleCategory.LANDMARK
        }
    }

    /** Only a sight prompt (which carries the sight's id) can register a visit. */
    fun canRegisterVisit(prompt: DiscoveryPromptDto): Boolean =
        kindOf(prompt) == DiscoveryPromptKind.NEARBY_WONDER && prompt.sightId != null

    /** A discovery prompt can only confirm a first visit; identical retries are idempotent on the server. */
    fun visitRequest(prompt: DiscoveryPromptDto, date: String): CreateVisitRequestDto {
        require(canRegisterVisit(prompt))
        return CreateVisitRequestDto(requireNotNull(prompt.sightId), "EXACT_DAY", date, date, firstVisitOnly = true)
    }

    /**
     * "You arrived at the airport on April 12 at 11:33, so you could have visited it the same day" (or "the next day"). It only states when the user
     * landed: how they would have travelled (car, train, nothing at all) is unknown, so no route or drive time is shown.
     */
    fun visitHint(strings: UiStrings, prompt: DiscoveryPromptDto): String? {
        val suggested = prompt.suggestedDate ?: return null
        val arrivalDate = prompt.arrivalDate
        val landed = strings.date(arrivalDate ?: suggested)
        val time = prompt.arrivalTime ?: return strings.text(UiTextDiscovery.VISIT_HINT_DATE, landed)
        return when (dayGap(arrivalDate, suggested)) {
            0 -> strings.text(UiTextDiscovery.VISIT_HINT_SAME_DAY, landed, time)
            1 -> strings.text(UiTextDiscovery.VISIT_HINT_NEXT_DAY, landed, time)
            else -> strings.text(UiTextDiscovery.VISIT_HINT_LATER, landed, time, strings.date(suggested))
        }
    }

    private fun dayGap(from: String?, to: String): Int? = runCatching {
        (LocalDate.parse(to).toEpochDays() - LocalDate.parse(from ?: return null).toEpochDays()).toInt()
    }.getOrNull()

    /**
     * The unresolved prompts that name this exact flight as source (TV-352): no matching by place or date. Answerable prompts come first,
     * ties in stable key order. The server already omits dismissed prompts, so a dismissed one is never listed again after a reload.
     */
    fun forFlight(prompts: List<DiscoveryPromptDto>, flightId: String): List<DiscoveryPromptDto> =
        sourcePrompts(prompts) { it.flightId == flightId || it.nextFlightId == flightId }

    /** The unresolved prompts linked to this exact road trip by the producer (TV-359). */
    fun forRoadTrip(prompts: List<DiscoveryPromptDto>, roadTripId: String): List<DiscoveryPromptDto> =
        sourcePrompts(prompts) { it.roadTripId == roadTripId }

    /** Only explicit source IDs can attach prior discovery questions to this import. */
    fun gpxDiscoverySourceIds(preview: GpxPreviewDto): Set<String> = preview.suggestions
        .flatMap { suggestion -> suggestion.candidateLandmarks.mapNotNull { it.discoverySourceId?.takeIf(String::isNotBlank) } }
        .toSet()

    /** The unresolved prompts linked to exact GPX candidate sources supplied by the producer (TV-359). */
    fun forGpxCandidates(prompts: List<DiscoveryPromptDto>, candidateIds: Set<String>): List<DiscoveryPromptDto> =
        sourcePrompts(prompts) { it.gpxCandidateId in candidateIds }

    private fun sourcePrompts(prompts: List<DiscoveryPromptDto>, matches: (DiscoveryPromptDto) -> Boolean): List<DiscoveryPromptDto> =
        prompts.filter(matches)
            .sortedWith(compareBy({ if (canAnswerStay(it)) 0 else 1 }, { it.key }))

    /** What a connection prompt means until the user answers, from the server's canonical decision for this gap and the user's transit limit; no claim when it is unknown. */
    fun defaultNote(prompt: DiscoveryPromptDto): String? = when (prompt.countedByDefault) {
        true -> UiTextDiscovery.CONTEXT_COUNTED
        false -> UiTextDiscovery.CONTEXT_TRANSIT
        null -> null
    }
}
