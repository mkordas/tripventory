package io.tripventory.intelligence.infrastructure.gemini

import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedStory
import io.tripventory.shared.offline.places.PlaceSearchIndex
import java.time.LocalDate
import java.time.Month
import java.time.format.TextStyle
import java.util.Locale

/** Only a complete, dated flight command can override the model's grouping of route stops. */
internal object PolishFlightCommand {
    private val prefix = Regex("""^(?:(?:dodaj|no[- ]daj|zapisz) )?(?:m[oó]j |moje )?loty? """)
    private val returning = Regex(""" (?:oraz |i )?(?:lot )?(?:powrotny|powr[oó]t) """)
    private val explicitCode = Regex("""\b[A-Z]{3}\b""")
    private val dateSuffix = Regex(""" (\d{1,2}) (\p{L}+) (\d{4})(?: roku| r)?$""")
    private val months = Month.values().associateBy {
        PlaceSearchIndex.fold(it.getDisplayName(TextStyle.FULL, Locale.forLanguageTag("pl")))
    }
    private val step = Regex("""(?:(?:i|oraz) )?(?:kt[oó]ry |kolejny |dalej |potem |nast[eę]pnie )?(?:wylot |lot )?(?:ze? (\p{L}+) )?do (\p{L}+)""")

    private data class Segment(val from: String, val to: String, val date: String)

    private data class Route(val from: String, val to: String)

    fun normalize(
        text: String,
        story: ExtractedStory,
        airportCodes: (String) -> List<String> = { emptyList() }
    ): ExtractedStory {
        if (story.truncated) return story
        val segments = parse(text) ?: return story
        val spokenCodes = explicitCode.findAll(text).map { it.value }.toSet()
        return reconcile(story, segments, spokenCodes, airportCodes)
    }

    private fun parse(text: String): List<Segment>? {
        val command = text.lowercase().replace(Regex("""[\s,.;:!?]+"""), " ").trim()
        val start = prefix.find(command) ?: return null
        val parts = command.drop(start.value.length).split(returning)
        if (parts.size !in 1..2) return null
        val segments = mutableListOf<Segment>()
        for (part in parts) {
            val suffix = dateSuffix.find(part) ?: return null
            val (day, monthName, year) = suffix.destructured
            val month = months[PlaceSearchIndex.fold(monthName)] ?: return null
            val date = runCatching { LocalDate.of(year.toInt(), month, day.toInt()) }.getOrNull() ?: return null
            var route = part.take(suffix.range.first)
            if (route.isBlank()) return null
            var last: String? = null
            while (route.isNotEmpty()) {
                val match = step.matchAt(route, 0) ?: return null
                val from = match.groups[1]?.value ?: last ?: return null
                if (last != null && placeKey(from) != placeKey(last)) return null
                last = match.groupValues[2]
                segments += Segment(from, last, date.toString())
                route = route.drop(match.value.length).trimStart()
            }
        }
        return segments
    }

