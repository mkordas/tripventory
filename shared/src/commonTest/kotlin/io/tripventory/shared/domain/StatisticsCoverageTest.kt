package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StatisticsCoverageTest {
    @Test
    fun `empty and complete inputs are complete`() {
        assertEquals(StatisticsCoverageState.COMPLETE, StatisticsCoverage.fromInputs(0, 0).state)
        assertEquals(StatisticsCoverageState.COMPLETE, StatisticsCoverage.fromInputs(3, 0).state)
    }

    @Test
    fun `known and missing inputs are partial with the gap`() {
        val coverage = StatisticsCoverage.fromInputs(knownInputs = 2, missingInputs = 3)
        assertEquals(StatisticsCoverageState.PARTIAL, coverage.state)
        assertEquals(3, coverage.missingInputs)
    }

    @Test
    fun `only missing inputs are unknown`() {
        assertEquals(StatisticsCoverageState.UNKNOWN, StatisticsCoverage.fromInputs(0, 1).state)
    }

    @Test
    fun `input counts cannot be negative`() {
        assertFailsWith<IllegalArgumentException> { StatisticsCoverage.fromInputs(-1, 0) }
        assertFailsWith<IllegalArgumentException> { StatisticsCoverage.fromInputs(0, -1) }
    }
}
