package io.tripventory.intelligence.infrastructure.gemini

import io.tripventory.intelligence.application.ExtractedFlight
import io.tripventory.intelligence.application.ExtractedStory
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Only a complete, dated flight command can override the model's grouping of route stops. */
internal object PolishFlightCommand {
    private val prefix = Regex("""^(?:(?:dodaj|no-daj|zapisz) )?(?:mój |moje )?loty? """)
    private val returning = Regex(""" (?:oraz |i )?(?:lot )?(?:powrotny|powrót) """)
    private val dateSuffix = Regex(""" (\d{1,2} \p{L}+ \d{4})(?: roku| r)?$""")
    private val dateFormat = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.forLanguageTag("pl"))
        .withResolverStyle(ResolverStyle.STRICT)
    private val step = Regex("""(?:(?:i|oraz) )?(?:który |kolejny |dalej )?(?:wylot |lot )?(?:z (\p{L}+) )?do (\p{L}+)""")

    private data class Segment(val from: String, val to: String, val date: String)

    fun normalize(text: String, story: ExtractedStory): ExtractedStory {
        if (story.truncated) return story
        val command = text.lowercase().replace(Regex("""[\s,.]+"""), " ").trim()
        val start = prefix.find(command) ?: return story
        val parts = command.drop(start.value.length).split(returning)
        if (parts.size !in 1..2) return story
        val segments = mutableListOf<Segment>()
        for (part in parts) {
            val suffix = dateSuffix.find(part) ?: return story
            val date = runCatching { LocalDate.parse(suffix.groupValues[1], dateFormat) }.getOrNull() ?: return story
            var route = part.take(suffix.range.first)
            if (route.isBlank()) return story
            var last: String? = null
            while (route.isNotEmpty()) {
                val match = step.matchAt(route, 0) ?: return story
                val from = match.groups[1]?.value ?: last ?: return story
                if (last != null && from != last) return story
                last = match.groupValues[2]
                segments += Segment(from, last, date.toString())
                route = route.drop(match.value.length).trimStart()
            }
        }

        val candidates = story.journeys.flatMap { it.flights } + story.standaloneFlights
        val ordered = if (candidates.size == segments.size) candidates else {
            // Some responses put connections only in the ordered transport legs.
            val legs = story.journeys.flatMap { it.legs }
            if (legs.size != segments.size || candidates.size > legs.size) return story
            val remaining = candidates.toMutableList()
            val recovered = legs.map { leg ->
                val from = leg.originPlace ?: return story
                val to = leg.destinationPlace ?: return story
                val index = remaining.indexOfFirst {
                    from.equals(it.originPlace, ignoreCase = true) && to.equals(it.destinationPlace, ignoreCase = true)
                }
                if (index >= 0) remaining.removeAt(index) else ExtractedFlight(originPlace = from, destinationPlace = to)
            }
            if (remaining.isNotEmpty()) return story
            recovered
        }
        val flights = ordered.zip(segments) { flight, segment ->
            flight.copy(
                originPlace = nominative(segment.from, flight.originPlace),
                destinationPlace = nominative(segment.to, flight.destinationPlace),
                departureDate = segment.date
            )
        }
        return story.copy(journeys = emptyList(), standaloneVisits = emptyList(), standaloneFlights = flights)
    }

    // Restore the Polish -ów ending when the provider returned an ASCII city name.
    private fun nominative(spoken: String, place: String?): String? =
        if (place != null && spoken.endsWith("owa") && place.equals(spoken.dropLast(1), ignoreCase = true)) {
            place.dropLast(2) + "ów"
        } else place
}
