package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportConnectionDto
import io.tripventory.shared.api.AirportConnectionsDto

/**
 * Offline twin of the server read (TV-358): groups the user's own actual flights (COMPLETED, or DIVERTED at the airport it
 * landed) at [selectedIata] by the other endpoint and direction. Ranked by total frequency, then code. An empty other code is
 * counted as unknown and left out of the ranking.
 */
object AirportConnections {
    const val NEIGHBOR_LIMIT = 5

    fun rank(airportId: String, selectedIata: String, flights: List<FlightEndpoints>, limit: Int = NEIGHBOR_LIMIT): AirportConnectionsDto {
        val selected = selectedIata.trim().uppercase()
        val outbound = HashMap<String, Int>()
        val inbound = HashMap<String, Int>()
        var unknown = 0
        flights.filter { it.status == "COMPLETED" || it.status == "DIVERTED" }.forEach { f ->
            val origin = f.originIata.trim().uppercase()
            val destination = (f.actualDestinationIata ?: f.destinationIata).trim().uppercase()
            if (f.status == "DIVERTED" && f.actualDestinationIata.isNullOrBlank()) {
                if (origin == selected) unknown++
                return@forEach
            }
            when {
                origin == selected && destination == selected -> Unit
                origin == selected -> if (destination.isEmpty()) unknown++ else outbound[destination] = (outbound[destination] ?: 0) + 1
                destination == selected -> if (origin.isEmpty()) unknown++ else inbound[origin] = (inbound[origin] ?: 0) + 1
            }
        }
        val all = (outbound.keys + inbound.keys).map { AirportConnectionDto(null, it, outbound[it] ?: 0, inbound[it] ?: 0) }
            .sortedWith(compareByDescending<AirportConnectionDto> { it.totalCount }.thenBy { it.otherIataCode })
        return AirportConnectionsDto(airportId, all.take(limit), (all.size - limit).coerceAtLeast(0), unknown)
    }
}
