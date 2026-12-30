package io.tripventory.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidLocationSessionGateTest {
    @Test
    fun delayedOldCallbackCannotEnterRestartedRecording() {
        val gate = AndroidLocationSessionGate()
        val first = gate.begin()
        assertTrue(gate.accepts(first, first))
        assertTrue(gate.end(first))
        assertFalse(gate.accepts(first, first))
        val second = gate.begin()
        assertFalse(gate.accepts(second, first))
        assertFalse(gate.accepts(first, first))
        assertTrue(gate.accepts(second, second))
    }

    @Test
    fun obsoleteActivityDisposalDoesNotRetireNewRecording() {
        val gate = AndroidLocationSessionGate()
        val first = gate.begin()
        val second = gate.begin()
        assertFalse(gate.end(first))
        assertTrue(gate.isCurrent(second))
        assertTrue(gate.end(String(second.toCharArray())))
        assertFalse(gate.hasCurrent())
    }
}
