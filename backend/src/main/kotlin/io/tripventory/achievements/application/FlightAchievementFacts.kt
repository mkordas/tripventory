package io.tripventory.achievements.application

import java.util.UUID

/** One completed or diverted flight reduced to what Achievements need: the airports it touched and the aircraft type, if known. */
data class CompletedFlightFact(
    val originAirportId: UUID,
    /** The actual destination when the flight was diverted, otherwise the scheduled one. */
    val destinationAirportId: UUID,
    val aircraftTypeCode: String?,
    val segmentId: String? = null,
    val operatingCarrierCode: String? = null,
    val marketingCarrierCode: String? = null,
    val departureYear: Int? = null,
    val departureMonth: Int? = null,
    val actualEndpointKnown: Boolean = true,
    /** Same great-circle estimate as Overview; null when either actual endpoint is unknown. */
    val distanceKm: Double? = null,
    /** Canonical endpoint catalogue links, not evidence that the passenger visited a city or country. */
    val originTerritoryId: UUID? = null,
    val destinationTerritoryId: UUID? = null,
    val originTerritoryIso3: String? = null,
    val destinationTerritoryIso3: String? = null,
    val originServedCityId: UUID? = null,
    val destinationServedCityId: UUID? = null,
)

/** Port for the user's completed flights (`O(U)`: only that user's rows, by index). Completed and diverted flights count; planned, cancelled and unconfirmed ones never do. */
fun interface FlightAchievementFacts {
    fun completedFlights(userId: UUID): List<CompletedFlightFact>
}
