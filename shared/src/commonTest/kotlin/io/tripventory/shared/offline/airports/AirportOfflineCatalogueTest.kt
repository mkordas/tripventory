package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.offline.store.ChunkedLocalStore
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
    fun `old offline airport rows stay useful without making a missing score claim until verified migration`() = runTest {
        val storage = MapStorage()
        val known = snapshot("v1", airport("KRK"), airport("FRA")).copy(publishedScoresAvailable = true)
        val current = AirportSnapshotCodec.encode(known)
        val legacy = "TVAP4\tv1\t2\n" + current.lineSequence().drop(1).filter { it.isNotEmpty() }
            .joinToString("\n", postfix = "\n") { it.substringBeforeLast('\t') }
        ChunkedLocalStore(storage, "tripventory.airports.v1").write(legacy, "v1|2")
        val score = PublishedSightScore(
            SightScore(900, 800, 700, 600, 500, rationale = "Synthetic", source = "TEST", status = SightScoreStatus.REVIEWED),
            rank = 1, ordinal = 1, rankedCount = 1, reviewedOn = "2026-12-01"
        )
        val qualified = known.copy(airports = known.airports.map { if (it.iataCode == "FRA") it.copy(score = score) else it })
        var online = false
        val asked = mutableListOf<String?>()
        val source = AirportSnapshotSource { version ->
            asked += version
            if (!online) error("offline")
            if (version == null) AirportSnapshotFetch.Updated(qualified) else AirportSnapshotFetch.NotModified
        }
        val c = catalogue(storage, source, dispatcher = StandardTestDispatcher(testScheduler))
        val old = c.catalogueCopy()
        assertEquals(listOf("FRA", "KRK"), old.airports.map { it.iataCode }.sorted())
        assertEquals(false, old.publishedScoresAvailable)
        assertEquals(null, old.airports.first { it.iataCode == "KRK" }.score)
        assertTrue(c.refresh() is AirportRefreshResult.Failed)
        assertEquals(old, c.catalogueCopy())
        assertEquals(0L, c.revision.value)
        online = true
        assertEquals(AirportRefreshResult.Updated("v1", 2), c.refresh())
        val migrated = c.catalogueCopy()
        assertEquals(true, migrated.publishedScoresAvailable)
        assertEquals(null, migrated.airports.first { it.iataCode == "KRK" }.score)
        assertEquals(score, migrated.airports.first { it.iataCode == "FRA" }.score)
        assertEquals(1L, c.revision.value)
        assertEquals(listOf<String?>(null, null), asked)
        val restarted = catalogue(storage, { error("Offline start must not request the network") },
            dispatcher = StandardTestDispatcher(testScheduler))
        assertEquals(migrated, restarted.catalogueCopy())
        assertEquals(AirportRefreshResult.Unchanged("v1", true), c.refresh())
        assertEquals(1L, c.revision.value)
    }

    @Test
    fun `same version external migration cannot attach old provenance to new rows or vice versa`() = runTest {
        val storage = MapStorage()
        val local = AirportLocalStore(storage)
        val unknown = snapshot("v1", airport("KRK"))
        local.save(unknown)
        val c = catalogue(storage, { AirportSnapshotFetch.NotModified }, dispatcher = StandardTestDispatcher(testScheduler))
        assertEquals(false, c.catalogueCopy().publishedScoresAvailable)
        local.save(unknown.copy(publishedScoresAvailable = true))
        assertEquals(AirportRefreshResult.Unchanged("v1", true), c.refresh())
        assertEquals(true, c.catalogueCopy().publishedScoresAvailable)
        assertEquals(1L, c.revision.value)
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
