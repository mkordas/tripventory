package io.tripventory.shared.api

import kotlinx.serialization.Serializable

@Serializable
data class PulseDeadlineDto(
    val kind: String, val date: String, val time: String, val zone: String,
    val minimum: Int, val maximum: Int,
)

@Serializable
data class PulsePreferencesDto(
    val enabled: Boolean = false,
    val alerts: Boolean = false,
    val earlyPredictions: Boolean = false,
    val collection: Boolean = false,
    val disclose: Boolean = false,
    val reminderHours: List<Int> = emptyList(),
    val quietStart: Int? = null,
    val quietEnd: Int? = null,
    val ticket: String = "UNKNOWN",
    val baggage: String = "UNKNOWN",
    val onwardId: String? = null,
    val deadlines: List<PulseDeadlineDto> = emptyList(),
)

@Serializable
data class PulseChangeDto(
    val id: Long, val at: String, val field: String, val before: String? = null, val after: String? = null,
)

@Serializable
data class PulseStateDto(
    val flightId: String, val segmentVersion: Long, val revision: Long = 0,
    val preferences: PulsePreferencesDto = PulsePreferencesDto(),
    val monitoringAvailable: Boolean = false,
    val deliveryAvailable: Boolean = false,
    val reading: FlightDetailTimesDto? = null,
    val history: List<PulseChangeDto> = emptyList(),
    val more: Boolean = false,
    val suspended: Boolean = false,
)

@Serializable
data class PulseSaveDto(val segmentVersion: Long, val revision: Long, val preferences: PulsePreferencesDto)

@Serializable
data class PulseBatchDto(val flights: List<PulseStateDto> = emptyList())

@Serializable
data class PulseDeviceDto(val id: String, val platform: String, val token: String, val locale: String, val flightId: String? = null) {
    override fun toString(): String = "PulseDeviceDto(redacted)"
}

@Serializable
data class PulseRotationDto(
    val number: String, val from: String, val to: String, val registration: String,
    val scheduledStand: Long, val earliestStand: Long, val expectedStand: Long, val latestStand: Long,
)

@Serializable
data class PulseForecastDto(
    val issued: Long, val version: Int, val departure: Long, val arrival: Long?,
    val earliest: Long, val latest: Long, val turn: Int, val buffer: Long,
)

/** Public observations, oldest first. A runway event is never a stand time. */
@Serializable
data class RadarPositionDto(
    val latitude: Double, val longitude: Double, val reportedAt: Long, val heading: Double? = null,
)

@Serializable
data class RadarLegDto(
    val number: String, val from: String, val to: String, val departure: Long?,
    val scheduledArrival: Long? = null, val stand: Long? = null, val runway: Long? = null,
    val status: String? = null, val updated: Long? = null,
    val position: RadarPositionDto? = null, val takeoff: Long? = null, val fetchedAt: Long? = null,
)

@Serializable
data class AircraftRadarDto(
    val source: String, val observed: Long, val legs: List<RadarLegDto> = emptyList(),
    val inbound: Boolean = false, val reason: String? = null,
    val turnLow: Int? = null, val turnTypical: Int? = null, val turnHigh: Int? = null,
    // Indices into the original oldest-first list. Version zero readers use the legacy order.
    val decisionVersion: Int = 0, val predecessor: Int? = null, val active: Int? = null,
    val historyUntil: Long? = null,
)
