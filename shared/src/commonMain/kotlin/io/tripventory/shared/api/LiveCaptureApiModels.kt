package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * Request body for `POST /api/v1/live/here-now` (TV-1060).
 *
 * Intentionally carries no coordinates and no origin: the server assigns `LIVE_HERE_NOW` from the endpoint.
 */
@Serializable
data class HereNowRequestDto(
    val placeId: String,
    val observedAt: String,
    val deviceZone: String,
    val clientMutationId: String,
)

/** Outcome of evaluating and optionally storing a live moment during a capture write. */
@Serializable
data class LiveMomentOutcomeDto(
    val momentId: String? = null,
    val kind: String,
    /** `RECORDED` or `SUPPRESSED`. */
    val status: String,
    val suppressionReason: String? = null,
    val visibleAt: String? = null,
    /** Named circles whose current consent covers this moment kind at its occurrence; never inferred from cached client consent. */
    val sharedWithCircles: List<String> = emptyList(),
)

/** Response body for `POST /api/v1/live/here-now` (TV-1060). */
@Serializable
data class HereNowResponseDto(
    val visit: VisitEpisodeDto,
    val visitReused: Boolean,
    val moment: LiveMomentOutcomeDto,
)

/**
 * Request body for `POST /api/v1/flights/{id}/live-state` (TV-1060).
 *
 * Intentionally carries no coordinates and no origin: the server assigns `LIVE_FLIGHT_STATE` from the endpoint.
 * [occurredAt] is optional and supplied only when answering a device landing prompt (TV-1066), in which case
 * the segment becomes `COMPLETED` without writing an actual arrival clock time.
 */
@Serializable
data class FlightLiveStateRequestDto(
    /** `DEPARTED` or `LANDED`. */
    val state: String,
    val observedAt: String,
    val clientMutationId: String,
    val occurredAt: String? = null,
)

/** Response body for `POST /api/v1/flights/{id}/live-state` (TV-1060). */
@Serializable
data class FlightLiveStateResponseDto(
    val flightId: String,
    val state: String,
    val flightStatus: String,
    val rowVersion: Long,
    val completedFlight: Boolean,
    val actualArrivalUtc: String? = null,
    val actualArrivalSource: String? = null,
    /** Null when `DEPARTED` targets a country already in the user's counted set (or outside their counting universe). */
    val moment: LiveMomentOutcomeDto? = null,
)
