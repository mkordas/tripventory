package io.tripventory.shared.offline

import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.api.TravelAnalyticsDto
import io.tripventory.shared.api.TravelAnalyticsPeriodDto
import io.tripventory.shared.api.TravelAnalyticsContinentsDto
import io.tripventory.shared.api.TravelAnalyticsCoverageDto
import io.tripventory.shared.api.TravelAnalyticsFlightsDto
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class OverviewOwnedReceiptTest {
    private val today = LocalDate(2026, 12, 31)
    private val statsIdentity = OverviewReadIdentity.Stats(AnalyticsPeriod.Lifetime)
    private val range = AnalyticsPeriod.Range(LocalDate(2026, 1, 2), LocalDate(2026, 1, 7))
    private val analyticsIdentity = OverviewReadIdentity.Analytics(range, true, today)
    private val stats = OverviewStatsDto(visitedCountries = 17)
    private val analytics = TravelAnalyticsDto(
        TravelAnalyticsPeriodDto("RANGE", "2026-01-02", "2026-01-07"),
        kinds = emptyList(), continents = TravelAnalyticsContinentsDto(0, 0),
        flights = TravelAnalyticsFlightsDto(
            count = 0, dateOnly = 0, monthOnly = 0, yearOnly = 0, possible = 0, distanceKm = 0L,
            distanceCoverage = TravelAnalyticsCoverageDto("COMPLETE", 0), minutesInAir = 0L,
            minutesCoverage = TravelAnalyticsCoverageDto("COMPLETE", 0), possibleDuplicates = 0,
        ),
    )

    @Test
    fun `parallel independent exact payloads eventually persist the same owner without false failure`() = runTest {
        val gate = CompletableDeferred<Boolean>()
        val storage = object : OfflineCacheStorage by InMemoryCacheStorage() {
            override suspend fun awaitPersistenceFor(keys: Set<String>) =
                if (keys.any { ".overview_period_keys." in it }) gate.await() else true
        }
        val events = mutableMapOf<String, LocalWriteResult>()
        val cache = OfflineReadCache(storage, "A") { key, result -> events[key] = result }
        val first = cache.beginOverviewRead(statsIdentity)
        val second = cache.beginOverviewRead(analyticsIdentity)
        assertEquals(OverviewReadGrant.Ordinary, cache.grantOverviewStats(first, stats) { true })
        assertEquals(OverviewReadGrant.Ordinary, cache.grantOverviewAnalytics(second, analytics) { true })
        val savingStats = async { cache.persistOwnedOverview(first, stats, { true }) { backgroundScope.launch { it() } } }
        val savingAnalytics = async { cache.persistOwnedOverview(second, analytics, { true }) { backgroundScope.launch { it() } } }
        advanceTimeBy(4_001); runCurrent()
        assertEquals(LocalWriteResult.Failed("period-receipt-unconfirmed"), savingStats.await())
        assertEquals(LocalWriteResult.Failed("period-receipt-unconfirmed"), savingAnalytics.await())
        assertNull(cache.load(statsIdentity.key, OverviewStatsDto.serializer()))
        assertNull(cache.load(analyticsIdentity.key, TravelAnalyticsDto.serializer()))
        assertEquals(setOf(statsIdentity.key, analyticsIdentity.key), cache.overviewUnconfirmed.value.keys)
        gate.complete(true); runCurrent()
        assertTrue(cache.overviewUnconfirmed.value.isEmpty())
        assertEquals(stats, cache.load(statsIdentity.key, OverviewStatsDto.serializer()))
        assertEquals(analytics, cache.load(analyticsIdentity.key, TravelAnalyticsDto.serializer()))
        assertEquals(setOf(statsIdentity.key, analyticsIdentity.key), cache.overviewPeriodKeys())
        assertEquals(LocalWriteResult.Stored, events[statsIdentity.key])
        assertEquals(LocalWriteResult.Stored, events[analyticsIdentity.key])
    }

    @Test
    fun `root refusal remains effective for an older analytics response even after a fresh typed grant`() = runTest {
        val cache = OfflineReadCache(InMemoryCacheStorage(), "A")
        val stale = cache.beginOverviewRead(analyticsIdentity)
        assertTrue(cache.denyOverviewRead(cache.beginOverviewRead(statsIdentity)) { true })
        assertFalse(cache.resolvePrivateRead("overview-stats", cache.beginPrivateRead("overview-stats"), true))
        assertEquals(OverviewReadGrant.Rejected, cache.grantOverviewAnalytics(stale, analytics) { true })
        assertEquals(OverviewReadGrant.Rejected, cache.grantOverviewAnalytics(cache.beginOverviewRead(analyticsIdentity), analytics) { true })
        assertEquals(OverviewReadGrant.Recovered, cache.grantOverviewStats(cache.beginOverviewRead(statsIdentity), stats) { true })
        assertFalse(cache.privateReadDenied("overview-stats"))
        assertEquals(OverviewReadGrant.Rejected, cache.grantOverviewAnalytics(stale, analytics) { true })
        assertNull(cache.load(analyticsIdentity.key, TravelAnalyticsDto.serializer()))
        assertEquals(stats, cache.load(statsIdentity.key, OverviewStatsDto.serializer()))
    }

    @Test
    fun `noncooperative late index acknowledgement cannot publish after owner cancellation`() = runTest {
        val gate = CompletableDeferred<Boolean>()
        val storage = object : OfflineCacheStorage by InMemoryCacheStorage() {
            override suspend fun awaitPersistenceFor(keys: Set<String>) =
                if (keys.any { ".overview_period_keys." in it }) withContext(NonCancellable) { gate.await() } else true
        }
        val cache = OfflineReadCache(storage, "A")
        var live = true
        val attempt = cache.beginOverviewRead(statsIdentity)
        val saving = async { cache.persistOwnedOverview(attempt, stats, { live }) { backgroundScope.launch { it() } } }
        advanceTimeBy(4_001); runCurrent()
        assertEquals(LocalWriteResult.Failed("period-receipt-unconfirmed"), saving.await())
        live = false
        cache.clearAll()
        gate.complete(true); runCurrent()
        assertNull(cache.load(statsIdentity.key, OverviewStatsDto.serializer()))
        assertFalse(cache.currentOverviewRead(attempt))
    }

    @Test
    fun `identical custom dates retain explicit month and range identities and wrong analytics responses reject`() = runTest {
        val cache = OfflineReadCache(InMemoryCacheStorage(), "A")
        val month = OverviewReadIdentity.Stats(AnalyticsPeriod.Month(2026, 2))
        val explicit = OverviewReadIdentity.Stats(AnalyticsPeriod.Range(LocalDate(2026, 2, 1), LocalDate(2026, 2, 28)))
        assertFalse(month.key == explicit.key)
        val payload = OverviewStatsDto(from = "2026-02-01", to = "2026-02-28")
        assertTrue(month.matches(payload))
        assertTrue(explicit.matches(payload))
        assertEquals(OverviewReadGrant.Rejected, cache.grantOverviewStats(cache.beginOverviewRead(month), payload.copy(to = "2026-02-27")) { true })
        assertEquals(OverviewReadGrant.Rejected, cache.grantOverviewAnalytics(cache.beginOverviewRead(analyticsIdentity),
            analytics.copy(period = analytics.period.copy(kind = "MONTH"))) { true })
        assertEquals(OverviewReadGrant.Rejected, cache.grantOverviewAnalytics(cache.beginOverviewRead(analyticsIdentity),
            analytics.copy(period = analytics.period.copy(to = "2026-01-08"))) { true })
    }
    @Test
    fun `a pending analytics receipt cannot resurrect pre-denial bytes after root recovery`() = runTest {
        val gate = CompletableDeferred<Boolean>()
        val storage = object : OfflineCacheStorage by InMemoryCacheStorage() {
            override suspend fun awaitPersistenceFor(keys: Set<String>) =
                if (keys.any { ".overview_period_keys." in it }) gate.await() else true
        }
        val cache = OfflineReadCache(storage, "A")
        val stale = cache.beginOverviewRead(analyticsIdentity)
        val saving = async { cache.persistOwnedOverview(stale, analytics, { true }) { backgroundScope.launch { it() } } }
        advanceTimeBy(4_001); runCurrent()
        assertEquals(LocalWriteResult.Failed("period-receipt-unconfirmed"), saving.await())
        assertTrue(cache.denyOverviewRead(cache.beginOverviewRead(statsIdentity)) { true })
        assertTrue(cache.overviewUnconfirmed.value.isEmpty())
        assertEquals(OverviewReadGrant.Recovered, cache.grantOverviewStats(cache.beginOverviewRead(statsIdentity), stats) { true })
        gate.complete(true); runCurrent()
        assertNull(cache.load(analyticsIdentity.key, TravelAnalyticsDto.serializer()))
        assertEquals(stats, cache.load(statsIdentity.key, OverviewStatsDto.serializer()))
        assertFalse(cache.currentOverviewRead(stale))
    }

    @Test
    fun `real quota denial remains a failure and never yields a payload`() = runTest {
        val backing = InMemoryCacheStorage()
        val storage = object : OfflineCacheStorage by backing {
            override fun putString(key: String, value: String) {
                if (key.endsWith("overview_period_keys.manifest")) error("Storage quota exceeded")
                backing.putString(key, value)
            }
        }
        val events = mutableMapOf<String, LocalWriteResult>()
        val cache = OfflineReadCache(storage, "A") { key, result -> events[key] = result }
        val attempt = cache.beginOverviewRead(statsIdentity)
        val outcome = cache.persistOwnedOverview(attempt, stats, { true }) { backgroundScope.launch { it() } }
        assertTrue(outcome is LocalWriteResult.Failed)
        assertEquals(LocalWriteResult.QuotaExceeded, events[OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS])
        assertNull(cache.load(statsIdentity.key, OverviewStatsDto.serializer()))
    }

    @Test
    fun `unchanged durable payload reuses its manifest but refused changed payload retries`() = runTest {
        val backing = InMemoryCacheStorage()
        var manifestPuts = 0
        var rejectNext = false
        val storage = object : OfflineCacheStorage by backing {
            override fun putString(key: String, value: String) {
                if (key.endsWith("overview_stats_v3_all.manifest")) {
                    manifestPuts++
                    if (rejectNext) {
                        rejectNext = false
                        // Match Wasm's rejection: the unpersisted replacement is
                        // evicted from its in-memory view before reporting quota.
                        backing.remove(key)
                        error("Storage quota exceeded")
                    }
                }
                backing.putString(key, value)
            }
        }
        val events = mutableMapOf<String, LocalWriteResult>()
        val cache = OfflineReadCache(storage, "A") { key, result -> events[key] = result }
        suspend fun publish(value: OverviewStatsDto): LocalWriteResult {
            val attempt = cache.beginOverviewRead(statsIdentity)
            assertEquals(OverviewReadGrant.Ordinary, cache.grantOverviewStats(attempt, value) { true })
            return cache.persistOwnedOverview(attempt, value, { true }) { backgroundScope.launch { it() } }
        }

        assertEquals(LocalWriteResult.Stored, publish(stats))
        val initialPuts = manifestPuts
        assertTrue(initialPuts > 0)
        assertEquals(LocalWriteResult.Stored, publish(stats))
        assertEquals(initialPuts, manifestPuts, "Do not replace an identical durable generation")

        val updated = stats.copy(visitedCountries = 18)
        rejectNext = true
        assertTrue(publish(updated) is LocalWriteResult.Failed)
        assertFalse(rejectNext)
        assertEquals(initialPuts + 1, manifestPuts)
        assertEquals(LocalWriteResult.QuotaExceeded, events[statsIdentity.key])
        assertNull(cache.load(statsIdentity.key, OverviewStatsDto.serializer()))

        assertEquals(LocalWriteResult.Stored, publish(updated))
        assertEquals(initialPuts + 2, manifestPuts)
        assertEquals(updated, cache.load(statsIdentity.key, OverviewStatsDto.serializer()))
        assertEquals(LocalWriteResult.Stored, events[statsIdentity.key])
    }

}
