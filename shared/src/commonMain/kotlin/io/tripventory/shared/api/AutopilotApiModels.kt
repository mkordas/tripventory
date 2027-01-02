package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Backward-compatible additive DTOs for Tripventory Autopilot APIs (AP01–AP18). */

@Serializable
data class RoadTripSegmentDto(
    val id: String,
    val tripId: String,
    val mode: String,
    val confidence: Double,
    val reason: String,
    val rulesVersion: String,
    val provenance: String,
    val activityLabel: String? = null,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val startZoneId: String,
    val endZoneId: String,
    val startLocalDate: String,
    val endLocalDate: String,
    val startSequenceNo: Long,
    val endSequenceNo: Long,
    val distanceMeters: Double,
    val elevationGainMeters: Double = 0.0,
    val linkedFlightId: String? = null,
    val isPrivate: Boolean = false,
    val isTransit: Boolean = false,
    val manualOverride: Boolean = false,
    val rowVersion: Long = 1L
)

@Serializable
data class UpsertRoadTripSegmentsRequestDto(
    val segments: List<RoadTripSegmentDto>
)

@Serializable
data class UpdateRoadTripMetadataRequestDto(
    val title: String? = null,
    val notes: String? = null,
    val journeyId: String? = null,
    val expectedRowVersion: Long? = null
)

@Serializable
data class SplitRoadTripRequestDto(
    val splitSequenceNo: Long,
    val splitAtEpochMillis: Long,
    val newTripTitle: String? = null,
    val clientMutationId: String,
    val expectedRowVersion: Long? = null
)

@Serializable
data class MergeRoadTripsRequestDto(
    val firstTripId: String,
    val secondTripId: String,
    val mergedTitle: String? = null,
    val clientMutationId: String,
    val expectedRowVersion: Long? = null,
    val secondExpectedRowVersion: Long? = null
)

@Serializable
data class FlightSplitRequestDto(
    val flightSegmentId: String,
    val finishAtEpochMillis: Long,
    val startNextTrip: Boolean = false,
    val nextTripStartEpochMillis: Long? = null,
    val nextTripTitle: String? = null,
    val clientMutationId: String
)

@Serializable
data class FlightSplitResponseDto(
    val finishedTripId: String,
    val linkedFlightSegmentId: String,
    val nextTripId: String? = null,
    val journeyId: String? = null,
    val operationId: String
)

@Serializable
data class AutoVisitStatusDto(
    val activeEpochId: String? = null,
    val epochRevision: Long = 0L,
    val foregroundEnabled: Boolean = false,
    val backgroundStartedAt: String? = null,
    val backgroundEndsAt: String? = null,
    val revoked: Boolean = false,
    val suppressedCount: Int = 0
)

@Serializable
data class AutoVisitSuppressionDto(
    val geoEntityId: String,
    val reason: String,
    val suppressedAt: String
)

@Serializable
data class AutopilotPreferencesDto(
    val enabled: Boolean = false,
    val profile: String = "SMART",
    val flightSplitPolicy: String = "ASK_WHEN_AMBIGUOUS",
    val autoFinishOnFlight: Boolean = false,
    val autoStartAfterFlight: Boolean = false,
    val onDeviceOnly: Boolean = true,
    val cloudTrackSync: Boolean = false,
    val smartAlerts: Boolean = false,
    val drivingMute: Boolean = true,
    val anonymousQualityCounters: Boolean = false
)

@Serializable
data class AutopilotQualityCounterRequestDto(
    val metricKey: String,
    val countDelta: Long,
    val bucketDay: String
)

@Serializable
data class TravelTogetherShareDto(
    val id: String,
    val tripId: String? = null,
    val segmentId: String? = null,
    val title: String,
    val scope: String, // TRIP | SEGMENT | JOURNEY
    val visibility: String, // ONLY_ME | LINK_ACTIVE
    val visibleFromAt: String? = null,
    val livePositionEnabled: Boolean = false,
    val expiresAt: String,
    val revoked: Boolean = false,
    val participantCount: Int = 0
)

@Serializable
data class CreateTravelTogetherShareRequestDto(
    val tripId: String? = null,
    val segmentId: String? = null,
    val title: String,
    val scope: String = "TRIP",
    val visibleFromAt: String? = null,
    val livePositionEnabled: Boolean = false,
    val expiresInHours: Int = 168
)

@Serializable
data class TravelTogetherInviteResponseDto(
    val inviteId: String,
    val shareId: String,
    val role: String,
    /** Returned ONCE on creation; server stores SHA-256 hash only. */
    val token: String,
    val expiresAt: String
)

@Serializable
data class CreateTravelTogetherInviteRequestDto(
    val role: String = "OBSERVER", // CO_TRAVELER | GUEST | OBSERVER
    val expiresInHours: Int = 72
)

@Serializable
data class PublicTravelTogetherViewDto(
    val shareId: String,
    val title: String,
    val scope: String,
    val visibleFromAt: String? = null,
    val livePositionEnabled: Boolean = false,
    val segmentSummaries: List<PublicTogetherSegmentSummaryDto> = emptyList(),
    val note: String = "Participants never inherit visits, TP, or protected private zones."
)

@Serializable
data class PublicTogetherSegmentSummaryDto(
    val mode: String,
    val startLocalDate: String,
    val endLocalDate: String,
    val distanceKm: Double
)
