package io.tripventory.aviation.application

import io.tripventory.shared.api.AirportConnectionDto
import io.tripventory.shared.api.AirportConnectionFlightsPageDto
import io.tripventory.shared.api.AirportConnectionsDto
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** One grouped row: the other endpoint with its direction counts, already ranked by total then id. */
data class AirportConnectionRow(val otherAirportId: UUID, val otherIata: String?, val outboundCount: Int, val inboundCount: Int)

data class AirportConnectionSummary(val rows: List<AirportConnectionRow>, val distinctCount: Int, val unknownEndpointFlights: Int)

interface AirportConnectionsRepository {
    /** Top [limit] other endpoints of [airportId] over the user's own actual flights, plus the distinct total and unknown-endpoint count. */
    fun summarize(userId: UUID, airportId: UUID, limit: Int): AirportConnectionSummary
    fun flights(userId: UUID, airportId: UUID, otherAirportId: UUID, page: Int, size: Int): AirportConnectionFlightsPageDto
}

@Service
class AirportConnectionsService(private val repository: AirportConnectionsRepository) {
    @Transactional(readOnly = true)
    fun connections(userId: UUID, airportId: UUID): AirportConnectionsDto {
        val summary = repository.summarize(userId, airportId, NEIGHBOR_LIMIT)
        return AirportConnectionsDto(
            airportId = airportId.toString(),
            neighbors = summary.rows.filter { !it.otherIata.isNullOrBlank() }.map {
                AirportConnectionDto(it.otherAirportId.toString(), it.otherIata!!, it.outboundCount, it.inboundCount)
            },
            remainingDistinct = (summary.distinctCount - summary.rows.size).coerceAtLeast(0),
            unknownEndpointFlights = summary.unknownEndpointFlights +
                summary.rows.filter { it.otherIata.isNullOrBlank() }.sumOf { it.outboundCount + it.inboundCount }
        )
    }

    @Transactional(readOnly = true)
    fun flights(userId: UUID, airportId: UUID, otherAirportId: UUID, page: Int, size: Int): AirportConnectionFlightsPageDto {
        require(page >= 0) { "Page index must be zero or positive" }
        require(size in 1..50) { "Page size must be between 1 and 50" }
        return repository.flights(userId, airportId, otherAirportId, page, size)
    }

    companion object { const val NEIGHBOR_LIMIT = 5 }
}
