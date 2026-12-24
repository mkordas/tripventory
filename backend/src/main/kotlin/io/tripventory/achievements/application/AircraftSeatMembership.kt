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
        val LIMITS = listOf(100, 50, 25, 15, 5)
        fun setId(limit: Int) = "FLOWN_AIRCRAFT_SEATS_LT_$limit"
        val SET_IDS = LIMITS.mapTo(linkedSetOf(), ::setId)

        fun load(knownTypes: Set<String>): AircraftSeatMembership {
            val text = checkNotNull(AircraftSeatMembership::class.java.classLoader.getResourceAsStream("catalogue/aircraft-seat-bounds.tsv"))
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            return AircraftSeatMembership(parse(text, knownTypes))
        }

        internal enum class Basis {
            MAX_PASSENGERS, MAX_OCCUPANTS, TYPE_FAMILY_UPPER_BOUND, REFERENCE_LAYOUT, NON_PASSENGER, UNKNOWN,
        }

        internal data class CapacityEvidence(val seats: Int?, val basis: Basis, val source: String) {
            val upperBound: Int?
                get() = when (basis) {
                    Basis.MAX_PASSENGERS, Basis.MAX_OCCUPANTS, Basis.TYPE_FAMILY_UPPER_BOUND -> seats
                    Basis.REFERENCE_LAYOUT, Basis.NON_PASSENGER, Basis.UNKNOWN -> null
                }
        }

        internal fun parse(text: String, knownTypes: Set<String>): Map<String, Int> =
            parseCatalogue(text, knownTypes).mapNotNull { (code, evidence) ->
                evidence.upperBound?.let { code to it }
            }.toMap()

        internal fun parseCatalogue(text: String, knownTypes: Set<String>): Map<String, CapacityEvidence> {
            val lines = text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.toList()
            require(lines.first() == "icao\tseats\tbasis\tsource")
            return buildMap {
                for (line in lines.drop(1)) {
                    val fields = line.split('\t')
                    require(fields.size == 4)
                    val (code, raw, basisName, source) = fields
                    require(code in knownTypes) { "Unknown aircraft type: $code" }
                    val basis = Basis.valueOf(basisName)
                    require(source.startsWith("https://"))
                    val value = if (basis == Basis.NON_PASSENGER || basis == Basis.UNKNOWN) {
                        require(raw.isEmpty()) { "Unexpected passenger count: $code" }
                        null
                    } else {
                        requireNotNull(raw.toIntOrNull()?.takeIf { it in 1..1000 }) { "Invalid seat evidence: $code" }
                    }
                    require(put(code, CapacityEvidence(value, basis, source)) == null) { "Duplicate seat evidence: $code" }
                }
                require(keys == knownTypes) { "Missing seat evidence: ${knownTypes - keys}" }
            }
        }
    }
}

/** Conflicting duplicate segment rows do not establish an event. Shared by the new event collectors. */
internal fun uniqueFlightEvents(events: List<CompletedFlightFact>): List<CompletedFlightFact> =
    events.filter { it.segmentId != null }.groupBy { it.segmentId }.values.mapNotNull { it.distinct().singleOrNull() }
