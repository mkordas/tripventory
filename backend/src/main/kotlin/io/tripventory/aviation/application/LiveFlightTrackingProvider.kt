package io.tripventory.aviation.application

import io.tripventory.geography.domain.Airport
import java.time.Instant
import java.time.LocalDate

/** Canonical key shared by all users observing the same physical flight leg. Zero PII. */
data class LiveFlightKey(
    val flightNumber: String,
    val departureDateUtc: LocalDate,
    val originIata: String,
    val destinationIata: String,
    val scheduledDepartureAt: Instant
) {
    fun cacheKey(): String = "$flightNumber|$departureDateUtc|$originIata|$destinationIata|$scheduledDepartureAt"
}

/** One sampled telemetry point emitted by a tracking provider. */
data class TrackPointSnapshot(
    val recordedAt: Instant,
    val latitude: Double,
    val longitude: Double,
    val altitudeMeters: Int? = null,
    val groundSpeedKmh: Int? = null,
    val headingDegrees: Double? = null,
    val verticalSpeedMps: Double? = null
)

/** Provider-independent observation for a single flight leg. */
data class LiveFlightObservation(
    val providerCode: String,
    val operationalStatus: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val altitudeMeters: Int? = null,
    val groundSpeedKmh: Int? = null,
    val headingDegrees: Double? = null,
    val verticalSpeedMps: Double? = null,
    val observedAt: Instant? = null,
    val revisedDepartureAt: Instant? = null,
    val revisedArrivalAt: Instant? = null,
    val runwayDepartureAt: Instant? = null,
    val runwayArrivalAt: Instant? = null,
    val actualDestinationIata: String? = null,
    val aircraftRegistration: String? = null,
    val historicalTrack: List<TrackPointSnapshot> = emptyList()
)

/** Context passed to tracking providers when querying a flight leg. */
data class LiveFlightLookupContext(
    val key: LiveFlightKey,
    val origin: Airport?,
    val destination: Airport?,
    val scheduledDepartureAt: Instant,
    val scheduledArrivalAt: Instant,
    val flightStatus: String,
    val departureLocalDate: LocalDate,
    val historical: Boolean = false,
    val actualDepartureAt: Instant? = null,
    val actualArrivalAt: Instant? = null,
    val boundAircraft: String? = null
)

/** Port for real-time and historical flight telemetry providers. */
interface LiveFlightTrackingProvider {
    val providerCode: String
    val enabled: Boolean
    val automaticRefresh: Boolean get() = true
    fun resolveAircraft(key: LiveFlightKey): String? = null
    fun fetch(context: LiveFlightLookupContext): LiveFlightObservation?
}

/** Default fallback when neither AeroDataBox nor local demo tracking is configured. */
class NoOpLiveFlightTrackingProvider : LiveFlightTrackingProvider {
    override val providerCode: String = "NONE"
    override val enabled: Boolean = false
    override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? = null
}
