package io.tripventory.aviation.application

import io.tripventory.shared.api.FlightTrackPointDto
import java.time.Instant
import java.util.UUID

/** Application port for user-owned archived flight tracks and opt-in Wingbits bindings. */
interface PersonalFlightArchivePort {
    val permitted: Boolean

    data class Request(val id: UUID, val owner: UUID, val leg: String)

    fun schedule(id: UUID, owner: UUID, leg: String, due: Instant)
    fun scheduled(id: UUID, owner: UUID, leg: String): Boolean
    fun claimDue(): Request?
    fun boundAircraft(id: UUID, owner: UUID, leg: String): String?
    fun bind(id: UUID, owner: UUID, leg: String, hex: String)
    fun read(id: UUID, owner: UUID, leg: String): List<FlightTrackPointDto>?
    fun reserve(id: UUID, leg: String): Boolean
    fun save(id: UUID, owner: UUID, leg: String, points: List<FlightTrackPointDto>)
}
