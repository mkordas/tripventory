package io.tripventory.compose

import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.airports.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AirportSessionRefreshTest {
    @Test
    fun urgencyDuringDownloadDoesNotRestartItAndFreshDemandRetriesFailure() = runTest {
        val store = AirportLocalStore(object : OfflineCacheStorage {
            val data = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = data[key]
            override fun putString(key: String, value: String) { data[key] = value }
            override fun remove(key: String) { data.remove(key) }
        })
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var calls = 0
        val catalogue = AirportOfflineCatalogue(store, AirportCatalogSync({
            if (++calls == 1) {
                started.complete(Unit)
                release.await()
                error("offline")
            }
            AirportSnapshotFetch.Updated(AirportSnapshotDto("v1", listOf(
                AirportSnapshotEntryDto("airport", "KRK", name = "Kraków", lifecycleStatus = "ACTIVE")
            )))
        }, store), StandardTestDispatcher(testScheduler))
        val urgent = MutableStateFlow(false)
        val idle = CompletableDeferred<Unit>()
        val job = launch { catalogue.refreshForSession(true, urgent) { if (!it) idle.complete(Unit) } }
        started.await()
        urgent.value = true
        release.complete(Unit)
        idle.await()
        assertEquals(1, calls)
        urgent.value = false
        yield()
        urgent.value = true
        job.join()
        assertTrue(catalogue.isAvailable())
        assertEquals(2, calls)
    }
}
