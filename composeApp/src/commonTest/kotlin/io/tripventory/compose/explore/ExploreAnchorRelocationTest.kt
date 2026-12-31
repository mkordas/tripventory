package io.tripventory.compose.explore

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExploreAnchorRelocationTest {
    @Test
    fun userGestureCancelsActiveRelocationAndCompletesTheAnchor() = runTest {
        val interrupted = MutableStateFlow(false)
        val entered = CompletableDeferred<Unit>()
        var cancelled = false
        var settled = false
        val anchor = launch {
            settleExploreAnchor(interrupted) {
                try {
                    entered.complete(Unit)
                    awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
            settled = true
        }
        entered.await()
        assertFalse(settled)
        interrupted.value = true
        anchor.join()
        assertTrue(cancelled)
        assertTrue(settled)
    }

    @Test
    fun normalRelocationCompletesWithoutWaitingForAUserGesture() = runTest {
        val interrupted = MutableStateFlow(false)
        var reached = false
        settleExploreAnchor(interrupted) { reached = true }
        assertTrue(reached)
        assertFalse(interrupted.value)
    }
}
