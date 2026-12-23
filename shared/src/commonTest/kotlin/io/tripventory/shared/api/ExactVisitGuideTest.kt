package io.tripventory.shared.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExactVisitGuideTest {
    @Test
    fun navigationNeverReusesThePreviousPlan() {
        val upper = EntityDetailDto("upper", "ATTRACTION", "Upper", "ACTIVE")
        val plan = ExperienceGuideDto(upper.id, signatureExperience = "Guided walk")
        assertEquals(plan, upper.visitGuide(plan))
        assertNull(upper.copy(id = "lower").visitGuide(plan))
        assertNull(upper.copy(id = "canyon").visitGuide(plan))
        assertNull(upper.copy(lifecycleStatus = "CLOSED").visitGuide(plan))
        assertNull(upper.visitGuide(plan.copy(stale = true)))
        assertNull(upper.visitGuide(null))
    }
}
