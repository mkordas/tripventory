package io.tripventory.shared.flight

/** One planned flight reduced to what decides a connection; times are UTC epoch millis and `null` means unknown (never guessed). */
data class ConnectionLeg(
    val id: String,
    val originIata: String,
    val destinationIata: String,
    val departureUtcMillis: Long?,
    val arrivalUtcMillis: Long?
)

/** Where an airport is, for the domestic / international and same-city checks. Unknown fields are `null`. */
data class ConnectionPlace(val iata: String, val city: String? = null, val country: String? = null)

enum class ConnectionRiskKind {
    /** Layover under [ConnectionAnalyzer.DOMESTIC_MINUTES] between two flights inside one country. */
    TIGHT_DOMESTIC,

    /** Layover under [ConnectionAnalyzer.INTERNATIONAL_MINUTES] when a border is crossed on either leg. */
    TIGHT_INTERNATIONAL,

    /** The next flight leaves from a different airport of the same city: a ground transfer is needed. */
    CO_TERMINAL_TRANSFER
}

/** A warning between two consecutive planned flights; [layoverMinutes] is the real gap and may be negative if the next flight leaves first. */
data class ConnectionRisk(val inboundId: String, val outboundId: String, val kind: ConnectionRiskKind, val layoverMinutes: Long)

/**
 * Advisory connection warnings for PLANNED flights (TV-225). Pure and read-time only: nothing is stored and nothing blocks a plan.
 * Consecutive legs are paired by departure time; a pair is a connection only when the next flight leaves within [MAX_CONNECTION_MINUTES]
 * of landing and, for a same-airport pair, starts where the previous one ended. Legs without known times are skipped, never guessed.
 */
object ConnectionAnalyzer {
    const val DOMESTIC_MINUTES = 60
    const val INTERNATIONAL_MINUTES = 90
    const val MAX_CONNECTION_MINUTES = 24 * 60

    fun analyze(legs: List<ConnectionLeg>, places: Map<String, ConnectionPlace>): List<ConnectionRisk> {
        val timed = legs.filter { it.departureUtcMillis != null && it.arrivalUtcMillis != null }.sortedBy { it.departureUtcMillis }
        return timed.zipWithNext().mapNotNull { (a, b) ->
            val layover = (b.departureUtcMillis!! - a.arrivalUtcMillis!!) / 60_000
            if (layover > MAX_CONNECTION_MINUTES) return@mapNotNull null
            val landed = a.destinationIata.uppercase()
            val leaves = b.originIata.uppercase()
            val landedPlace = places[landed]
            val leavesPlace = places[leaves]
            when {
                landed != leaves -> {
                    val sameCity = landedPlace?.city != null && landedPlace.city.equals(leavesPlace?.city, ignoreCase = true) &&
                        landedPlace.country == leavesPlace?.country
                    if (sameCity) ConnectionRisk(a.id, b.id, ConnectionRiskKind.CO_TERMINAL_TRANSFER, layover) else null
                }
                else -> {
                    val origin = places[a.originIata.uppercase()]?.country
                    val onward = places[b.destinationIata.uppercase()]?.country
                    val here = landedPlace?.country
                    val domestic = here != null && origin == here && onward == here
                    val international = here != null && (origin == null || onward == null || origin != here || onward != here)
                    when {
                        domestic && layover < DOMESTIC_MINUTES -> ConnectionRisk(a.id, b.id, ConnectionRiskKind.TIGHT_DOMESTIC, layover)
                        international && layover < INTERNATIONAL_MINUTES -> ConnectionRisk(a.id, b.id, ConnectionRiskKind.TIGHT_INTERNATIONAL, layover)
                        else -> null
                    }
                }
            }
        }
    }
}
