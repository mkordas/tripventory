package io.tripventory.shared.domain.motion

/** Pure eligibility for contextual share-video actions. Planned, unconfirmed and undone items stay hidden. */
object MotionShareEligibility {
    fun collectedEntity(visited: Boolean): Boolean = visited

    fun setProgress(collected: Int, setId: String, collectionId: String?): Boolean =
        collected > 0 && (setId == "countries" || !collectionId.isNullOrBlank())

    fun trophy(unlocked: Boolean): Boolean = unlocked

    fun confirmedExperience(confirmed: Boolean, archived: Boolean): Boolean = confirmed && !archived

    fun completedFlight(status: String): Boolean = status == "COMPLETED" || status == "DIVERTED"

    fun completedTrip(status: String): Boolean = status == "COMPLETED"

    fun importReveal(hasHighlights: Boolean, batchId: String?): Boolean =
        hasHighlights && !batchId.isNullOrBlank()

    fun overviewPeriod(eraThrough: Int?): Boolean = eraThrough == null

    fun personalRecords(hasLongestFlight: Boolean): Boolean = hasLongestFlight
}
