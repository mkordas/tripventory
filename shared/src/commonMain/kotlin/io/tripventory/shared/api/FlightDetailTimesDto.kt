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
    val departure: FlightStationDto? = null,
    val arrival: FlightStationDto? = null,
    val aircraftModel: String? = null,
    val registration: String? = null,
    val modeS: String? = null,
    val photo: FlightPhotoDto? = null,
    val filedRoute: String? = null,
    val delaysAvailable: Boolean = false,
    val delays: List<FlightMedianDto> = emptyList(),
    /** Receipt at the adapter, unchanged on cache hits. Not an airline issue time. */
    val receivedAtUtc: String? = null,
    val revisedDepartureUtc: String? = null,
    val revisedArrivalUtc: String? = null,
    /** Set only after validating the private segment again, outside the shared provider cache. */
    val segmentVersion: Long? = null,
    val rotations: List<PulseRotationDto> = emptyList(),
    val forecast: PulseForecastDto? = null,
    val operationalStatus: String? = null,
    val observedAtUtc: String? = null,
    val radar: AircraftRadarDto? = null,
    val assignmentRevision: Long = 0,
    val assignedAt: Long? = null,
    val assignmentChanged: Boolean = false,
    val providerDepartureUtc: String? = null,
    val confirmedOperator: String? = null,
    val radarMatch: String? = null,
    val radarPending: Boolean = false,
    /** Exact schedule identity and confirmed runway arrival, never an ETA. */
    val scheduledDepartureUtc: String? = null,
    val confirmedRunwayArrivalUtc: String? = null,
)

@Serializable
data class FlightStationDto(
    val iata: String,
    val terminal: String? = null,
    val gate: String? = null,
    val checkIn: String? = null,
    val belt: String? = null,
)

@Serializable
data class FlightPhotoDto(val page: String, val author: String, val license: String)

@Serializable
data class FlightMedianDto(
    val airport: String,
    val departure: Boolean,
    val minutes: Int,
    val sample: Int,
    val fromUtc: String,
    val toUtc: String,
)
