package io.tripventory.e2e

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@Tag("smoke")
class BrowserEvidencePlanTest {
    @Test
    fun `standard and visual runs retain lightweight evidence only on failure`() {
        assertEquals(E2eEvidenceMode.STANDARD, E2eEvidenceMode.parse(null))
        for (mode in listOf(E2eEvidenceMode.STANDARD, E2eEvidenceMode.VISUAL)) {
            val plan = BrowserEvidencePlan.forTest(mode, eligible = true)
            assertTrue(plan.trace)
            assertFalse(plan.video)
            assertFalse(plan.fullTrace)
            assertFalse(plan.retain(false))
            assertTrue(plan.retain(true))
        }
    }

    @Test
    fun `debug is explicit and measurement opt out is preserved`() {
        val debug = BrowserEvidencePlan.forTest(E2eEvidenceMode.parse("debug"), eligible = true)
        assertTrue(debug.trace && debug.video && debug.fullTrace && debug.retain(false))
        for (mode in E2eEvidenceMode.entries) {
            val excluded = BrowserEvidencePlan.forTest(mode, eligible = false)
            assertFalse(excluded.trace || excluded.video || excluded.fullTrace || excluded.retain(false))
            assertTrue(excluded.retain(true))
        }
        assertFailsWith<IllegalStateException> { E2eEvidenceMode.parse("typo") }
    }
}
