package io.tripventory.compose.timeline

import io.tripventory.compose.ApiCallException
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.api.OnThisDayEntryDto
import io.tripventory.shared.api.OnThisDayPageDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertIs
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException

class OnThisDayReaderTest {
    private val date = "2027-01-02"
    private val key = OfflineReadCache.KEY_ON_THIS_DAY
    private fun page(id: String) = OnThisDayPageDto(date, listOf(OnThisDayEntryDto(id, "FLIGHT", "2020-01-02", 7, "KRK → FRA")))

    @Test
    fun noteRefusalSurvivesNavigationAndOnlyExplicitTypedLogbookGrantReopens() = runTest {
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "synthetic")
        cache.save(key, OnThisDayPageDto.serializer(), page("old"))
        val reader = OnThisDayReader(cache, backgroundScope)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var live = true
        var calls = 0
        val old = async {
            runCatching {
                reader.read(date, true, false, false, { true }, { live }) {
                    calls++
                    entered.complete(Unit)
                    release.await()
                    throw ApiCallException(403, "Forbidden")
                }
            }
        }
        entered.await()
        live = false
        val joined = async {
            runCatching {
                reader.read(date, true, true, false, { true }, { true }) {
                    calls++
                    page("unexpected")
                }
            }
        }
        testScheduler.runCurrent()
        assertEquals(1, calls)
        release.complete(Unit)
        assertTrue(old.await().exceptionOrNull() is ApiCallException)
        assertTrue(joined.await().exceptionOrNull() is ApiCallException)
        assertEquals(1, calls)
        assertTrue(cache.privateReadDenied(key))
        assertTrue(OfflineReadCache(settings, "synthetic").privateReadDenied(key))
        assertNull(OfflineReadCache(settings, "synthetic").load(key, OnThisDayPageDto.serializer()))
        assertFailsWith<ApiCallException> {
            reader.read(date, false, false, true, { true }, { true }) { calls++; page("unwanted") }
        }
        assertEquals(1, calls)
        val fresh = reader.read(date, true, true, true, { true }, { true }) { calls++; page("fresh") }
        assertEquals(page("fresh"), fresh)
        assertFalse(OfflineReadCache(settings, "synthetic").privateReadDenied(key))
        assertEquals(page("fresh"), OfflineReadCache(settings, "synthetic").load(key, OnThisDayPageDto.serializer()))
        assertEquals(2, calls)
    }

    @Test
    fun heldOldFirstPageCannotRepopulateCacheAfterHistoryInvalidationWhenFreshRequestFails() = runTest {
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "synthetic")
        cache.save(key, OnThisDayPageDto.serializer(), page("old-cache"))
        val reader = OnThisDayReader(cache, backgroundScope)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val oldStamp = cache.privateReadRevocations.value
        var refresh = 0
        val oldRefresh = refresh
        val old = async {
            runCatching {
                reader.read(date, true, true, false, { true }, { refresh == oldRefresh }) {
                    entered.complete(Unit)
                    release.await()
                    page("old-response")
                }
            }
        }
        entered.await()
        cache.remove(key) // exact history invalidation, even before UI refresh is observed
        assertFalse(onThisDayVisible(cache, oldStamp))
        assertNull(cache.load(key, OnThisDayPageDto.serializer()))
        val freshRefresh = refresh
        val fresh = async {
            runCatching {
                reader.read(date, true, true, false, { true }, { refresh == freshRefresh }) {
                    throw IOException("Synthetic offline")
                }
            }
        }
        testScheduler.runCurrent()
        release.complete(Unit)
        assertIs<CancellationException>(old.await().exceptionOrNull())
        assertIs<IOException>(fresh.await().exceptionOrNull())
        assertNull(cache.load(key, OnThisDayPageDto.serializer()))
        assertNull(OfflineReadCache(settings, "synthetic").load(key, OnThisDayPageDto.serializer()))
        assertFalse(cache.privateReadDenied(key))
    }

    @Test
    fun heldExplicitGrantRetiredByRefreshCannotReopenDenial() = runTest {
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "synthetic")
        cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, evictOnFailure = listOf(key))
        val reader = OnThisDayReader(cache, backgroundScope)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var refresh = 0
        val request = refresh
        val old = async {
            runCatching {
                reader.read(date, true, true, true, { true }, { refresh == request }) {
                    entered.complete(Unit); release.await(); page("retired-grant")
                }
            }
        }
        entered.await()
        refresh++ // a newer explicit first-page gesture, no history deletion or scope change
        release.complete(Unit)
        assertIs<CancellationException>(old.await().exceptionOrNull())
        assertTrue(cache.privateReadDenied(key))
        assertTrue(OfflineReadCache(settings, "synthetic").privateReadDenied(key))
        assertNull(OfflineReadCache(settings, "synthetic").load(key, OnThisDayPageDto.serializer()))
    }

    @Test
    fun oldAccountRefusalDoesNotRevokeFreshAccountAndWrongDateCannotGrant() = runTest {
        val cache = OfflineReadCache(MapSettings(), "synthetic")
        val reader = OnThisDayReader(cache, backgroundScope)
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var owned = true
        val old = async {
            runCatching {
                reader.read(date, true, false, false, { owned }, { owned }) {
                    started.complete(Unit)
                    release.await()
                    throw ApiCallException(403, "Forbidden")
                }
            }
        }
        started.await()
        owned = false
        release.complete(Unit)
        assertTrue(old.await().exceptionOrNull() is ApiCallException)
        assertFalse(cache.privateReadDenied(key))
        val attempt = cache.beginPrivateRead(key)
        cache.resolvePrivateRead(key, attempt, false, evictOnFailure = listOf(key))
        assertFailsWith<IllegalStateException> {
            reader.read(date, true, true, true, { true }, { true }) { OnThisDayPageDto("2027-01-03") }
        }
        assertTrue(cache.privateReadDenied(key))
    }
}
