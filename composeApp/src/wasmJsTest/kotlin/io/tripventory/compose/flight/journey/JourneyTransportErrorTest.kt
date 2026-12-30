@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose.flight.journey

import io.ktor.client.engine.js.JsError
import io.tripventory.compose.ApiCallException
import kotlinx.coroutines.CancellationException
import kotlin.js.JsAny
import kotlin.js.js
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun fetchRejection(): JsAny = js("new TypeError('Failed to fetch')")

class JourneyTransportErrorTest {
    @Test
    fun onlyThePinnedBrowserFetchRejectionRetainsTheAuthorizedCopy() {
        val cause = JsError(fetchRejection())
        assertTrue(isRejectedJourneyTransport(Error("Fail to fetch", cause)))
        assertFalse(isRejectedJourneyTransport(cause))
        assertFalse(isRejectedJourneyTransport(Error("Fail to fetch", IllegalStateException())))
        assertFalse(isRejectedJourneyTransport(Error("Unrelated JavaScript failure", cause)))
        assertFalse(isRejectedJourneyTransport(CancellationException("Fail to fetch")))
        for (status in listOf(401, 403, 404)) {
            assertFalse(isRejectedJourneyTransport(ApiCallException(status, "Denied")))
        }
    }
}
