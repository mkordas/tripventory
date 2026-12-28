package io.tripventory.performance

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OverviewFailureDiagnosticsTest {
    @Test
    fun `paired allowance requires the hosted comparison workflow`() {
        val workflow = "Continuous performance comparison"
        assertEquals(60.0, analyticsP95Limit("true", workflow, true))
        assertEquals(60.0, overviewP95Limit("true", workflow, true))
        assertEquals(50.0, analyticsP95Limit("true", workflow, false))
        assertEquals(50.0, analyticsP95Limit(null, workflow, true))
        assertEquals(50.0, analyticsP95Limit("true", null, true))
        assertEquals(50.0, analyticsP95Limit(null, null, true))
        assertEquals(50.0, overviewP95Limit(null, null, true))
    }

    @Test
    fun `ordinary CI allowance is limited to Overview`() {
        assertEquals(50.0, analyticsP95Limit("true", "Tripventory CI", false))
        assertEquals(60.0, overviewP95Limit("true", "Tripventory CI", false))
        assertEquals(50.0, overviewP95Limit("true", "Tripventory CI", true))
        assertEquals(50.0, overviewP95Limit("true", "Continuous performance comparison", false))
        assertEquals(50.0, overviewP95Limit(null, "Tripventory CI", false))
        assertEquals(50.0, overviewP95Limit("true", null, false))
        assertEquals(50.0, overviewP95Limit(null, null, false))
    }

    @Test
    fun `only an ordinary miss runs diagnostics and every path retains original assertion`() {
        val cases = listOf(true to false, true to true, false to true, false to false)
        for ((withinBudget, paired) in cases) {
            var diagnosticCalls = 0
            var assertions = 0
            withOverviewFailureDiagnostics(withinBudget, paired,
                diagnose = { diagnosticCalls++ }, assertBudget = { assertions++ })
            assertEquals(if (!withinBudget && !paired) 1 else 0, diagnosticCalls)
            assertEquals(1, assertions)
        }
    }

    @Test
    fun `diagnostic and logging exceptions cannot replace original budget failure`() {
        val original = AssertionError("strict original p95 failure")
        val messages = mutableListOf<String>()
        val failure = assertThrows(AssertionError::class.java) {
            withOverviewFailureDiagnostics(false, false,
                diagnose = { error("synthetic secret diagnostic exception") },
                assertBudget = { throw original }, emit = { messages.add(it) })
        }
        assertSame(original, failure)
        assertEquals(listOf("TRIPVENTORY_OVERVIEW_FAILURE_DIAGNOSTIC unavailable"), messages)
        val loggingFailure = assertThrows(AssertionError::class.java) {
            withOverviewFailureDiagnostics(false, false,
                diagnose = { error("synthetic probe exception") }, assertBudget = { throw original },
                emit = { error("synthetic logging exception") })
        }
        assertSame(original, loggingFailure)
    }

    @Test
    fun `separate samples are interleaved bounded and include unattributed time`() {
        val calls = mutableListOf<OverviewDiagnosticShape>()
        val output = mutableListOf<String>()
        var now = 0L
        reportOverviewFailurePhases(nanoTime = { now }, emit = { output.add(it) }) { shape, observer ->
            calls.add(shape)
            val sample = ((calls.size - 1) / 3 + 1).toLong() * 1_000_000
            observer("flight-read", sample)
            observer("non-flight-sources", 2_000_000L)
            observer("flight-summary", 3_000_000L)
            observer("country-catalog", 4_000_000L)
            now += sample + 11_000_000L
        }
        assertEquals(List(10) { OverviewDiagnosticShape.entries.toList() }.flatten(), calls)
        assertEquals(18, output.size)
        for (label in listOf("all", "year", "era")) {
            val prefix = "TRIPVENTORY_OVERVIEW_FAILURE_DIAGNOSTIC shape=$label"
            assertTrue("$prefix phase=flight-read n=10 p50_ms=5.0 p95_ms=10.0" in output)
            assertTrue("$prefix phase=non-flight-sources n=10 p50_ms=2.0 p95_ms=2.0" in output)
            assertTrue("$prefix phase=flight-summary n=10 p50_ms=3.0 p95_ms=3.0" in output)
            assertTrue("$prefix phase=country-catalog n=10 p50_ms=4.0 p95_ms=4.0" in output)
            assertTrue("$prefix phase=total n=10 p50_ms=16.0 p95_ms=21.0" in output)
            assertTrue("$prefix phase=unattributed n=10 p50_ms=2.0 p95_ms=2.0" in output)
        }
        assertFalse(output.any { "TRIPVENTORY_BENCHMARK" in it || "TRIPVENTORY_DISTRIBUTION" in it })
    }

    @Test
    fun `incomplete or unexpected phase observations never print misleading partial statistics`() {
        val output = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            reportOverviewFailurePhases(nanoTime = { 0L }, emit = { output.add(it) }) { _, observer ->
                observer("flight-read", 0L)
            }
        }
        assertTrue(output.isEmpty())
        assertThrows(IllegalStateException::class.java) {
            reportOverviewFailurePhases(nanoTime = { 0L }, emit = { output.add(it) }) { _, observer ->
                observer("synthetic unknown phase", 0L)
            }
        }
        assertTrue(output.isEmpty())
    }
}
