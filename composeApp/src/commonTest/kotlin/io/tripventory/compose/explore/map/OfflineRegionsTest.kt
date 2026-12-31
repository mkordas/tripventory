package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineRegionsTest {
    private val alps = GeoBounds(south = 46.0, west = 7.0, north = 47.0, east = 8.0)
    private val iberia = GeoBounds(south = 40.0, west = -5.0, north = 41.0, east = -4.0)
    private val view = OfflineRegionTarget.View(alps, "CHE")
    private var clock = Instant.parse("2026-12-31T08:00:00Z")

    /** Counts entries and can refuse writes like a full disk or a browser quota. */
    private class Disk : OfflineCacheStorage {
        val values = mutableMapOf<String, String>()
        var refuse: (String) -> Boolean = { false }
        val lostLater = mutableSetOf<String>()
        override fun getStringOrNull(key: String) = values[key]
        override fun putString(key: String, value: String) {
            if (refuse(key)) error("quota: synthetic")
            values[key] = value
        }
        override fun remove(key: String) { values.remove(key) }
        override suspend fun awaitPersistence() { lostLater.forEach(values::remove); lostLater.clear() }
        val tiles get() = values.keys.filter { it.matches(Regex("tripventory\\.regions\\.\\d+\\.\\d+")) }
    }

    private class Provider(val body: (TileKey) -> TileFetchResult = { TileFetchResult.Ok(png(it)) }) : OfflineTileFetcher {
        val asked = mutableListOf<TileKey>()
        var respond: suspend (TileKey) -> TileFetchResult = { body(it) }
        override suspend fun fetch(key: TileKey): TileFetchResult { asked += key; return respond(key) }
    }

    private fun source(provider: OfflineTileFetcher) = syntheticRegionSource(START, provider)

    private fun TestScope.regions(
        disk: Disk, sources: List<OfflineTileSource>, owner: String = "synthetic-a", total: Long = 1_000_000, region: Long = total / 2,
    ): OfflineRegions {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = OfflineRegionStore(disk, owner, dispatcher, { clock.toEpochMilliseconds() }, total, region)
        return OfflineRegions(store, sources, this, { clock }, dispatcher)
    }

    @Test
    fun prohibitedSourcesAreNeverAskedForATile() = runTest {
        assertTrue(OfflineTileSources.reviewed.none { it.permitted(clock) != null }, "A new permission needs an owner decision")
        val carto = OfflineTileSources.reviewed.single { it.id == "carto-dark" }
        assertTrue(carto.terms is OfflineRegionTerms.Prohibited)
        val disk = Disk()
        val regions = regions(disk, OfflineTileSources.reviewed)
        regions.open()
        assertNull(regions.source())
        assertNull(regions.plan(view, carto))
        regions.start(view); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.NOT_PERMITTED, regions.startFailure)
        assertTrue(regions.regions.isEmpty() && disk.tiles.isEmpty())
    }

    @Test
    fun finishedRegionReadsBackAfterRestartWithoutTheProvider() = runTest {
        val disk = Disk()
        val provider = Provider()
        val first = regions(disk, listOf(source(provider)))
        first.open(); first.start(view); advanceUntilIdle()
        val saved = first.regions.single()
        assertEquals(OfflineRegionState.READY, saved.state)
        assertFalse(first.busy); assertNull(first.download)
        val plan = TilePlan(saved.runs)
        assertEquals(plan.keys().toSet(), provider.asked.toSet())
        assertEquals(plan.size, provider.asked.size)
        assertEquals(disk.tiles.sumOf { disk.values.getValue(it).length.toLong() }, saved.bytes)

        // Airplane mode after a restart: the provider must not be needed.
        val offline = Provider { TileFetchResult.Transient }
        val second = regions(disk, listOf(source(offline)))
        second.open()
        val restored = second.drawable().single()
        assertEquals(source(provider).credits, restored.credits)
        plan.keys().forEach { assertContentEquals(png(it), second.readTile(restored, it)) }
        assertTrue(offline.asked.isEmpty())
    }

    @Test
    fun interruptedDownloadIsNotDrawnAndResumesWithOnlyMissingTiles() = runTest {
        val disk = Disk()
        val provider = Provider()
        var allowed = 6
        provider.respond = { key -> if (allowed-- > 0) TileFetchResult.Ok(png(key)) else TileFetchResult.Transient }
        val regions = regions(disk, listOf(source(provider)))
        regions.open(); regions.start(view); advanceUntilIdle()
        val partial = regions.regions.single()
        assertEquals(OfflineRegionState.PARTIAL, partial.state)
        assertEquals(OfflineRegionFailure.INTERRUPTED, regions.failures[partial.id])
        assertTrue(regions.drawable().isEmpty())
        assertEquals(6, disk.tiles.size)

        // The app was killed: a new process finds the partial region and its real size.
        val next = Provider()
        val restarted = regions(disk, listOf(source(next)))
        restarted.open()
        assertEquals(disk.tiles.sumOf { disk.values.getValue(it).length.toLong() }, restarted.regions.single().bytes)
        restarted.resume(partial.id); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, restarted.regions.single().state)
        assertEquals(TilePlan(partial.runs).size - 6, next.asked.size)
    }

    @Test
    fun corruptTileIsNeverShownAndRepairFetchesOnlyThatTile() = runTest {
        val disk = Disk()
        val provider = Provider()
        val regions = regions(disk, listOf(source(provider)))
        regions.open(); regions.start(view); advanceUntilIdle()
        val region = regions.regions.single()
        val size = region.bytes
        val key = TilePlan(region.runs).keys()[3]
        val stored = "tripventory.regions.${region.slot}.3"
        val other = disk.values.getValue("tripventory.regions.${region.slot}.4")
        // Altered bytes, a truncated value and another tile's intact value must all read as missing.
        val good = disk.values.getValue(stored)
        for (bad in listOf(good.dropLast(8) + "AAAAAAA=", good.take(20), other, "")) {
            disk.values[stored] = bad
            assertNull(regions.readTile(region, key), bad.take(40))
        }
        assertEquals(OfflineRegionState.DAMAGED, regions.regions.single().state)
        assertEquals(1, regions.drawable().size) // the intact tiles stay usable
        provider.asked.clear()
        regions.resume(region.id); advanceUntilIdle()
        assertEquals(listOf(key), provider.asked)
        assertEquals(OfflineRegionState.READY, regions.regions.single().state)
        assertEquals(size, regions.regions.single().bytes)
        assertContentEquals(png(key), regions.readTile(region, key))
    }

    @Test
    fun cancelRemovesAnUnfinishedRegionButKeepsARepairedOne() = runTest {
        val disk = Disk()
        val provider = Provider()
        val gate = CompletableDeferred<Unit>()
        provider.respond = { key -> if (provider.asked.size > 5) gate.await(); TileFetchResult.Ok(png(key)) }
        val regions = regions(disk, listOf(source(provider)))
        regions.open(); regions.start(view); runCurrent()
        assertTrue(regions.busy)
        assertTrue(assertNotNull(regions.download).done > 0)
        regions.start(OfflineRegionTarget.View(iberia, null)); runCurrent() // one at a time
        assertEquals(1, regions.regions.size)
        regions.cancel(); advanceUntilIdle()
        assertFalse(regions.busy)
        assertTrue(regions.regions.isEmpty() && disk.tiles.isEmpty())

        provider.respond = { TileFetchResult.Ok(png(it)) }
        regions.start(view); advanceUntilIdle()
        val region = regions.regions.single()
        disk.values.remove("tripventory.regions.${region.slot}.2")
        regions.readTile(region, TilePlan(region.runs).keys()[2])
        provider.respond = { CompletableDeferred<Unit>().await(); TileFetchResult.Transient }
        regions.resume(region.id); runCurrent()
        regions.cancel(); advanceUntilIdle()
        assertEquals(OfflineRegionState.DAMAGED, regions.regions.single().state)
    }

    @Test
    fun totalQuotaEvictsTheLeastRecentlyUsedRegion() = runTest {
        val disk = Disk()
        // Tiles of the source's usual size: the planner uses it to choose the detail level.
        val provider = Provider { TileFetchResult.Ok(png(it, extra = 3_900)) }
        val probe = regions(Disk(), listOf(source(provider)))
        probe.open(); probe.start(view); advanceUntilIdle()
        val each = probe.regions.single().bytes
        val regions = regions(disk, listOf(source(provider)), total = each * 5 / 2, region = each * 5 / 4)
        regions.open()
        val ids = mutableListOf<String>()
        for (territory in listOf("AAA", "BBB")) {
            regions.start(view.copy(territoryKey = territory)); advanceUntilIdle()
            ids += regions.regions.single { it.territoryKey == territory }.id
            clock += 1.hours
        }
        clock += 1.hours
        regions.touch(regions.regions.first { it.id == ids[0] }) // AAA was looked at last
        regions.start(view.copy(territoryKey = "CCC")); advanceUntilIdle()
        assertTrue(each > regions.totalLimit / 3)
        assertEquals(listOf("AAA", "CCC"), regions.regions.mapNotNull { it.territoryKey }.sorted())
        assertTrue(regions.regions.all { it.state == OfflineRegionState.READY })
        assertTrue(regions.usedBytes <= regions.totalLimit)
        assertEquals(disk.tiles.sumOf { disk.values.getValue(it).length.toLong() }, regions.usedBytes)
    }

    @Test
    fun regionLimitEndsOnACompleteLevel() = runTest {
        val disk = Disk()
        // Tiles far larger than the source's usual size, so the plan alone cannot keep the limit.
        val provider = Provider { TileFetchResult.Ok(png(it, extra = 20_000)) }
        val regions = regions(disk, listOf(source(provider)), total = 400_000, region = 200_000)
        regions.open(); regions.start(view); advanceUntilIdle()
        val region = regions.regions.single()
        assertEquals(OfflineRegionState.READY, region.state)
        assertTrue(region.bytes <= 200_000)
        val plan = TilePlan(region.runs)
        assertEquals(plan.size, disk.tiles.size)
        assertTrue(plan.maxZoom < assertNotNull(regions.plan(view, source(provider))).maxZoom)

        val huge = regions(Disk(), listOf(source(Provider { TileFetchResult.Ok(png(it, extra = 300_000)) })), total = 400_000, region = 200_000)
        huge.open(); huge.start(view); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.TOO_LARGE, huge.startFailure)
        assertTrue(huge.regions.isEmpty())
    }

    @Test
    fun fullDiskAndLateBrowserRefusalKeepTheDownloadResumable() = runTest {
        val disk = Disk()
        disk.refuse = { it.endsWith(".5") }
        val regions = regions(disk, listOf(source(Provider())))
        regions.open(); regions.start(view); advanceUntilIdle()
        val id = regions.regions.single().id
        assertEquals(OfflineRegionFailure.STORAGE_FULL, regions.failures[id])
        disk.refuse = { false }
        disk.lostLater += "tripventory.regions.0.7" // accepted now, refused by IndexedDB later
        regions.resume(id); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.STORAGE_FULL, regions.failures[id])
        assertTrue(regions.drawable().isEmpty())
        regions.resume(id); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, regions.regions.single().state)
        assertNull(regions.failures[id])
    }

    @Test
    fun denialStopsAtOnceAndIsNotRetriedInThisSession() = runTest {
        val provider = Provider { TileFetchResult.Denied(429) }
        val regions = regions(Disk(), listOf(source(provider)))
        regions.open(); regions.start(view); advanceUntilIdle()
        val id = regions.regions.single().id
        assertEquals(OfflineRegionFailure.NOT_PERMITTED, regions.failures[id])
        val asked = provider.asked.size
        assertTrue(asked <= 4)
        regions.resume(id); advanceUntilIdle()
        assertEquals(asked, provider.asked.size)
    }

    @Test
    fun aLimitPageIsNotSavedAsATile() = runTest {
        val disk = Disk()
        val regions = regions(disk, listOf(source(Provider { TileFetchResult.Ok("<html>limit</html>".encodeToByteArray()) })))
        regions.open(); regions.start(view); advanceUntilIdle()
        assertTrue(disk.tiles.isEmpty())
        assertEquals(OfflineRegionFailure.INTERRUPTED, regions.failures.values.single())
    }

    @Test
    fun expiryStopsDrawingAndRemovesTheTiles() = runTest {
        val disk = Disk()
        val regions = regions(disk, listOf(source(Provider())))
        regions.open(); regions.start(view); advanceUntilIdle()
        clock += 7.days - 1.hours
        assertEquals(1, regions.drawable().size)
        clock += 1.hours
        assertTrue(regions.drawable().isEmpty())
        regions.purge()
        assertTrue(regions.regions.isEmpty() && disk.tiles.isEmpty())

        // Resuming an area that expired while paused removes it instead of fetching for nothing.
        val provider = Provider { TileFetchResult.Transient }
        val paused = regions(disk, listOf(source(provider)))
        paused.open(); paused.start(view); advanceUntilIdle()
        val asked = provider.asked.size
        clock += 8.days
        paused.resume(paused.regions.single().id); advanceUntilIdle()
        assertTrue(paused.regions.isEmpty())
        assertEquals(asked, provider.asked.size)
    }

    @Test
    fun withdrawnTermsStopADownloadAndRemoveSavedRegions() = runTest {
        val disk = Disk()
        val provider = Provider()
        val regions = regions(disk, listOf(source(provider)))
        regions.open(); regions.start(view); advanceUntilIdle()
        assertEquals(1, regions.regions.size)
        // The next app version lists the same source as prohibited.
        val now = source(provider)
        val withdrawn = OfflineTileSource(now.id, now.edition, now.credits, now.maxZoom, now.typicalTileBytes, OfflineRegionTerms.Prohibited("test"))
        val updated = regions(disk, listOf(withdrawn))
        updated.open()
        assertTrue(updated.regions.isEmpty() && disk.tiles.isEmpty())

        provider.respond = { key -> if (provider.asked.size % 9 == 0) clock += 40.days; TileFetchResult.Ok(png(key)) }
        provider.asked.clear()
        val expiring = regions(Disk(), listOf(source(provider)))
        expiring.open(); expiring.start(view); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.NOT_PERMITTED, expiring.failures.values.single())
        assertTrue(expiring.drawable().isEmpty())
    }

    @Test
    fun anotherAccountStartsEmptyAndErasureLeavesNothing() = runTest {
        val disk = Disk()
        val first = regions(disk, listOf(source(Provider())))
        first.open(); first.start(view); advanceUntilIdle()
        assertTrue(disk.tiles.isNotEmpty())
        val second = regions(disk, listOf(source(Provider())), owner = "synthetic-b")
        second.open()
        assertTrue(second.regions.isEmpty() && disk.tiles.isEmpty())
        second.start(view); advanceUntilIdle()
        second.erase()
        assertTrue(second.regions.isEmpty())
        assertTrue(disk.values.isEmpty(), disk.values.keys.take(3).toString())
    }

    @Test
    fun unreadableIndexLeavesNoOrphanedTiles() = runTest {
        val disk = Disk()
        val first = regions(disk, listOf(source(Provider())))
        first.open(); first.start(view); advanceUntilIdle()
        disk.values.keys.filter { "index" in it && !it.endsWith("manifest") }.forEach { disk.values[it] = "[]x" }
        val second = regions(disk, listOf(source(Provider())))
        second.open()
        assertTrue(second.regions.isEmpty() && disk.tiles.isEmpty())
    }

    @Test
    fun mapUsesSavedTilesThenAncestorsThenNothing() = runTest {
        val disk = Disk()
        val regions = regions(disk, listOf(source(Provider())))
        regions.open(); regions.start(view); advanceUntilIdle()
        val region = regions.regions.single()
        val plan = TilePlan(region.runs)
        val tiles = OfflineRegionTiles(regions, decode = { it.decodeToString(33) }, sizeOf = { 4L }, scope = this,
            clockMs = { clock.toEpochMilliseconds() }, budget = ImageBudget(10_000_000))
        val saved = plan.keys().last()
        val finer = TileKey(saved.z + 2, saved.x shl 2, saved.y shl 2)
        val elsewhere = TileKey(8, 0, 0)
        tiles.show(listOf(finer, elsewhere), regions.drawable()); advanceUntilIdle()
        assertNull(tiles.peek(finer))
        assertEquals("$saved", tiles.peek(saved))
        assertTrue(tiles.creditsOf(emptyList()).isEmpty())
        assertEquals(region.credits, tiles.creditsOf(listOf(saved)))

        // A damaged tile falls back to its parent; the region is flagged for repair.
        disk.values["tripventory.regions.${region.slot}.${plan.indexOf(saved)}"] = "damaged"
        tiles.close()
        tiles.show(listOf(saved), regions.drawable()); advanceUntilIdle()
        assertNull(tiles.peek(saved))
        assertEquals(OfflineRegionState.DAMAGED, regions.regions.single().state)
        tiles.show(listOf(saved), regions.drawable()); advanceUntilIdle() // state changed: tried once more
        tiles.show(listOf(saved), regions.drawable()); advanceUntilIdle()
        assertEquals("${saved.parent()}", tiles.peek(saved.parent()))
        // Expiry retires decoded pixels too.
        clock += 8.days
        assertNull(tiles.peek(saved.parent()))
    }

    @Test
    fun polandTilesAreOffUntilPublishedAndNeverAskedOutsidePoland() = runTest {
        assertNull(PolandTiles.source(null).permitted(clock))
        val asked = mutableListOf<String>()
        val source = PolandTiles.source("https://tiles.example.org/poland/20261231") {
            HttpClient(MockEngine(MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    asked += request.url.toString()
                    respond(png(TileKey(0, 0, 0), px = 512), headers = headersOf(HttpHeaders.ContentType, "image/png"))
                }
            }))
        }
        assertEquals("20261231", source.edition)
        val regions = regions(Disk(), listOf(source), total = 40_000_000)
        regions.open()
        assertNull(regions.plan(view, source)) // the Alps
        // A view around Szczecin reaches into Germany and the Baltic, past the covered box.
        val szczecin = OfflineRegionTarget.View(GeoBounds(south = 52.9, west = 12.0, north = 55.5, east = 16.0), "POL")
        regions.start(szczecin); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, regions.regions.single().state)
        val keys = asked.map { url ->
            val (z, x, y) = url.removePrefix("https://tiles.example.org/poland/20261231/").removeSuffix(".png").split('/').map(String::toInt)
            TileKey(z, x, y)
        }
        val covered = (3..13).flatMap { z -> TilePlan(boundsLevel(PolandTiles.COVERAGE.bounds, z)).keys() }.toSet()
        assertTrue(keys.isNotEmpty() && keys.all { it in covered })
        assertEquals("OpenStreetMap contributors", regions.regions.single().credits.single().name)
    }

    private companion object {
        val START = Instant.parse("2026-12-31T08:00:00Z")

        /** A PNG header followed by the tile's own address, so a mixed-up tile cannot pass. */
        fun png(key: TileKey, extra: Int = 0, px: Int = 256): ByteArray {
            val header = ByteArray(33)
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(header)
            header[18] = (px / 256).toByte()
            header[22] = (px / 256).toByte()
            return header + "$key".encodeToByteArray() + ByteArray(extra)
        }
    }
}
