package io.tripventory.shared.offline

import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverviewCacheRecoveryTest {
    private class Storage : OfflineCacheStorage {
        val values = mutableMapOf<String, String>()
        var refuseWritesFor: String? = null
        var refuseDeletesFor: String? = null
        var holdNextMarker = false
        var holdNextPayloadFor: String? = null
        var hideManifestFor: String? = null
        private var holdFlush = false
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        override fun getStringOrNull(key: String) = if (key.endsWith(".manifest") &&
            hideManifestFor?.let(key::contains) == true) null else values[key]
        override fun putString(key: String, value: String) {
            if (refuseWritesFor?.let(key::contains) == true) error("test write refusal")
            values[key] = value
            if (key.endsWith(".manifest") && hideManifestFor?.let(key::contains) == true) hideManifestFor = null
            if (holdNextPayloadFor?.let(key::contains) == true) {
                holdNextPayloadFor = null
                holdFlush = true
            }
            if (holdNextMarker && key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) {
                holdNextMarker = false
                holdFlush = true
            }
        }
        override fun remove(key: String) {
            if (refuseDeletesFor?.let(key::contains) == true) error("test removal refusal")
            values.remove(key)
        }
        override suspend fun awaitPersistence() {
            if (holdFlush) {
                holdFlush = false
                entered.complete(Unit)
                release.await()
            }
        }
    }

    private val codec = OverviewStatsDto.serializer()
    private val a = "overview_stats_v3_2020"
    private val b = "overview_stats_v3_2021"
    private val c = "overview_stats_v3_through_2022"
    private val orphan = "overview_stats_v3_1999"
    private val fresh = OverviewStatsDto(year = 2020, flights = 7)
    private fun identity(key: String) = OverviewReadIdentity.Stats(when {
        key.endsWith("_all") -> io.tripventory.shared.domain.analytics.AnalyticsPeriod.Lifetime
        "_through_" in key -> io.tripventory.shared.domain.analytics.AnalyticsPeriod.Through(key.substringAfterLast('_').toInt())
        else -> io.tripventory.shared.domain.analytics.AnalyticsPeriod.Year(key.substringAfterLast('_').toInt())
    })
    private suspend fun grant(cache: OfflineReadCache, key: String = a, dto: OverviewStatsDto = fresh,
        current: () -> Boolean = { true }) = cache.grantOverviewStats(cache.beginOverviewRead(identity(key)), dto, current)

    private suspend fun kotlinx.coroutines.test.TestScope.saveOwned(cache: OfflineReadCache, key: String, value: OverviewStatsDto,
        owner: () -> Boolean = { true }) = cache.persistOwnedOverview(cache.beginOverviewRead(identity(key)), value, owner) { observe ->
        backgroundScope.launch { observe() }
    }

    @Test
    fun `ordinary unindexed period waits for exact tombstone legacy and index but not a later unrelated queue`() = runTest {
        val namespace = "overview-exact-retirement"
        val period = a
        val root = "tripventory.store.cache.$namespace.$period"
        val indexRoot = "tripventory.store.cache.$namespace.${OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS}"
        val single = "tripventory.cache.$namespace.$period"
        val primary = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            val receipts = mutableListOf<Set<String>>()
            val legacyWitnesses = mutableListOf<String?>()
            val entered = CompletableDeferred<Unit>()
            val first = CompletableDeferred<Unit>()
            var fullQueueWaited = false
            var dropSingle = false
            var rejectIndex = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                fullQueueWaited = true
                error("Unrelated later storage writes must not block exact Overview publication")
            }
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? {
                receipts += keys
                if (keys.any { it == "$root.manifest" }) {
                    entered.complete(Unit)
                    first.await()
                }
                if (keys.size == 1 && keys.single().startsWith("tripventory.cache.")) {
                    if (dropSingle) values.remove(keys.single())
                    legacyWitnesses += values[keys.single()]
                }
                return !rejectIndex || "$indexRoot.manifest" !in keys
            }
        }
        val fallback = Storage()
        val stale = OverviewStatsDto(year = 2020, flights = 99)
        assertEquals(LocalWriteResult.Stored, ChunkedLocalStore(primary, root).write(Json.encodeToString(codec, stale)))
        fallback.putString(single, Json.encodeToString(codec, stale))
        val cache = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        val pending = async { saveOwned(cache, period, fresh) }
        primary.entered.await()
        assertFalse(pending.isCompleted)
        assertNull(cache.load(period, codec))
        assertTrue(period !in cache.overviewPeriodKeys())
        primary.first.complete(Unit)
        assertEquals(LocalWriteResult.Stored, pending.await())
        assertFalse(primary.fullQueueWaited)
        assertTrue(primary.receipts.any { "$root.manifest" in it && it.any { key -> key.startsWith("$root.g") } })
        assertTrue(primary.receipts.any { it == setOf(single) })
        assertTrue(primary.receipts.any { "$indexRoot.manifest" in it && it.any { key -> key.startsWith("$indexRoot.g") } })
        assertEquals(listOf<String?>("null"), primary.legacyWitnesses)
        assertNull(primary.getStringOrNull(single), "Fresh publication retires the legacy primary key")
        assertNull(fallback.getStringOrNull(single), "Fresh publication retires the legacy fallback key")
        assertEquals(fresh, cache.load(period, codec))

        // Receipt completion without the actual legacy tombstone is not proof
        // of retirement: a failed async write can have left old physical bytes.
        primary.dropSingle = true
        assertTrue(saveOwned(cache, b, OverviewStatsDto(year = 2021)) is LocalWriteResult.Failed)
        assertTrue(b !in cache.overviewPeriodKeys())
        assertNull(cache.load(b, codec))
        primary.dropSingle = false
        primary.rejectIndex = true
        assertEquals(LocalWriteResult.Failed("period-index-receipt"), saveOwned(cache, b, OverviewStatsDto(year = 2021)))
        assertNull(cache.load(b, codec), "An unconfirmed index may not publish a fresh payload")
        assertFalse(primary.fullQueueWaited)
    }

    @Test
    fun `ordinary index notices wait for exact receipt and cannot overwrite a newer failure or retired owner`() = runTest {
        for (scenario in listOf("success", "failed", "newer-quota", "owner", "cleanup", "denial")) {
            val namespace = "overview-index-notice-$scenario"
            val indexKey = OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS
            val prefix = "tripventory.store.cache.$namespace.$indexKey"
            val gate = CompletableDeferred<Boolean>()
            val entered = CompletableDeferred<Unit>()
            val storage = object : OfflineCacheStorage {
                val values = mutableMapOf<String, String>()
                override fun getStringOrNull(key: String) = values[key]
                override fun putString(key: String, value: String) { values[key] = value }
                override fun remove(key: String) { values.remove(key) }
                override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? {
                    // A distinct retirement/single-key receipt is acknowledged immediately; the index still needs its exact manifest and chunks.
                    if (keys.none { it.startsWith("$prefix.") }) return true
                    assertTrue("$prefix.manifest" in keys)
                    assertTrue(keys.any { it.startsWith("$prefix.g") })
                    entered.complete(Unit)
                    return gate.await()
                }
            }
            val indexEvents = mutableListOf<LocalWriteResult>()
            var owner = true
            val cache = OfflineReadCache(storage, namespace, onSave = { eventKey, result ->
                if (eventKey == indexKey) indexEvents += result
            })
            val publish = async { cache.saveOverviewPeriod(a, codec, fresh) { owner } }
            entered.await()
            assertFalse(publish.isCompleted)
            assertTrue(indexEvents.isEmpty(), "Enqueue is not confirmed storage: $scenario")
            assertNull(cache.load(a, codec))
            when (scenario) {
                "newer-quota" -> io.tripventory.shared.offline.store.OfflineStorageProvider.reportDeferredFailure(
                    "$prefix.manifest", LocalWriteResult.QuotaExceeded)
                "owner" -> owner = false
                "cleanup" -> cache.clearAll()
                "denial" -> {
                    launch { cache.resolvePrivateRead(OVERVIEW_READ_SCOPE, cache.beginPrivateRead(OVERVIEW_READ_SCOPE),
                        false, listOf(a)) }
                    runCurrent()
                    assertTrue(cache.privateReadDenied(OVERVIEW_READ_SCOPE))
                }
            }
            gate.complete(scenario != "failed")
            val result = publish.await()
            when (scenario) {
                "success" -> {
                    assertEquals(LocalWriteResult.Stored, result)
                    assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), indexEvents)
                    assertEquals(fresh, cache.load(a, codec))
                }
                "newer-quota" -> {
                    assertEquals(LocalWriteResult.Stored, result)
                    assertEquals(listOf<LocalWriteResult>(LocalWriteResult.QuotaExceeded), indexEvents)
                }
                "failed" -> {
                    assertEquals(LocalWriteResult.Failed("period-index"), result)
                    assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Failed("period-index-receipt")), indexEvents)
                    assertNull(cache.load(a, codec))
                }
                else -> {
                    assertTrue(result is LocalWriteResult.Failed, scenario)
                    assertTrue(indexEvents.isEmpty(), "Retired owner/denial cannot publish a receipt notice: $scenario")
                    assertNull(cache.load(a, codec))
                }
            }
        }
    }

    @Test
    fun `ordinary index receipt cannot block authorized timeline or denial`() = runTest {
        val namespace = "overview-stalled-index"
        val indexRoot = "tripventory.store.cache.$namespace.${OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS}"
        val entered = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Boolean>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? {
                if ("$indexRoot.manifest" in keys) {
                    entered.complete(Unit)
                    return never.await()
                }
                return true
            }
        }
        val cache = OfflineReadCache(storage, namespace)
        val pending = async { cache.saveOverviewPeriod(a, codec, fresh) }
        entered.await()
        val timeline = OfflineReadCache.KEY_VISIT_TIMELINE
        val read = async { cache.grantVisitTimeline(cache.beginPrivateRead(timeline), emptyList()) }
        runCurrent()
        assertTrue(read.isCompleted)
        assertTrue(read.await())
        val denial = async { cache.resolvePrivateRead(timeline, cache.beginPrivateRead(timeline), false) }
        runCurrent()
        assertTrue(denial.isCompleted)
        assertTrue(denial.await())
        assertTrue(cache.privateReadDenied(timeline))
        advanceTimeBy(4_001)
        assertEquals(LocalWriteResult.Failed("period-index"), pending.await())
        assertNull(cache.load(a, codec))
    }

    @Test
    fun `global refusal requires exact fresh period and durable retirement of every indexed source`() = runTest {
        val namespace = "overview-denied-recovery"
        val primary = Storage()
        val fallback = Storage()
        val original = OfflineReadCache(primary, namespace)
        assertEquals(LocalWriteResult.Stored, original.saveOverviewPeriod(a, codec, OverviewStatsDto(year = 2020, flights = 1)))
        assertEquals(LocalWriteResult.Stored, original.saveOverviewPeriod(b, codec, OverviewStatsDto(year = 2021, flights = 2)))
        assertEquals(LocalWriteResult.Stored, OfflineReadCache(fallback, namespace)
            .saveOverviewPeriod(c, codec, OverviewStatsDto(through = 2022, flights = 3)))
        val orphanStore = ChunkedLocalStore(primary, "tripventory.store.cache.$namespace.$orphan")
        assertEquals(LocalWriteResult.Stored, orphanStore.write(Json.encodeToString(codec, OverviewStatsDto(year = 1999, flights = 99))))
        val cache = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        primary.refuseDeletesFor = b
        assertTrue(cache.resolvePrivateRead(OVERVIEW_READ_SCOPE, cache.beginPrivateRead(OVERVIEW_READ_SCOPE),
            false, cache.overviewPeriodKeys().toList()))
        // A surviving physical older payload is not a readable private cache.
        assertNull(cache.load(b, codec))
        assertNull(cache.load(c, codec))
        assertNull(cache.load(orphan, codec))
        assertFalse(cache.resolvePrivateRead(OVERVIEW_READ_SCOPE, cache.beginPrivateRead(OVERVIEW_READ_SCOPE), true))
        assertFalse(cache.resolvePrivateRead(a, cache.beginPrivateRead(a), true))
        assertTrue(cache.save(a, codec, fresh) is LocalWriteResult.Failed)
        assertEquals(OverviewReadGrant.Rejected, grant(cache, b, fresh))
        primary.refuseWritesFor = b
        assertEquals(OverviewReadGrant.Rejected, grant(cache))
        val deniedCold = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertTrue(deniedCold.privateReadDenied(OVERVIEW_READ_SCOPE))
        assertNull(deniedCold.load(a, codec))
        assertNull(deniedCold.load(b, codec))
        assertNull(deniedCold.load(c, codec))
        primary.refuseDeletesFor = null
        primary.refuseWritesFor = null
        assertEquals(OverviewReadGrant.Recovered, grant(deniedCold))
        val reopened = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertFalse(reopened.privateReadDenied(OVERVIEW_READ_SCOPE))
        assertEquals(fresh, reopened.load(a, codec))
        assertNull(reopened.load(b, codec))
        assertNull(reopened.load(c, codec))
        assertNull(reopened.load(orphan, codec))
        assertTrue(reopened.overviewPeriodKeys().containsAll(setOf(a, b, c)))
        assertEquals("null", ChunkedLocalStore(primary, "tripventory.store.cache.$namespace.$b").read())
        assertEquals("null", ChunkedLocalStore(fallback, "tripventory.store.cache.$namespace.$c").read())
        assertNull(OfflineReadCache(fallback, namespace).load(c, codec))
        // A failed optimistic manifest can disappear from the live platform view
        // while the actual old unindexed generation survives a cold reopen.
        primary.hideManifestFor = orphan
        primary.refuseWritesFor = orphan
        primary.refuseDeletesFor = orphan
        val newOrphan = OverviewStatsDto(year = 1999, flights = 9)
        assertTrue(saveOwned(reopened, orphan, newOrphan) is LocalWriteResult.Failed)
        primary.hideManifestFor = null
        val failedCold = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertTrue(orphan !in failedCold.overviewPeriodKeys())
        assertNull(failedCold.load(orphan, codec))
        assertEquals(OverviewStatsDto(year = 1999, flights = 99),
            Json.decodeFromString(codec, checkNotNull(orphanStore.read())))
        primary.refuseWritesFor = null
        primary.refuseDeletesFor = null
        assertEquals(LocalWriteResult.Stored, saveOwned(failedCold, orphan, newOrphan))
        val freshCold = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertTrue(orphan in freshCold.overviewPeriodKeys())
        assertEquals(newOrphan, freshCold.load(orphan, codec))
    }

    @Test
    fun `period only grant does not clear unrelated period denial or rewrite ordinary data`() = runTest {
        val storage = Storage()
        val cache = OfflineReadCache(storage, "overview-one-period")
        val unrelated = OverviewStatsDto(year = 2021, flights = 2)
        assertEquals(LocalWriteResult.Stored, cache.saveOverviewPeriod(a, codec, OverviewStatsDto(year = 2020)))
        assertEquals(LocalWriteResult.Stored, cache.saveOverviewPeriod(b, codec, unrelated))
        assertEquals(OverviewReadGrant.Ordinary, grant(cache))
        assertTrue(cache.resolvePrivateRead(a, cache.beginPrivateRead(a), false, listOf(a)))
        assertFalse(cache.resolvePrivateRead(a, cache.beginPrivateRead(a), true))
        assertNull(cache.load(a, codec))
        assertEquals(unrelated, cache.load(b, codec))
        assertEquals(LocalWriteResult.Stored, cache.saveOverviewPeriod(c, codec, OverviewStatsDto(through = 2022)))
        assertTrue(cache.resolvePrivateRead(c, cache.beginPrivateRead(c), false, listOf(c)))
        assertEquals(OverviewReadGrant.Recovered, grant(cache))
        val reopened = OfflineReadCache(storage, "overview-one-period")
        assertFalse(reopened.privateReadDenied(a))
        assertEquals(fresh, reopened.load(a, codec))
        assertEquals(unrelated, reopened.load(b, codec))
        assertTrue(reopened.privateReadDenied(c))
        assertNull(reopened.load(c, codec))
    }

    @Test
    fun `retired owner during final overview marker confirmation cannot authorize fresh or old figures`() = runTest {
        val storage = Storage()
        val cache = OfflineReadCache(storage, "overview-held-owner")
        assertEquals(LocalWriteResult.Stored, cache.saveOverviewPeriod(a, codec, OverviewStatsDto(year = 2020)))
        assertTrue(cache.resolvePrivateRead(OVERVIEW_READ_SCOPE, cache.beginPrivateRead(OVERVIEW_READ_SCOPE), false, listOf(a)))
        storage.holdNextMarker = true
        var current = true
        val pending = async { grant(cache, current = { current }) }
        storage.entered.await()
        current = false
        storage.release.complete(Unit)
        assertEquals(OverviewReadGrant.Rejected, pending.await())
        val reopened = OfflineReadCache(storage, "overview-held-owner")
        assertTrue(reopened.privateReadDenied(OVERVIEW_READ_SCOPE))
        assertNull(reopened.load(a, codec))
        assertEquals(OverviewReadGrant.Recovered, grant(reopened))
        assertEquals(fresh, OfflineReadCache(storage, "overview-held-owner").load(a, codec))
    }

    @Test
    fun `late ordinary tombstone receipt does not block unrelated refusal or report a failed copy`() = runTest {
        val primary = Storage()
        val events = mutableListOf<LocalWriteResult>()
        val cache = OfflineReadCache(MigratingStorage(primary, Storage()), "late-retirement",
            onSave = { key, result -> if (key == a) events += result })
        primary.holdNextPayloadFor = a
        val publish = async { saveOwned(cache, a, fresh) }
        primary.entered.await()
        advanceTimeBy(2_100)
        runCurrent()
        assertTrue(events.isEmpty())
        assertNull(cache.load(a, codec))
        val scope = OfflineReadCache.KEY_TOP_SIGHTS
        val refuse = async { cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false, listOf(scope)) }
        runCurrent()
        assertTrue(refuse.isCompleted, "A pending browser receipt must not hold the denial mutex")
        primary.release.complete(Unit)
        assertEquals(LocalWriteResult.Stored, publish.await())
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), events)
        assertEquals(fresh, cache.load(a, codec))
        assertTrue(cache.privateReadDenied(scope))
    }

    @Test
    fun `late retirement observes the same receipt and cannot expose an orphan for a retired owner`() = runTest {
        for (scenario in listOf("success", "denial", "owner", "rejected")) {
            val namespace = "late-retirement-background-$scenario"
            val root = "tripventory.store.cache.$namespace.$a"
            val entered = CompletableDeferred<Unit>()
            val receipt = CompletableDeferred<Boolean>()
            var held: Set<String>? = null
            val primary = object : OfflineCacheStorage by InMemoryCacheStorage() {
                override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                    if ("$root.manifest" in keys && (held == null || held == keys)) {
                        held = keys
                        entered.complete(Unit)
                        return receipt.await()
                    }
                    return true
                }
            }
            val events = mutableListOf<LocalWriteResult>()
            val cache = OfflineReadCache(MigratingStorage(primary, Storage()), namespace,
                onSave = { key, result -> if (key == a) events += result })
            var owner = true
            val publish = async { cache.persistOwnedOverview(cache.beginOverviewRead(identity(a)), fresh, { owner }) { observe -> backgroundScope.launch { observe() } } }
            entered.await()
            val physical = ChunkedLocalStore(primary, root)
            assertEquals("null", physical.read())
            val manifest = primary.getStringOrNull("$root.manifest")
            advanceTimeBy(4_000)
            runCurrent()
            assertEquals(LocalWriteResult.Failed("period-receipt-unconfirmed"), publish.await())
            assertTrue(events.isEmpty(), "Pending receipt must not be reported as a durable failure")
            assertTrue(cache.overviewUnconfirmed.value.isNotEmpty())
            assertNull(cache.load(a, codec))
            assertTrue(a !in cache.overviewPeriodKeys())
            assertEquals(manifest, primary.getStringOrNull("$root.manifest"))
            when (scenario) {
                "denial" -> cache.resolvePrivateRead(OVERVIEW_READ_SCOPE, cache.beginPrivateRead(OVERVIEW_READ_SCOPE), false, listOf(a))
                "owner" -> owner = false
            }
            receipt.complete(scenario != "rejected")
            runCurrent()
            if (scenario == "success") {
                assertEquals(fresh, cache.load(a, codec))
                assertEquals(LocalWriteResult.Stored, events.last())
            } else {
                assertNull(cache.load(a, codec), scenario)
                assertFalse(events.any { it == LocalWriteResult.Stored }, scenario)
                if (scenario == "rejected")
                    assertEquals(LocalWriteResult.Failed("period-retirement-receipt"), events.last())
            }
        }
    }

    @Test
    fun `unlocked ordinary retirement rejects denial replacement and permanently stalled storage`() = runTest {
        for (scenario in listOf("denial", "regrant", "replacement", "stall")) {
            val primary = Storage()
            val storage = MigratingStorage(primary, Storage())
            val namespace = "retirement-$scenario"
            val cache = OfflineReadCache(storage, namespace)
            primary.holdNextPayloadFor = a
            val start = testScheduler.currentTime
            val publish = async { saveOwned(cache, a, fresh) }
            primary.entered.await()
            val newer = fresh.copy(flights = 42)
            when (scenario) {
                "denial" -> cache.resolvePrivateRead(OVERVIEW_READ_SCOPE, cache.beginPrivateRead(OVERVIEW_READ_SCOPE),
                    false, listOf(a))
                "regrant" -> {
                    cache.resolvePrivateRead(OVERVIEW_READ_SCOPE, cache.beginPrivateRead(OVERVIEW_READ_SCOPE), false, emptyList())
                    assertEquals(OverviewReadGrant.Recovered, grant(cache, b, OverviewStatsDto(year = 2021)))
                }
                "replacement" -> assertEquals(LocalWriteResult.Stored, saveOwned(cache, a, newer))
            }
            if (scenario != "stall") primary.release.complete(Unit)
            assertTrue(publish.await() is LocalWriteResult.Failed, scenario)
            if (scenario == "stall") assertEquals(4_000L, testScheduler.currentTime - start)
            val cold = OfflineReadCache(storage, namespace)
            if (scenario == "replacement") assertEquals(newer, cold.load(a, codec))
            else assertNull(cold.load(a, codec))
        }
    }

    @Test
    fun `retired owner during orphan tombstone cannot publish index or old payload`() = runTest {
        val storage = Storage()
        val namespace = "overview-retired-orphan"
        val physical = ChunkedLocalStore(storage, "tripventory.store.cache.$namespace.$orphan")
        assertEquals(LocalWriteResult.Stored, physical.write(Json.encodeToString(codec, OverviewStatsDto(year = 1999, flights = 99))))
        val events = mutableListOf<Pair<String, LocalWriteResult>>()
        val cache = OfflineReadCache(storage, namespace, onSave = { key, result -> events += key to result })
        var current = true
        val dto = OverviewStatsDto(year = 1999, flights = 1)
        storage.holdNextPayloadFor = orphan
        val pending = async { saveOwned(cache, orphan, dto) { current } }
        storage.entered.await()
        current = false
        storage.release.complete(Unit)
        assertTrue(pending.await() is LocalWriteResult.Failed)
        val reopened = OfflineReadCache(storage, namespace)
        assertTrue(orphan !in reopened.overviewPeriodKeys())
        assertNull(reopened.load(orphan, codec))
        assertEquals("null", physical.read())
        assertFalse(events.any { it.first == orphan && it.second == LocalWriteResult.Stored },
            "Retiring an orphan is not a saved fresh overview copy")
        assertEquals(LocalWriteResult.Stored, saveOwned(reopened, orphan, dto))
        assertEquals(dto, OfflineReadCache(storage, namespace).load(orphan, codec))
    }
}
