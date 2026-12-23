package io.tripventory.achievements.application

import java.util.Locale

/** Conservative manufacturer/certification upper bounds, never a guess at an airline's actual cabin or load. */
internal class AircraftSeatMembership(private val seatBounds: Map<String, Int>) {
    fun resolve(events: List<CompletedFlightFact>): Map<String, Set<String>> {
        val knownFlights = uniqueFlightEvents(events).mapNotNull { fact ->
            val code = fact.aircraftTypeCode?.trim()?.uppercase(Locale.ROOT) ?: return@mapNotNull null
            seatBounds[code]?.let { fact.segmentId!! to it }
        }
        // Each award is a separate one-shot, strict "less than"; retain one deterministic actual flight witness.
        return LIMITS.associate { limit ->
            setId(limit) to knownFlights.filter { it.second < limit }.map { it.first }.sorted().take(1).toSet()
        }
    }

    companion object {
        val LIMITS = listOf(500, 100, 25, 15, 5)
        fun setId(limit: Int) = "FLOWN_AIRCRAFT_SEATS_LT_$limit"
        val SET_IDS = LIMITS.mapTo(linkedSetOf(), ::setId)

        fun load(knownTypes: Set<String>): AircraftSeatMembership {
            val text = checkNotNull(AircraftSeatMembership::class.java.classLoader.getResourceAsStream("catalogue/aircraft-seat-bounds.tsv"))
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            return AircraftSeatMembership(parse(text, knownTypes))
        }

        internal fun parse(text: String, knownTypes: Set<String>): Map<String, Int> {
            val lines = text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.toList()
            require(lines.first() == "icao\tupper_seats\tbasis\tsource")
            return buildMap {
                for (line in lines.drop(1)) {
                    val fields = line.split('\t')
                    require(fields.size == 4)
                    val (code, raw, basis, source) = fields
                    require(code in knownTypes && basis in setOf("MAX_PASSENGERS", "MAX_OCCUPANTS", "TYPE_FAMILY_UPPER_BOUND"))
                    require(source.startsWith("https://"))
                    val value = requireNotNull(raw.toIntOrNull()?.takeIf { it in 1..1000 }) { "Invalid seat bound: $code" }
                    require(put(code, value) == null) { "Duplicate seat bound: $code" }
                }
            }
        }
    }
}

/** Conflicting duplicate segment rows do not establish an event. Shared by the new event collectors. */
internal fun uniqueFlightEvents(events: List<CompletedFlightFact>): List<CompletedFlightFact> =
    events.filter { it.segmentId != null }.groupBy { it.segmentId }.values.mapNotNull { it.distinct().singleOrNull() }
