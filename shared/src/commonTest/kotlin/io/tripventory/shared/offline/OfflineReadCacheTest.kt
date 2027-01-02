package io.tripventory.shared.offline

import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.api.CountryCandidateDto
import io.tripventory.shared.api.CountryHistoryProposalDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.store.PlatformUnavailableStorage
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext

internal class InMemoryCacheStorage : OfflineCacheStorage {
    private val map = linkedMapOf<String, String>()
    override fun getStringOrNull(key: String): String? = map[key]
    override fun putString(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

class OfflineReadCacheTest {
    @Test
    fun `mappa lifetime aggregate is retired with the owning account cache`() {
        val storage = InMemoryCacheStorage()
        val codec = String.serializer()
        val key = OfflineReadCache.KEY_MAPPA_LIFETIME
        val a = OfflineReadCache(storage, "mappa-a")
        val b = OfflineReadCache(storage, "mappa-b")
        assertEquals(LocalWriteResult.Stored, a.save(key, codec, "a atlas"))
        assertEquals(LocalWriteResult.Stored, b.save(key, codec, "b atlas"))
        a.clearAll()
        assertNull(OfflineReadCache(storage, "mappa-a").load(key, codec))
        assertEquals("b atlas", OfflineReadCache(storage, "mappa-b").load(key, codec))
    }

    @Test
    fun `mappa lifetime refuses unavailable storage and preserves legacy overview denials`() = runTest {
        val primary = InMemoryCacheStorage()
        val fallback = InMemoryCacheStorage()
        val key = OfflineReadCache.KEY_MAPPA_LIFETIME
        val codec = String.serializer()
        val namespace = "mappa"
        val old = OfflineReadCache(fallback, namespace)
        old.save(key, codec, "old atlas")
        OfflineReadCache(primary, namespace).save(key, codec, "old primary atlas")
        assertNull(OfflineReadCache(PlatformUnavailableStorage(fallback), namespace).load(key, codec))
        val unavailable = OfflineReadCache(PlatformUnavailableStorage(fallback), namespace)
        assertFalse(unavailable.confirmsPersisted(key, codec, "old atlas"),
            "Matching legacy bytes cannot authorize a private atlas")
        assertEquals(LocalWriteResult.Failed("platform-storage-unavailable"), unavailable.save(key, codec, "new atlas"))
        assertEquals("old atlas", old.load(key, codec), "Unavailable store must not overwrite the legacy atlas")
        val publicKey = OfflineReadCache.KEY_COUNTRY_DIRECTORY
        val publicDirectory = "public country directory"
        assertEquals(LocalWriteResult.Stored, unavailable.save(publicKey, codec, publicDirectory))
        assertEquals(publicDirectory, unavailable.load(publicKey, codec))
        assertTrue(unavailable.confirmsPersisted(publicKey, codec, publicDirectory))
        val overview = "overview-stats"
        val period = "overview_stats_v3_all"
        val periodAttempt = unavailable.beginPrivateRead(period)
        assertTrue(unavailable.resolvePrivateRead(overview, unavailable.beginPrivateRead(overview), false,
            listOf(key), relatedDenial = period to periodAttempt))
        val recovered = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertTrue(recovered.privateReadDenied(overview))
        assertTrue(recovered.privateReadDenied(period))
        assertNull(recovered.load(key, codec))
        // Genuine authorized responses retire the aggregate and both marker representations.
        assertFalse(recovered.resolvePrivateRead(period, recovered.beginPrivateRead(period), true))
        assertFalse(recovered.resolvePrivateRead(overview, recovered.beginPrivateRead(overview), true))
        val identity = OverviewReadIdentity.Stats(io.tripventory.shared.domain.analytics.AnalyticsPeriod.Lifetime)
        assertEquals(OverviewReadGrant.Recovered, recovered.grantOverviewStats(
            recovered.beginOverviewRead(identity), io.tripventory.shared.api.OverviewStatsDto(visitedCountries = 2),
        ) { true })
        val reopened = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertFalse(reopened.privateReadDenied(overview))
        assertFalse(reopened.privateReadDenied(period))
        assertNull(reopened.load(key, codec))
    }

    @Test
    fun `stalled Overview index cannot delay timeline or durable denial and never confirms a copy`() = runTest {
        val namespace = "stalled-index"
        val indexKey = OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS
        val root = "tripventory.store.cache.$namespace.$indexKey"
        val pendingReceipt = CompletableDeferred<Boolean>()
        val entered = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? {
                if ("$root.manifest" in keys) {
                    entered.complete(Unit)
                    return pendingReceipt.await()
                }
                return true
            }
        }
        val events = mutableListOf<LocalWriteResult>()
        val cache = OfflineReadCache(storage, namespace, onSave = { key, result -> if (key == indexKey) events += result })
        val key = "overview_stats_v3_all"
        val codec = TopSightsProgressDto.serializer()
        val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
        val pending = async { cache.saveOverviewPeriod(key, codec, payload) }
        entered.await()
        assertTrue(events.isEmpty(), "Enqueue is not a durable copy")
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
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Failed("period-index-receipt")), events)
        assertNull(cache.load(key, codec))
    }

    @Test
    fun `flight pack retirement and travel film write witness are independent in the same cache`() = runTest {
        val primary = InMemoryCacheStorage()
        val fallback = InMemoryCacheStorage()
        val namespace = "independent-pack-film"
        val storage = MigratingStorage(primary, fallback)
        val cache = OfflineReadCache(storage, namespace)
        val packKey = OfflineReadCache.KEY_FLIGHT_PACKS
        val packCodec = ListSerializer(String.serializer())
        val archive = listOf("private-track")
        val filmKey = OfflineReadCache.KEY_DATE_ONLY_FLIGHTS
        val filmCodec = ListSerializer(io.tripventory.shared.api.DateOnlyFlightDto.serializer())
        val film = emptyList<io.tripventory.shared.api.DateOnlyFlightDto>()
        assertEquals(LocalWriteResult.Stored, cache.save(filmKey, filmCodec, film))
        assertTrue(cache.travelFilmHistoryWritesCurrent)
        val filmRevision = cache.travelFilmHistoryRevision.value

        assertEquals(LocalWriteResult.Stored, cache.save(packKey, packCodec, archive))
        OfflineStorageProvider.reportDeferredFailure(
            "tripventory.store.cache.$namespace.$packKey.manifest", LocalWriteResult.Failed("deferred"))
        assertFalse(cache.flightPackAccess.value.allowed)
        assertFalse(cache.confirmsPersisted(packKey, packCodec, archive))
        assertTrue(cache.travelFilmHistoryWritesCurrent)
        assertEquals(filmRevision, cache.travelFilmHistoryRevision.value)
        assertEquals(film, cache.load(filmKey, filmCodec))

        assertEquals(LocalWriteResult.Stored, cache.save(packKey, packCodec, archive))
        assertTrue(cache.confirmsPersisted(packKey, packCodec, archive))
        val packGeneration = cache.flightPackAccess.value.generation
        OfflineStorageProvider.reportDeferredFailure(
            "tripventory.store.cache.$namespace.$filmKey.manifest", LocalWriteResult.Failed("deferred"))
        assertFalse(cache.travelFilmHistoryWritesCurrent)
        assertTrue(cache.travelFilmHistoryRevision.value > filmRevision)
        assertEquals(packGeneration, cache.flightPackAccess.value.generation)
        assertEquals(archive, cache.load(packKey, packCodec))

        val reopened = OfflineReadCache(storage, namespace)
        assertFalse(reopened.travelFilmHistoryWritesCurrent)
        assertEquals(archive, reopened.load(packKey, packCodec))
        reopened.remove(packKey)
        assertFalse(reopened.flightPackAccess.value.allowed)
        assertFalse(reopened.travelFilmHistoryWritesCurrent, "Archive retirement cannot clear film refusal")
    }

    @Test
    fun `explicit archive retirement survives failed primary deletion and replacement until confirmed`() = runTest {
        val primary = InMemoryCacheStorage()
        val legacy = InMemoryCacheStorage()
        val key = OfflineReadCache.KEY_FLIGHT_PACKS
        val codec = ListSerializer(String.serializer())
        val old = listOf("old-recorded-track")
        val fresh = listOf("new-recorded-track")
        val namespace = "retired-flight-pack"
        val rawLegacyKey = "tripventory.cache.$namespace.$key"
        legacy.putString(rawLegacyKey, Json.encodeToString(codec, old))
        var fail = false
        val failingPrimary = object : OfflineCacheStorage by primary {
            override fun putString(key: String, value: String) {
                if (fail && key.contains(OfflineReadCache.KEY_FLIGHT_PACKS)) error("Primary unavailable")
                primary.putString(key, value)
            }
            override fun remove(key: String) {
                if (fail && key.contains(OfflineReadCache.KEY_FLIGHT_PACKS)) error("Cannot delete")
                primary.remove(key)
            }
        }
        val storage = MigratingStorage(failingPrimary, legacy)
        val cache = OfflineReadCache(storage, namespace)
        assertEquals(LocalWriteResult.Stored, cache.save(key, codec, old))
        assertTrue(cache.confirmsPersisted(key, codec, old))
        legacy.putString(rawLegacyKey, Json.encodeToString(codec, old))
        fail = true
        cache.remove(key)
        val restarted = OfflineReadCache(storage, namespace)
        assertFalse(restarted.flightPackAccess.value.allowed)
        assertNull(restarted.load(key, codec))
        fail = false
        assertEquals(LocalWriteResult.Stored, restarted.save(key, codec, fresh))
        assertNull(restarted.load(key, codec))
        assertFalse(restarted.flightPackAccess.value.allowed)
        assertTrue(restarted.confirmsPersisted(key, codec, fresh))
        assertEquals(fresh, OfflineReadCache(storage, namespace).load(key, codec))
    }

    @Test
    fun `journey denial in legacy marker hides only that route and never erases archive bytes`() = runTest {
        val primary = InMemoryCacheStorage()
        val fallback = InMemoryCacheStorage()
        val namespace = "journey-legacy-denial"
        val storage = MigratingStorage(primary, fallback)
        val key = OfflineReadCache.KEY_FLIGHT_PACKS
        val codec = ListSerializer(String.serializer())
        val archive = listOf("first", "second")
        val cache = OfflineReadCache(storage, namespace)
        assertEquals(LocalWriteResult.Stored, cache.save(key, codec, archive))
        assertTrue(cache.confirmsPersisted(key, codec, archive))
        val offline = OfflineReadCache(PlatformUnavailableStorage(fallback), namespace)
        val scope = OfflineReadCache.flightJourneyReadScope("first")
        assertTrue(offline.resolvePrivateRead(scope, offline.beginPrivateRead(scope), false))
        val reopened = OfflineReadCache(storage, namespace)
        assertTrue(reopened.privateReadDenied(scope))
        assertFalse(reopened.privateReadDenied(OfflineReadCache.flightJourneyReadScope("second")))
        assertEquals(archive, reopened.load(key, codec))
        assertTrue(reopened.grantFlightJourneyRead(scope, reopened.beginPrivateRead(scope)) { true })
        val restored = OfflineReadCache(storage, namespace)
        assertFalse(restored.privateReadDenied(scope))
        assertEquals(archive, restored.load(key, codec))
    }

    @Test
    fun `journey fallback refusal survives unavailable primary grant and interrupted archive reconciliation`() = runTest {
        val primary = InMemoryCacheStorage()
        val fallback = InMemoryCacheStorage()
        var refusePrimaryMarker = false
        val failingPrimary = object : OfflineCacheStorage by primary {
            override fun putString(key: String, value: String) {
                if (refusePrimaryMarker && key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) error("primary marker refused")
                primary.putString(key, value)
            }
        }
        val storage = MigratingStorage(failingPrimary, fallback)
        val namespace = "journey-dual-marker"
        val scope = OfflineReadCache.flightJourneyReadScope("first")
        val key = OfflineReadCache.KEY_FLIGHT_PACKS
        val codec = ListSerializer(String.serializer())
        val archive = listOf("first", "second")
        val cache = OfflineReadCache(storage, namespace)
        assertEquals(LocalWriteResult.Stored, cache.save(key, codec, archive))
        assertTrue(cache.confirmsPersisted(key, codec, archive))
        val rawKey = "tripventory.cache.$namespace.$key"
        fallback.putString(rawKey, Json.encodeToString(codec, archive))
        val unavailable = OfflineReadCache(PlatformUnavailableStorage(fallback), namespace)
        assertFalse(unavailable.confirmsPersisted(key, codec, archive))
        assertNull(unavailable.load(key, codec))
        assertIs<LocalWriteResult.Failed>(unavailable.save(key, codec, listOf("replacement")))
        assertEquals(Json.encodeToString(codec, archive), fallback.getStringOrNull(rawKey))
        refusePrimaryMarker = true
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        val reopened = OfflineReadCache(storage, namespace)
        assertTrue(reopened.privateReadDenied(scope))
        assertFalse(reopened.privateReadDenied(OfflineReadCache.flightJourneyReadScope("second")))
        assertFalse(reopened.grantFlightJourneyRead(scope, reopened.beginPrivateRead(scope)) { true })
        assertTrue(OfflineReadCache(storage, namespace).privateReadDenied(scope))
        refusePrimaryMarker = false
        assertFalse(reopened.grantFlightJourneyRead(scope, reopened.beginPrivateRead(scope)) { false })
        assertTrue(OfflineReadCache(storage, namespace).privateReadDenied(scope))
        assertEquals(archive, reopened.load(key, codec))
        assertFalse(reopened.resolvePrivateRead(scope, reopened.beginPrivateRead(scope), true))
        assertTrue(reopened.grantFlightJourneyRead(scope, reopened.beginPrivateRead(scope)) {
            reopened.save(key, codec, listOf("second")) == LocalWriteResult.Stored &&
                reopened.confirmsPersisted(key, codec, listOf("second"))
        })
        val granted = OfflineReadCache(storage, namespace)
        assertFalse(granted.privateReadDenied(scope))
        assertEquals(listOf("second"), granted.load(key, codec))
    }

    @Test
    fun `journey denial waits for unrelated held marker transaction then survives restart`() = runTest {
        val primary = InMemoryCacheStorage()
        val fallback = InMemoryCacheStorage()
        val blocked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var hold = false
        val slowPrimary = object : OfflineCacheStorage by primary {
            override suspend fun awaitPersistence() {
                if (hold) {
                    blocked.complete(Unit)
                    release.await()
                }
            }
        }
        val storage = MigratingStorage(slowPrimary, fallback)
        val namespace = "journey-waits-for-marker"
        val key = OfflineReadCache.KEY_FLIGHT_PACKS
        val codec = ListSerializer(String.serializer())
        val cache = OfflineReadCache(storage, namespace)
        val archive = listOf("first", "second", "third")
        assertEquals(LocalWriteResult.Stored, cache.save(key, codec, archive))
        assertTrue(cache.confirmsPersisted(key, codec, archive))
        val unrelated = "unrelated-held-marker"
        assertTrue(cache.resolvePrivateRead(unrelated, cache.beginPrivateRead(unrelated), false))
        hold = true
        val granting = async { cache.resolvePrivateRead(unrelated, cache.beginPrivateRead(unrelated), true) }
        blocked.await()
        val scope = OfflineReadCache.flightJourneyReadScope("second")
        val denial = async { cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false) }
        runCurrent()
        assertTrue(cache.privateReadDenied(scope))
        // The generic grant times out at 2s and is still restoring its marker.
        // A separate journey refusal must not abandon the mutex wait at 2s.
        advanceTimeBy(2_500L)
        runCurrent()
        assertFalse(denial.isCompleted)
        release.complete(Unit)
        assertFalse(granting.await())
        assertTrue(denial.await())
        val restarted = OfflineReadCache(storage, namespace)
        assertTrue(restarted.privateReadDenied(unrelated), "Failed unrelated grant remains denied")
        assertTrue(restarted.privateReadDenied(scope), "Later route refusal must survive the held transaction")
        assertFalse(restarted.privateReadDenied(OfflineReadCache.flightJourneyReadScope("first")))
        assertFalse(restarted.privateReadDenied(OfflineReadCache.flightJourneyReadScope("third")))
        assertEquals(archive, restarted.load(key, codec))
    }

    @Test
    fun `deferred pack failure without save observer cannot be regranted by in-flight confirmation`() = runTest {
        val backing = InMemoryCacheStorage()
        val gate = CompletableDeferred<Unit>()
        var hold = false
        val storage = object : OfflineCacheStorage by backing {
            override suspend fun awaitPersistence() { if (hold) gate.await() }
        }
        val namespace = "deferred-pack-generation"
        val cache = OfflineReadCache(storage, namespace)
        val key = OfflineReadCache.KEY_FLIGHT_PACKS
        val codec = ListSerializer(String.serializer())
        val fresh = listOf("new-recorded-track")
        assertEquals(LocalWriteResult.Stored, cache.save(key, codec, fresh))
        hold = true
        val confirming = async { cache.confirmsPersisted(key, codec, fresh) }
        runCurrent()
        OfflineStorageProvider.reportDeferredFailure(
            "tripventory.store.cache.$namespace.$key.manifest", LocalWriteResult.Failed("deferred"))
        assertFalse(cache.flightPackAccess.value.allowed)
        gate.complete(Unit)
        assertFalse(confirming.await())
        assertNull(cache.load(key, codec))
        assertNull(OfflineReadCache(storage, namespace).load(key, codec), "Deferred failure must survive restart")
        assertFalse(cache.confirmsPersisted(key, codec, fresh))
        // A genuinely new save is a distinct generation and can succeed.
        hold = false
        assertEquals(LocalWriteResult.Stored, cache.save(key, codec, fresh))
        assertTrue(cache.confirmsPersisted(key, codec, fresh))
        assertEquals(fresh, cache.load(key, codec))
    }

    @Test
    fun `offline country proposals belong to one account and are cleared with its cache`() {
        val storage = InMemoryCacheStorage()
        val key = OfflineReadCache.KEY_COUNTRY_HISTORY_PROPOSALS
        val codec = ListSerializer(CountryHistoryProposalDto.serializer())
        val rows = listOf(CountryHistoryProposalDto("p1", CountryCandidateDto("c1", "Poland"), "UNKNOWN"))
        val cache = OfflineReadCache(storage, "sub-a")
        cache.save(key, codec, rows)
        assertEquals(rows, OfflineReadCache(storage, "sub-a").load(key, codec))
        assertNull(OfflineReadCache(storage, "sub-b").load(key, codec))
        cache.clearAll()
        assertNull(cache.load(key, codec))
    }

    @Test
    fun `round-trips cached payloads partitioned by account namespace`() {
        val storage = InMemoryCacheStorage()
        val userA = OfflineReadCache(storage, namespace = "sub-a")
        val userB = OfflineReadCache(storage, namespace = "sub-b")

        val sample = TopSightsProgressDto("TOP_1000_SIGHTS", 15, listOf("sight-1", "sight-5"))
        userA.save(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer(), sample)

        assertEquals(sample, userA.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
        assertNull(userB.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
    }

    @Test
    fun `authoritative denial persists by account and late success cannot restore it`() = runTest {
        val storage = InMemoryCacheStorage()
        val a = OfflineReadCache(storage, namespace = "A")
        val b = OfflineReadCache(storage, namespace = "B")
        val scope = "entity:airport"
        val stale = a.beginPrivateRead(scope)
        val fresh = a.beginPrivateRead(scope)
        assertTrue(a.resolvePrivateRead(scope, fresh, false))
        assertFalse(a.resolvePrivateRead(scope, stale, true))
        assertTrue(a.privateReadDenied(scope))
        assertFalse(b.privateReadDenied(scope))
        val restarted = OfflineReadCache(storage, namespace = "A")
        assertTrue(restarted.privateReadDenied(scope))
        val accepted = restarted.beginPrivateRead(scope)
        assertTrue(restarted.resolvePrivateRead(scope, accepted, true))
        assertFalse(OfflineReadCache(storage, namespace = "A").privateReadDenied(scope))
        a.clearAll()
        val next = a.beginPrivateRead(scope)
        assertFalse(a.currentPrivateRead(scope, stale))
        assertTrue(a.currentPrivateRead(scope, next))
    }

    @Test
    fun `already authorized fresh record does not wait for unrelated durable marker and stale work cannot replace it`() = runTest {
        val blocked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var hold = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                if (hold) { blocked.complete(Unit); release.await() }
            }
        }
        val cache = OfflineReadCache(storage, namespace = "independent-record")
        val key = OfflineReadCache.KEY_TOP_SIGHTS
        val codec = ListSerializer(io.tripventory.shared.api.SightCatalogItemDto.serializer())
        val old = io.tripventory.shared.api.SightCatalogItemDto(
            "catalogue", "sight", 1, "NATURE", "Sight", visited = false)
        val fresh = listOf(old.copy(visited = true))
        cache.save(key, codec, listOf(old))
        storage.hold = true
        val unrelated = "entity:other"
        val denial = async { cache.resolvePrivateRead(unrelated, cache.beginPrivateRead(unrelated), false) }
        blocked.await()
        try {
            val stale = cache.beginPrivateRead(key)
            val attempt = cache.beginPrivateRead(key)
            assertFalse(cache.grantTopSights(stale, listOf(old)))
            val granted = async { cache.grantTopSights(attempt, fresh) }
            runCurrent()
            assertTrue(granted.isCompleted, "Fresh permitted source must not wait for another marker")
            assertTrue(granted.await())
            assertEquals(fresh, cache.load(key, codec))
            val cancelledAttempt = cache.beginPrivateRead(key)
            val cancelled = launch {
                currentCoroutineContext().cancel()
                cache.grantTopSights(cancelledAttempt, listOf(old))
            }
            cancelled.join()
            assertEquals(fresh, cache.load(key, codec))
            assertTrue(cache.privateReadDenied(unrelated))
        } finally {
            release.complete(Unit)
        }
        assertTrue(denial.await())
        val restored = OfflineReadCache(storage, namespace = "independent-record")
        assertTrue(restored.privateReadDenied(unrelated))
        assertEquals(fresh, restored.load(key, codec))
    }

    @Test
    fun `authorized flight lanes do not wait on unrelated denial persistence but denied lanes still recover durably`() = runTest {
        val blocked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var hold = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                if (hold) { blocked.complete(Unit); release.await() }
            }
        }
        val cache = OfflineReadCache(storage, namespace = "independent-flight-grants")
        val timed = OfflineReadCache.KEY_FLIGHTS
        val dates = OfflineReadCache.KEY_DATE_ONLY_FLIGHTS
        val pair = OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE
        val other = "entity:other"
        storage.hold = true
        val unrelated = async { cache.resolvePrivateRead(other, cache.beginPrivateRead(other), false) }
        blocked.await()
        try {
            val staleTimed = cache.beginPrivateRead(timed)
            val freshTimed = cache.beginPrivateRead(timed)
            val freshDates = cache.beginPrivateRead(dates)
            assertFalse(cache.grantTimedFlightHistory(staleTimed, emptyList()))
            val grantedTimed = async { cache.grantTimedFlightHistory(freshTimed, emptyList()) }
            val grantedDates = async { cache.grantDateOnlyFlightHistory(freshDates, emptyList()) }
            runCurrent()
            assertTrue(grantedTimed.isCompleted && grantedDates.isCompleted, "Permitted history must not wait behind another marker")
            assertTrue(grantedTimed.await())
            assertTrue(grantedDates.await())
            val cancelled = launch {
                currentCoroutineContext().cancel()
                cache.grantDateOnlyFlightHistory(cache.beginPrivateRead(dates), emptyList())
                error("Cancelled flight grant must not return success")
            }
            cancelled.join()
            // A paired denial takes effect synchronously before its durable write obtains
            // the same mutex. A now-denied flight grant must not take the fast path.
            val denial = async { cache.resolvePrivateRead(pair, cache.beginPrivateRead(pair), false) }
            runCurrent()
            assertTrue(cache.privateReadDenied(pair))
            val recovered = async { cache.grantTimedFlightHistory(cache.beginPrivateRead(timed), emptyList()) }
            runCurrent()
            assertFalse(recovered.isCompleted)
            release.complete(Unit)
            assertTrue(denial.await())
            assertTrue(recovered.await())
            assertTrue(cache.privateReadDenied(pair), "One source cannot lift the paired briefing refusal")
            val retired = cache.beginPrivateRead(timed)
            assertTrue(cache.resolvePrivateRead(timed, cache.beginPrivateRead(timed), false, listOf(timed)))
            assertFalse(cache.grantTimedFlightHistory(retired, emptyList()))
            assertTrue(cache.privateReadDenied(timed), "An older success cannot clear a direct source refusal")
        } finally {
            release.complete(Unit)
        }
        assertTrue(unrelated.await())
        val reopened = OfflineReadCache(storage, namespace = "independent-flight-grants")
        assertTrue(reopened.privateReadDenied(other))
        assertTrue(reopened.privateReadDenied(pair))
        assertTrue(reopened.privateReadDenied(timed))
    }

    @Test
    fun `ordinary date-only receipt distinguishes pending late exact success failure and retirement`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var gate = CompletableDeferred<Boolean>()
            var started = CompletableDeferred<Unit>()
            var allowMarkerPersistence = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? {
                assertTrue(keys.any { it.endsWith(".manifest") })
                assertTrue(keys.size > 1, "The exact receipt includes referenced chunks")
                started.complete(Unit)
                return gate.await()
            }
            override suspend fun awaitPersistence() {
                check(allowMarkerPersistence) { "Exact receipt must not fall back to a full queue" }
            }
        }
        val events = mutableListOf<LocalWriteResult>()
        val key = OfflineReadCache.KEY_DATE_ONLY_FLIGHTS
        val cache = OfflineReadCache(storage, namespace = "ordinary-receipt", onSave = { eventKey, result ->
            if (eventKey == key) events += result
        })
        val codec = ListSerializer(io.tripventory.shared.api.DateOnlyFlightDto.serializer())
        val fresh = emptyList<io.tripventory.shared.api.DateOnlyFlightDto>()
        val observerScope = this
        var lateJob: kotlinx.coroutines.Job? = null
        fun observe(block: suspend () -> Unit): kotlinx.coroutines.Job =
            observerScope.launch { block() }.also { lateJob = it }
        fun newWrite() {
            storage.started = CompletableDeferred()
            storage.gate = CompletableDeferred()
            cache.beginPrivateRead(key)
            assertEquals(LocalWriteResult.Stored, cache.save(key, codec, fresh))
            events.clear()
        }
        newWrite()
        val waiting = async { cache.confirmsDateOnlyHistoryGeneration(fresh, launchLateReceipt = ::observe) }
        storage.started.await()
        advanceTimeBy(1_999)
        runCurrent()
        assertFalse(waiting.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertFalse(waiting.await())
        assertEquals(DateOnlyReceiptStatus.Pending, cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty(), "A timeout alone is not a storage failure")
        assertFalse(cache.privateReadDenied(key))
        assertEquals(fresh, cache.load(key, codec))
        storage.gate.complete(true)
        runCurrent()
        assertTrue(lateJob?.isCompleted == true)
        assertEquals(DateOnlyReceiptStatus.None, cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty(), "Late confirmation must not emit Stored over another storage warning")

        newWrite()
        val failed = async { cache.confirmsDateOnlyHistoryGeneration(fresh, launchLateReceipt = ::observe) }
        storage.started.await()
        storage.gate.complete(false)
        assertFalse(failed.await())
        assertEquals(DateOnlyReceiptStatus.Failed, cache.dateOnlyReceipt.value.status)

        // A new read retires a delayed receipt even before a new write or a denial.
        for (retire in listOf(false, true)) {
            newWrite()
            val delayed = async { cache.confirmsDateOnlyHistoryGeneration(fresh, launchLateReceipt = ::observe) }
            storage.started.await()
            advanceTimeBy(2_000)
            runCurrent()
            assertFalse(delayed.await())
            assertEquals(DateOnlyReceiptStatus.Pending, cache.dateOnlyReceipt.value.status)
            val receipt = checkNotNull(lateJob)
            if (retire) cache.beginPrivateRead(key)
            storage.gate.complete(true)
            runCurrent()
            assertTrue(receipt.isCompleted)
            val expected = if (retire) DateOnlyReceiptStatus.Unconfirmed else DateOnlyReceiptStatus.None
            assertEquals(expected, cache.dateOnlyReceipt.value.status)
            assertTrue(events.isEmpty(), "A late confirmation cannot publish a generic success")
        }

        // External cancellation remains cancellation, not a synthesized write warning.
        newWrite()
        val beforeCancel = cache.dateOnlyReceipt.value
        val cancelled = async { cache.confirmsDateOnlyHistoryGeneration(fresh, launchLateReceipt = ::observe) }
        storage.started.await()
        cancelled.cancel()
        cancelled.join()
        assertTrue(cancelled.isCancelled)
        assertEquals(beforeCancel, cache.dateOnlyReceipt.value)
        assertTrue(events.isEmpty())

        // An older late observer cannot clear the new generation's failure, even for equal bytes.
        newWrite()
        val retired = async { cache.confirmsDateOnlyHistoryGeneration(fresh, launchLateReceipt = ::observe) }
        storage.started.await()
        advanceTimeBy(2_000)
        runCurrent()
        assertFalse(retired.await())
        assertEquals(DateOnlyReceiptStatus.Pending, cache.dateOnlyReceipt.value.status)
        val oldGate = storage.gate
        val oldObserver = lateJob
        newWrite()
        val newer = async { cache.confirmsDateOnlyHistoryGeneration(fresh, launchLateReceipt = ::observe) }
        storage.started.await()
        storage.gate.complete(false)
        assertFalse(newer.await())
        val newerFailure = cache.dateOnlyReceipt.value
        assertEquals(DateOnlyReceiptStatus.Failed, newerFailure.status)
        oldGate.complete(true)
        runCurrent()
        assertTrue(oldObserver?.isCompleted == true)
        assertEquals(newerFailure, cache.dateOnlyReceipt.value)
        assertTrue(events.isEmpty())

        // The owner may cancel before or during a late observation. Retirement changes
        // only that exact Pending status, and never reports a definitive write failure.
        newWrite()
        val cancelledLate = async { cache.confirmsDateOnlyHistoryGeneration(fresh, launchLateReceipt = ::observe) }
        storage.started.await()
        advanceTimeBy(2_000)
        runCurrent()
        assertFalse(cancelledLate.await())
        assertEquals(DateOnlyReceiptStatus.Pending, cache.dateOnlyReceipt.value.status)
        lateJob!!.cancel()
        lateJob!!.join()
        assertEquals(DateOnlyReceiptStatus.Unconfirmed, cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty())

        // Bound Pending, then keep observing the same exact write until it commits.
        newWrite()
        val stalled = async { cache.confirmsDateOnlyHistoryGeneration(fresh, launchLateReceipt = ::observe) }
        storage.started.await()
        advanceTimeBy(2_000)
        runCurrent()
        assertFalse(stalled.await())
        assertEquals(DateOnlyReceiptStatus.Pending, cache.dateOnlyReceipt.value.status)
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(DateOnlyReceiptStatus.Unconfirmed, cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty())
        advanceTimeBy(16_000)
        runCurrent()
        assertTrue(lateJob?.isActive == true)
        storage.gate.complete(true)
        runCurrent()
        assertTrue(lateJob?.isCompleted == true)
        assertEquals(DateOnlyReceiptStatus.None, cache.dateOnlyReceipt.value.status)

        newWrite()
        val exact = async { cache.confirmsDateOnlyHistoryGeneration(fresh, launchLateReceipt = ::observe) }
        storage.started.await()
        storage.gate.complete(true)
        assertTrue(exact.await())
        assertEquals(DateOnlyReceiptStatus.None, cache.dateOnlyReceipt.value.status)

        // A denial retires the pending receipt before its durable marker completes. Its late
        // success cannot re-open that source or write over the retired receipt state.
        newWrite()
        val deniedPending = async { cache.confirmsDateOnlyHistoryGeneration(fresh, launchLateReceipt = ::observe) }
        storage.started.await()
        advanceTimeBy(2_000)
        runCurrent()
        assertFalse(deniedPending.await())
        assertEquals(DateOnlyReceiptStatus.Pending, cache.dateOnlyReceipt.value.status)
        val deniedObserver = lateJob
        val deniedGate = storage.gate
        storage.allowMarkerPersistence = true
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        val deniedState = cache.dateOnlyReceipt.value
        deniedGate.complete(true)
        runCurrent()
        assertTrue(deniedObserver?.isCompleted == true)
        assertEquals(deniedState, cache.dateOnlyReceipt.value)
        assertTrue(cache.privateReadDenied(key))
        assertTrue(OfflineReadCache(storage, namespace = "ordinary-receipt").privateReadDenied(key))
        assertNull(cache.load(key, codec))

    }

    @Test
    fun `authorization restoration stays denied until its marker is durable`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var gate: CompletableDeferred<Unit>? = null
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { gate?.await() }
        }
        val cache = OfflineReadCache(storage, namespace = "A")
        val key = OfflineReadCache.KEY_TOP_SIGHTS
        val codec = ListSerializer(io.tripventory.shared.api.SightCatalogItemDto.serializer())
        val sample = listOf(io.tripventory.shared.api.SightCatalogItemDto(
            "catalogue", "private", 1, "NATURE", "Private sight", visited = true))
        cache.save(key, codec, sample)
        val reject = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, reject, false, listOf(key)))
        assertNull(cache.load(key, codec))
        val gate = CompletableDeferred<Unit>()
        storage.gate = gate
        val allow = cache.beginPrivateRead(key)
        val result = CompletableDeferred<Boolean>()
        launch { result.complete(cache.grantTopSights(allow, emptyList())) }
        runCurrent()
        assertTrue(cache.privateReadDenied(key))
        assertFalse(result.isCompleted)
        val otherScope = "entity:private"
        val other = cache.beginPrivateRead(otherScope)
        launch { cache.resolvePrivateRead(otherScope, other, false) }
        runCurrent()
        assertTrue(cache.privateReadDenied(otherScope))
        gate.complete(Unit)
        assertTrue(result.await())
        assertFalse(cache.privateReadDenied(key))
        assertTrue(cache.privateReadDenied(otherScope))
        runCurrent()
        assertTrue(OfflineReadCache(storage, namespace = "A").privateReadDenied(otherScope))
    }

    @Test
    fun `superseded or cancelled grant cannot clear durable denial without a new response`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var gate: CompletableDeferred<Unit>? = null
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { gate?.await() }
        }
        val cache = OfflineReadCache(storage, namespace = "A")
        val key = "entity:airport"
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false))
        val gate = CompletableDeferred<Unit>()
        storage.gate = gate
        val attempt = cache.beginPrivateRead(key)
        val restored = CompletableDeferred<Boolean>()
        launch { restored.complete(cache.resolvePrivateRead(key, attempt, true)) }
        runCurrent()
        cache.beginPrivateRead(key) // Newer request has not obtained any response.
        gate.complete(Unit)
        assertFalse(restored.await())
        assertTrue(OfflineReadCache(storage, namespace = "A").privateReadDenied(key))
        val cancelledGate = CompletableDeferred<Unit>()
        storage.gate = cancelledGate
        val cancelledAttempt = cache.beginPrivateRead(key)
        val job = launch { cache.resolvePrivateRead(key, cancelledAttempt, true) }
        runCurrent()
        job.cancel()
        runCurrent()
        cancelledGate.complete(Unit)
        job.join()
        assertTrue(OfflineReadCache(storage, namespace = "A").privateReadDenied(key))
    }


    private fun countryProgress(code: String) = CountryProgressDto(1, emptyList(),
        listOf(CountryItemDto(geoEntityId = code, name = code, mapKey = code, visited = true)))

    @Test
    fun `denied visit timeline and legacy episodes cannot revive before exact replacement is durable`() = runTest {
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val legacyKey = OfflineReadCache.KEY_VISITS
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var reject = false
            fun payload(name: String) = listOf(key, legacyKey).any { name.contains(".$it.") || name.endsWith(".$it") }
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                if (reject && payload(key)) error("visit payload write refused")
                values[key] = value
            }
            override fun remove(key: String) {
                if (reject && payload(key)) error("visit payload deletion refused")
                values.remove(key)
            }
        }
        val cache = OfflineReadCache(storage, "visit-recovery")
        val codec = ListSerializer(io.tripventory.shared.api.VisitTimelineEntryDto.serializer())
        val old = listOf(io.tripventory.shared.api.VisitTimelineEntryDto(
            id = "old", eventType = "VISIT", activityId = "visit-old", geoEntityId = "old-airport",
            placeName = "Old airport", precision = "DAY", source = "USER_CONFIRMED", confidence = "CONFIRMED"))
        val fresh = listOf(old.single().copy(id = "fresh", geoEntityId = "fresh-airport"))
        assertEquals(LocalWriteResult.Stored, cache.save(key, codec, old))
        assertEquals(LocalWriteResult.Stored, cache.save(legacyKey, String.serializer(), "legacy private episodes"))
        storage.values["tripventory.cache.visit-recovery.$legacyKey"] = Json.encodeToString(String.serializer(), "old legacy")
        val physical = storage.values.filterKeys(storage::payload)
        assertTrue(physical.isNotEmpty())
        storage.reject = true
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key, legacyKey)))
        assertEquals(physical, storage.values.filterKeys(storage::payload))
        val denied = OfflineReadCache(storage, "visit-recovery")
        assertTrue(denied.privateReadDenied(key))
        assertNull(denied.load(key, codec))
        assertNull(denied.load(legacyKey, String.serializer()))
        assertTrue(cache.save(key, codec, fresh) is LocalWriteResult.Failed)
        assertTrue(cache.save(legacyKey, String.serializer(), "stale") is LocalWriteResult.Failed)
        val attempt = cache.beginPrivateRead(key)
        assertFalse(cache.resolvePrivateRead(key, attempt, true, listOf(key)))
        assertFalse(cache.grantVisitTimeline(attempt, fresh))
        assertTrue(OfflineReadCache(storage, "visit-recovery").privateReadDenied(key))
        storage.reject = false
        assertTrue(cache.grantVisitTimeline(cache.beginPrivateRead(key), fresh))
        val restored = OfflineReadCache(storage, "visit-recovery")
        assertFalse(restored.privateReadDenied(key))
        assertEquals(fresh, restored.load(key, codec))
        assertNull(restored.load(legacyKey, String.serializer()))
        assertNull(OfflineReadCache(storage, "other-account").load(key, codec))
    }

    @Test
    fun `all record source restorations require the actual typed replacement and retire stale aggregates`() = runTest {
        suspend fun <T> exercise(
            key: String, codec: kotlinx.serialization.KSerializer<T>, older: T, fresh: T,
            grant: suspend (OfflineReadCache, Long, T) -> Boolean,
        ) {
            val aggregate = OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS
            val aggregateCodec = io.tripventory.shared.api.AchievementsDto.serializer()
            val oldAggregate = io.tripventory.shared.api.AchievementsDto(
                totalTp = io.tripventory.shared.api.TpScoreDto(entityTp = 7, total = 7))
            val storage = object : OfflineCacheStorage {
                val values = mutableMapOf<String, String>()
                var reject = false
                fun payload(name: String) = name.contains(".$key.") || name.endsWith(".$key")
                override fun getStringOrNull(key: String) = values[key]
                override fun putString(key: String, value: String) {
                    if (reject && payload(key)) error("record payload refused")
                    values[key] = value
                }
                override fun remove(key: String) {
                    if (reject && payload(key)) error("record eviction refused")
                    values.remove(key)
                }
            }
            val namespace = "record-$key"
            val cache = OfflineReadCache(storage, namespace)
            if (key != aggregate) assertEquals(LocalWriteResult.Stored, cache.save(aggregate, aggregateCodec, oldAggregate))
            assertEquals(LocalWriteResult.Stored, cache.save(key, codec, older))
            val physical = storage.values.filterKeys(storage::payload)
            storage.reject = true
            assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
            assertEquals(physical, storage.values.filterKeys(storage::payload))
            assertNull(cache.load(key, codec))
            if (key != OfflineReadCache.KEY_OBSERVED_ELEVATIONS) assertNull(cache.load(aggregate, aggregateCodec))
            assertTrue(cache.save(key, codec, fresh) is LocalWriteResult.Failed)
            val attempt = cache.beginPrivateRead(key)
            assertFalse(cache.resolvePrivateRead(key, attempt, true, listOf(key)))
            assertFalse(grant(cache, attempt, fresh))
            val refused = OfflineReadCache(storage, namespace)
            assertTrue(refused.privateReadDenied(key))
            assertNull(refused.load(key, codec))
            storage.reject = false
            assertTrue(grant(cache, cache.beginPrivateRead(key), fresh))
            val reopened = OfflineReadCache(storage, namespace)
            assertFalse(reopened.privateReadDenied(key))
            assertEquals(fresh, reopened.load(key, codec))
            if (key != aggregate && key != OfflineReadCache.KEY_OBSERVED_ELEVATIONS)
                assertNull(reopened.load(aggregate, aggregateCodec), "older derived aggregate must not revive")
        }
        val sight = io.tripventory.shared.api.SightCatalogItemDto(
            "catalogue", "sight", 1, "NATURE", "Old visit", visited = true)
        exercise(OfflineReadCache.KEY_TOP_SIGHTS, ListSerializer(io.tripventory.shared.api.SightCatalogItemDto.serializer()),
            listOf(sight), listOf(sight.copy(visited = false)), OfflineReadCache::grantTopSights)
        val trip = io.tripventory.shared.api.RoadTripDto("trip", "activity", "Old trip", "MANUAL", "COMPLETED",
            rowVersion = 1L, createdAt = "2026-01-01T00:00:00Z")
        exercise(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(io.tripventory.shared.api.RoadTripDto.serializer()),
            listOf(trip), emptyList(), OfflineReadCache::grantRoadTrips)
        val extreme = io.tripventory.shared.api.AchievementElevationExtremaDto(highest =
            io.tripventory.shared.api.AchievementElevationExtremeDto(500, 1, listOf(
                io.tripventory.shared.api.AchievementElevationSiteDto("old", "Old extreme"))))
        exercise(OfflineReadCache.KEY_OBSERVED_ELEVATIONS, io.tripventory.shared.api.AchievementElevationExtremaDto.serializer(),
            extreme, io.tripventory.shared.api.AchievementElevationExtremaDto(), OfflineReadCache::grantObservedElevations)
        exercise(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS, io.tripventory.shared.api.AchievementsDto.serializer(),
            io.tripventory.shared.api.AchievementsDto(totalTp = io.tripventory.shared.api.TpScoreDto(total = 13)),
            io.tripventory.shared.api.AchievementsDto(), OfflineReadCache::grantWrappedAchievements)
    }

    @Test
    fun `fingerprint refusal guards payload and ledger until exact replacement and retirement persist`() = runTest {
        val key = OfflineReadCache.KEY_TRAVEL_FINGERPRINT
        val ledger = OfflineReadCache.KEY_TRAVEL_FINGERPRINT_LEDGER
        val codec = io.tripventory.shared.api.TravelFingerprintCacheDto.serializer()
        val old = io.tripventory.shared.api.TravelFingerprintCacheDto("2026-01-01", io.tripventory.shared.api.TravelFingerprintDto(
            countries = listOf(io.tripventory.shared.api.TravelFingerprintCountryDto("synthetic-country", "Old")), countingVersion = "1"))
        val fresh = old.copy(result = io.tripventory.shared.api.TravelFingerprintDto(countingVersion = "2"))
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var blocked: String? = null
            fun blockedKey(name: String) = blocked?.let { name.contains(".$it.") || name.endsWith(".$it") } == true
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                if (blockedKey(key)) error("private payload write refused")
                values[key] = value
            }
            override fun remove(key: String) {
                if (blockedKey(key)) error("private payload erase refused")
                values.remove(key)
            }
        }
        val cache = OfflineReadCache(storage, "fingerprint-recovery")
        assertEquals(LocalWriteResult.Stored, cache.save(key, codec, old))
        assertEquals(LocalWriteResult.Stored, cache.save(ledger, String.serializer(), "synthetic-old-ledger"))
        storage.blocked = ledger
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertNull(cache.load(key, codec))
        assertNull(cache.load(ledger, String.serializer()))
        assertIs<LocalWriteResult.Failed>(cache.save(ledger, String.serializer(), "new-before-grant"))
        val attempt = cache.beginPrivateRead(key)
        assertFalse(cache.resolvePrivateRead(key, attempt, true, listOf(key)))
        assertFalse(cache.grantTravelFingerprint(attempt, fresh))
        val deniedRestart = OfflineReadCache(storage, "fingerprint-recovery")
        assertTrue(deniedRestart.privateReadDenied(key))
        assertNull(deniedRestart.load(ledger, String.serializer()))
        storage.blocked = key
        assertFalse(cache.grantTravelFingerprint(cache.beginPrivateRead(key), fresh))
        assertTrue(cache.privateReadDenied(key))
        storage.blocked = null
        assertTrue(cache.grantTravelFingerprint(cache.beginPrivateRead(key), fresh))
        val reopened = OfflineReadCache(storage, "fingerprint-recovery")
        assertFalse(reopened.privateReadDenied(key))
        assertEquals(fresh, reopened.load(key, codec))
        assertNull(reopened.load(ledger, String.serializer()), "older reveal ledger must not revive")
        assertEquals(LocalWriteResult.Stored, reopened.save(ledger, String.serializer(), "fresh-ledger"))
    }

    @Test
    fun `fingerprint refusal persists when a successor read starts while the marker lock is occupied`() = runTest {
        val key = OfflineReadCache.KEY_TRAVEL_FINGERPRINT
        val ledger = OfflineReadCache.KEY_TRAVEL_FINGERPRINT_LEDGER
        val codec = io.tripventory.shared.api.TravelFingerprintCacheDto.serializer()
        val old = io.tripventory.shared.api.TravelFingerprintCacheDto("2026-01-01",
            io.tripventory.shared.api.TravelFingerprintDto(countingVersion = "old"))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var hold = false
            var failErase = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(name: String) {
                if (failErase && (name.contains(".$key.") || name.contains(".$ledger."))) error("erase refused")
                values.remove(name)
            }
            override suspend fun awaitPersistence() {
                if (hold) { hold = false; entered.complete(Unit); release.await() }
            }
        }
        val cache = OfflineReadCache(storage, "fingerprint-successor")
        assertEquals(LocalWriteResult.Stored, cache.save(key, codec, old))
        assertEquals(LocalWriteResult.Stored, cache.save(ledger, String.serializer(), "old-ledger"))
        storage.hold = true
        val unrelated = async { cache.resolvePrivateRead("unrelated", cache.beginPrivateRead("unrelated"), false) }
        entered.await()
        storage.failErase = true
        val denied = async { cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)) }
        runCurrent()
        assertTrue(cache.privateReadDenied(key))
        assertNull(cache.load(ledger, String.serializer()))
        cache.beginPrivateRead(key) // a successor fetch starts, but no authoritative grant exists
        release.complete(Unit)
        unrelated.await(); denied.await()
        val restarted = OfflineReadCache(storage, "fingerprint-successor")
        assertTrue(restarted.privateReadDenied(key))
        assertNull(restarted.load(key, codec))
        assertNull(restarted.load(ledger, String.serializer()))
        storage.failErase = false
        val fresh = old.copy(result = old.result.copy(countingVersion = "new"))
        assertTrue(restarted.grantTravelFingerprint(restarted.beginPrivateRead(key), fresh))
        val recovered = OfflineReadCache(storage, "fingerprint-successor")
        assertEquals(fresh, recovered.load(key, codec))
        assertNull(recovered.load(ledger, String.serializer()))
    }

    @Test
    fun `fingerprint recovery cannot clear a durable denial after the original login retires`() = runTest {
        val key = OfflineReadCache.KEY_TRAVEL_FINGERPRINT
        val ledger = OfflineReadCache.KEY_TRAVEL_FINGERPRINT_LEDGER
        val codec = io.tripventory.shared.api.TravelFingerprintCacheDto.serializer()
        val fresh = io.tripventory.shared.api.TravelFingerprintCacheDto("2026-01-01",
            io.tripventory.shared.api.TravelFingerprintDto(countingVersion = "fresh"))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var hold = false
            private var flush = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(name: String, value: String) {
                values[name] = value
                if (hold && name.contains(".$ledger.")) { hold = false; flush = true }
            }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                if (flush) { flush = false; entered.complete(Unit); release.await() }
            }
        }
        val cache = OfflineReadCache(storage, "fingerprint-owner-recovery")
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        var owner = true
        storage.hold = true
        val pending = async { cache.grantTravelFingerprint(cache.beginPrivateRead(key), fresh) { owner } }
        entered.await()
        owner = false
        release.complete(Unit)
        assertFalse(pending.await())
        val reopened = OfflineReadCache(storage, "fingerprint-owner-recovery")
        assertTrue(reopened.privateReadDenied(key))
        assertNull(reopened.load(key, codec))
        assertNull(reopened.load(ledger, String.serializer()))
        assertTrue(reopened.grantTravelFingerprint(reopened.beginPrivateRead(key), fresh))
        assertEquals(fresh, reopened.load(key, codec))
    }

    @Test
    fun `country denial cannot be granted until its exact replacement survives storage failure`() = runTest {
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var rejectPayload = false
            var rejectFlush = false
            var failedFlushes = 0
            fun payload(name: String) = name.contains(".$key.") || name.endsWith(".$key")
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                if (rejectPayload && payload(key)) error("country replacement refused")
                values[key] = value
            }
            override fun remove(key: String) {
                if (rejectPayload && payload(key)) error("country eviction refused")
                values.remove(key)
            }
            override suspend fun awaitPersistence() {
                if (rejectFlush) {
                    failedFlushes++
                    error("country persistence refused")
                }
            }
        }
        val cache = OfflineReadCache(storage, "country-recovery")
        val codec = CountryProgressDto.serializer()
        val old = countryProgress("PL")
        val fresh = countryProgress("FR")
        assertEquals(LocalWriteResult.Stored, cache.save(key, codec, old))
        // A prior-version fallback can also survive the same failed eviction.
        storage.values["tripventory.cache.country-recovery.$key"] = Json.encodeToString(codec, old)
        val oldPhysical = storage.values.filterKeys(storage::payload)
        assertTrue(oldPhysical.isNotEmpty())
        storage.rejectPayload = true
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertEquals(oldPhysical, storage.values.filterKeys(storage::payload), "fixture really leaves denied old bytes on disk")
        assertTrue(cache.privateReadDenied(key))
        assertNull(cache.load(key, codec))
        assertTrue(cache.save(key, codec, fresh) is LocalWriteResult.Failed, "ordinary writes remain guarded")
        val untyped = cache.beginPrivateRead(key)
        assertFalse(cache.resolvePrivateRead(key, untyped, true, listOf(key)))
        assertFalse(cache.grantCountryProgress(cache.beginPrivateRead(key), fresh), "replacement write failed")
        val refused = OfflineReadCache(storage, "country-recovery")
        assertTrue(refused.privateReadDenied(key))
        assertNull(refused.load(key, codec))

        storage.rejectPayload = false
        storage.rejectFlush = true
        assertFalse(cache.grantCountryProgress(cache.beginPrivateRead(key), fresh), "replacement flush failed")
        assertEquals(1, storage.failedFlushes)
        assertTrue(OfflineReadCache(storage, "country-recovery").privateReadDenied(key))
        assertNull(cache.load(key, codec))
        storage.rejectFlush = false
        assertTrue(cache.grantCountryProgress(cache.beginPrivateRead(key), fresh))
        val reopened = OfflineReadCache(storage, "country-recovery")
        assertFalse(reopened.privateReadDenied(key))
        assertEquals(fresh, reopened.load(key, codec))
        assertNull(OfflineReadCache(storage, "other-account").load(key, codec))
    }

    @Test
    fun `country recovery cannot fall back to old Settings chunks or an asynchronously undeleted legacy key`() = runTest {
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val namespace = "country-migration"
        val prefix = "tripventory.store.cache.$namespace.$key."
        val legacyKey = "tripventory.cache.$namespace.$key"
        val codec = CountryProgressDto.serializer()
        val old = countryProgress("PL")
        val fresh = countryProgress("FR")
        val primaryDisk = mutableMapOf<String, String>()
        fun primary(): OfflineCacheStorage = object : OfflineCacheStorage {
            val memory = primaryDisk.toMutableMap()
            override fun getStringOrNull(key: String) = memory[key]
            override fun putString(key: String, value: String) { memory[key] = value; primaryDisk[key] = value }
            override fun remove(key: String) {
                memory.remove(key)
                // Model Wasm's failed asynchronous delete: the queue drains, but reopen sees the old bytes.
                if (key != legacyKey) primaryDisk.remove(key)
            }
        }
        val legacy = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var refuseCountryDeletes = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) {
                if (refuseCountryDeletes && (key.startsWith(prefix) || key == legacyKey)) error("Settings delete refused")
                values.remove(key)
            }
        }
        assertEquals(LocalWriteResult.Stored, OfflineReadCache(legacy, namespace).save(key, codec, old))
        primaryDisk[legacyKey] = Json.encodeToString(codec, old)
        legacy.values[legacyKey] = Json.encodeToString(codec, old)
        legacy.refuseCountryDeletes = true
        val cache = OfflineReadCache(MigratingStorage(primary(), legacy), namespace)
        // Missing primary chunks do not borrow the older Settings generation even before recovery.
        assertNull(cache.load(key, codec))
        val sightCodec = TopSightsProgressDto.serializer()
        val sightsKey = OfflineReadCache.KEY_TOP_SIGHTS
        val primarySight = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private-primary"))
        assertEquals(LocalWriteResult.Stored, cache.save(sightsKey, sightCodec, primarySight))
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertTrue(cache.grantCountryProgress(cache.beginPrivateRead(key), fresh))
        val recovered = OfflineReadCache(MigratingStorage(primary(), legacy), namespace)
        assertEquals(fresh, recovered.load(key, codec))
        assertEquals(primarySight, recovered.load(sightsKey, sightCodec), "Country recovery leaves separately authorized records alone")
        // Simulate later eviction/corruption of the primary generation, with old copies still present.
        primaryDisk.keys.filter { it.startsWith(prefix) }.forEach { primaryDisk.remove(it) }
        assertTrue(primaryDisk[legacyKey] != null)
        assertTrue(legacy.values.keys.any { it.startsWith(prefix) })
        assertNull(OfflineReadCache(MigratingStorage(primary(), legacy), namespace).load(key, codec))
        // If the platform cannot be opened, the provider's Settings fallback must not become trusted.
        val unavailable = OfflineReadCache(PlatformUnavailableStorage(legacy), namespace)
        assertNull(unavailable.load(key, codec))
        assertTrue(unavailable.save(key, codec, fresh) is LocalWriteResult.Failed)
        assertEquals(old, OfflineReadCache(legacy, namespace).load(key, codec), "standalone direct store still supports its own chunked data")
        // Top sights are now a typed sensitive record domain. The independently
        // existing legacy bytes are not proof that the unavailable primary allowed them.
        val legacySight = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private-legacy"))
        val standalone = OfflineReadCache(legacy, namespace)
        assertEquals(LocalWriteResult.Stored, standalone.save(sightsKey, sightCodec, legacySight))
        assertEquals(legacySight, standalone.load(sightsKey, sightCodec))
        assertNull(unavailable.load(sightsKey, sightCodec))
        assertFalse(unavailable.confirmsPersisted(sightsKey, sightCodec, legacySight), "Matching legacy bytes are not a persisted private copy")
        assertTrue(unavailable.save(sightsKey, sightCodec, primarySight) is LocalWriteResult.Failed)
        assertEquals(legacySight, standalone.load(sightsKey, sightCodec), "An inaccessible private save cannot overwrite Settings")
        // The genuinely public country directory still uses ordinary fallback.
        val directoryKey = OfflineReadCache.KEY_COUNTRY_DIRECTORY
        val directory = "ABW\tAW\tAWG\tAmerica/Puerto_Rico\t127\t127\tA,B,F\tAruba\tAruba\tAruba\tAruba\tAruba\tAruba\tAruba\tAruba"
        assertEquals(LocalWriteResult.Stored, unavailable.save(directoryKey, String.serializer(), directory))
        assertEquals(directory, unavailable.load(directoryKey, String.serializer()))
        assertTrue(unavailable.confirmsPersisted(directoryKey, String.serializer(), directory))
    }

    @Test
    fun `platform reopening honors a country refusal recorded while only Settings was available`() = runTest {
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val namespace = "country-return"
        val codec = CountryProgressDto.serializer()
        val primary = InMemoryCacheStorage()
        val fallback = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var refuseMarkerWrites = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                if (refuseMarkerWrites && key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) error("Settings marker refusal")
                values[key] = value
            }
            override fun remove(key: String) {
                if (refuseMarkerWrites && key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) error("Settings marker refusal")
                values.remove(key)
            }
        }
        val first = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        val primaryOnly = "primary-existing-denial"
        assertTrue(first.resolvePrivateRead(primaryOnly, first.beginPrivateRead(primaryOnly), false))
        assertTrue(first.grantCountryProgress(first.beginPrivateRead(key), countryProgress("PL")))
        val unavailable = OfflineReadCache(PlatformUnavailableStorage(fallback), namespace)
        val unrelated = "only-fallback-denial"
        assertTrue(unavailable.resolvePrivateRead(unrelated, unavailable.beginPrivateRead(unrelated), false))
        assertTrue(unavailable.resolvePrivateRead(key, unavailable.beginPrivateRead(key), false, listOf(key)))
        // Older firmware may still have a distinct single-entry marker; the primary
        // marker save's migration cleanup must not erase its unrelated refusal.
        val singleOnly = "only-single-fallback-denial"
        val singleMarker = "tripventory.cache.$namespace.${OfflineReadCache.KEY_PRIVATE_READ_DENIALS}"
        fallback.values[singleMarker] = Json.encodeToString(SetSerializer(String.serializer()), setOf(key, singleOnly))
        val returned = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertTrue(returned.privateReadDenied(key))
        assertTrue(returned.privateReadDenied(primaryOnly))
        assertFalse(returned.privateReadDenied(unrelated), "only the country bit is imported from fallback")
        assertFalse(returned.privateReadDenied(singleOnly))
        assertNull(returned.load(key, codec))
        // Confirming new data is insufficient if the fallback refusal could not be replaced.
        fallback.refuseMarkerWrites = true
        assertFalse(returned.grantCountryProgress(returned.beginPrivateRead(key), countryProgress("FR")))
        assertTrue(OfflineReadCache(MigratingStorage(primary, fallback), namespace).privateReadDenied(key))
        fallback.refuseMarkerWrites = false
        val fresh = countryProgress("DE")
        assertTrue(returned.grantCountryProgress(returned.beginPrivateRead(key), fresh))
        val reopened = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertFalse(reopened.privateReadDenied(key))
        assertTrue(reopened.privateReadDenied(primaryOnly))
        assertEquals(fresh, reopened.load(key, codec))
        assertEquals(setOf(singleOnly), Json.decodeFromString(SetSerializer(String.serializer()),
            checkNotNull(fallback.values[singleMarker])), "primary marker save cannot delete the independent fallback marker")
        val fallbackReopened = OfflineReadCache(PlatformUnavailableStorage(fallback), namespace)
        assertTrue(fallbackReopened.privateReadDenied(unrelated))
        assertTrue(fallbackReopened.privateReadDenied(singleOnly), "single-entry-only refusal was canonicalized before cleanup")
        assertNull(fallbackReopened.load(key, codec))
    }

    @Test
    fun `country marker migration without a primary marker preserves both fallback formats`() = runTest {
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val codec = CountryProgressDto.serializer()
        val markerCodec = SetSerializer(String.serializer())
        for (hasChunked in listOf(false, true)) {
            val namespace = "country-marker-migrate-$hasChunked"
            val singleMarker = "tripventory.cache.$namespace.${OfflineReadCache.KEY_PRIVATE_READ_DENIALS}"
            val primary = InMemoryCacheStorage()
            val fallback = InMemoryCacheStorage()
            val chunkOnly = "chunk-only-refusal"
            val singleOnly = "single-only-refusal"
            if (hasChunked) {
                val unavailable = OfflineReadCache(PlatformUnavailableStorage(fallback), namespace)
                assertTrue(unavailable.resolvePrivateRead(chunkOnly, unavailable.beginPrivateRead(chunkOnly), false))
            }
            fallback.putString(singleMarker, Json.encodeToString(markerCodec, setOf(key, singleOnly)))
            // There is no primary marker: the single-only case exercises migrateLegacy.
            val recovered = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
            assertTrue(recovered.privateReadDenied(key))
            assertEquals(setOf(key, singleOnly), Json.decodeFromString(markerCodec,
                checkNotNull(fallback.getStringOrNull(singleMarker))), "primary migration must preserve its fallback witness")
            assertNull(recovered.load(key, codec))
            val fresh = countryProgress("DE")
            assertTrue(recovered.grantCountryProgress(recovered.beginPrivateRead(key), fresh))
            assertEquals(fresh, OfflineReadCache(MigratingStorage(primary, fallback), namespace).load(key, codec))
            val fallbackReopened = OfflineReadCache(PlatformUnavailableStorage(fallback), namespace)
            assertFalse(fallbackReopened.privateReadDenied(key))
            assertTrue(fallbackReopened.privateReadDenied(singleOnly))
            assertEquals(hasChunked, fallbackReopened.privateReadDenied(chunkOnly))
            assertEquals(setOf(singleOnly), Json.decodeFromString(markerCodec,
                checkNotNull(fallback.getStringOrNull(singleMarker))))
            assertNull(fallbackReopened.load(key, codec))
        }
    }

    @Test
    fun `primary marker confirmation cannot borrow equal fallback bytes after a failed primary flush`() = runTest {
        val marker = OfflineReadCache.KEY_PRIVATE_READ_DENIALS
        val codec = SetSerializer(String.serializer())
        val denial = setOf(OfflineReadCache.KEY_COUNTRIES_PROGRESS, "fallback-refusal")
        val namespace = "country-primary-confirmation"
        val fallback = InMemoryCacheStorage()
        assertEquals(LocalWriteResult.Stored, OfflineReadCache(fallback, namespace).save(marker, codec, denial))
        val primary = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { values.clear() }
        }
        val cache = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertEquals(LocalWriteResult.Stored, cache.save(marker, codec, denial))
        assertFalse(cache.confirmsPersisted(marker, codec, denial))
        assertEquals(denial, OfflineReadCache(fallback, namespace).load(marker, codec))
        assertTrue(OfflineReadCache(MigratingStorage(primary, fallback), namespace)
            .privateReadDenied(OfflineReadCache.KEY_COUNTRIES_PROGRESS))
    }

    @Test
    fun `held country replacement confirmation times out without clearing its durable refusal`() = runTest {
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val entered = CompletableDeferred<Unit>()
        val held = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var block = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                if (block) { entered.complete(Unit); held.await() }
            }
        }
        val cache = OfflineReadCache(storage, "country-timeout")
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        storage.block = true
        val grant = async { cache.grantCountryProgress(cache.beginPrivateRead(key), countryProgress("FR")) }
        entered.await()
        advanceTimeBy(2_001L)
        runCurrent()
        assertFalse(grant.await())
        assertTrue(OfflineReadCache(storage, "country-timeout").privateReadDenied(key))
        storage.block = false
        assertTrue(cache.grantCountryProgress(cache.beginPrivateRead(key), countryProgress("DE")))
    }

    @Test
    fun `country replacement flush cannot clear a newer denial or resurrect an erased owner`() = runTest {
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var nextFlush: Pair<CompletableDeferred<Unit>, CompletableDeferred<Unit>>? = null
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                val gate = nextFlush ?: return
                nextFlush = null
                gate.first.complete(Unit)
                gate.second.await()
            }
        }
        val cache = OfflineReadCache(storage, "country-race")
        val codec = CountryProgressDto.serializer()
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        storage.nextFlush = entered to release
        val older = cache.beginPrivateRead(key)
        val oldGrant = async { cache.grantCountryProgress(older, countryProgress("PL")) }
        entered.await()
        assertTrue(cache.privateReadDenied(key))
        val newer = cache.beginPrivateRead(key)
        val denial = async { cache.resolvePrivateRead(key, newer, false, listOf(key)) }
        val otherScope = "unrelated-private-scope"
        val otherDenial = async { cache.resolvePrivateRead(otherScope, cache.beginPrivateRead(otherScope), false) }
        runCurrent()
        assertTrue(cache.privateReadDenied(otherScope))
        release.complete(Unit)
        assertFalse(oldGrant.await())
        assertTrue(denial.await())
        assertTrue(otherDenial.await())
        assertTrue(OfflineReadCache(storage, "country-race").privateReadDenied(key))
        assertNull(cache.load(key, codec))

        val erasedEntered = CompletableDeferred<Unit>()
        val erasedRelease = CompletableDeferred<Unit>()
        storage.nextFlush = erasedEntered to erasedRelease
        val erased = async { cache.grantCountryProgress(cache.beginPrivateRead(key), countryProgress("FR")) }
        erasedEntered.await()
        cache.clearAll()
        val replacement = countryProgress("DE")
        val otherAccount = OfflineReadCache(storage, "other-account")
        assertEquals(LocalWriteResult.Stored, otherAccount.save(key, codec, replacement))
        erasedRelease.complete(Unit)
        assertFalse(erased.await())
        assertNull(cache.load(key, codec))
        assertEquals(replacement, otherAccount.load(key, codec))

        // Successful recovery also preserves an unrelated denial that started during its flush.
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        val finalEntered = CompletableDeferred<Unit>()
        val finalRelease = CompletableDeferred<Unit>()
        storage.nextFlush = finalEntered to finalRelease
        val finalGrant = async { cache.grantCountryProgress(cache.beginPrivateRead(key), replacement) }
        finalEntered.await()
        val unrelated = async { cache.resolvePrivateRead(otherScope, cache.beginPrivateRead(otherScope), false) }
        runCurrent()
        finalRelease.complete(Unit)
        assertTrue(finalGrant.await())
        assertTrue(unrelated.await())
        val reopened = OfflineReadCache(storage, "country-race")
        assertTrue(reopened.privateReadDenied(otherScope))
        assertFalse(reopened.privateReadDenied(key))
        assertEquals(replacement, reopened.load(key, codec))
    }

    @Test
    fun `cancelling country replacement confirmation keeps its durable refusal`() = runTest {
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var hold = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                if (hold) { entered.complete(Unit); release.await() }
            }
        }
        val cache = OfflineReadCache(storage, "country-cancel")
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        storage.hold = true
        val job = launch { cache.grantCountryProgress(cache.beginPrivateRead(key), countryProgress("PL")) }
        entered.await()
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        val reopened = OfflineReadCache(storage, "country-cancel")
        assertTrue(reopened.privateReadDenied(key))
        assertNull(reopened.load(key, CountryProgressDto.serializer()))
    }

    @Test
    fun `period index quota failure is preserved for the snapshot and blocks publication`() = runTest {
        val backing = InMemoryCacheStorage()
        val storage = object : OfflineCacheStorage by backing {
            override fun putString(key: String, value: String) {
                if (key.endsWith(".overview_period_keys.manifest")) error("Storage quota exceeded")
                backing.putString(key, value)
            }
        }
        val key = "overview_stats_v3_all"
        val events = mutableListOf<LocalWriteResult>()
        val cache = OfflineReadCache(storage, namespace = "A",
            onSave = { eventKey, result -> if (eventKey == key) events += result })
        val codec = TopSightsProgressDto.serializer()
        val result = cache.saveOverviewPeriod(key, codec, TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private")))
        assertEquals<LocalWriteResult>(LocalWriteResult.QuotaExceeded, result)
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.QuotaExceeded), events)
        assertNull(cache.load(key, codec))
    }

    @Test
    fun `overview index exact receipt does not wait behind unrelated later writes and false receipt never saves a snapshot`() = runTest {
        val relevant = CompletableDeferred<Boolean>()
        val unrelated = CompletableDeferred<Unit>()
        val receiptEntered = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var receipt: CompletableDeferred<Boolean> = relevant
            var entered = receiptEntered
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { unrelated.await() }
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                assertTrue(keys.all { it.startsWith("tripventory.store.cache.A.overview_period_keys.") })
                assertTrue(keys.any { it.endsWith(".manifest") } && keys.any { it.endsWith(".c0") })
                entered.complete(Unit)
                return receipt.await()
            }
        }
        val events = mutableListOf<LocalWriteResult>()
        val key = "overview_stats_v3_all"
        val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
        val codec = TopSightsProgressDto.serializer()
        val cache = OfflineReadCache(MigratingStorage(storage, InMemoryCacheStorage()), namespace = "A",
            onSave = { eventKey, result -> if (eventKey == key) events += result })
        val failed = async { cache.saveOverviewPeriod(key, codec, payload) }
        receiptEntered.await()
        assertTrue(storage.values.keys.none { it.contains(key) })
        relevant.complete(false)
        assertEquals(LocalWriteResult.Failed("period-index"), failed.await())
        assertNull(cache.load(key, codec))
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Failed("period-index")), events)

        storage.receipt = CompletableDeferred()
        storage.entered = CompletableDeferred()
        val recovered = async { cache.saveOverviewPeriod(key, codec, payload) }
        storage.entered.await()
        assertNull(cache.load(key, codec))
        storage.receipt.complete(true)
        assertEquals(LocalWriteResult.Stored, recovered.await())
        assertEquals(payload, cache.load(key, codec))
        assertTrue(key in cache.overviewPeriodKeys())
        assertEquals(LocalWriteResult.Stored, events.last())
        val indexBefore = storage.values.filterKeys { it.contains(".overview_period_keys.") }
        storage.receipt = CompletableDeferred()
        storage.entered = CompletableDeferred()
        val refresh = async { cache.saveOverviewPeriod(key, codec, payload) }
        storage.entered.await()
        assertFalse(refresh.isCompleted)
        assertEquals(indexBefore, storage.values.filterKeys { it.contains(".overview_period_keys.") })
        storage.receipt.complete(true)
        assertEquals(LocalWriteResult.Stored, refresh.await())
        assertFalse(unrelated.isCompleted)
        unrelated.complete(Unit)
    }

    @Test
    fun `only the precise primary index receipt permits a period write during other catalogue work`() = runTest {
        var gate = CompletableDeferred<Boolean>()
        val storage = object : OfflineCacheStorage by InMemoryCacheStorage() {
            var confirm = false
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                assertTrue(keys.all { it.startsWith("tripventory.store.cache.A.overview_period_keys.") })
                assertTrue(keys.any { it.endsWith(".manifest") } && keys.any { it.endsWith(".c0") })
                return if (confirm) true else gate.await()
            }
            override suspend fun awaitPersistence() { error("Unrelated transaction queue must not be awaited") }
        }
        val cache = OfflineReadCache(MigratingStorage(storage, InMemoryCacheStorage()), namespace = "A")
        val key = "overview_stats_v3_all"
        val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
        val codec = TopSightsProgressDto.serializer()
        val writing = async { cache.saveOverviewPeriod(key, codec, payload) }
        runCurrent()
        assertFalse(writing.isCompleted)
        assertNull(cache.load(key, codec))
        gate.complete(false)
        assertEquals(LocalWriteResult.Failed("period-index"), writing.await())
        assertNull(cache.load(key, codec))
        gate = CompletableDeferred()
        val stalled = async { cache.saveOverviewPeriod(key, codec, payload) }
        advanceTimeBy(1_999)
        runCurrent()
        assertFalse(stalled.isCompleted)
        advanceTimeBy(1)
        runCurrent()
        assertTrue(stalled.isCompleted, "A hung index must release the shared lock after two seconds")
        assertEquals(LocalWriteResult.Failed("period-index"), stalled.await())
        gate.complete(true)
        runCurrent()
        assertNull(cache.load(key, codec), "A late index callback cannot authorize the abandoned payload")
        storage.confirm = true
        assertEquals(LocalWriteResult.Stored, cache.saveOverviewPeriod(key, codec, payload))
        assertEquals(payload, cache.load(key, codec))
    }

    @Test
    fun `account cleanup fences a suspended overview period save`() = runTest {
        for (deny in listOf(false, true)) {
            val gate = CompletableDeferred<Unit>()
            val storage = object : OfflineCacheStorage {
                val values = mutableMapOf<String, String>()
                override fun getStringOrNull(key: String) = values[key]
                override fun putString(key: String, value: String) { values[key] = value }
                override fun remove(key: String) { values.remove(key) }
                override suspend fun awaitPersistence() { gate.await() }
            }
            val events = mutableListOf<LocalWriteResult>()
            val cache = OfflineReadCache(storage, "overview-retired-$deny", onSave = { k, result ->
                if (k == OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS) events += result
            })
            val key = "overview_stats_v3_all"
            val codec = TopSightsProgressDto.serializer()
            val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
            launch { cache.saveOverviewPeriod(key, codec, payload) }
            runCurrent()
            if (deny) launch { cache.resolvePrivateRead("overview-stats", cache.beginPrivateRead("overview-stats"), false, listOf(key)) }
            else cache.clearAll()
            runCurrent()
            gate.complete(Unit)
            runCurrent()
            val restarted = OfflineReadCache(storage, "overview-retired-$deny")
            assertNull(restarted.load(key, codec))
            if (deny) assertTrue(restarted.privateReadDenied("overview-stats"))
            else assertTrue(restarted.overviewPeriodKeys().isEmpty())
            assertTrue(events.isEmpty())
        }
    }

    @Test
    fun `duplicate denial skips redundant disk writes only after persistence succeeded`() = runTest {
        var writes = 0
        var failWrite = true
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                if (key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) {
                    writes++
                    if (failWrite) throw IllegalStateException("storage full")
                }
                values[key] = value
            }
            override fun remove(key: String) { values.remove(key) }
        }
        val cache = OfflineReadCache(storage, namespace = "A")
        val scope = "entity:airport"
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        assertTrue(cache.privateReadDenied(scope))
        val afterFailed = writes
        assertTrue(afterFailed > 0)
        failWrite = false
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        val afterPersisted = writes
        assertTrue(afterPersisted > afterFailed)
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        assertEquals(afterPersisted, writes)
        cache.clearAll()
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        assertTrue(writes > afterPersisted)
    }

    @Test
    fun `failed stale grant compensation invalidates remembered durable marker`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var gate: CompletableDeferred<Unit>? = null
            var refuseMarkerWrites = false
            var markerWrites = 0
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                if (key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) {
                    markerWrites++
                    if (refuseMarkerWrites) throw IllegalStateException("synthetic marker storage refusal")
                }
                values[key] = value
            }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { gate?.await() }
        }
        val cache = OfflineReadCache(storage, namespace = "A")
        val key = "entity:airport"
        val payloadKey = OfflineReadCache.KEY_FLIGHTS
        val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
        cache.save(payloadKey, TopSightsProgressDto.serializer(), payload)
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(payloadKey)))
        val gate = CompletableDeferred<Unit>()
        storage.gate = gate
        val stale = cache.beginPrivateRead(key)
        val saved = CompletableDeferred<Boolean>()
        launch { saved.complete(cache.resolvePrivateRead(key, stale, true, listOf(payloadKey))) }
        runCurrent() // The optimistic grant has written the empty marker but has not confirmed it.
        val next = cache.beginPrivateRead(key)
        storage.refuseMarkerWrites = true
        gate.complete(Unit)
        assertFalse(saved.await())
        assertTrue(cache.privateReadDenied(key))
        assertNull(cache.load(payloadKey, TopSightsProgressDto.serializer())) // fail closed on repair refusal
        val attempts = storage.markerWrites
        storage.refuseMarkerWrites = false
        assertTrue(cache.resolvePrivateRead(key, next, false, listOf(payloadKey)))
        assertTrue(storage.markerWrites > attempts, "a prior verified marker is no longer evidence")
        assertTrue(OfflineReadCache(storage, namespace = "A").privateReadDenied(key))
    }

    @Test
    fun `returns null gracefully when cached payload is corrupt`() {
        val storage = InMemoryCacheStorage()
        storage.putString("tripventory.cache.local.top_sights", "{corrupt-json")
        val cache = OfflineReadCache(storage, namespace = "local")

        assertNull(cache.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
    }
    @Test
    fun `ordinary allowed country response remains usable when offline persistence refuses writes`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var refuse = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                check(!refuse) { "injected unavailable storage" }
                values[key] = value
            }
            override fun remove(key: String) {
                check(!refuse) { "injected unavailable storage" }
                values.remove(key)
            }
        }
        val cache = OfflineReadCache(storage, "ordinary-country-refusal")
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val old = countryProgress("PL")
        val fresh = countryProgress("DE")
        cache.save(key, CountryProgressDto.serializer(), old)
        storage.refuse = true
        assertTrue(cache.grantCountryProgress(cache.beginPrivateRead(key), fresh))
        assertFalse(cache.privateReadDenied(key))
        assertTrue(cache.load(key, CountryProgressDto.serializer()) != fresh,
            "A failed local write is not a durable receipt for the fresh response")
    }


    @Test
    fun `overview publication waits for its own durable index but not a later unrelated queue`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var index = CompletableDeferred<Boolean>()
            var entered = CompletableDeferred<Unit>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() = error("Must not wait the unrelated queue")
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? {
                val prefix = "tripventory.store.cache.overview-exact-index.overview_period_keys"
                assertTrue("$prefix.manifest" in keys)
                assertTrue(keys.any { it.startsWith("$prefix.g") && ".c" in it })
                assertTrue(keys.all { it.startsWith("$prefix.") })
                entered.complete(Unit)
                return index.await()
            }
        }
        val events = mutableListOf<LocalWriteResult>()
        val cache = OfflineReadCache(MigratingStorage(storage, InMemoryCacheStorage()), "overview-exact-index",
            onSave = { k, result -> if (k == OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS) events += result })
        val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
        val codec = TopSightsProgressDto.serializer()
        for (i in 0..2) {
            val key = "overview_stats_v3_$i"
            storage.index = CompletableDeferred()
            storage.entered = CompletableDeferred()
            events.clear()
            val publish = async { cache.saveOverviewPeriod(key, codec, payload) }
            storage.entered.await()
            assertFalse(publish.isCompleted)
            assertNull(cache.load(key, codec))
            assertTrue(events.isEmpty())
            if (i == 2) io.tripventory.shared.offline.store.OfflineStorageProvider.reportDeferredFailure(
                "tripventory.store.cache.overview-exact-index.overview_period_keys.manifest", LocalWriteResult.QuotaExceeded)
            storage.index.complete(i != 1)
            assertEquals(if (i == 1) LocalWriteResult.Failed("period-index") else LocalWriteResult.Stored, publish.await())
            assertEquals(if (i == 1) null else payload, cache.load(key, codec))
            assertEquals(listOf(when (i) {
                0 -> LocalWriteResult.Stored
                1 -> LocalWriteResult.Failed("period-index-receipt")
                else -> LocalWriteResult.QuotaExceeded
            }), events)
        }
    }


}
