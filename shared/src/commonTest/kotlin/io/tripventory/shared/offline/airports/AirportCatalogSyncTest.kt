package io.tripventory.shared.offline.airports

import io.tripventory.shared.offline.store.ChunkedLocalStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirportCatalogSyncTest {
    private class Source(var next: suspend (String?) -> AirportSnapshotFetch) : AirportSnapshotSource {
        val asked = mutableListOf<String?>()
        override suspend fun fetch(knownVersion: String?): AirportSnapshotFetch {
            asked += knownVersion
            return next(knownVersion)
        }
    }

    private val v1 = bigSnapshot("v1", 30)
    private val v2 = bigSnapshot("v2", 31)

    @Test
    fun `first refresh downloads and stores the snapshot without a known version`() = runTest {
        val store = AirportLocalStore(MapStorage())
        val source = Source { AirportSnapshotFetch.Updated(v1) }

        val result = AirportCatalogSync(source, store).refresh()

        assertEquals(AirportRefreshResult.Updated("v1", 30), result)
        assertEquals(listOf<String?>(null), source.asked)
        assertEquals(v1, store.load())
    }

    @Test
    fun `later refresh sends the stored version and a 304 keeps the copy`() = runTest {
        val store = AirportLocalStore(MapStorage()).also { it.save(v1) }
        val source = Source { AirportSnapshotFetch.NotModified }

        val result = AirportCatalogSync(source, store).refresh()

        assertEquals(AirportRefreshResult.Unchanged("v1"), result)
        assertEquals(listOf<String?>("v1"), source.asked)
        assertEquals(v1, store.load())
    }

    @Test
    fun `an older-format copy is fetched again and rewritten even at the same server version`() = runTest {
        val storage = MapStorage()
        val legacy = "TVAP4\tv1\t1\nid\tKRK\t\\N\tKrakow\t\\N\t\\N\t50.0\t19.0\t\\N\tACTIVE\t\\N\t\\N\t\\N\t0\t\t\\N\t241\n"
        ChunkedLocalStore(storage, "tripventory.airports.v1").write(legacy, "v1|1")
        val store = AirportLocalStore(storage)
        val source = Source { AirportSnapshotFetch.Updated(v1) }

        val result = AirportCatalogSync(source, store).refresh()

        assertEquals(listOf<String?>(null), source.asked)
        assertEquals(AirportRefreshResult.Updated("v1", 30), result)
        assertEquals(v1, store.load())
        assertTrue(store.hasCurrentFormat())
    }

    @Test
    fun `a newer snapshot replaces the stored one`() = runTest {
        val store = AirportLocalStore(MapStorage()).also { it.save(v1) }

        val result = AirportCatalogSync(Source { AirportSnapshotFetch.Updated(v2) }, store).refresh()

        assertEquals(AirportRefreshResult.Updated("v2", 31), result)
        assertEquals(v2, store.load())
    }

    @Test
    fun `a failing request keeps the existing copy usable`() = runTest {
        val store = AirportLocalStore(MapStorage()).also { it.save(v1) }

        val result = AirportCatalogSync(Source { throw IllegalStateException("offline") }, store).refresh()

        assertIs<AirportRefreshResult.Failed>(result)
        assertEquals(v1, store.load())
    }

    @Test
    fun `an empty snapshot never replaces a good copy`() = runTest {
        val store = AirportLocalStore(MapStorage()).also { it.save(v1) }

        val result = AirportCatalogSync(Source { AirportSnapshotFetch.Updated(snapshot("v3")) }, store).refresh()

        assertIs<AirportRefreshResult.Failed>(result)
        assertEquals(v1, store.load())
    }

    @Test
    fun `a fresh client accepts an empty snapshot as valid data`() = runTest {
        val store = AirportLocalStore(MapStorage())

        val result = AirportCatalogSync(Source { AirportSnapshotFetch.Updated(snapshot("empty")) }, store).refresh()

        assertEquals(AirportRefreshResult.Updated("empty", 0), result)
        assertEquals("empty", store.load()?.version)
    }

    @Test
    fun `concurrent refreshes are serialized and leave one intact copy`() = runTest {
        val store = AirportLocalStore(MapStorage(), maxChunkChars = 2_000)
        val sync = AirportCatalogSync(Source { AirportSnapshotFetch.Updated(bigSnapshot("v1", 300)) }, store)

        listOf(async { sync.refresh() }, async { sync.refresh() }, async { sync.refresh() }).awaitAll()

        assertEquals(bigSnapshot("v1", 300), store.load())
    }

    @Test
    fun `a server 304 without any local copy is a failure not a success`() = runTest {
        val result = AirportCatalogSync(Source { AirportSnapshotFetch.NotModified }, AirportLocalStore(MapStorage())).refresh()

        assertIs<AirportRefreshResult.Failed>(result)
    }

    @Test
    fun `a damaged local copy is not reported as current so it gets repaired`() = runTest {
        val storage = MapStorage()
        val store = AirportLocalStore(storage, maxChunkChars = 2_000).also { it.save(bigSnapshot("v1", 300)) }
        storage.data[storage.data.keys.first { ".c0" in it }] = "garbage"
        val source = Source { AirportSnapshotFetch.Updated(bigSnapshot("v1", 300)) }

        val result = AirportCatalogSync(source, store).refresh()

        assertEquals(listOf<String?>(null), source.asked, "a damaged copy must be treated as absent")
        assertEquals(AirportRefreshResult.Updated("v1", 300), result)
        assertEquals(300, store.load()?.airports?.size)
    }

    @Test
    fun `a storage failure is reported and the old copy survives`() = runTest {
        val storage = MapStorage()
        val store = AirportLocalStore(storage).also { it.save(v1) }
        storage.capacityChars = storage.usedChars() + 10 // v2 is bigger and cannot fit even alone

        val result = AirportCatalogSync(Source { AirportSnapshotFetch.Updated(v2) }, store).refresh()

        assertIs<AirportRefreshResult.Failed>(result)
        assertEquals(v1, store.load())
    }

    @Test
    fun `cancellation is not swallowed`() = runTest {
        val store = AirportLocalStore(MapStorage())
        assertFailsWith<CancellationException> {
            AirportCatalogSync(Source { throw CancellationException("cancelled") }, store).refresh()
        }
        assertNull(store.load())
    }
}
