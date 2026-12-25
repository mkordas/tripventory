package io.tripventory.shared.explore.autovisit

import kotlinx.serialization.Serializable

/** Coordinate-free evidence awaiting sync; persistence is handled by the encrypted account-scoped store. */
@Serializable
data class VisitReceipt(
    val placeId: String,
    val profileVersion: Int,
    val startedAtEpochMs: Long,
    val completedAtEpochMs: Long,
    val insideFixCount: Int,
    /** Largest reported accuracy radius among the counted inside fixes. */
    val worstAccuracyM: Double,
) {
    val receiptId: String
        get() = "$placeId:$profileVersion:$startedAtEpochMs:$completedAtEpochMs:$insideFixCount"
}
