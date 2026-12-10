package io.tripventory.achievements.application

import java.util.UUID

/** One completed flight reduced to what Achievements need: the airports it touched and the aircraft type, if known. */
data class CompletedFlightFact(
    val originAirportId: UUID,
    /** The actual destination when the flight diverted, otherwise the scheduled one. */
    val destinationAirportId: UUID,
    val aircraftTypeCode: String?,
)

/** Port for the user's completed flights (`O(U)`: only that user's rows, by index). Planned/cancelled/unconfirmed flights never count. */
fun interface FlightAchievementFacts {
    fun completedFlights(userId: UUID): List<CompletedFlightFact>
}
