package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Answer of the GPX preview: nothing in it is stored; every suggestion waits for the user's confirmation. */
@Serializable
data class GpxPreviewDto(
    val pointCount: Int,
    val startedAt: String? = null,
    val endedAt: String? = null,
    val suggestions: List<GpxStopSuggestionDto> = emptyList(),
    val warnings: List<String> = emptyList()
)

/** [kind] is START, END or DWELL. */
@Serializable
data class GpxStopSuggestionDto(
    val kind: String,
    val latitude: Double,
    val longitude: Double,
    val arrivedAt: String? = null,
    val departedAt: String? = null,
    val dwellMinutes: Long? = null,
    val candidateCities: List<GpxCityCandidateDto> = emptyList(),
    val candidateLandmarks: List<GpxLandmarkCandidateDto> = emptyList()
)

@Serializable
data class GpxCityCandidateDto(
    val geoEntityId: String,
    val name: String,
    val distanceKm: Double,
    val latitude: Double,
    val longitude: Double
)

@Serializable
data class GpxLandmarkCandidateDto(
    val geoEntityId: String,
    val name: String,
    val distanceKm: Double,
    val latitude: Double,
    val longitude: Double,
    /** Optional exact candidate source supplied by the producer; unrelated to the landmark geoEntityId. */
    val discoverySourceId: String? = null,
)
