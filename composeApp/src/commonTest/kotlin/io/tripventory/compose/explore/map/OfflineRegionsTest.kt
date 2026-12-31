package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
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
    private var clock = START
    private var wifi = true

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
        fun size() = tiles.sumOf { values.getValue(it).length.toLong() }
    }

    /** Serves generated country files; [asked] lists the tile requests as `key@offset`, without the header reads. */
    private class Provider(keys: List<String> = listOf("CHE", "PRT", "JPN", "NOR"), extra: Int = 0, batch: Int = 1) {
        val packs = keys.map { SyntheticPack(it, 6.0, 45.8, 10.5, 47.8, maxZoom = 8) { key -> png(key, extra) } }
        val asked = mutableListOf<String>()
        var heads = 0
        var respond: suspend (ByteArray) -> TileFetchResult = { TileFetchResult.Ok(it) }
        val source = syntheticRegionSource(START, packs, batchBytes = batch) { key, from, bytes ->
            if (from == 0L) heads++ else asked += "$key@$from"
            if (from == 0L) TileFetchResult.Ok(bytes) else respond(bytes)
        }
        val plan get() = packs.first().plan
    }

    private fun TestScope.regions(
        disk: Disk, source: OfflineTileSource, owner: String = "synthetic-a", total: Long = 4_000_000, region: Long = total / 2,
    ) = regions(disk, listOf(source), owner, total, region)

    private fun TestScope.regions(
        disk: Disk, sources: List<OfflineTileSource>, owner: String = "synthetic-a", total: Long = 4_000_000, region: Long = total / 2,
    ): OfflineRegions {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = OfflineRegionStore(disk, owner, dispatcher, { clock.toEpochMilliseconds() }, total, region)
        return OfflineRegions(store, sources, this, { clock }, dispatcher, { wifi }, automaticByDefault = true)
    }

    private fun trips(vararg keys: String, keep: Set<String> = emptySet()) =
        OfflineTripPlan(keys.mapIndexed { i, key -> OfflineTrip(key, LocalDate(2027, 1, i + 1)) }, keep + keys)

    @Test
    fun withoutAPublishedEditionNothingIsPermitted() = runTest {
        val sources = OfflineTileSources.reviewed(null) { error("No request without an edition") }
        assertTrue(sources.none { it.permitted(clock) != null })
        assertTrue(sources.single { it.id == "carto-dark" }.terms is OfflineRegionTerms.Prohibited)
        val disk = Disk()
        val regions = regions(disk, sources)
        regions.open()
        assertNull(regions.source())
        assertTrue(regions.packs().isEmpty())
        regions.follow(trips("CHE")); regions.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.NOT_PERMITTED, regions.failures["CHE"])
        assertTrue(regions.regions.isEmpty() && disk.tiles.isEmpty())
    }

    @Test
    fun publishedEditionIsReadInRangesFromItsOwnAddressOnly() = runTest {
        val pack = Provider(listOf("CHE")).packs.single()
        val asked = mutableListOf<Pair<String, String?>>()
        var whole = false
        val catalogue = OfflineCountryCatalogue("https://maps.example.org/world/20261231", mapOf("CHE" to pack.entry))
        val sources = OfflineTileSources.reviewed(catalogue) {
            HttpClient(MockEngine(MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    val range = request.headers[HttpHeaders.Range]
                    asked += request.url.toString() to range
                    val (from, to) = range!!.removePrefix("bytes=").split('-').map(String::toInt)
                    if (whole) respond(pack.file) else respond(pack.file.copyOfRange(from, to + 1), HttpStatusCode.PartialContent)
                }
            }))
        }
        val regions = regions(Disk(), sources)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
        val region = regions.regions.single()
        assertEquals(OfflineRegionState.READY, region.state)
        assertEquals("20261231", region.edition)
        assertEquals(listOf("OpenStreetMap contributors"), region.credits.map { it.name })
        assertEquals(setOf("https://maps.example.org/world/20261231/CHE.pack"), asked.map { it.first }.toSet())
        assertEquals("bytes=0-${pack.entry.headBytes - 1}", asked.first().second)
        assertEquals(2, asked.size) // small tiles travel together

        // A server that ignores the range must not make the app read a whole country at once.
        whole = true
        val refused = regions(Disk(), sources)
        refused.open(); refused.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.INTERRUPTED, refused.failures["CHE"])
    }

    @Test
    fun finishedCountryReadsBackAfterRestartWithoutTheProvider() = runTest {
        val disk = Disk()
        val provider = Provider()
        val first = regions(disk, provider.source)
        first.open(); first.start("CHE"); advanceUntilIdle()
        val saved = first.regions.single()
        assertEquals(OfflineRegionState.READY, saved.state)
        assertFalse(first.busy); assertNull(first.download)
        val plan = provider.plan
        assertEquals(plan.runs, saved.runs)
        assertEquals(plan.size, provider.asked.toSet().size)
        assertEquals(plan.size, provider.asked.size)
        assertEquals(disk.size(), saved.bytes)
        assertTrue(saved.bytes <= assertNotNull(first.sizeOf(provider.packs.first().entry)) + 100 * plan.size)

        // Airplane mode after a restart: the provider must not be needed.
        val offline = Provider().apply { respond = { TileFetchResult.Transient } }
        val second = regions(disk, offline.source)
        second.open()
        val restored = second.drawable().single()
        assertEquals(provider.source.credits, restored.credits)
        plan.keys().forEach { assertContentEquals(png(it), second.readTile(restored, it)) }
        second.start("CHE"); advanceUntilIdle()
        assertTrue(offline.asked.isEmpty() && offline.heads == 0)
    }

    @Test
    fun interruptedDownloadIsNotDrawnAndResumesWithOnlyMissingTiles() = runTest {
        val disk = Disk()
        val provider = Provider()
        var allowed = 6
        provider.respond = { if (allowed-- > 0) TileFetchResult.Ok(it) else TileFetchResult.Transient }
        val regions = regions(disk, provider.source)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionState.PARTIAL, regions.regions.single().state)
        assertEquals(OfflineRegionFailure.INTERRUPTED, regions.failures["CHE"])
        assertTrue(regions.drawable().isEmpty())
        assertEquals(6, disk.tiles.size)

        // The app was killed: a new process finds the partial region and its real size.
        val next = Provider()
        val restarted = regions(disk, next.source)
        restarted.open()
        assertEquals(disk.size(), restarted.regions.single().bytes)
        restarted.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, restarted.regions.single().state)
        assertEquals(next.plan.size - 6, next.asked.size)
    }

    @Test
    fun corruptTileIsNeverShownAndRepairFetchesOnlyThatTile() = runTest {
        val disk = Disk()
        val provider = Provider()
        val regions = regions(disk, provider.source)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
        val region = regions.regions.single()
        val key = provider.plan.keys()[3]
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
        regions.start("CHE"); advanceUntilIdle()
        assertEquals(1, provider.asked.size)
        assertEquals(OfflineRegionState.READY, regions.regions.single().state)
        assertEquals(region.bytes, regions.regions.single().bytes)
        assertContentEquals(png(key), regions.readTile(region, key))
    }

    @Test
    fun countriesDownloadInTurnAndCancelRemovesOnlyTheUnfinishedOne() = runTest {
        val disk = Disk()
        val provider = Provider()
        val gate = CompletableDeferred<Unit>()
        provider.respond = { if (provider.asked.size > 5) gate.await(); TileFetchResult.Ok(it) }
        val regions = regions(disk, provider.source)
        regions.open()
        regions.start("CHE"); regions.start("PRT"); regions.start("JPN"); regions.start("CHE"); runCurrent()
        assertTrue(assertNotNull(regions.download).done > 0)
        assertEquals(listOf("PRT", "JPN"), regions.queued)
        regions.cancel("JPN"); runCurrent()
        assertEquals(listOf("PRT"), regions.queued)
        provider.respond = { TileFetchResult.Ok(it) }
        regions.cancel("CHE"); advanceUntilIdle()
        assertFalse(regions.busy)
        assertEquals(listOf("PRT" to OfflineRegionState.READY), regions.regions.map { it.territoryKey to it.state })
        assertEquals(provider.plan.size, disk.tiles.size)

        val region = regions.regions.single()
        disk.values.remove("tripventory.regions.${region.slot}.2")
        regions.readTile(region, provider.plan.keys()[2])
        provider.respond = { CompletableDeferred<Unit>().await(); TileFetchResult.Transient }
        regions.start("PRT"); runCurrent()
        regions.cancel("PRT"); advanceUntilIdle()
        assertEquals(OfflineRegionState.DAMAGED, regions.regions.single().state)
    }

    @Test
    fun mapsSavedByHandAreNeverRemovedForAnotherOne() = runTest {
        val disk = Disk()
        val provider = Provider(extra = 3_000)
        val probe = regions(Disk(), provider.source)
        probe.open()
        val each = assertNotNull(probe.sizeOf(provider.packs.first().entry))
        val regions = regions(disk, provider.source, total = each * 5 / 2, region = each * 5 / 4)
        regions.open()
        regions.follow(trips("CHE")); advanceUntilIdle()
        regions.start("PRT"); advanceUntilIdle()
        assertEquals(setOf("CHE", "PRT"), regions.regions.map { it.territoryKey }.toSet())
        // The automatic one makes room for a country asked for by hand ...
        regions.start("JPN"); advanceUntilIdle()
        assertEquals(setOf("PRT", "JPN"), regions.regions.map { it.territoryKey }.toSet())
        // ... but nothing asked for by hand does, and the trip does not try again and again.
        regions.start("NOR"); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.STORAGE_FULL, regions.failures["NOR"])
        regions.check(); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.STORAGE_FULL, regions.failures["CHE"])
        assertFalse(regions.pendingTrips())
        assertEquals(setOf("PRT", "JPN"), regions.regions.map { it.territoryKey }.toSet())
        assertTrue(regions.usedBytes <= regions.totalLimit)
        assertEquals(disk.size(), regions.usedBytes)
    }

    @Test
    fun aSmallDeviceKeepsWholeLevelsOnly() = runTest {
        val disk = Disk()
        val provider = Provider(extra = 3_000)
        val regions = regions(disk, provider.source, total = 400_000, region = 60_000)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
        val region = regions.regions.single()
        assertEquals(OfflineRegionState.READY, region.state)
        val plan = TilePlan(region.runs)
        assertTrue(plan.maxZoom in 3 until provider.plan.maxZoom)
        assertEquals(provider.plan.through(plan.maxZoom).runs, plan.runs)
        assertEquals(plan.size, disk.tiles.size)
        assertEquals(plan.maxZoom, regions.detailOf(provider.packs.first().entry))
    }

    @Test
    fun fullDiskAndLateBrowserRefusalKeepTheDownloadResumable() = runTest {
        val disk = Disk()
        disk.refuse = { it.endsWith(".5") }
        val regions = regions(disk, Provider().source)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.STORAGE_FULL, regions.failures["CHE"])
        disk.refuse = { false }
        disk.lostLater += "tripventory.regions.0.7" // accepted now, refused by IndexedDB later
        regions.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.STORAGE_FULL, regions.failures["CHE"])
        assertTrue(regions.drawable().isEmpty())
        regions.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, regions.regions.single().state)
        assertNull(regions.failures["CHE"])
    }

    @Test
    fun denialStopsAtOnceAndIsNotRetriedInThisSession() = runTest {
        val provider = Provider()
        provider.respond = { TileFetchResult.Denied(403) }
        val regions = regions(Disk(), provider.source)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.NOT_PERMITTED, regions.failures["CHE"])
        val asked = provider.asked.size
        assertTrue(asked <= 3)
        regions.start("CHE"); advanceUntilIdle()
        assertEquals(asked, provider.asked.size)
    }

    @Test
    fun wrongBytesAreNotSavedAsTiles() = runTest {
        val disk = Disk()
        val provider = Provider()
        provider.respond = { TileFetchResult.Ok(ByteArray(it.size)) }
        val regions = regions(disk, provider.source)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
        assertTrue(disk.tiles.isEmpty())
        assertEquals(OfflineRegionFailure.INTERRUPTED, regions.failures["CHE"])
    }

    @Test
    fun expiryStopsDrawingAndRemovesTheTiles() = runTest {
        val disk = Disk()
        val provider = Provider()
        val regions = regions(disk, provider.source)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
        clock += 7.days - 1.hours
        assertEquals(1, regions.drawable().size)
        clock += 1.hours
        assertTrue(regions.drawable().isEmpty())
        regions.purge()
        assertTrue(regions.regions.isEmpty() && disk.tiles.isEmpty())
    }

    @Test
    fun withdrawnTermsStopADownloadAndRemoveSavedMaps() = runTest {
        val disk = Disk()
        val provider = Provider()
        val regions = regions(disk, provider.source)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
        assertEquals(1, regions.regions.size)
        // The next app version lists the same source as prohibited.
        val now = provider.source
        val updated = regions(disk, OfflineTileSource(now.id, now.edition, now.credits, OfflineRegionTerms.Prohibited("test")))
        updated.open()
        assertTrue(updated.regions.isEmpty() && disk.tiles.isEmpty())

        provider.asked.clear()
        provider.respond = { if (provider.asked.size == 9) clock += 40.days; TileFetchResult.Ok(it) }
        val expiring = regions(Disk(), provider.source)
        expiring.open(); expiring.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.NOT_PERMITTED, expiring.failures["CHE"])
        assertTrue(expiring.drawable().isEmpty())
    }

    @Test
    fun upcomingFlightsDownloadTheirCountriesAndClearThemAfterwards() = runTest {
        val disk = Disk()
        val provider = Provider()
        val regions = regions(disk, provider.source)
        regions.open()
        regions.start("NOR"); advanceUntilIdle()
        regions.follow(trips("JPN", "PRT", "XXX")); advanceUntilIdle() // XXX has no country file
        assertEquals(setOf("NOR", "JPN", "PRT"), regions.regions.filter { it.finished }.map { it.territoryKey }.toSet())
        assertFalse(regions.pendingTrips())
        val asked = provider.asked.size

        // In Japan now; Portugal was called off. A map asked for by hand always stays.
        regions.follow(trips(keep = setOf("JPN"))); advanceUntilIdle()
        assertEquals(setOf("NOR", "JPN"), regions.regions.map { it.territoryKey }.toSet())
        regions.start("JPN"); advanceUntilIdle() // kept by hand from here on
        regions.follow(trips()); advanceUntilIdle()
        assertEquals(setOf("NOR", "JPN"), regions.regions.map { it.territoryKey }.toSet())
        assertEquals(asked, provider.asked.size)
    }

    @Test
    fun automaticDownloadsWaitForWifiAndManualOnesDoNot() = runTest {
        val provider = Provider()
        val regions = regions(Disk(), provider.source)
        regions.open()
        wifi = false
        regions.follow(trips("JPN")); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.WAITING_FOR_WIFI, regions.failures["JPN"])
        assertEquals(0, provider.heads)
        assertTrue(regions.pendingTrips())
        regions.start("PRT"); advanceUntilIdle()
        assertEquals(listOf("PRT"), regions.regions.map { it.territoryKey })

        // Leaving Wi-Fi in the middle stops the automatic download; coming back finishes it.
        wifi = true
        provider.asked.clear()
        provider.respond = { if (provider.asked.size >= 5) wifi = false; TileFetchResult.Ok(it) }
        regions.check(); advanceUntilIdle()
        assertEquals(OfflineRegionState.PARTIAL, regions.regionOf("JPN")?.state)
        assertEquals(OfflineRegionFailure.WAITING_FOR_WIFI, regions.failures["JPN"])
        wifi = true
        provider.respond = { TileFetchResult.Ok(it) }
        regions.check(); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, regions.regionOf("JPN")?.state)
        assertNull(regions.failures["JPN"])
        assertEquals(provider.plan.size, provider.asked.size)
    }

    @Test
    fun removedTripMapStaysRemovedAndTheSwitchIsRemembered() = runTest {
        val disk = Disk()
        val provider = Provider()
        val regions = regions(disk, provider.source)
        regions.open(); regions.follow(trips("JPN", "PRT")); advanceUntilIdle()
        regions.delete("JPN"); advanceUntilIdle()
        regions.check(); advanceUntilIdle()
        assertEquals(listOf("PRT"), regions.regions.map { it.territoryKey })

        val restarted = regions(disk, provider.source)
        restarted.open(); restarted.follow(trips("JPN", "PRT")); advanceUntilIdle()
        assertEquals(listOf("PRT"), restarted.regions.map { it.territoryKey })
        restarted.automatic(false); advanceUntilIdle()
        restarted.follow(trips("JPN", "PRT", "NOR")); advanceUntilIdle()
        assertEquals(listOf("PRT"), restarted.regions.map { it.territoryKey })

        val again = regions(disk, provider.source)
        again.open()
        assertFalse(again.automatic)
        again.follow(trips("JPN", "PRT")); advanceUntilIdle()
        again.automatic(true); advanceUntilIdle() // switching it on asks for every trip again
        assertEquals(setOf("JPN", "PRT"), again.regions.map { it.territoryKey }.toSet())
    }

    @Test
    fun anotherAccountStartsEmptyAndErasureLeavesNothing() = runTest {
        val disk = Disk()
        val provider = Provider()
        val first = regions(disk, provider.source)
        first.open(); first.start("CHE"); first.automatic(false); advanceUntilIdle()
        assertTrue(disk.tiles.isNotEmpty())
        val second = regions(disk, provider.source, owner = "synthetic-b")
        second.open()
        assertTrue(second.regions.isEmpty() && disk.tiles.isEmpty() && second.automatic)
        second.follow(trips("CHE")); advanceUntilIdle()
        second.automatic(false); advanceUntilIdle()
        second.erase()
        assertTrue(second.regions.isEmpty() && second.trips.isEmpty())
        assertTrue(disk.values.isEmpty(), disk.values.keys.take(3).toString())
    }

    @Test
    fun unreadableIndexLeavesNoOrphanedTiles() = runTest {
        val disk = Disk()
        val provider = Provider()
        val first = regions(disk, provider.source)
        first.open(); first.start("CHE"); advanceUntilIdle()
        disk.values.keys.filter { "index" in it && !it.endsWith("manifest") }.forEach { disk.values[it] = "[]x" }
        val second = regions(disk, provider.source)
        second.open()
        assertTrue(second.regions.isEmpty() && disk.tiles.isEmpty())
    }

    @Test
    fun mapUsesSavedTilesThenAncestorsThenNothing() = runTest {
        val disk = Disk()
        val regions = regions(disk, Provider().source)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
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

    private companion object {
        val START = Instant.parse("2026-12-31T08:00:00Z")

        /** A PNG header followed by the tile's own address, so a mixed-up tile cannot pass. */
        fun png(key: TileKey, extra: Int = 0): ByteArray {
            val header = ByteArray(33)
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(header)
            header[18] = 1 // 256 px
            header[22] = 1
            return header + "$key".encodeToByteArray() + ByteArray(extra)
        }
    }
}
