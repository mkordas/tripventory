package io.tripventory.compose.explore

import io.tripventory.shared.domain.CheckInDates
import io.tripventory.shared.explore.InkState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InkInMomentLogicTest {
    @Test
    fun `first ink qualifies only for attractions without prior been state`() {
        assertTrue(qualifiesForInkInMoment("ATTRACTION", InkState.GHOST))
        assertTrue(qualifiesForInkInMoment("ATTRACTION", InkState.WANT))
        assertFalse(qualifiesForInkInMoment("ATTRACTION", InkState.INKED))
        assertFalse(qualifiesForInkInMoment("ATTRACTION", InkState.GO_AGAIN))
        assertFalse(qualifiesForInkInMoment("CITY", InkState.GHOST))
        assertFalse(qualifiesForInkInMoment("ATTRACTION", wasVisited = true))
        assertTrue(qualifiesForInkInMoment("ATTRACTION", wasVisited = false))
    }

    @Test
    fun `undated visits use the undated label without inventing a calendar date`() {
        val label = inkInPostmarkDate(
            CheckInDates("UNKNOWN", null, null),
            undatedLabel = "Some time",
            todayLabel = "Today",
            monthName = { "Jan" },
        )
        assertEquals("Some time", label)
    }

    @Test
    fun `controller batches multiple places into a summary`() {
        val controller = InkInMomentController()
        val event = InkInEvent("a", "Alpha", null, "PARK", "v1", "act1", "2024")
        controller.enqueue(event)
        assertTrue(controller.visible)
        assertFalse(controller.summaryMode)
        controller.enqueue(event.copy(placeId = "b", placeName = "Beta", visitId = "v2"))
        controller.onAnimationComplete()
        assertTrue(controller.summaryMode)
        assertEquals(2, controller.events.size)
    }
}