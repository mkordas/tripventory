package io.tripventory.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PendingGpsPermissionTest {
    @Test
    fun grantOrRefusalResumesExactlyTheExplicitPendingStart() {
        val pending = PendingGpsPermission()
        val results = mutableListOf<Boolean>()
        val first = requireNotNull(pending.begin { results += it })
        assertNull(pending.begin { error("duplicate must not replace original") })
        pending.complete(first, true)
        pending.complete(first, false)
        assertEquals(listOf(true), results)
        assertFalse(pending.isPending)
        val next = requireNotNull(pending.begin { results += it })
        assertNotEquals(first, next)
        pending.complete(first, true)
        assertTrue(pending.isPending)
        pending.complete(next, false)
        assertEquals(listOf(true, false), results)
    }

    @Test
    fun stopInvalidatesBeforeLateGrantAndReentrantStartCanOwnNextRequest() {
        val pending = PendingGpsPermission()
        val cancelled = requireNotNull(pending.begin { error("late callback after Stop") })
        pending.cancel()
        var next: Int? = null
        var granted = false
        val second = requireNotNull(pending.begin {
            assertFalse(pending.isPending)
            next = pending.begin { granted = it }
        })
        pending.complete(cancelled, true)
        assertTrue(pending.isPending)
        pending.complete(second, true)
        assertTrue(pending.isPending)
        pending.complete(requireNotNull(next), true)
        assertTrue(granted)
    }

    @Test
    fun anotherActivityCannotReceivePriorRequestCode() {
        val old = PendingGpsPermission()
        val replacement = PendingGpsPermission()
        val first = requireNotNull(old.begin { error("old callback not routed to replacement") })
        var granted = false
        val next = requireNotNull(replacement.begin { granted = it })
        replacement.complete(first, true)
        assertTrue(replacement.isPending)
        assertFalse(granted)
        replacement.complete(next, true)
        assertTrue(granted)
    }

    @Test
    fun persistentExemptionRequiresAcceptedServiceFreshSampleAndCurrentExplicitStart() {
        val gate = RecordingPromptGate()
        val first = gate.begin()
        assertFalse(gate.claimFreshSample(first, 20L, 0L))
        gate.recordingStarted(first, 100L)
        assertFalse(gate.claimFreshSample(first, 105L, 6L)) // sampled before actual start
        assertFalse(gate.claimFreshSample(first, 105L, null))
        assertTrue(gate.claimFreshSample(first, 110L, 5L))
        assertFalse(gate.claimFreshSample(first, 120L, 0L))
        val next = gate.begin()
        assertNotEquals(first, next)
        gate.stop(first) // disposal of an obsolete Activity
        assertTrue(gate.isCurrent(next))
        gate.recordingStarted(first, 200L)
        assertFalse(gate.claimFreshSample(next, 201L, 0L))
        gate.recordingStarted(next, 210L)
        assertFalse(gate.claimFreshSample(first, 211L, 0L))
        assertTrue(gate.claimFreshSample(next, 211L, 1L))
        gate.stop(next)
        assertFalse(gate.isCurrent(next))
        assertFalse(gate.claimFreshSample(next, 220L, 0L))
    }
}
