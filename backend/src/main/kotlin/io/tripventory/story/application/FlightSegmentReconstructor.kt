package io.tripventory.story.application

import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.intelligence.application.StoryIntent
import io.tripventory.shared.offline.places.PlaceSearchIndex

/** Provider-neutral. Only a fully understood command can replace inferred visits. */
internal object FlightSegmentReconstructor {
    fun normalize(
        text: String,
        story: ExtractedStory,
        airportCodes: (String) -> List<String> = { emptyList() }
    ): ExtractedStory {
        if (story.truncated || story.suppressed.isNotEmpty()) return story
        val legs = story.journeys.flatMap { it.legs }
        val candidates = story.journeys.flatMap { it.flights } + story.standaloneFlights
        val endpoints = EndpointIndex(airportCodes)
        val command = FlightCommandReader.parse(text) ?: return semanticFlights(story, candidates, endpoints)
        val fallback = legs.filter { it.travelMode == "FLIGHT" || it.travelMode == "UNKNOWN" }
            .map { ExtractedFlight(originPlace = it.originPlace, destinationPlace = it.destinationPlace) }
        val remaining = candidates.toMutableList()
        val remainingLegs = fallback.toMutableList()
        val flights = command.map { segment ->
            val from = endpoints.lookup(segment.from)
            val to = endpoints.lookup(segment.to)
            fun matches(f: ExtractedFlight) = endpoints.matches(from, to, f)

            // Consume each occurrence once, including a parallel transport leg for the same flight.
            val leg = remainingLegs.firstOrNull(::matches)?.also { remainingLegs.remove(it) }
            val flight = remaining.firstOrNull(::matches)?.also { remaining.remove(it) } ?: leg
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
                    originMention = segment.from.takeIf { flight.originPlace == null } ?: flight.originMention,
                    destinationMention = segment.to.takeIf { flight.destinationPlace == null } ?: flight.destinationMention,
                    originPlace = from.nominative(flight.originPlace),
                    destinationPlace = to.nominative(flight.destinationPlace),
                    originIata = from.explicit ?: flight.originIata,
                    destinationIata = to.explicit ?: flight.destinationIata,
                    departureDate = segment.date, arrivalDate = null, departureTime = null, arrivalTime = null
                )
            }
        }
        return story.copy(
            intent = StoryIntent.FLIGHTS_ONLY, journeys = emptyList(), standaloneVisits = emptyList(),
            standaloneFlights = flights
        )
    }

    // Any language. Do not discard visits, ground travel or unmatched flight occurrences.
    private fun semanticFlights(
        story: ExtractedStory, flights: List<ExtractedFlight>, endpoints: EndpointIndex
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
        return if (result.isEmpty()) story else story.copy(journeys = emptyList(), standaloneFlights = result)
    }
}

/** Cache catalogue aliases per extraction. A spelling variant alone never selects an airport. */
private class EndpointIndex(private val airportCodes: (String) -> List<String>) {
    private val cache = mutableMapOf<String, Endpoint>()
    private val catalogue = mutableMapOf<String, Set<String>>()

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
        Endpoint(word, forms.map(PlaceSearchIndex::fold), codes)
    }
}

private data class Endpoint(val word: String, val forms: List<String>, val codes: Set<String>) {
    val explicit = word.takeIf { it.matches(Regex("[A-Z]{3}")) }
    fun uniqueCode() = explicit ?: codes.singleOrNull()

    fun matches(place: String?, mention: String?, code: String?, index: EndpointIndex): Boolean {
        if (explicit != null) return explicit.equals(code, true) ||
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
