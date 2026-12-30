package io.tripventory.shared.domain.motion

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionShareEligibilityTest {
    @Test
    fun `share stays hidden for planned unconfirmed undone and era scopes`() {
        assertFalse(MotionShareEligibility.collectedEntity(false))
        assertTrue(MotionShareEligibility.collectedEntity(true))
        assertFalse(MotionShareEligibility.trophy(false))
        assertTrue(MotionShareEligibility.trophy(true))
        assertFalse(MotionShareEligibility.confirmedExperience(confirmed = true, archived = true))
        assertFalse(MotionShareEligibility.confirmedExperience(confirmed = false, archived = false))
        assertTrue(MotionShareEligibility.confirmedExperience(confirmed = true, archived = false))
        assertFalse(MotionShareEligibility.completedFlight("PLANNED"))
        assertTrue(MotionShareEligibility.completedFlight("COMPLETED"))
        assertTrue(MotionShareEligibility.completedFlight("DIVERTED"))
        assertFalse(MotionShareEligibility.completedTrip("PLANNED"))
        assertTrue(MotionShareEligibility.completedTrip("COMPLETED"))
        assertFalse(MotionShareEligibility.importReveal(hasHighlights = false, batchId = "batch"))
        assertFalse(MotionShareEligibility.importReveal(hasHighlights = true, batchId = null))
        assertTrue(MotionShareEligibility.importReveal(hasHighlights = true, batchId = "batch-1"))
        assertFalse(MotionShareEligibility.overviewPeriod(eraThrough = 2020))
        assertTrue(MotionShareEligibility.overviewPeriod(eraThrough = null))
        assertFalse(MotionShareEligibility.setProgress(0, "countries", null))
        assertTrue(MotionShareEligibility.setProgress(2, "countries", null))
        assertFalse(MotionShareEligibility.setProgress(2, "airports-mega_hubs", null))
        assertFalse(MotionShareEligibility.setProgress(2, "unesco-heritage", null))
        assertTrue(MotionShareEligibility.setProgress(2, "unesco-heritage", "collection-id"))
        assertFalse(MotionShareEligibility.personalRecords(hasLongestFlight = false))
        assertTrue(MotionShareEligibility.personalRecords(hasLongestFlight = true))
    }
}
