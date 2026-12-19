package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class OsmBasemapTest {
    private val provider = OsmTileProvider(apiKey = "synthetic-key")
    private val png = byteArrayOf(1, 2, 3)

    private class Recorder(var responder: (String) -> TileFetchResult) : OsmTileFetcher {
        val urls = mutableListOf<String>()
        override suspend fun fetch(url: String): TileFetchResult { urls += url; return responder(url) }
    }

    private fun TestScope.controller(
        fetcher: OsmTileFetcher,
        budget: Long = 1_000L,
        clock: () -> Long = { 0L },
    ) = OsmTileController<String>(
        provider = provider, fetcher = fetcher, decode = { it.joinToString() },
        sizeOf = { 100L }, scope = this, clockMs = clock, budgetBytes = budget,
    )

    @Test
    fun urlCarriesOnlyTheKeyAndNoIdentifiers() {
        val url = provider.url(TileKey(5, 17, 11))
        assertEquals("https://a.basemaps.cartocdn.com/dark_all/5/17/11@2x.png?key=synthetic-key", url)
        assertEquals(1, url.count { it == '?' })
        assertFalse(OsmTileProvider("k", retina = false).url(TileKey(0, 0, 0)).contains("@2x"))
        assertNull(OsmTileProvider.forDensity("  ", 2f))
        assertNull(OsmTileProvider.forDensity(null, 2f))
        assertFalse(OsmTileProvider.forDensity("k", 1f)!!.retina)
    }

    @Test
    fun visibleTilesAreWrappedFrameLockedAndViewportOnly() {
        // World 2048 px at zoom 3 (density 1): tile = 256 px. Centre on Mercator (0.5, 0.5).
        val tiles = placeVisibleTiles(0.5, 0.5, 2048.0, 512.0, 512.0, 3.0)
        assertEquals(4, tiles.size)
        assertEquals(setOf(3, 4), tiles.map { it.key.x }.toSet())
        assertEquals(0.0, tiles.first { it.key == TileKey(3, 3, 3) }.left, 1e-9)
        assertEquals(256.0, tiles.first { it.key == TileKey(3, 4, 4) }.top, 1e-9)
        // West of the antimeridian: negative column wraps to the east edge, placed left of the viewport.
        val wrapped = placeVisibleTiles(0.0, 0.5, 2048.0, 512.0, 512.0, 3.0)
        assertEquals(setOf(7, 0), wrapped.map { it.key.x }.toSet())
        assertTrue(wrapped.all { it.key.x in 0..7 && it.key.y in 0..7 })
        // Poles: no rows outside the world.
        assertTrue(placeVisibleTiles(0.5, 0.0, 2048.0, 512.0, 512.0, 3.0).all { it.key.y >= 0 })
    }

    @Test
    fun crossFadeIsCentredOnZoomFour() {
        assertEquals(0f, osmCrossFadeAlpha(3.0))
        assertEquals(0f, osmCrossFadeAlpha(3.5))
        assertEquals(0.5f, osmCrossFadeAlpha(4.0), 1e-6f)
        assertEquals(1f, osmCrossFadeAlpha(4.5))
    }

    @Test
    fun cacheEvictsToByteBudgetButKeepsDisplayedTiles() {
        val lru = OsmTileLru<String>(budgetBytes = 250, maxAgeMs = 1_000, clockMs = { 0L }, sizeOf = { 100L })
        val a = TileKey(1, 0, 0); val b = TileKey(1, 1, 0); val c = TileKey(1, 0, 1); val d = TileKey(1, 1, 1)
        lru.put(a, "a", setOf(a)); lru.put(b, "b", emptySet()); lru.put(c, "c", setOf(a))
        assertEquals(2, lru.size)
        assertNotNull(lru[a]); assertNull(lru[b])
        lru.put(d, "d", setOf(a, c, d))
        assertEquals(300L, lru.totalBytes) // displayed tiles are kept even over budget
    }

    @Test
    fun cacheDropsTilesOlderThanThirtyDays() {
        var now = 0L
        val lru = OsmTileLru<String>(1_000, OSM_TILE_MAX_AGE_MS, { now }, { 10L })
        val k = TileKey(2, 1, 1)
        lru.put(k, "x", emptySet())
        now = OSM_TILE_MAX_AGE_MS
        assertNotNull(lru[k])
        now = OSM_TILE_MAX_AGE_MS + 1
        assertNull(lru[k])
        assertEquals(0L, lru.totalBytes)
    }

    @Test
    fun loadsOnlyRequestedTilesAndCancelsOffscreenOnes() = runTest {
        val gate = CompletableDeferred<Unit>()
        val fetcher = OsmTileFetcher { url -> if (url.contains("/4/0/0")) gate.await(); TileFetchResult.Ok(png) }
        val c = controller(fetcher)
        val near = TileKey(4, 0, 0); val other = TileKey(4, 1, 0)
        c.request(listOf(near, other)); advanceUntilIdle()
        assertNotNull(c.peek(other)); assertNull(c.peek(near))
        c.request(listOf(other)) // `near` left the viewport while loading
        gate.complete(Unit); advanceUntilIdle()
        assertNull(c.peek(near))
        assertTrue(c.version > 0)
    }

    @Test
    fun denialDisablesProviderClearsCacheAndStopsRequests() = runTest {
        for (status in listOf(401, 403, 429)) {
            val fetcher = Recorder { url -> if (url.contains("/2/1/1")) TileFetchResult.Denied(status) else TileFetchResult.Ok(png) }
            val c = controller(fetcher)
            c.request(listOf(TileKey(2, 0, 0))); advanceUntilIdle()
            assertNotNull(c.peek(TileKey(2, 0, 0)))
            c.request(listOf(TileKey(2, 1, 1))); advanceUntilIdle()
            assertTrue(c.disabled)
            assertNull(c.peek(TileKey(2, 0, 0)))
            assertEquals(0L, c.cachedBytes)
            val calls = fetcher.urls.size
            c.request(listOf(TileKey(2, 0, 1))); advanceUntilIdle()
            assertEquals(calls, fetcher.urls.size)
        }
    }

    @Test
    fun offlineFailureRetriesOnlyAfterBackoffWithoutDisabling() = runTest {
        var now = 0L
        val fetcher = Recorder { TileFetchResult.Transient }
        val c = controller(fetcher, clock = { now })
        val k = TileKey(3, 2, 2)
        c.request(listOf(k)); advanceUntilIdle()
        c.request(listOf(k)); advanceUntilIdle()
        assertEquals(1, fetcher.urls.size)
        now = 20_000L
        fetcher.responder = { TileFetchResult.Ok(png) }
        c.request(listOf(k)); advanceUntilIdle()
        assertFalse(c.disabled)
        assertNotNull(c.peek(k))
    }

    @Test
    fun ktorFetcherMapsStatusesAndSendsNoAccountHeaders() = runTest {
        var seenAuth: String? = "unset"; var seenCookie: String? = "unset"
        fun fetcher(status: HttpStatusCode, body: ByteArray = png) = KtorOsmTileFetcher(
            HttpClient(MockEngine { request ->
                seenAuth = request.headers["Authorization"]; seenCookie = request.headers["Cookie"]
                respond(body, status)
            }),
        )
        assertTrue(fetcher(HttpStatusCode.OK).fetch("https://a.example/t.png?key=k") is TileFetchResult.Ok)
        assertNull(seenAuth); assertNull(seenCookie)
        for (code in listOf(401, 403, 429)) {
            assertEquals(TileFetchResult.Denied(code), fetcher(HttpStatusCode.fromValue(code)).fetch("https://a.example/x"))
        }
        assertEquals(TileFetchResult.Transient, fetcher(HttpStatusCode.InternalServerError).fetch("https://a.example/x"))
        assertEquals(TileFetchResult.Transient, fetcher(HttpStatusCode.NotFound).fetch("https://a.example/x"))
        assertEquals(TileFetchResult.Transient, fetcher(HttpStatusCode.OK, ByteArray(MAX_TILE_BYTES + 1)).fetch("https://a.example/x"))
        val failing = KtorOsmTileFetcher(HttpClient(MockEngine { throw java.io.IOException("offline") }))
        assertEquals(TileFetchResult.Transient, failing.fetch("https://a.example/x"))
    }
}
