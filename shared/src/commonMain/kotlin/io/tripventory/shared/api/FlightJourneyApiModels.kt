package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** One recorded or estimated point along a flight trajectory. */
@Serializable
data class FlightTrackPointDto(
    val recordedAtUtc: String,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Int? = null,
    val groundSpeedKmh: Int? = null,
    val headingDegrees: Double? = null,
    val verticalSpeedMps: Double? = null
)

/** Latest known aircraft position and optional observed telemetry. */
@Serializable
data class FlightJourneyPositionDto(
    val latitude: Double,
    val longitude: Double,
    val headingDegrees: Double? = null,
    val altitudeMeters: Int? = null,
    val groundSpeedKmh: Int? = null,
    val verticalSpeedMps: Double? = null,
    val observedAtUtc: String? = null,
    val freshnessSeconds: Long? = null
)

/** Distance, completion ratio, and arrival estimate along a flight journey. */
@Serializable
data class FlightJourneyProgressDto(
    val distanceTraveledKm: Double? = null,
    val distanceRemainingKm: Double? = null,
    val totalDistanceKm: Double? = null,
    val progressFraction: Double? = null,
    val distanceBasis: String,
    val estimatedArrivalUtc: String? = null,
    val arrivalDelayMinutes: Int? = null
)

/** Minimal airport coordinates and metadata needed by the journey map. */
@Serializable
data class FlightJourneyAirportDto(
    val iataCode: String,
    val name: String,
    val cityName: String? = null,
    val latitude: Double,
    val longitude: Double,
    val timeZoneId: String? = null
)

/** Full Live Flight Journey payload for a single flight segment. */
@Serializable
data class FlightJourneyDto(
    val flightId: String,
    val flightNumber: String? = null,
    val status: String,
    val positionSource: String,
    val phase: String,
    val providerCode: String? = null,
    val origin: FlightJourneyAirportDto? = null,
    val destination: FlightJourneyAirportDto? = null,
    val actualDestination: FlightJourneyAirportDto? = null,
    val currentPosition: FlightJourneyPositionDto? = null,
    val flownTrack: List<FlightTrackPointDto> = emptyList(),
    val scheduledDepartureUtc: String? = null,
    val scheduledArrivalUtc: String? = null,
    val actualDepartureUtc: String? = null,
    val actualArrivalUtc: String? = null,
    val revisedDepartureUtc: String? = null,
    val revisedArrivalUtc: String? = null,
    val progress: FlightJourneyProgressDto,
    val holdingPatternDetected: Boolean = false,
    val replayAvailable: Boolean = false,
    val isSynthetic: Boolean = false,
    val pollAfterSeconds: Int? = null,
    val aircraftTypeCode: String? = null,
    val aircraftRegistration: String? = null,
    val evaluatedAtUtc: String,
    val archiveState: String = "NONE"
)
