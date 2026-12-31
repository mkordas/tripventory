@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package io.tripventory.compose.flight.journey

import io.ktor.client.engine.js.JsError
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.readPlaceSnapshotTransport
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.offline.SessionCacheStorage
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceRefreshResult
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.js.JsAny
import kotlin.js.js
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

private fun fetchRejection(): JsAny = js("new TypeError('Failed to fetch')")

class JourneyTransportErrorTest {
    @Test
    fun placeSnapshotKeepsVerifiedCopyOnActualBrowserFetchRejection() = runTest {
        val store = PlaceLocalStore(SessionCacheStorage())
        val snapshot = PlaceSnapshotDto("v1", listOf(PlaceSnapshotEntryDto("city-test", "CITY", "Test City")))
        assertEquals(LocalWriteResult.Stored, store.save(snapshot))
        val rejected = Error("Fail to fetch", JsError(fetchRejection()))
        val sync = PlaceCatalogSync({ known ->
            assertEquals("v1", known)
            readPlaceSnapshotTransport { throw rejected }
        }, store)
        assertTrue(sync.refresh() is PlaceRefreshResult.Failed)
        assertEquals(snapshot, store.load())
        val ordinary = Error("Fail to fetch", IllegalStateException())
        assertSame(ordinary, assertFailsWith<Error> { readPlaceSnapshotTransport { throw ordinary } })
        val cancelled = CancellationException("cancelled")
        assertSame(cancelled, assertFailsWith<CancellationException> { readPlaceSnapshotTransport { throw cancelled } })
    }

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
