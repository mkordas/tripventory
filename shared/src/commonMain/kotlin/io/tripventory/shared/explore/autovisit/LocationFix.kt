package io.tripventory.shared.explore.autovisit

import io.tripventory.shared.explore.GeoPoint

/** One device location sample offered to [AutoVisitDetector]. It is never persisted by the detector. */
data class LocationFix(
    val point: GeoPoint,
    val sampleEpochMs: Long,
    val accuracyM: Double,
    val speedMps: Double? = null,
    val receivedEpochMs: Long = sampleEpochMs,
    val isMock: Boolean = false,
    val candidatePlaceIds: Set<String> = emptySet(),
)
