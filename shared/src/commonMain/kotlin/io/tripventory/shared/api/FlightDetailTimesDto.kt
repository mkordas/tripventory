package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Airport-local ISO dates and times. Revised times may be estimates. */
@Serializable
data class FlightDetailTimesDto(
    val scheduledDeparture: String? = null,
    val scheduledArrival: String? = null,
    val revisedDeparture: String? = null,
    val revisedArrival: String? = null,
    val runwayDeparture: String? = null,
    val runwayArrival: String? = null,
)
