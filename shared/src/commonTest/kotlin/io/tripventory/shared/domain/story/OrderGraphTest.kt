package io.tripventory.shared.domain.story

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OrderGraphTest {

    @Test
    fun `repeated place occurrences stay distinct and valid in order graph`() {
        val result = OrderGraph.validate(
            nodeIds = listOf("rome-1", "assisi-1", "rome-2"),
            edges = listOf(OrderEdge("rome-1", "assisi-1"), OrderEdge("assisi-1", "rome-2"))
        )
        val valid = assertIs<OrderValidationResult.Valid>(result)
        assertEquals(listOf("rome-1", "assisi-1", "rome-2"), valid.topologicalOrder)
    }

    @Test
    fun `partial order allows unordered visits before a return anchor`() {
        val result = OrderGraph.validate(
            nodeIds = listOf("mariazell", "venice", "assisi", "rome", "coach-return"),
            edges = listOf(
                OrderEdge("mariazell", "coach-return"),
                OrderEdge("venice", "coach-return"),
                OrderEdge("assisi", "coach-return"),
                OrderEdge("rome", "coach-return")
            )
        )
        val valid = assertIs<OrderValidationResult.Valid>(result)
        assertEquals("coach-return", valid.topologicalOrder.last())
    }

    @Test
    fun `contradictory ordering cycle is rejected gracefully`() {
        val result = OrderGraph.validate(
            nodeIds = listOf("a", "b", "c"),
            edges = listOf(OrderEdge("a", "b"), OrderEdge("b", "c"), OrderEdge("c", "a"))
        )
        val cycle = assertIs<OrderValidationResult.CycleDetected>(result)
        assertEquals(setOf("a", "b", "c"), cycle.cycleNodeIds.toSet())
    }

    @Test
    fun `unordered trips never draw route lines or step numbers without GPS track`() {
        assertFalse(OrderGraph.shouldDrawRouteLines(OrderMode.UNORDERED, hasGpsTrack = false))
        assertFalse(OrderGraph.shouldDrawRouteLines(OrderMode.PARTIAL, hasGpsTrack = false))
        assertTrue(OrderGraph.shouldDrawRouteLines(OrderMode.ORDERED, hasGpsTrack = false))
        assertTrue(OrderGraph.shouldDrawRouteLines(OrderMode.UNORDERED, hasGpsTrack = true))

        assertFalse(OrderGraph.shouldShowStepNumbers(OrderMode.UNORDERED))
        assertFalse(OrderGraph.shouldShowStepNumbers(OrderMode.PARTIAL))
        assertTrue(OrderGraph.shouldShowStepNumbers(OrderMode.ORDERED))
    }
}
