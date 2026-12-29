package io.tripventory.compose

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class VisitOfflineSaveTest {
    @Test
    fun knownOfflineVisitUsesTheQueueWithoutAttemptingAPost() = runTest {
        var requests = 0
        val offline = createVisitUnlessOffline(disconnected = true) { ++requests; "saved" }
        assertEquals(0, requests)
        val error = assertIs<kotlinx.io.IOException>(offline.exceptionOrNull())
        assertTrue(isRetryableForOffline(error), "The existing offline queue branch must accept this result")

        val online = createVisitUnlessOffline(disconnected = false) { ++requests; "saved" }
        assertEquals("saved", online.getOrThrow())
        assertEquals(1, requests)
        val rejected = createVisitUnlessOffline<Unit>(disconnected = false) { throw ApiCallException(403, "denied") }
        assertFalse(isRetryableForOffline(assertIs<ApiCallException>(rejected.exceptionOrNull())))
        assertFailsWith<CancellationException> {
            createVisitUnlessOffline<Unit>(disconnected = false) { throw CancellationException("retired") }
        }
    }
}
