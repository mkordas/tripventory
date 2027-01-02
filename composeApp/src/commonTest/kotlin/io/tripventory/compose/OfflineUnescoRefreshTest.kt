package io.tripventory.compose

import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.compose.explore.UnescoProgressCache
import io.tripventory.compose.explore.UnescoReader
import io.tripventory.compose.explore.refreshOfflineUnesco
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class OfflineUnescoRefreshTest {
    private val settings = MapSettings()
    private val cache = OfflineReadCache(settings)
    private val row = SightCatalogItemDto("entry", "place", 1, "CULTURAL", "Wieliczka", visited = false,
        unescoRef = "32", unescoKind = "CULTURAL")

    private fun saved() = cache.load(OfflineReadCache.KEY_UNESCO_SIGHTS, UnescoProgressCache.serializer())

    @Test
    fun `saves the roster once a day and keeps it when a read fails`() = runTest {
        var calls = 0
        val now = Instant.parse("2027-01-02T08:00:00Z")
        refreshOfflineUnesco(cache, "pl", now) { calls++; listOf(row) }
        refreshOfflineUnesco(cache, "pl", now) { calls++; listOf(row) }
        assertEquals(1, calls)
        refreshOfflineUnesco(cache, "pl", Instant.parse("2027-01-03T08:00:00Z")) { error("offline") }
        refreshOfflineUnesco(cache, "pl", Instant.parse("2027-01-03T09:00:00Z")) { emptyList() }
        assertEquals(listOf(row), saved()?.items)
        assertEquals(now.toString(), saved()?.fetchedAt)
    }

    @Test
    fun `foreground refresh supersedes a held background response and offline makes no GET`() = runTest {
        var calls = 0
        var offline = false
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val reader = UnescoReader(cache, "pl", fetch = {
            if (++calls == 1) { started.complete(Unit); release.await(); listOf(row) }
            else listOf(row.copy(visited = true))
        }, disconnected = { offline })
        val now = Instant.parse("2027-01-02T08:00:00Z")
        val background = launch { reader.refresh(foreground = false, now = now) }
        started.await()
        reader.refresh(foreground = true, now = now)
        release.complete(Unit); background.join()
        assertEquals(true, saved()?.items?.single()?.visited)
        assertEquals(true, reader.state.value.snapshot?.items?.single()?.visited)
        offline = true
        reader.refresh(foreground = true, now = now)
        assertEquals(2, calls)
        assertEquals(true, reader.state.value.snapshot?.items?.single()?.visited)
    }

    @Test
    fun `same-account retired owner cannot publish even if its old response succeeds`() = runTest {
        var current = true
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val reader = UnescoReader(cache, "pl", ownerCurrent = { current }, fetch = {
            started.complete(Unit); release.await(); listOf(row.copy(visited = true))
        }, disconnected = { false })
        val old = launch { reader.refresh(foreground = true) }
        started.await()
        current = false
        val next = UnescoReader(cache, "pl", fetch = { listOf(row) }, disconnected = { false })
        next.refresh(foreground = true)
        release.complete(Unit); old.join()
        assertNull(reader.visible(reader.state.value).snapshot)
        assertEquals(false, saved()?.items?.single()?.visited)
    }

    @Test
    fun `authoritative scope refusal hides private roster and only typed complete recovery reopens it`() = runTest {
        val key = OfflineReadCache.KEY_UNESCO_SIGHTS
        refreshOfflineUnesco(cache, "pl", Instant.parse("2027-01-02T08:00:00Z")) { listOf(row.copy(visited = true)) }
        val denied = UnescoReader(cache, "pl", fetch = { throw ApiCallException(403, "synthetic denial") }, disconnected = { false })
        denied.refresh(foreground = true)
        assertNull(denied.state.value.snapshot)
        assertTrue(cache.privateReadDenied(key))
        assertNull(saved())
        val reopened = OfflineReadCache(settings)
        assertTrue(reopened.privateReadDenied(key))
        assertNull(reopened.load(key, UnescoProgressCache.serializer()))
        val reader = UnescoReader(cache, "pl", fetch = { emptyList() }, disconnected = { false })
        reader.refresh(foreground = true)
        assertTrue(cache.privateReadDenied(key))
        assertNull(reader.state.value.snapshot)
        val fresh = UnescoReader(cache, "pl", fetch = { listOf(row) }, disconnected = { false })
        fresh.refresh(foreground = true)
        assertEquals(false, fresh.state.value.snapshot?.items?.single()?.visited)
        assertEquals(false, cache.privateReadDenied(key))
        val recovered = OfflineReadCache(settings)
        assertEquals(false, recovered.privateReadDenied(key))
        assertEquals(false, recovered.load(key, UnescoProgressCache.serializer())?.items?.single()?.visited)
    }

    @Test
    fun `clearing an account invalidates also in-memory roster`() = runTest {
        val reader = UnescoReader(cache, "pl", fetch = { listOf(row.copy(visited = true)) }, disconnected = { false })
        reader.refresh(foreground = true)
        val prior = reader.state.value
        assertEquals(true, prior.snapshot?.items?.single()?.visited)
        cache.clearAll()
        assertNull(reader.visible(prior).snapshot)
        assertNull(saved())
    }

    @Test
    fun `ordinary IO keeps authorized memory after failed disk write but refusal clears it`() = runTest {
        var current = true
        var offline = false
        var calls = 0
        val key = OfflineReadCache.KEY_UNESCO_SIGHTS
        settings.failedStringWrites = { it.contains(key) }
        val reader = UnescoReader(cache, "pl", ownerCurrent = { current }, fetch = {
            when (++calls) {
                1 -> listOf(row.copy(visited = true))
                2 -> throw kotlinx.io.IOException("synthetic network failure")
                else -> throw ApiCallException(403, "synthetic denial")
            }
        }, disconnected = { offline })
        reader.refresh(foreground = true)
        assertNull(saved())
        assertEquals(true, reader.state.value.snapshot?.items?.single()?.visited)
        reader.refresh(foreground = true)
        assertEquals(true, reader.state.value.snapshot?.items?.single()?.visited)
        assertEquals(false, reader.state.value.fresh)
        offline = true
        reader.refresh(foreground = true)
        assertEquals(2, calls)
        assertEquals(true, reader.state.value.snapshot?.items?.single()?.visited)
        offline = false
        reader.refresh(foreground = true)
        assertTrue(cache.privateReadDenied(key))
        assertNull(reader.visible(reader.state.value).snapshot)
        offline = true
        reader.refresh(foreground = true)
        assertNull(reader.state.value.snapshot)
        current = false
        assertNull(reader.visible(reader.state.value).snapshot)
    }

    @Test
    fun `saved English country names follow the interface language`() = runTest {
        TerritoryNames.ensureLoaded("pl")
        val polish = UiLanguages.fromTag("pl")
        assertEquals("Watykan", TerritoryNames.localize("Vatican City", polish))
        assertEquals("Indie", TerritoryNames.localize("India", polish))
        assertEquals("Rome", TerritoryNames.localize("Rome", polish))
        assertEquals("India", TerritoryNames.localize("India", UiLanguages.fromTag("en")))
    }
}
