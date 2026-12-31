package io.tripventory.compose.explore.map

import androidx.compose.ui.graphics.toPixelMap
import org.jetbrains.compose.resources.decodeToImageBitmap
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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

    private fun pngOf(px: Int): ByteArray {
        val b = ByteArray(33)
        byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A).copyInto(b)
        for (i in 0..3) { b[16 + i] = (px shr (24 - 8 * i)).toByte(); b[20 + i] = (px shr (24 - 8 * i)).toByte() }
        return b
    }

    private class Recorder(var responder: (String) -> TileFetchResult) : OsmTileFetcher {
        val urls = mutableListOf<String>()
        override suspend fun fetch(url: String): TileFetchResult { urls += url; return responder(url) }
    }

    private fun TestScope.controller(
        fetcher: OsmTileFetcher,
        budget: Long = 1_000L,
        clock: () -> Long = { 0L },
        onDenied: () -> Unit = {},
    ) = OsmTileController<String>(
        provider = provider, fetcher = fetcher, decode = { it.joinToString() },
        sizeOf = { 100L }, scope = this, clockMs = clock, budget = ImageBudget(budget), decodedBytes = 100L, onDenied = onDenied,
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
        val tiles = placeVisibleTiles(0.5, 0.5, 2048.0, 512.0, 512.0, 3.5)
        assertEquals(4, tiles.size)
        assertEquals(setOf(3, 4), tiles.map { it.key.x }.toSet())
        assertEquals(0.0, tiles.first { it.key == TileKey(3, 3, 3) }.left, 1e-9)
        assertEquals(256.0, tiles.first { it.key == TileKey(3, 4, 4) }.top, 1e-9)
        // West of the antimeridian: negative column wraps to the east edge, placed left of the viewport.
        val wrapped = placeVisibleTiles(0.0, 0.5, 2048.0, 512.0, 512.0, 3.5)
        assertEquals(setOf(7, 0), wrapped.map { it.key.x }.toSet())
        assertTrue(wrapped.all { it.key.x in 0..7 && it.key.y in 0..7 })
        // Poles: no rows outside the world.
        assertTrue(placeVisibleTiles(0.5, 0.0, 2048.0, 512.0, 512.0, 3.5).all { it.key.y >= 0 })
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
        var pinned = emptySet<TileKey>()
        val lru = ImageLru<TileKey, String>(ImageBudget(250), 1_000, { 0L }, { it in pinned }) {}
        val a = TileKey(1, 0, 0); val b = TileKey(1, 1, 0); val c = TileKey(1, 0, 1); val d = TileKey(1, 1, 1)
        pinned = setOf(a)
        lru.decode(a, 100) { "a" }; lru.decode(b, 100) { "b" }; lru.decode(c, 100) { "c" }
        assertEquals(2, lru.size)
        assertNotNull(lru[a]); assertNull(lru[b])
        pinned = setOf(a, c, d)
        lru.decode(d, 100) { "d" }
        assertEquals(200L, lru.totalBytes) // hard limit: never above budget, oldest displayed tile goes last
        assertNull(lru[c]); assertNotNull(lru[a]); assertNotNull(lru[d])
        val tiny = ImageLru<TileKey, String>(ImageBudget(50), 1_000, { 0L }, { false }) {}
        assertFalse(tiny.decode(a, 100) { error("must not decode") })
        assertEquals(0L, tiny.totalBytes)
    }

    @Test
    fun cacheDropsTilesOlderThanThirtyDays() {
        var now = 0L
        val lru = ImageLru<TileKey, String>(ImageBudget(1_000), OSM_TILE_MAX_AGE_MS, { now }, { false }) {}
        val k = TileKey(2, 1, 1)
        lru.decode(k, 10) { "x" }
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
        fun fetcher(status: HttpStatusCode, body: ByteArray = pngOf(512), type: String = "image/png", px: Int = 512) =
            KtorOsmTileFetcher(
                HttpClient(MockEngine { request ->
                    seenAuth = request.headers["Authorization"]; seenCookie = request.headers["Cookie"]
                    respond(body, status, headersOf(HttpHeaders.ContentType, type))
                }),
                expectedTilePx = px,
            )
        assertTrue(fetcher(HttpStatusCode.OK).fetch("https://a.example/t.png?key=k") is TileFetchResult.Ok)
        assertNull(seenAuth); assertNull(seenCookie)
        for (code in listOf(401, 403, 429)) {
            assertEquals(TileFetchResult.Denied(code), fetcher(HttpStatusCode.fromValue(code)).fetch("https://a.example/x"))
        }
        assertEquals(TileFetchResult.Transient, fetcher(HttpStatusCode.InternalServerError).fetch("https://a.example/x"))
        assertEquals(TileFetchResult.Transient, fetcher(HttpStatusCode.NotFound).fetch("https://a.example/x"))
        assertEquals(TileFetchResult.Transient, fetcher(HttpStatusCode.OK, ByteArray(MAX_TILE_BYTES + 1)).fetch("https://a.example/x"))
        // HTTP 200 limit/watermark proxies: non-PNG page, wrong content type, wrong tile size -> denial.
        assertEquals(TileFetchResult.Denied(200), fetcher(HttpStatusCode.OK, "<html>limit</html>".encodeToByteArray()).fetch("https://a.example/x"))
        assertEquals(TileFetchResult.Denied(200), fetcher(HttpStatusCode.OK, type = "text/html").fetch("https://a.example/x"))
        assertEquals(TileFetchResult.Denied(200), fetcher(HttpStatusCode.OK, pngOf(256)).fetch("https://a.example/x"))
        assertTrue(fetcher(HttpStatusCode.OK, pngOf(256), px = 256).fetch("https://a.example/x") is TileFetchResult.Ok)
        val failing = KtorOsmTileFetcher(HttpClient(MockEngine { throw java.io.IOException("offline") }))
        assertEquals(TileFetchResult.Transient, failing.fetch("https://a.example/x"))
    }

    @Test
    fun pngDimensionsRejectsNonPngAndHugeImages() {
        assertEquals(512 to 512, pngDimensions(pngOf(512)))
        assertNull(pngDimensions(ByteArray(40)))
        assertNull(pngDimensions(pngOf(100_000)))
        assertNull(pngDimensions(pngOf(512).copyOf(10)))
    }

    /** One plain land tile drawn by scripts/map-tiles/render.py. */
    @Test
    fun ourOwnWebpTileIsMeasuredWithoutDecodingAndCanBeDrawn() {
        val tile = kotlin.io.encoding.Base64.decode(
            "UklGRhACAABXRUJQVlA4IAQCAABQOgCdASoAAgACPtFosVMoJiSioAgBABoJaW7hd2EbQAnsA99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe" +
            "+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32" +
            "ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2T" +
            "kPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych" +
            "77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPf" +
            "bJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych6wA" +
            "AP7/tUtutEEu4WUHTOBAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
        )
        assertEquals(512 to 512, tileDimensions(tile))
        assertEquals(512 to 512, tileDimensions(pngOf(512)))
        val drawn = tile.decodeToImageBitmap()
        assertEquals(512 to 512, drawn.width to drawn.height)
        val pixel = drawn.toPixelMap()[256, 256]
        for ((expected, actual) in listOf(0x1b to pixel.red, 0x2a to pixel.green, 0x38 to pixel.blue)) assertEquals(expected / 255f, actual, 0.02f)
        // Truncated, lossless or extended, not a key frame, too large.
        assertNull(tileDimensions(tile.copyOf(tile.size - 1)))
        // Chunk size, hidden frame and an out-of-bounds first partition must be rejected before decoding.
        val badChunk = tile.copyOf().also {
            it[16] = 12
            it[17] = 0
            it[18] = 0
            it[19] = 0
        }
        val oversizedPartition = tile.copyOf().also {
            it[20] = 0xf0.toByte()
            it[21] = 0xff.toByte()
            it[22] = 0xff.toByte()
        }
        assertNull(tileDimensions(badChunk))
        assertNull(tileDimensions(oversizedPartition))
        val mutations = listOf(
            15 to 'L'.code, 15 to 'X'.code, 20 to (tile[20].toInt() or 1),
            20 to (tile[20].toInt() and 16.inv()), 27 to 0x40,
        )
        for ((at, value) in mutations) {
            assertNull(tileDimensions(tile.copyOf().also { it[at] = value.toByte() }), "$at")
        }
    }

    @Test
    fun denialIsReportedSoTheSessionBlockSurvivesANewController() = runTest {
        var denied = 0
        val c = controller(Recorder { TileFetchResult.Denied(429) }, onDenied = { denied++ })
        c.request(listOf(TileKey(2, 0, 0))); advanceUntilIdle()
        assertEquals(1, denied)
        OsmBasemapRuntime.configure("session-key")
        OsmBasemapRuntime.providerDenied = true
        OsmBasemapRuntime.configure("session-key")
        assertTrue(OsmBasemapRuntime.providerDenied)
        OsmBasemapRuntime.configure("another-key")
        assertFalse(OsmBasemapRuntime.providerDenied)
        OsmBasemapRuntime.configure(null)
    }

    @Test
    fun stillCameraRecoversAfterBackoffButOnlyAFewTimes() = runTest {
        val fetcher = Recorder { TileFetchResult.Transient }
        val c = controller(fetcher, clock = { testScheduler.currentTime })
        val k = TileKey(3, 2, 2)
        c.request(listOf(k))
        repeat(10) { advanceTimeBy(15_000L); runCurrent() }
        assertEquals(5, fetcher.urls.size) // first try + 4 auto retries, no hammering
        fetcher.responder = { TileFetchResult.Ok(png) }
        c.request(listOf(k)) // Re-announcing the same visible key must not reopen an exhausted retry window.
        advanceUntilIdle()
        assertEquals(5, fetcher.urls.size)
        assertFalse(c.disabled)
        c.request(emptyList())
        c.request(listOf(k)) // A new visible stay may try again once its previous cooldown has expired.
        advanceUntilIdle()
        assertEquals(6, fetcher.urls.size)
        assertNotNull(c.peek(k))
    }

    @Test
    fun aNeighborRetryCannotReopenAnExhaustedTile() = runTest {
        val fetcher = Recorder { TileFetchResult.Transient }
        val c = controller(fetcher, clock = { testScheduler.currentTime })
        val exhausted = TileKey(3, 2, 2)
        val neighbor = TileKey(3, 2, 3)
        c.request(listOf(exhausted))
        advanceUntilIdle()
        assertEquals(5, fetcher.urls.count { it == provider.url(exhausted) })

        c.request(listOf(exhausted, neighbor)) // only the neighbor is a newly visible tile
        advanceUntilIdle()
        assertEquals(5, fetcher.urls.count { it == provider.url(exhausted) })
        assertEquals(5, fetcher.urls.count { it == provider.url(neighbor) })
    }
}
