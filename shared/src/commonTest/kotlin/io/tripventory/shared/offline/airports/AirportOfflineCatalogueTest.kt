package io.tripventory.shared.offline.airports

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime

class AirportOfflineCatalogueTest {
    private class CountingStorage(private val inner: MapStorage) : io.tripventory.shared.offline.OfflineCacheStorage {
        var reads = 0
        override fun getStringOrNull(key: String): String? { reads++; return inner.getStringOrNull(key) }
        override fun putString(key: String, value: String) = inner.putString(key, value)
        override fun remove(key: String) = inner.remove(key)
    }

    private fun catalogue(storage: MapStorage, source: AirportSnapshotSource, reads: CountingStorage = CountingStorage(storage), dispatcher: kotlinx.coroutines.CoroutineDispatcher) =
        AirportOfflineCatalogue(AirportLocalStore(reads), AirportCatalogSync(source, AirportLocalStore(reads)), dispatcher)

    @Test
    fun `constructing the catalogue reads nothing and the first search loads once`() = runTest {
        val storage = MapStorage().also { AirportLocalStore(it).save(snapshot("v1", airport("KRK", city = "Kraków"))) }
        val counting = CountingStorage(storage)
        val catalogue = catalogue(storage, { AirportSnapshotFetch.NotModified }, counting, StandardTestDispatcher(testScheduler))

        assertEquals(0, counting.reads, "start-up must not touch the stored airports")
        assertEquals("KRK", catalogue.search("krakow").single().iataCode)
        val afterFirst = counting.reads
        catalogue.search("krk")
        assertEquals(afterFirst, counting.reads, "the index stays in memory")
    }

    @Test
    fun `without a local copy search is simply empty`() = runTest {
        val c = catalogue(MapStorage(), { error("offline") }, dispatcher = StandardTestDispatcher(testScheduler))
        assertTrue(c.search("krk").isEmpty())
    }

    @Test
    fun `availability reflects whether a verified copy exists and updates after a refresh`() = runTest {
        val c = catalogue(MapStorage(), { AirportSnapshotFetch.Updated(snapshot("v1", airport("KRK"))) }, dispatcher = StandardTestDispatcher(testScheduler))
        assertEquals(false, c.isAvailable())

        c.refresh()

        assertEquals(true, c.isAvailable())
    }

    @Test
    fun `a refresh that changes the copy is visible to the next search`() = runTest {
        val c = catalogue(MapStorage(), { AirportSnapshotFetch.Updated(snapshot("v1", airport("KRK"))) }, dispatcher = StandardTestDispatcher(testScheduler))
        assertTrue(c.search("krk").isEmpty())

        assertEquals(AirportRefreshResult.Updated("v1", 1), c.refresh())

        assertEquals("KRK", c.search("krk").single().iataCode)
    }

    @Test
    fun `snapshot revision changes only after successfully replacing the local copy`() = runTest {
        var next: AirportSnapshotFetch = AirportSnapshotFetch.Updated(snapshot("v1", airport("KRK")))
        val c = catalogue(MapStorage(), { next }, dispatcher = StandardTestDispatcher(testScheduler))
        assertEquals(0L, c.revision.value)
        assertTrue(c.all().isEmpty())

        c.refresh()
        assertEquals(1L, c.revision.value)
        assertEquals(listOf("KRK"), c.all().map { it.iataCode })

        next = AirportSnapshotFetch.NotModified
        c.refresh()
        assertEquals(1L, c.revision.value)

        next = AirportSnapshotFetch.Updated(snapshot("v2", airport("FRA")))
        c.refresh()
        assertEquals(2L, c.revision.value)
        assertEquals(listOf("FRA"), c.all().map { it.iataCode })

        next = AirportSnapshotFetch.Updated(snapshot("empty"))
        assertTrue(c.refresh() is AirportRefreshResult.Failed)
        assertEquals(2L, c.revision.value)
        assertEquals(listOf("FRA"), c.all().map { it.iataCode })
    }

    @Test
    fun `unchanged server version invalidates a stale in memory index after persistence`() = runTest {
        val storage = MapStorage()
        val c = catalogue(storage, { AirportSnapshotFetch.NotModified }, dispatcher = StandardTestDispatcher(testScheduler))
        assertTrue(c.all().isEmpty())

        // Simulates persistence completing before an earlier refresh could publish invalidation.
        assertTrue(AirportLocalStore(storage).save(snapshot("v1", airport("KRK"))))
        assertEquals(AirportRefreshResult.Unchanged("v1"), c.refresh())
        assertEquals(1L, c.revision.value)
        assertEquals("KRK", c.search("krk").single().iataCode)
        assertEquals(AirportRefreshResult.Unchanged("v1"), c.refresh())
        assertEquals(1L, c.revision.value)

        assertTrue(AirportLocalStore(storage).save(snapshot("v2", airport("FRA"))))
        assertEquals(AirportRefreshResult.Unchanged("v2"), c.refresh())
        assertEquals(2L, c.revision.value)
        assertEquals(listOf("FRA"), c.all().map { it.iataCode })
    }

    @Test
    fun `loading and searching a nine thousand airport copy is fast`() = runTest {
        val storage = MapStorage().also { AirportLocalStore(it).save(bigSnapshot("all", 9_000)) }
        val c = catalogue(storage, { AirportSnapshotFetch.NotModified }, dispatcher = StandardTestDispatcher(testScheduler))

        val load = measureTime { c.search("city 4") }
        val warm = measureTime { repeat(20) { c.search("airport number 77") } } / 20

        println("AIRPORT-PERF load+index(9000)=$load, warm search=$warm")
        assertTrue(load.inWholeMilliseconds < 3_000, "cold load took $load")
        assertTrue(warm.inWholeMilliseconds < 100, "warm search took $warm")
    }
}
