package io.tripventory.shared.offline.airports

/**
 * Concurrent commercial aliases, not dated IATA reassignments.
 * COHOR confirms BSL/MLH/EAP identify EuroAirport:
 * https://www.cohor.org/en/airports/euroairport-basel-mulhouse-freiburg-bsl-lszm/
 * Only the verified active BSL/LFSB identity can satisfy these aliases.
 */
object AirportIataAliases {
    data class Target(val iata: String, val icao: String) {
        fun matches(iataCode: String?, icaoCode: String?, lifecycle: String): Boolean =
            iataCode == iata && icaoCode == icao && lifecycle == "ACTIVE"
    }

    private val basel = Target("BSL", "LFSB")
    private val aliases = mapOf("MLH" to basel, "EAP" to basel)

    fun target(code: String): Target? = aliases[code.trim().uppercase()]
}
