package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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
import kotlin.test.assertFailsWith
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
    private var foreground = true

    /** Counts entries and can refuse writes like a full disk or a browser quota. */
    private class Disk : OfflineCacheStorage {
        val values = mutableMapOf<String, String>()
        val blobs = mutableMapOf<String, ByteArray>()
        var fenceToken: String? = null
        var refuseFence = false
        val fence = object : OfflineChoiceFence {
            override fun read(): String? = fenceToken
            override fun write(token: String): Boolean {
                if (refuseFence) return false
                fenceToken = token
                return true
            }
        }
        var refuseRemove: (String) -> Boolean = { false }
        var refuse: (String) -> Boolean = { false }
        val lostLater = mutableSetOf<String>()
        override fun getStringOrNull(key: String) = values[key]
        var failRead: (String) -> Boolean = { false }
        var failErase = false
        private var epochRetired: (() -> Unit)? = null
        var epochCurrent = true
            set(value) {
                field = value
                if (!value) epochRetired?.invoke()
            }
        override fun isDedicatedStoreCurrent() = epochCurrent
        override fun onDedicatedStoreRetired(listener: () -> Unit): () -> Unit {
            epochRetired = listener
            return { if (epochRetired === listener) epochRetired = null }
        }
        var holdPersistence: CompletableDeferred<Unit>? = null
        override suspend fun getStringStrict(key: String): String? {
            check(!failRead(key)) { "synthetic read failure" }
            return values[key] ?: blobs[key]?.decodeToString()
        }
        override suspend fun eraseDedicatedStore() {
            check(!failErase) { "synthetic erase failure" }
            values.clear()
            blobs.clear()
        }
        override fun putString(key: String, value: String) {
            if (refuse(key)) error("quota: synthetic")
            values[key] = value
        }
        override fun getBytesOrNull(key: String) = blobs[key]
        override fun putBytes(key: String, value: ByteArray) {
            if (refuse(key)) error("quota: synthetic")
            blobs[key] = value
        }
        override fun remove(key: String) { if (!refuseRemove(key)) drop(key) }
        private fun drop(key: String) { values.remove(key); blobs.remove(key) }
        override suspend fun awaitPersistence() { holdPersistence?.await(); lostLater.forEach(::drop); lostLater.clear() }
        override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? =
            if (keys == setOf("tripventory.regions.choices.manifest") && keys.all { it !in values }) true else null
        val tiles get() = blobs.keys
        fun size() = blobs.values.sumOf { it.size.toLong() }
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
        val store = OfflineRegionStore(disk, owner, dispatcher, { clock.toEpochMilliseconds() }, total, region, disk.fence)
        return OfflineRegions(store, sources, this, { clock }, dispatcher, { wifi }, automaticByDefault = true, foreground = { foreground })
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
    fun unpinnedLegacyRangeCatalogueNeverStartsNetworkRequests() = runTest {
        val pack = Provider(listOf("CHE")).packs.single()
        val catalogue = OfflineCountryCatalogue("https://maps.example.org/world/20261231", mapOf("CHE" to pack.entry))
        val sources = OfflineTileSources.reviewed(catalogue) {
            error("Unpinned old range catalogue must not construct an HTTP client")
        }
        val regions = regions(Disk(), sources)
        regions.open(); regions.start("CHE"); advanceUntilIdle()
        assertTrue(regions.regions.isEmpty())
        assertEquals(OfflineRegionFailure.NOT_PERMITTED, regions.failures["CHE"])
    }

    @Test
    fun verifiedRangeRepairDoesNotRewriteIntactTileBetweenTwoHoles() = runTest {
        val keys = listOf(TileKey(3, 4, 2), TileKey(3, 5, 2), TileKey(3, 6, 2))
        val pngs = keys.map { key -> png(key).also { it[18] = 2; it[22] = 2 } }
        val fixture = VerifiedRangeFixture("POL", "20261231", pngs, "[[3,2,4,6]]", "[[3,3,${pngs.sumOf { it.size }}]]")
        val asked = mutableListOf<String>()
        val sources = OfflineTileSources.reviewed(fixture.catalogue) {
            HttpClient(MockEngine(MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    val range = assertNotNull(request.headers[HttpHeaders.Range])
                    asked += range
                    respond(fixture.slice(range), HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, fixture.contentRange(range)))
                }
            }))
        }
        val disk = Disk()
        val regions = regions(disk, sources)
        regions.open(); regions.start("POL"); advanceUntilIdle()
        val saved = regions.regions.single()
        assertEquals(OfflineRegionState.READY, saved.state)
        val prefix = "tripventory.regions.${saved.slot}."
        val intact = disk.blobs.getValue(prefix + "1")
        disk.blobs.remove(prefix + "0")
        disk.blobs.remove(prefix + "2")
        assertNull(regions.readTile(saved, keys[0]))
        assertNull(regions.readTile(saved, keys[2]))
        disk.refuse = { it == prefix + "1" } // writing this intact tile would fail
        asked.clear()
        regions.start("POL"); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, regions.regions.single().state)
        assertContentEquals(intact, disk.blobs[prefix + "1"])
        val first = fixture.head.size
        val last = first + pngs[0].size + pngs[1].size
        assertEquals(listOf("bytes=$first-${first+pngs[0].size-1}", "bytes=$last-${last+pngs[2].size-1}"), asked)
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
    fun relayPauseKeepsPartialTilesAndRequiresExplicitResume() = runTest {
        val disk = Disk()
        val provider = Provider()
        var allowed = 2
        provider.respond = { if (allowed-- > 0) TileFetchResult.Ok(it) else TileFetchResult.RelayPaused }
        val regions = regions(disk, provider.source)
        regions.open(); regions.follow(trips("CHE")); advanceUntilIdle()
        assertEquals(OfflineRegionFailure.RELAY_PAUSED, regions.failures["CHE"])
        assertEquals(OfflineRegionState.PARTIAL, regions.regionOf("CHE")?.state)
        assertEquals(2, disk.tiles.size)
        val asked = provider.asked.size
        val heads = provider.heads
        repeat(3) { regions.check(); advanceUntilIdle() }
        assertEquals(asked, provider.asked.size)
        assertEquals(heads, provider.heads)
        assertFalse(regions.pendingTrips())
        provider.respond = { TileFetchResult.Ok(it) }
        regions.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, regions.regionOf("CHE")?.state)
        assertNull(regions.failures["CHE"])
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
        val other = disk.blobs.getValue("tripventory.regions.${region.slot}.4")
        // Altered bytes, a truncated value and another tile's intact value must all read as missing.
        val good = disk.blobs.getValue(stored)
        for (bad in listOf(good.copyOf().also { it[it.lastIndex] = 0 }, good.copyOf(20), other, ByteArray(0), ByteArray(99))) {
            disk.blobs[stored] = bad
            assertNull(regions.readTile(region, key), "${bad.size}")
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
        disk.blobs.remove("tripventory.regions.${region.slot}.2")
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
    fun onlyKnownUnmeteredWifiOrWiredCanAutoDownload() {
        assertTrue(allowsAutomaticOfflineMaps(true, true, false, false, true))
        assertTrue(allowsAutomaticOfflineMaps(true, false, true, false, true))
        assertFalse(allowsAutomaticOfflineMaps(true, false, false, false, true)) // unknown / VPN-only
        assertFalse(allowsAutomaticOfflineMaps(true, false, false, true, true)) // cellular even if reported unmetered
        assertFalse(allowsAutomaticOfflineMaps(true, true, false, true, true)) // mixed cellular
        assertFalse(allowsAutomaticOfflineMaps(true, true, false, false, false))
        assertFalse(allowsAutomaticOfflineMaps(true, true, false, false, true, constrained = true))
        assertFalse(allowsAutomaticOfflineMaps(false, true, false, false, true))
    }

    @Test
    fun verifiedRangesRecheckWifiAfterEveryTransferAndManualResumeStillWorks() = runTest {
        val keys = listOf(TileKey(3, 4, 2), TileKey(4, 9, 5))
        // Make adjacent tiles exceed the usual 1 MiB batching budget; the network
        // change must be witnessed between two real transfers, not two slices of one.
        val pngs = keys.map { key -> png(key).copyOf(600_000).also { it[18] = 2; it[22] = 2 } }
        val fixture = VerifiedRangeFixture("POL", "20261231", pngs, "[[3,2,4,4],[4,5,9,9]]", "[[3,1,600000],[4,1,600000]]")
        val headRange = "bytes=0-${fixture.head.size-1}"
        val firstRange = "bytes=${fixture.head.size}-${fixture.head.size+pngs[0].size-1}"
        val secondRange = "bytes=${fixture.head.size+pngs[0].size}-${fixture.file.size-1}"
        val asked = mutableListOf<String>()
        val sources = OfflineTileSources.reviewed(fixture.catalogue) {
            HttpClient(MockEngine(MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    val range = assertNotNull(request.headers[HttpHeaders.Range])
                    asked += range
                    respond(fixture.slice(range).also { if (range == firstRange) wifi = false },
                        HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, fixture.contentRange(range)))
                }
            }))
        }
        val regions = regions(Disk(), sources)
        regions.open()
        regions.follow(trips("POL")); advanceUntilIdle()
        assertEquals(listOf(headRange, firstRange), asked) // no second HTTP range on cellular
        assertEquals(OfflineRegionState.PARTIAL, regions.regionOf("POL")?.state)
        assertEquals(OfflineRegionFailure.WAITING_FOR_WIFI, regions.failures["POL"])
        regions.start("POL"); advanceUntilIdle() // explicit manual download is allowed
        assertEquals(listOf(headRange, firstRange, secondRange), asked)
        assertEquals(OfflineRegionState.READY, regions.regionOf("POL")?.state)
        assertNull(regions.failures["POL"])
    }

    @Test
    fun automaticRangesPauseWhenAppIsNotForegroundAndResumeWithTheSameConsent() = runTest {
        val keys = listOf(TileKey(3, 4, 2), TileKey(4, 9, 5))
        val pngs = keys.map { key -> png(key).copyOf(600_000).also { it[18] = 2; it[22] = 2 } }
        val fixture = VerifiedRangeFixture("POL", "20261231", pngs, "[[3,2,4,4],[4,5,9,9]]", "[[3,1,600000],[4,1,600000]]")
        val headRange = "bytes=0-${fixture.head.size-1}"
        val firstRange = "bytes=${fixture.head.size}-${fixture.head.size+pngs[0].size-1}"
        val secondRange = "bytes=${fixture.head.size+pngs[0].size}-${fixture.file.size-1}"
        val asked = mutableListOf<String>()
        val sources = OfflineTileSources.reviewed(fixture.catalogue) {
            HttpClient(MockEngine(MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    val range = assertNotNull(request.headers[HttpHeaders.Range])
                    asked += range
                    respond(fixture.slice(range).also { if (range == firstRange) foreground = false },
                        HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, fixture.contentRange(range)))
                }
            }))
        }
        val regions = regions(Disk(), sources)
        regions.open()
        foreground = false
        regions.follow(trips("POL")); advanceUntilIdle()
        assertTrue(asked.isEmpty(), "Wi-Fi alone cannot admit a background download")
        foreground = true
        regions.check(); advanceUntilIdle()
        assertEquals(listOf(headRange, firstRange), asked)
        assertEquals(OfflineRegionState.PARTIAL, regions.regionOf("POL")?.state)
        assertNull(regions.failures["POL"], "Intentional background pause is not a connection failure")
        regions.check(); advanceUntilIdle()
        assertEquals(listOf(headRange, firstRange), asked)
        foreground = true
        regions.check(); advanceUntilIdle()
        assertEquals(listOf(headRange, firstRange, secondRange), asked)
        assertEquals(OfflineRegionState.READY, regions.regionOf("POL")?.state)
        assertTrue(regions.automatic, "Pause must not change durable automatic consent")
    }

    @Test
    fun heldVerifiedHeaderCannotReserveRegionAfterAnotherHandleRevokes() = runTest {
        val tile = png(TileKey(3,4,2)).also { it[18] = 2; it[22] = 2 }
        val fixture = VerifiedRangeFixture("POL", "20261231", listOf(tile), "[[3,2,4,4]]", "[[3,1,${tile.size}]]")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val ranges = mutableListOf<String>()
        val sources = OfflineTileSources.reviewed(fixture.catalogue) {
            HttpClient(MockEngine(MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    val range = assertNotNull(request.headers[HttpHeaders.Range])
                    ranges += range
                    if (ranges.size == 1) { entered.complete(Unit); release.await() }
                    respond(fixture.slice(range), HttpStatusCode.PartialContent,
                        headersOf(HttpHeaders.ContentRange, fixture.contentRange(range)))
                }
            }))
        }
        val disk = Disk()
        val first = regions(disk, sources)
        first.open()
        val other = regions(disk, sources)
        other.open()
        first.follow(trips("POL"))
        entered.await()
        other.automatic(false)
        release.complete(Unit)
        advanceUntilIdle()
        assertNull(first.regionOf("POL"))
        assertTrue(disk.tiles.isEmpty())
        assertEquals(1, ranges.size)
        first.start("POL"); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, first.regionOf("POL")?.state)
    }

    @Test
    fun verifiedRangeCompletionCannotMarkReadyAfterRevocationDuringDurableTileReceipt() = runTest {
        val tile = png(TileKey(3,4,2)).also { it[18] = 2; it[22] = 2 }
        val fixture = VerifiedRangeFixture("POL", "20261231", listOf(tile), "[[3,2,4,4]]", "[[3,1,${tile.size}]]")
        val entered = CompletableDeferred<Unit>()
        val releaseRange = CompletableDeferred<Unit>()
        val releasePersistence = CompletableDeferred<Unit>()
        val disk = Disk()
        val ranges = mutableListOf<String>()
        fun newSources() = OfflineTileSources.reviewed(fixture.catalogue) {
            HttpClient(MockEngine(MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler { request ->
                    val range = assertNotNull(request.headers[HttpHeaders.Range])
                    ranges += range
                    if (ranges.size == 2) {
                        entered.complete(Unit); releaseRange.await()
                        disk.holdPersistence = releasePersistence
                    }
                    respond(fixture.slice(range), HttpStatusCode.PartialContent,
                        headersOf(HttpHeaders.ContentRange, fixture.contentRange(range)))
                }
            }))
        }
        val sources = newSources()
        val first = regions(disk, sources)
        first.open()
        val other = regions(disk, sources)
        other.open()
        first.follow(trips("POL"))
        entered.await()
        releaseRange.complete(Unit)
        runCurrent() // final range accepted, but store.finish is held at its durable receipt
        assertEquals(1, disk.tiles.size)
        assertEquals(OfflineRegionState.PARTIAL, first.regionOf("POL")?.state)
        other.automatic(false)
        releasePersistence.complete(Unit)
        advanceUntilIdle()
        assertEquals(OfflineRegionState.PARTIAL, first.regionOf("POL")?.state)
        assertTrue(first.drawable().isEmpty())
        // A cold launch constructs a new source/reader, unlike a second handle in the same process.
        assertEquals(2, ranges.size)
        val restarted = regions(disk, newSources())
        restarted.open()
        assertEquals(OfflineRegionState.PARTIAL, restarted.regionOf("POL")?.state)
        assertFalse(restarted.automatic)
        restarted.start("POL"); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, restarted.regionOf("POL")?.state)
        assertEquals(3, ranges.size) // manual resume revalidates the header, not the intact saved tile
        assertEquals(ranges.first(), ranges.last())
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
    fun automaticChoiceDoesNotStartNetworkUntilDurableReceipt() = runTest {
        val disk = Disk()
        val provider = Provider()
        val manager = regions(disk, provider.source)
        manager.open()
        manager.automatic(false); advanceUntilIdle()
        manager.follow(trips("JPN")); advanceUntilIdle()
        val hold = CompletableDeferred<Unit>()
        disk.holdPersistence = hold
        manager.automatic(true); runCurrent()
        manager.check(); runCurrent()
        assertTrue(manager.automatic)
        assertEquals(0, provider.heads)
        assertTrue(provider.asked.isEmpty())
        hold.complete(Unit)
        advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, manager.regionOf("JPN")?.state)
        assertEquals(1, provider.heads)
    }

    @Test
    fun aMissingChoiceReceiptOnAnExistingOwnerNeverRestoresTheAutomaticDefault() = runTest {
        val disk = Disk()
        val provider = Provider()
        val fresh = regions(disk, provider.source)
        fresh.open()
        assertTrue(fresh.automatic)
        assertTrue("tripventory.regions.choices.manifest" in disk.values)
        fresh.automatic(false); advanceUntilIdle()
        fresh.start("CHE"); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, fresh.regionOf("CHE")?.state)

        // Simulate storage losing the preference manifest, not the owner or maps.
        disk.values.remove("tripventory.regions.choices.manifest")
        val restarted = regions(disk, provider.source)
        restarted.open()
        assertFalse(restarted.automatic)
        assertEquals(OfflineRegionState.READY, restarted.regionOf("CHE")?.state)
        val headsBefore = provider.heads
        restarted.follow(trips("JPN")); advanceUntilIdle()
        assertEquals(headsBefore, provider.heads)
        restarted.start("PRT"); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, restarted.regionOf("PRT")?.state)
        assertEquals(headsBefore + 1, provider.heads)
        restarted.automatic(true); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, restarted.regionOf("JPN")?.state)
        assertEquals(headsBefore + 2, provider.heads)
        val confirmed = regions(disk, provider.source)
        confirmed.open()
        assertTrue(confirmed.automatic)
    }

    @Test
    fun losingTheEnableReceiptAndRestartingStillRequiresExplicitOptIn() = runTest {
        val disk = Disk()
        val provider = Provider()
        val manager = regions(disk, provider.source)
        manager.open()
        manager.automatic(false); advanceUntilIdle()
        manager.follow(trips("JPN")); advanceUntilIdle()
        val held = CompletableDeferred<Unit>()
        disk.holdPersistence = held
        manager.automatic(true); runCurrent()
        disk.lostLater += "tripventory.regions.choices.manifest"
        held.complete(Unit); advanceUntilIdle()
        assertFalse(manager.automatic)
        assertEquals(0, provider.heads)
        val restarted = regions(disk, provider.source)
        restarted.open()
        assertFalse(restarted.automatic)
        restarted.follow(trips("JPN")); advanceUntilIdle()
        assertEquals(0, provider.heads)
        restarted.automatic(true); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, restarted.regionOf("JPN")?.state)
        assertEquals(1, provider.heads)
    }

    @Test
    fun failingTheReplacementCannotRestoreARevokedAutomaticGrantOnRestart() = runTest {
        val disk = Disk()
        val provider = Provider()
        val manager = regions(disk, provider.source)
        manager.open()
        assertTrue(manager.automatic)
        disk.refuse = { "tripventory.regions.choices" in it }
        manager.automatic(false); advanceUntilIdle()
        assertFalse(manager.automatic)
        assertFalse("tripventory.regions.choices.manifest" in disk.values)
        disk.refuse = { false }
        val restarted = regions(disk, provider.source)
        restarted.open()
        assertFalse(restarted.automatic)
        restarted.follow(trips("JPN")); advanceUntilIdle()
        assertEquals(0, provider.heads)
        restarted.automatic(true); advanceUntilIdle()
        assertEquals(1, provider.heads)
        assertEquals(OfflineRegionState.READY, restarted.regionOf("JPN")?.state)
    }

    @Test
    fun refusingEveryBlobDeletionStillCannotRestoreThePriorGrant() = runTest {
        val disk = Disk()
        val provider = Provider()
        val manager = regions(disk, provider.source)
        manager.open()
        assertTrue(manager.automatic)
        val old = disk.values.toMap()
        val oldFence = disk.fenceToken
        disk.refuseRemove = { "tripventory.regions.choices" in it }
        manager.automatic(false)
        assertTrue(disk.fenceToken != oldFence) // before any async job executes
        advanceUntilIdle()
        assertEquals(old, disk.values)
        assertTrue(manager.choicePersistenceFailed)
        val restarted = regions(disk, provider.source)
        restarted.open()
        assertFalse(restarted.automatic)
        restarted.follow(trips("JPN")); advanceUntilIdle()
        assertEquals(0, provider.heads)
        disk.refuseRemove = { false }
        restarted.automatic(true); advanceUntilIdle()
        assertEquals(1, provider.heads)
        assertFalse(restarted.choicePersistenceFailed)
    }

    @Test
    fun supersedingDisableFencesHeldEnableBeforeItsReceiptOrProcessDeath() = runTest {
        val disk = Disk()
        val provider = Provider()
        val manager = regions(disk, provider.source)
        manager.open()
        manager.automatic(false); advanceUntilIdle()
        val hold = CompletableDeferred<Unit>()
        disk.holdPersistence = hold
        manager.automatic(true); runCurrent()
        // The blob write is pending, but its new value has reached the test store.
        val oldEnableBlob = disk.values.toMap()
        val oldEnableToken = disk.fenceToken
        manager.automatic(false)
        assertTrue(disk.fenceToken != oldEnableToken)
        // Model termination before either receipt completes: restart from the old
        // enabled blob and the independently committed newer intent.
        val crashed = Disk().also { it.values.putAll(oldEnableBlob); it.fenceToken = disk.fenceToken }
        val restarted = regions(crashed, provider.source)
        restarted.open()
        assertFalse(restarted.automatic)
        restarted.follow(trips("JPN")); advanceUntilIdle()
        assertEquals(0, provider.heads)
        hold.complete(Unit); advanceUntilIdle()
        assertFalse(manager.automatic)
        assertEquals(0, provider.heads)
    }

    @Test
    fun completeStorageRefusalDoesNotClaimThatTheChoiceWasPersisted() = runTest {
        val disk = Disk()
        val provider = Provider()
        val manager = regions(disk, provider.source)
        manager.open()
        val oldFence = disk.fenceToken
        disk.refuseFence = true
        disk.refuseRemove = { true }
        disk.refuse = { true }
        manager.automatic(false); advanceUntilIdle()
        assertEquals(oldFence, disk.fenceToken)
        assertTrue(manager.choicePersistenceFailed)
        assertFalse(manager.automatic)
        manager.follow(trips("JPN")); advanceUntilIdle()
        assertEquals(0, provider.heads)
        // Both stores are unavailable; no code can promise a durable change.
        // Confirm recovery through a new explicit intent once storage returns.
        disk.refuseFence = false; disk.refuseRemove = { false }; disk.refuse = { false }
        manager.automatic(false); advanceUntilIdle()
        val restarted = regions(disk, provider.source)
        restarted.open()
        assertFalse(restarted.automatic)
        assertFalse(restarted.choicePersistenceFailed)
    }

    @Test
    fun anotherHandleRevokingTheChoiceStopsStaleAutomaticAdmission() = runTest {
        val disk = Disk()
        val provider = Provider()
        val first = regions(disk, provider.source)
        first.open()
        val second = regions(disk, provider.source)
        second.open()
        assertTrue(first.automatic && second.automatic)
        second.automatic(false)
        first.follow(trips("JPN")); advanceUntilIdle()
        assertFalse(first.automatic)
        assertTrue(first.choicePersistenceFailed)
        assertEquals(0, provider.heads)
        assertFalse(second.automatic)
        assertFalse(second.choicePersistenceFailed)
    }

    @Test
    fun anotherOwnerRotatesTheFenceAndCannotReviveAnOldReceipt() = runTest {
        val disk = Disk()
        val provider = Provider()
        val first = regions(disk, provider.source)
        first.open()
        val previous = disk.fenceToken
        first.erase()
        val next = regions(disk, provider.source, owner = "synthetic-b")
        next.open()
        assertTrue(disk.fenceToken != previous)
        assertTrue(next.automatic)
        assertFalse(first.automatic)
        first.automatic(true)
        assertFalse(first.automatic)
        assertTrue(next.automatic)
    }

    @Test
    fun failedOrSupersededAutomaticChoiceCannotAuthorizeNetwork() = runTest {
        val disk = Disk()
        val provider = Provider()
        val manager = regions(disk, provider.source)
        manager.open()
        manager.automatic(false); advanceUntilIdle()
        manager.follow(trips("JPN")); advanceUntilIdle()

        val failed = CompletableDeferred<Unit>()
        disk.holdPersistence = failed
        manager.automatic(true); runCurrent()
        disk.lostLater += "tripventory.regions.choices.manifest"
        failed.complete(Unit); advanceUntilIdle()
        assertFalse(manager.automatic)
        assertEquals(0, provider.heads)
        assertEquals(OfflineRegionFailure.STORAGE_FULL, manager.failures["JPN"])

        // Re-enable, then disable while the enable receipt is still pending.
        val hold = CompletableDeferred<Unit>()
        disk.holdPersistence = hold
        manager.automatic(true); runCurrent()
        manager.automatic(false); runCurrent()
        hold.complete(Unit); advanceUntilIdle()
        manager.check(); advanceUntilIdle()
        assertFalse(manager.automatic)
        assertEquals(0, provider.heads)
        assertTrue(provider.asked.isEmpty())
        val restarted = regions(disk, provider.source)
        restarted.open()
        assertFalse(restarted.automatic)
        // The confirmed retry clears only the earlier preference receipt failure.
        manager.automatic(true); advanceUntilIdle()
        assertEquals(OfflineRegionState.READY, manager.regionOf("JPN")?.state)
        assertEquals(1, provider.heads)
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
    fun corruptSameOwnerIndexFailsClosedUntilExplicitErase() = runTest {
        val disk = Disk()
        val provider = Provider()
        val first = regions(disk, provider.source)
        first.open(); first.start("CHE"); advanceUntilIdle()
        disk.values.keys.filter { "index" in it && !it.endsWith("manifest") }.forEach { disk.values[it] = "[]x" }
        val before = disk.values.toMap()
        val second = regions(disk, provider.source)
        assertFailsWith<IllegalStateException> { second.open() }
        assertEquals(before, disk.values)
        assertTrue(second.drawable().isEmpty())
        second.erase()
        assertTrue(disk.values.isEmpty())
    }

    @Test
    fun transientOwnerOrChoiceReadNeverErasesSameOwnerData() = runTest {
        val disk = Disk()
        val provider = Provider()
        val first = regions(disk, provider.source)
        first.open(); first.start("CHE"); first.automatic(false); advanceUntilIdle()
        val before = disk.values.toMap()
        for (failKey in listOf(
            "tripventory.regions.index.manifest",
            "tripventory.regions.choices.manifest",
            before.keys.first { "index" in it && !it.endsWith("manifest") },
        )) {
            disk.failRead = { it == failKey }
            val second = regions(disk, provider.source)
            assertFailsWith<IllegalStateException> { second.open() }
            assertEquals(before, disk.values)
            assertTrue(second.drawable().isEmpty())
        }
        disk.failRead = { false }
        disk.values["tripventory.regions.choices.manifest"] = "broken"
        val corrupt = regions(disk, provider.source)
        assertFailsWith<IllegalStateException> { corrupt.open() }
        assertTrue(corrupt.drawable().isEmpty())
        disk.values.clear()
        disk.values.putAll(before)
        val recovered = regions(disk, provider.source)
        recovered.open()
        assertEquals(first.regions, recovered.regions)
        assertFalse(recovered.automatic)
    }

    @Test
    fun eraseWaitsForDetachedChoiceAndCancelsDownloadBeforeAllowingNewOwner() = runTest {
        val disk = Disk()
        val provider = Provider()
        val first = regions(disk, provider.source)
        first.open(); first.start("CHE"); advanceUntilIdle()
        val saved = first.regions.single()
        val heldResponse = CompletableDeferred<ByteArray>()
        provider.respond = { TileFetchResult.Ok(heldResponse.await()) }
        first.start("PRT")
        runCurrent()
        assertTrue(first.busy)
        val holdChoice = CompletableDeferred<Unit>()
        disk.holdPersistence = holdChoice
        first.automatic(false)
        runCurrent()
        assertTrue(disk.values.keys.any { it.startsWith("tripventory.regions.choices") })
        val erasing = launch { first.erase() }
        runCurrent()
        assertTrue(first.closed)
        assertFalse(erasing.isCompleted)
        assertNull(first.readTile(saved, TilePlan(saved.runs).keys().first()))
        first.start("NOR"); first.follow(trips("JPN")); first.automatic(true); first.delete("CHE")
        holdChoice.complete(Unit)
        advanceUntilIdle()
        assertTrue(erasing.isCompleted)
        assertTrue(disk.values.isEmpty())
        val next = regions(disk, provider.source, owner = "synthetic-b")
        next.open()
        assertTrue(next.regions.isEmpty() && next.automatic)
        val nextState = disk.values.toMap()
        heldResponse.complete(ByteArray(1))
        first.start("NOR"); first.automatic(false); first.follow(trips("JPN")); first.check()
        advanceUntilIdle()
        assertEquals(nextState, disk.values)
    }

    @Test
    fun failedEraseRetiresOldUiAndRetryRemovesEveryOrphan() = runTest {
        val disk = Disk()
        val region = regions(disk, Provider().source)
        region.open(); region.start("CHE"); advanceUntilIdle()
        val saved = region.regions.single()
        disk.values["unreachable-old-generation"] = "private synthetic choice"
        disk.failErase = true
        assertFailsWith<IllegalStateException> { region.erase() }
        assertTrue(region.closed)
        assertTrue(region.drawable().isEmpty())
        assertNull(region.readTile(saved, TilePlan(saved.runs).keys().first()))
        val before = disk.values.toMap()
        region.start("PRT"); region.automatic(true); region.follow(trips("NOR")); region.delete("CHE")
        advanceUntilIdle()
        assertEquals(before, disk.values)
        disk.failErase = false
        region.erase()
        assertTrue(disk.values.isEmpty())
    }

    @Test
    fun otherTabEpochRetiresOldMapAndCachedPixelsBeforeAnyNewWrite() = runTest {
        val disk = Disk()
        val provider = Provider()
        val old = regions(disk, provider.source)
        old.open(); old.start("CHE"); advanceUntilIdle()
        val saved = old.regions.single()
        val key = TilePlan(saved.runs).keys().first()
        val tiles = OfflineRegionTiles(old, decode = { it.decodeToString(33) }, sizeOf = { 4L }, scope = this,
            clockMs = { clock.toEpochMilliseconds() }, budget = ImageBudget(10_000_000))
        tiles.show(listOf(key), old.drawable()); advanceUntilIdle()
        assertNotNull(tiles.peek(key))
        assertFalse(old.epochReloadRequired)
        disk.epochCurrent = false
        assertTrue(old.closed)
        assertTrue(old.epochReloadRequired)
        assertTrue(old.regions.isEmpty() && old.trips.isEmpty())
        val before = disk.values.toMap()
        assertNull(old.source())
        assertNull(old.readTile(saved, key))
        assertTrue(old.drawable().isEmpty())
        assertNull(tiles.peek(key))
        assertTrue(tiles.creditsOf(listOf(key)).isEmpty())
        old.start("PRT"); old.automatic(true); old.follow(trips("JPN")); old.check(); old.delete("CHE")
        advanceUntilIdle()
        assertEquals(before, disk.values)
        tiles.close()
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
        disk.blobs["tripventory.regions.${region.slot}.${plan.indexOf(saved)}"] = "damaged".encodeToByteArray()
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
        clock -= 8.days
        regions.erase()
        assertNull(tiles.peek(saved.parent()))
        assertTrue(tiles.creditsOf(listOf(saved.parent())).isEmpty())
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
