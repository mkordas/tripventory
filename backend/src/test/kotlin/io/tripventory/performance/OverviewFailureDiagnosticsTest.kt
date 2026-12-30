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
    fun `analytics runtime snapshots surround the original measurement and never alter it`() {
        val order = mutableListOf<String>()
        val output = mutableListOf<String>()
        val counters = listOf(
            mapOf("cpu" to 10L, "gc" to 4L, "reset" to 10L, "missing" to 1L, "jvm_compilation_ms" to 12L),
            mapOf("cpu" to 30L, "gc" to 6L, "reset" to 2L, "new" to 100L, "jvm_compilation_ms" to 17L),
        ).iterator()
        val original = listOf(17.0, 23.0)
        val result = withAnalyticsRuntimeEvidence("lifetime", snapshot = {
            order += "snapshot"
            counters.next()
        }, emit = { output += it }, measure = {
            order += "measure"
            original
        })
        assertSame(original, result)
        assertEquals(listOf("snapshot", "measure", "snapshot"), order)
        assertEquals(listOf("TRIPVENTORY_ANALYTICS_RUNTIME shape=lifetime scope=warmup_and_samples cpu=20 gc=2 jvm_compilation_ms=5"), output)
        assertSame(original, withAnalyticsRuntimeEvidence("items", snapshot = { error("unavailable") },
            emit = { error("logging failed") }, measure = { original }))
        val failure = AssertionError("original measurement failure")
        assertSame(failure, assertThrows(AssertionError::class.java) {
            withAnalyticsRuntimeEvidence("items", snapshot = { error("unavailable") }, measure = { throw failure })
        })
    }

    @Test
    fun `analytics plans run on success and failure without masking the strict budget assertion`() {
        val order = mutableListOf<String>()
        withAnalyticsBudgetEvidence(true, plans = { order += "plans" }, assertBudget = { order += "budget" })
        assertEquals(listOf("budget", "plans"), order)
        order.clear()
        val original = AssertionError("strict lifetime budget")
        assertSame(original, assertThrows(AssertionError::class.java) {
            withAnalyticsBudgetEvidence(false, plans = { order += "plans" }, assertBudget = {
                order += "budget"
                throw original
            })
        })
        assertEquals(listOf("plans", "budget"), order)
        val logging = mutableListOf<String>()
        assertSame(original, assertThrows(AssertionError::class.java) {
            withAnalyticsBudgetEvidence(false, plans = { error("private diagnostic") },
                assertBudget = { throw original }, emit = { logging += it })
        })
        assertEquals(listOf("TRIPVENTORY_ANALYTICS_EXPLAIN unavailable"), logging)
        assertSame(original, assertThrows(AssertionError::class.java) {
            withAnalyticsBudgetEvidence(false, plans = { error("probe failed") },
                assertBudget = { throw original }, emit = { error("logger failed") })
        })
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
            val nestedPhases = listOf("flight-read-options", "flight-read-rows", "flight-read-airports", "flight-read-lineage",
                "flight-read-facts", "flight-read-landings", "flight-read-overview")
            nestedPhases.forEach { observer(it, if (it == "flight-read-lineage") sample / 2 else 0L) }
            observer("non-flight-sources", 2_000_000L)
            observer("flight-summary", 3_000_000L)
            observer("country-catalog", 4_000_000L)
            now += sample + 11_000_000L
        }
        assertEquals(List(10) { OverviewDiagnosticShape.entries.toList() }.flatten(), calls)
        assertEquals(42, output.size)
        for (label in listOf("all", "year", "era")) {
            val prefix = "TRIPVENTORY_OVERVIEW_FAILURE_DIAGNOSTIC shape=$label"
            assertTrue("$prefix phase=flight-read n=10 p50_ms=5.0 p95_ms=10.0" in output)
            assertTrue("$prefix phase=non-flight-sources n=10 p50_ms=2.0 p95_ms=2.0" in output)
            assertTrue("$prefix phase=flight-summary n=10 p50_ms=3.0 p95_ms=3.0" in output)
            assertTrue("$prefix phase=country-catalog n=10 p50_ms=4.0 p95_ms=4.0" in output)
            assertTrue("$prefix phase=total n=10 p50_ms=16.0 p95_ms=21.0" in output)
            assertTrue("$prefix phase=unattributed n=10 p50_ms=2.0 p95_ms=2.0" in output)
            assertTrue("$prefix phase=flight-read-lineage n=10 p50_ms=2.5 p95_ms=5.0" in output)
            assertTrue("$prefix phase=flight-read-unattributed n=10 p50_ms=2.5 p95_ms=5.0" in output)
        }
        assertFalse(output.any { "TRIPVENTORY_BENCHMARK" in it || "TRIPVENTORY_DISTRIBUTION" in it })
    }

    @Test
    fun `nested read timings are not counted twice and cannot exceed their parent`() {
        val phases = mapOf("flight-read" to 10L, "non-flight-sources" to 8L, "flight-summary" to 4L, "country-catalog" to 2L,
            "flight-read-options" to 1L, "flight-read-rows" to 2L, "flight-read-airports" to 1L, "flight-read-lineage" to 1L,
            "flight-read-facts" to 1L, "flight-read-landings" to 1L, "flight-read-overview" to 1L)
        assertEquals(6L to 2L, overviewPhaseAccounting(30L, phases))
        assertThrows(IllegalStateException::class.java) {
            overviewPhaseAccounting(30L, phases + ("flight-read-lineage" to 4L))
        }
        assertThrows(IllegalStateException::class.java) {
            overviewPhaseAccounting(30L, phases - "flight-read-lineage")
        }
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
