package io.tripventory.performance

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class PeriodFailureDiagnosticsTest {
    @Test
    fun `passing and paired runs never execute the diagnostic`() {
        var diagnosed = 0
        var asserted = 0
        for ((withinBudget, paired) in listOf(true to false, false to true, true to true)) {
            withPeriodFailureDiagnostics(withinBudget, paired, { diagnosed++ }, { asserted++ })
        }
        assertEquals(0, diagnosed)
        assertEquals(3, asserted)
    }

    @Test
    fun `a failed ordinary run diagnoses once and preserves the exact original failure`() {
        val budgetFailure = AssertionError("strict budget failed")
        val messages = mutableListOf<String>()
        var diagnosed = 0
        val thrown = assertFailsWith<AssertionError> {
            withPeriodFailureDiagnostics(false, false, {
                diagnosed++
                error("unavailable diagnostic")
            }, { throw budgetFailure }, messages::add)
        }
        assertSame(budgetFailure, thrown)
        assertEquals(1, diagnosed)
        assertEquals(listOf("TRIPVENTORY_PERIOD_FAILURE_DIAGNOSTIC unavailable"), messages)
    }

    @Test
    fun `the opt-in probe reports each phase and process context separately`() {
        val messages = mutableListOf<String>()
        reportPeriodFailurePhases(emit = messages::add) { observer ->
            for (phase in listOf("flight-read", "non-flight-sources", "flight-facts", "country-evidence",
                "country-metadata", "city-membership", "attraction-membership", "assembly", "summary")) {
                observer.accept(phase, 0L)
            }
        }
        assertEquals(10, messages.size)
        messages.forEachIndexed { index, message ->
            assertEquals(true, message.contains("sample=${index + 1} "))
            assertEquals(true, message.contains("summary=0.0"))
            assertEquals(true, message.contains("process_gc_count="))
        }
    }
}
