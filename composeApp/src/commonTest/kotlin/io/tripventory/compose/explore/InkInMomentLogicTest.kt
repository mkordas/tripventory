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

    @Test
    fun `a large batch remains complete and clears on Continue`() {
        val controller = InkInMomentController()
        val first = InkInEvent("p0", "Place 0", null, null, "v0", "a0", "undated")
        repeat(40) { index ->
            controller.enqueue(first.copy(placeId = "p$index", placeName = "Place $index", visitId = "v$index"))
        }
        assertFalse(controller.summaryMode)
        assertFalse(controller.animationDone)
        assertEquals(listOf("p0"), controller.events.map { it.placeId })

        controller.onAnimationComplete()

        assertTrue(controller.summaryMode)
        assertTrue(controller.animationDone)
        assertEquals((0 until 40).map { "p$it" }, controller.events.map { it.placeId })
        controller.dismiss()
        assertFalse(controller.visible)
        assertTrue(controller.events.isEmpty())
    }

    @Test
    fun `a late arrival joins the completed moment without replaying on Continue`() {
        val controller = InkInMomentController()
        val first = InkInEvent("a", "Alpha", null, "PARK", "v1", "act1", "2024")
        controller.enqueue(first)
        controller.onAnimationComplete()
        controller.enqueue(first.copy(placeId = "b", visitId = "v2"))
        controller.enqueue(first.copy(placeId = "c", visitId = "v3"))

        assertTrue(controller.summaryMode)
        assertEquals(listOf("a", "b", "c"), controller.events.map { it.placeId })
        controller.dismiss()
        assertFalse(controller.visible)
        assertTrue(controller.events.isEmpty())
    }

    @Test
    fun `a receipt on the same route during Undo survives dismissal of the old visit`() {
        val controller = InkInMomentController()
        val first = InkInEvent("a", "Alpha", null, "PARK", "v1", "act1", "2024")
        controller.enqueue(first)
        controller.onAnimationComplete()
        controller.markUndoBusy(true)
        controller.enqueue(first.copy(placeId = "b", visitId = "v2"))
        assertEquals(listOf("a"), controller.events.map { it.placeId })

        controller.dismiss()
        controller.markUndoBusy(false)
        assertTrue(controller.visible)
        assertFalse(controller.summaryMode)
        assertFalse(controller.animationDone)
        assertEquals(listOf("b"), controller.events.map { it.placeId })
    }
    @Test
    fun `a recorded visit vetoes celebration even when one projection is stale`() {
        assertFalse(qualifiesForInkInMoment("ATTRACTION", InkState.GHOST, wasVisited = true))
        assertFalse(qualifiesForInkInMoment("ATTRACTION", InkState.WANT, wasVisited = true))
        assertFalse(qualifiesForInkInMoment("ATTRACTION", InkState.INKED, wasVisited = false))
        assertTrue(qualifiesForInkInMoment("ATTRACTION", InkState.GHOST, wasVisited = false))
        assertTrue(qualifiesForInkInMoment("ATTRACTION", priorInk = null, wasVisited = false))
        assertFalse(qualifiesForInkInMoment("ATTRACTION", priorInk = null, wasVisited = null))
    }

    @Test
    fun `automatic receipt has no manual Undo until the suppression workflow is wired`() {
        val controller = InkInMomentController()
        enqueueInkInFromAutomaticReceipt(
            controller, "ATTRACTION", InkState.GHOST, "place", "Place", null, "PARK",
            io.tripventory.shared.api.VisitEpisodeDto(
                id = "visit", activityId = "activity", geoEntityId = "place", placeName = "Place",
                precision = "UNKNOWN", source = "GPS", rowVersion = 1L,
            ),
            "Some time", "Today", { "Jan" }
        )
        controller.onAnimationComplete()
        assertTrue(controller.visible)
        assertFalse(controller.summaryMode)
        assertTrue(controller.events.single().afterUndo == null)
        controller.dismiss()
        assertFalse(controller.visible)
    }

}
