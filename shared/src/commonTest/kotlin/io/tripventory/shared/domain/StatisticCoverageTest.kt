package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StatisticCoverageTest {
    @Test
    fun `empty and complete inputs are complete`() {
        assertEquals(StatisticCoverageState.COMPLETE, StatisticCoverage.fromInputs(0, 0).state)
        assertEquals(StatisticCoverageState.COMPLETE, StatisticCoverage.fromInputs(3, 0).state)
    }

    @Test
    fun `known and missing inputs are partial with the gap`() {
        val coverage = StatisticCoverage.fromInputs(knownInputs = 2, missingInputs = 3)
        assertEquals(StatisticCoverageState.PARTIAL, coverage.state)
        assertEquals(3, coverage.missingInputs)
    }

    @Test
    fun `only missing inputs are unknown`() {
        assertEquals(StatisticCoverageState.UNKNOWN, StatisticCoverage.fromInputs(0, 1).state)
    }

    @Test
    fun `input counts cannot be negative`() {
        assertFailsWith<IllegalArgumentException> { StatisticCoverage.fromInputs(-1, 0) }
        assertFailsWith<IllegalArgumentException> { StatisticCoverage.fromInputs(0, -1) }
    }
}
