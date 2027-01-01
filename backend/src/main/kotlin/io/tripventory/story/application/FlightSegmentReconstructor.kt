package io.tripventory.story.application

import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.ExtractedStoryVisit
import io.tripventory.intelligence.application.StoryIntent
import io.tripventory.shared.offline.places.PlaceSearchIndex
import java.time.LocalDate

/** Provider-neutral. Only a fully understood command can replace inferred visits. */
internal object FlightSegmentReconstructor {
    fun normalize(
        text: String,
        story: ExtractedStory,
        airportCodes: (String) -> List<String> = { emptyList() }
    ): ExtractedStory = normalize(text, story, airportCodes) { false }

    fun normalize(
        text: String,
        story: ExtractedStory,
        airportCodes: (String) -> List<String>,
        hasAirportCode: (String) -> Boolean
    ): ExtractedStory {
        if (story.truncated || story.suppressed.any { it.reason != "TRANSIT_ONLY" }) return story
        val legs = story.journeys.flatMap { it.legs }
        val candidates = story.journeys.flatMap { it.flights } + story.standaloneFlights
        val providerCodes = candidates.flatMap { listOfNotNull(it.originIata, it.destinationIata) }
            .mapTo(mutableSetOf()) { it.uppercase() }
        val endpoints = EndpointIndex(airportCodes, providerCodes, hasAirportCode)
        val command = FlightCommandReader.parse(text) ?: return semanticFlights(text, story, candidates, endpoints)
        if (legs.any { it.travelMode != "FLIGHT" && it.travelMode != "UNKNOWN" }) return story
        val routes = command.map { endpoints.lookup(it.from) to endpoints.lookup(it.to) }
        val visits = story.standaloneVisits + story.journeys.flatMap { it.visits }
        if (!endpoints.canReplaceVisits(visits, routes)) return story
        // Require independent evidence for a transfer or an ambiguous "to ..." clause.
        if (command.indices.any { command[it].requiresKnownDestination && !routes[it].second.known }) return story
        // An inferred direct return cannot override a different extracted itinerary.
        if (command.any { it.implicitReturn }) {
            fun unmatched(flight: ExtractedFlight) = routes.none { (from, to) -> endpoints.matches(from, to, flight) }
            if (candidates.any(::unmatched)) {
                fun review(flight: ExtractedFlight) =
                    if (unmatched(flight)) flight.copy(requiresConfirmation = true) else flight
                return story.copy(
                    standaloneFlights = story.standaloneFlights.map(::review),
                    journeys = story.journeys.map { it.copy(flights = it.flights.map(::review)) }
                )
            }
            if (legs.any { unmatched(ExtractedFlight(originPlace = it.originPlace, destinationPlace = it.destinationPlace)) }) return story
        }
        val fallback = legs
            .map { ExtractedFlight(originPlace = it.originPlace, destinationPlace = it.destinationPlace) }
        val remaining = candidates.toMutableList()
        val remainingLegs = fallback.toMutableList()
        val spokenCodes = routes.flatMap { (from, to) -> listOfNotNull(from.explicit, to.explicit) }.toSet()
        // Reserve exact dates before consuming undated or incorrectly dated responses.
        // Otherwise an earlier missing flight can steal the later flight's number.
        val dated = routes.mapIndexed { i, (from, to) ->
            remaining.firstOrNull { it.departureDate == command[i].date && endpoints.matches(from, to, it) }
                ?.also { remaining.remove(it) }
        }
        val hasConfirmedRoute = candidates.any { it.originIata != null && it.destinationIata != null && !it.requiresConfirmation }
        val flights = command.mapIndexed { i, segment ->
            val (from, to) = routes[i]
            fun matches(f: ExtractedFlight) = endpoints.matches(from, to, f)
            val leg = remainingLegs.firstOrNull(::matches)?.also { remainingLegs.remove(it) }
            val flight = dated[i] ?: remaining.firstOrNull(::matches)?.also { remaining.remove(it) } ?: leg
            // Do not discard an extracted route for an unverified phrase such as "LHR economy class".
            if (flight == null && hasConfirmedRoute && (!from.known || !to.known)) return story
            val conflict = flight != null && (
                from.conflicts(flight.originPlace, flight.originIata, endpoints) ||
                    to.conflicts(flight.destinationPlace, flight.destinationIata, endpoints)
                )
            if (conflict || flight == null) {
                val origin = from.uniqueCode()
                val destination = to.uniqueCode()
                ExtractedFlight(
                    originPlace = segment.from, destinationPlace = segment.to,
                    originIata = origin, destinationIata = destination,
                    departureDate = segment.date,
                    requiresConfirmation = conflict || (origin == null && from.codes.isEmpty()) ||
                        (destination == null && to.codes.isEmpty())
                )
            } else {
                flight.copy(
                    originMention = segment.from.takeIf { flight.originPlace == null || from.explicit != null } ?: flight.originMention,
                    destinationMention = segment.to.takeIf { flight.destinationPlace == null || to.explicit != null } ?: flight.destinationMention,
                    originPlace = from.nominative(flight.originPlace),
                    destinationPlace = to.nominative(flight.destinationPlace),
                    originIata = from.segmentCode(flight.originIata, spokenCodes),
                    destinationIata = to.segmentCode(flight.destinationIata, spokenCodes),
                    departureDate = segment.date, arrivalDate = null, departureTime = null, arrivalTime = null
                )
            }
        }
        return story.copy(
            intent = StoryIntent.FLIGHTS_ONLY, journeys = emptyList(), standaloneVisits = emptyList(),
            standaloneFlights = flights
        )
    }

    private val returnFirst = Regex("""^\s*(?:zaczne od powrotu|najpierw opowiem o powrocie|starting with the return flight)\b""")