    private fun reconcile(
        story: ExtractedStory,
        segments: List<Segment>,
        spokenCodes: Set<String>,
        airportCodes: (String) -> List<String>
    ): ExtractedStory {
        val candidates = story.journeys.flatMap { it.flights } + story.standaloneFlights
        val stops = segments.flatMap { listOf(it.from, it.to) }
            .groupBy(::placeKey)
            .mapValues { (_, mentions) -> mentions.flatMap(::placeForms).distinct() }
        val codes = mutableMapOf<String, Set<String>>()
        fun catalogue(forms: List<String>): Set<String> = forms.flatMapTo(mutableSetOf()) { form ->
            codes.getOrPut(form) { airportCodes(form).mapTo(mutableSetOf()) { it.uppercase() } }
        }

        fun contradicts(forms: List<String>, code: String): Boolean {
            val known = catalogue(forms)
            return known.isNotEmpty() && code.uppercase() !in known
        }

        // A provider label can link another code-only endpoint only if it does
        // not contradict the catalogue. Explicitly spoken codes still need this check.
        val namesByCode = mutableMapOf<String, MutableSet<String>>()
        fun remember(code: String?, place: String?) {
            if (code == null || place == null) return
            if (!contradicts(placeForms(place.lowercase()), code)) {
                namesByCode.getOrPut(code.uppercase()) { mutableSetOf() }.add(placeKey(place))
            }
        }
        for (flight in candidates) {
            remember(flight.originIata, flight.originPlace)
            remember(flight.destinationIata, flight.destinationPlace)
        }

        fun stop(place: String?, code: String?): String? {
            if (code != null && code.lowercase() in stops) return code.lowercase()
            if (place != null) {
                return stops.entries.singleOrNull { (_, forms) ->
                    forms.any { placeKey(it) == placeKey(place) }
                }?.key
            }
            if (code == null || code.length != 3) return null
            val linked = namesByCode[code.uppercase()].orEmpty()
            return stops.entries.singleOrNull { (_, forms) ->
                val known = catalogue(forms)
                if (known.isNotEmpty()) code.uppercase() in known
                else linked.isNotEmpty() && linked.all { name -> forms.any { placeKey(it) == name } }
            }?.key
        }

        fun conflicts(spoken: String, place: String?, code: String?): Boolean {
            if (code == null) return false
            if (place != null && contradicts(placeForms(place.lowercase()), code)) return true
            return !spoken.equals(code, ignoreCase = true) && contradicts(stops.getValue(spoken), code)
        }

        val disputed = mutableSetOf<Route>()
        fun route(flight: ExtractedFlight): Route? {
            val from = stop(flight.originPlace, flight.originIata) ?: return null
            val to = stop(flight.destinationPlace, flight.destinationIata) ?: return null
            val route = Route(from, to)
            if (conflicts(from, flight.originPlace, flight.originIata) ||
                conflicts(to, flight.destinationPlace, flight.destinationIata)
            ) {
                disputed += route
                return null
            }
            return route
        }

        // A duplicate transport leg cannot repair contradictory airport evidence.
        val flightsByRoute = candidates.groupBy(::route)
        val legsByRoute = story.journeys.flatMap { it.legs }
            .filter { it.travelMode == "UNKNOWN" || it.travelMode == "FLIGHT" }
            .map { ExtractedFlight(originPlace = it.originPlace, destinationPlace = it.destinationPlace) }
            .groupBy(::route)
        val occurrences = mutableMapOf<Route, Int>()
        // For a fully parsed command the spoken route owns all segment warnings.
        val unresolved = story.unresolvedMentions.filterNot { "→" in it || "->" in it }.toMutableList()
        fun label(word: String) = word.uppercase().takeIf { it in spokenCodes } ?: word.replaceFirstChar(Char::uppercase)

        val flights = segments.mapNotNull { segment ->
            val key = Route(placeKey(segment.from), placeKey(segment.to))
            val index = occurrences.getOrDefault(key, 0)
            occurrences[key] = index + 1
            val flight = flightsByRoute[key]?.getOrNull(index)
                ?: legsByRoute[key]?.getOrNull(index)?.takeUnless { key in disputed }
            if (flight == null) {
                unresolved += label(segment.from) + " → " + label(segment.to)
                return@mapNotNull null
            }
            // This grammar contains a departure day only, never arrival or clock evidence.
            flight.copy(
                originPlace = nominative(segment.from, flight.originPlace),
                destinationPlace = nominative(segment.to, flight.destinationPlace),
                departureDate = segment.date,
                arrivalDate = null,
                departureTime = null,
                arrivalTime = null
            )
        }
        return story.copy(
            journeys = emptyList(),
            standaloneVisits = emptyList(),
            standaloneFlights = flights,
            unresolvedMentions = unresolved.distinct()
        )
    }

    // A speaker can switch between an inflected Polish name and the international
    // spelling at a connection. Keep the original words for unresolved mentions.
    private fun placeKey(place: String): String = when (val folded = PlaceSearchIndex.fold(place)) {
        "dubaju", "dubaj" -> "dubai"
        "kolombo" -> "colombo"
        "londynu", "londyn" -> "london"
        "monachium" -> "munich"
        else -> folded
    }

    // Compare plausible nominatives with actual provider or catalogue evidence only.
    private fun placeForms(spoken: String): List<String> = buildList {
        add(spoken)
        add(placeKey(spoken))
        if (spoken.endsWith("owa")) add(spoken.dropLast(3) + "ów")
        if (spoken.length > 1 && spoken.last() in "au") add(spoken.dropLast(1))
        if (spoken.last() in "iy") add(spoken.dropLast(1) + "a")
    }

    // Restore the Polish -ów ending when the provider returned an ASCII city name.
    private fun nominative(spoken: String, place: String?): String? = when {
        place == null -> null
        spoken.endsWith("owa") && place.equals(spoken.dropLast(1), ignoreCase = true) -> place.dropLast(2) + "ów"
        placeKey(place) != PlaceSearchIndex.fold(place) -> placeKey(place).replaceFirstChar(Char::uppercase)
        else -> place
    }
}