    // Any language. Do not discard visits, ground travel or unmatched flight occurrences.
    private fun semanticFlights(
        text: String, story: ExtractedStory, flights: List<ExtractedFlight>, endpoints: EndpointIndex
    ): ExtractedStory {
        if (story.intent != StoryIntent.FLIGHTS_ONLY || story.standaloneVisits.isNotEmpty() ||
            story.journeys.any { it.visits.isNotEmpty() }
        ) return story
        val legs = story.journeys.flatMap { it.legs }
        if (legs.any { it.travelMode != "FLIGHT" }) return story
        val remaining = flights.toMutableList()
        val ordered = legs.map { leg ->
            val from = leg.originPlace ?: return story
            val to = leg.destinationPlace ?: return story
            val origin = endpoints.lookup(from)
            val destination = endpoints.lookup(to)
            remaining.firstOrNull { endpoints.matches(origin, destination, it) }?.also { remaining.remove(it) }
                ?: ExtractedFlight(originPlace = from, destinationPlace = to)
        }
        // Two representations with no matching endpoints cannot be reliably interleaved.
        if (ordered.isNotEmpty() && remaining.isNotEmpty()) return story
        val result = ordered.ifEmpty { remaining }
        if (result.isEmpty()) return story
        // A retrospective may start with the return journey. Only reorder complete
        // dates with an explicit cue, keeping same-day connections in provider order.
        val chronological = if (result.size > 1 && returnFirst.containsMatchIn(PlaceSearchIndex.fold(text)) &&
            result.all { flight -> flight.departureDate?.let { runCatching { LocalDate.parse(it) }.isSuccess } == true }
        ) result.sortedBy { it.departureDate } else result
        return story.copy(journeys = emptyList(), standaloneFlights = chronological)
    }
}

/** Cache catalogue aliases per extraction. A spelling variant alone never selects an airport. */
private class EndpointIndex(
    private val airportCodes: (String) -> List<String>,
    private val providerCodes: Set<String>,
    private val hasAirportCode: (String) -> Boolean
) {
    private val cache = mutableMapOf<String, Endpoint>()
    private val catalogue = mutableMapOf<String, Set<String>>()

    /** Only bare mentions of route endpoints can be artifacts of a flight command. */
    fun canReplaceVisits(visits: List<ExtractedStoryVisit>, routes: List<Pair<Endpoint, Endpoint>>): Boolean {
        if (visits.isEmpty()) return true
        val stops = routes.flatMap { it.toList() }.distinct()
        return visits.all { visit ->
            val name = visit.canonicalNameHint ?: visit.rawMention
            visit.notes.isNullOrBlank() && visit.sightingContext == null &&
                visit.visitIntent in setOf("COMPLETED", "TRANSIT_ONLY") &&
                visit.time?.semantics != "DURATION" && visit.time?.precision != "DATE_RANGE" &&
                stops.any { it.matches(name, visit.rawMention, null, this) }
        }
    }

    fun matches(from: Endpoint, to: Endpoint, flight: ExtractedFlight) =
        from.matches(flight.originPlace, flight.originMention, flight.originIata, this) &&
            to.matches(flight.destinationPlace, flight.destinationMention, flight.destinationIata, this)

    fun lookup(word: String): Endpoint = cache.getOrPut(word) {
        val name = word.lowercase()
        val forms = placeForms(name)
        val codes = forms.firstNotNullOfOrNull { form ->
            catalogue.getOrPut(form) { airportCodes(form).mapTo(mutableSetOf()) { it.uppercase() } }
                .takeIf { it.isNotEmpty() }
        }.orEmpty()
        val code = word.uppercase()
        val explicit = code.takeIf {
            it.matches(Regex("[A-Z]{3}")) && (word == it || it in codes || (codes.isEmpty() && (it in providerCodes || hasAirportCode(it))))
        }
        Endpoint(word, forms.map(PlaceSearchIndex::fold), codes, explicit)
    }
}

private data class Endpoint(val word: String, val forms: List<String>, val codes: Set<String>, val explicit: String?) {
    val known get() = explicit != null || codes.isNotEmpty()

    // A code spoken for another leg does not disambiguate this city.
    fun segmentCode(suggested: String?, spokenCodes: Set<String>): String? =
        explicit ?: suggested?.takeUnless { codes.size > 1 && it.uppercase() in spokenCodes }

    fun uniqueCode() = explicit ?: codes.singleOrNull()

    fun matches(place: String?, mention: String?, code: String?, index: EndpointIndex): Boolean {
        if (explicit != null) return explicit.equals(code, true) || (code == null && explicit.equals(mention, true)) ||
            (code == null && place != null && explicit in index.lookup(place).codes)
        if (mention != null && PlaceSearchIndex.fold(mention) == forms.first()) return true
        if (place == null) return code?.uppercase() in codes
        if (PlaceSearchIndex.fold(place) in forms) return true
        return codes.isNotEmpty() && index.lookup(place).codes.any { it in codes }
    }

    fun conflicts(place: String?, code: String?, index: EndpointIndex): Boolean {
        val known = place?.let { index.lookup(it).codes }.orEmpty()
        if (known.isNotEmpty() && codes.isNotEmpty() && known.none { it in codes }) return true
        val airport = code?.uppercase() ?: return false
        return (known.isNotEmpty() && airport !in known) ||
            (explicit == null && codes.isNotEmpty() && airport !in codes)
    }

    fun nominative(place: String?): String? = when {
        place == null -> null
        word.endsWith("owa", true) && place.equals(word.dropLast(1), true) -> place.dropLast(2) + "ów"
        else -> place
    }
}
