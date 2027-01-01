package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.tripventory.shared.earth.EarthImageryDecision
import io.tripventory.shared.earth.EarthImageryDescriptor
import io.tripventory.shared.earth.EarthImageryKind
import io.tripventory.shared.earth.EarthImageryPermissionStatus
import io.tripventory.shared.earth.EarthImageryPermissions
import io.tripventory.shared.earth.EarthImageryRequest
import io.tripventory.shared.earth.EarthImagerySelection
import io.tripventory.shared.earth.EarthImageryUse
import io.tripventory.shared.explore.GeoBounds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class EarthLoaderTest {
    @Test
    fun expiryDuringDecodeDoesNotRetainPixelsOrBudget() {
        var valid = true
        val budget = ImageBudget(1000)
        val cache = ImageLru<String, String>(budget, Long.MAX_VALUE, { 0L }, { false }) {}
        assertFalse(cache.decode("licensed", 100, valid = { valid }) {
            valid = false
            "decoded after expiry"
        })
        assertNull(cache["licensed"])
        assertEquals(0L, budget.used)
        valid = true
        assertTrue(cache.decode("licensed", 100, valid = { valid }) { "fresh" })
        assertEquals("fresh", cache["licensed"])
        cache.clear()
        assertEquals(0L, budget.used)
    }

    @Test
    fun reservedDecodeTransfersAndReleasesExactDimensions() {
        val budget = ImageBudget(1000)
        val cache = ImageLru<String, String>(budget, Long.MAX_VALUE, { 0L }, { false }) {}
        val held = assertNotNull(budget.reserve(800))
        held.shrinkTo(200)
        assertEquals(200L, budget.used)
        assertEquals(ImageAdmission.STORED, cache.admitReserved("tile", held) { "decoded" })
        assertEquals(200L, cache.totalBytes)
        val invalid = assertNotNull(budget.reserve(100))
        assertEquals(ImageAdmission.INVALID, cache.admitReserved("stale", invalid, valid = { false }) { error("must not decode") })
        assertEquals(200L, budget.used)
        cache.clear()
        assertEquals(0L, budget.used)
    }

    @Test
    fun anEvictedSourceStillOwnsItsBudgetWhilePainting() {
        val budget = ImageBudget(1000)
        val cache = ImageLru<String, String>(budget, Long.MAX_VALUE, { 0L }, { false }) {}
        assertTrue(cache.decode("source", 800) { "pixels" })
        val snapshot = assertNotNull(cache.borrow("source"))
        assertEquals("pixels", snapshot.first)
        assertNull(budget.reserve(300), "Evicting the cache cannot free an active painter's pixels")
        assertNull(cache["source"])
        assertEquals(800L, budget.used)
        snapshot.second()
        snapshot.second() // returning a snapshot is idempotent
        assertEquals(0L, budget.used)
        assertNotNull(budget.reserve(1000)).release()
        assertEquals(0L, budget.used)
    }

    private val bounds = GeoBounds(-80.0, -180.0, 80.0, 180.0)
    private val descriptor = EarthImageryDescriptor(
        "fixture", "edition", "https://tiles.example/", Instant.fromEpochMilliseconds(0),
        "test", "EPSG:3857", "matrix", bounds, 1.0, null, "TEST", "tiles.example",
        true, null, EarthImageryKind.AERIAL,
        EarthImageryPermissions(
            display = EarthImageryPermissionStatus.ALLOWED,
            memory = EarthImageryPermissionStatus.ALLOWED,
        ),
        Instant.fromEpochMilliseconds(100_000),
    )
    private var now = 0L
    private val budget = ImageBudget(12 * EARTH_TILE_BYTES)
    private val session = EarthSession()
    private fun TestScope.loader() = EarthTileLoader(this, budget, session, { now }, { it.first().toInt() })
    private fun job(x: Int, edition: String = "edition", validUntil: Long = 100_000, fetch: suspend () -> EarthResponse): EarthJob {
        val key = EarthImageryRequest("fixture", edition, "test", "matrix", 5, x.toLong(), 1, "1x", "default")
        return EarthJob(
            EarthImageryDecision.Allowed(descriptor.copy(edition = edition,
                editionExpiresAt = Instant.fromEpochMilliseconds(validUntil)), key, EarthImageryUse.DISPLAY, bounds),
            { now < validUntil }, fetch,
        )
    }

    @Test
    fun coldOfflineAndEmptyRegistryDoNothingThenRapidPanCancelsAndDeduplicates() = runTest {
        val empty = EarthImageryLoader(this)
        empty.request(listOf(EarthImagerySelection.InstalledArt), networkEnabled = true)
        assertEquals(0, empty.version)
        empty.close()
        val loader = loader()
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<Int>()
        val jobs = (0..9).map { x ->
            job(x) {
                calls += x
                withContext(NonCancellable) { gate.await() }
                EarthResponse(200, byteArrayOf(1))
            }
        }
        loader.request(jobs, false)
        runCurrent()
        assertTrue(calls.isEmpty())
        loader.request(jobs + jobs, true)
        loader.request(jobs, true)
        runCurrent()
        assertEquals(listOf(0, 1, 2, 3), calls)
        val next = job(0, "new") { calls += 10; EarthResponse(200, byteArrayOf(2)) }
        loader.request(listOf(next, next), true)
        runCurrent()
        assertEquals(4, calls.size)
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(0, 1, 2, 3, 10), calls)
        assertEquals(EARTH_TILE_BYTES, budget.used)
        val ready = assertIs<EarthTexture.Ready<Int>>(loader.peek(next.decision.request))
        assertEquals(2, ready.image)
        assertEquals(next.decision, ready.decision)
        now = 100_000
        assertEquals(EarthTexture.Unavailable, loader.peek(next.decision.request))
        assertEquals(0L, budget.used)
        loader.close()
    }

    @Test
    fun revokedLayerConsentBeforeQueuedPermitPreventsNewFetchAndLatePixels() = runTest {
        val loader = loader()
        val gate = CompletableDeferred<Unit>()
        var selected = ExploreLayer.HYBRID
        var accepted = setOf(descriptor)
        val calls = mutableListOf<Int>()
        val jobs = (0..5).map { x ->
            val original = job(x) {
                calls += x
                gate.await()
                EarthResponse(200, byteArrayOf(1))
            }
            EarthJob(original.decision, {
                earthLayerRequestAllowed(original.decision.descriptor, selected, accepted, setOf(descriptor),
                    active = true, disconnected = false, now = Instant.fromEpochMilliseconds(now))
            }, original.fetch)
        }
        loader.request(jobs, true)
        runCurrent()
        assertEquals(listOf(0, 1, 2, 3), calls) // all four permits occupied; two queued
        accepted = emptySet()
        selected = ExploreLayer.ATLAS
        // Intentionally do not dispose/re-request: revocation must stop work at admission.
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(0, 1, 2, 3), calls)
        jobs.forEach { assertEquals(EarthTexture.Unavailable, loader.peek(it.decision.request)) }
        assertEquals(0L, budget.used)
        loader.close()
    }

    @Test
    fun requestedPixelIsPendingOnlyUntilRealAdmissionOrFailure() = runTest {
        val loader = loader()
        val gate = CompletableDeferred<Unit>()
        val pending = job(1) { gate.await(); EarthResponse(200,byteArrayOf(1)) }
        val failed = job(2) { EarthResponse() }
        loader.request(listOf(pending,failed),true)
        runCurrent()
        assertTrue(loader.pending(pending.decision.request))
        assertEquals(EarthTexture.Unavailable,loader.peek(pending.decision.request))
        assertFalse(loader.pending(failed.decision.request))
        assertEquals(EarthTexture.Unavailable,loader.peek(failed.decision.request))
        gate.complete(Unit)
        advanceUntilIdle()
        assertFalse(loader.pending(pending.decision.request))
        assertIs<EarthTexture.Ready<Int>>(loader.peek(pending.decision.request))
        now = 100_000
        assertEquals(EarthTexture.Unavailable,loader.peek(pending.decision.request))
        assertFalse(loader.pending(pending.decision.request))
        assertEquals(0L,budget.used)
        loader.close()
    }

    @Test
    fun cancelledPredecessorCannotReplaceOrUnregisterSameKey() = runTest {
        val loader = loader()
        val old = CompletableDeferred<Unit>()
        val current = CompletableDeferred<Unit>()
        var starts = 0
        val jobs = listOf(job(1) {
            val attempt = ++starts
            withContext(NonCancellable) { if (attempt == 1) old.await() else current.await() }
            EarthResponse(200, byteArrayOf(attempt.toByte()))
        })
        loader.request(jobs, true)
        runCurrent()
        loader.request(emptyList(), true)
        loader.request(jobs, true)
        runCurrent()
        old.complete(Unit)
        runCurrent()
        assertEquals(0L, budget.used)
        loader.request(jobs, true)
        current.complete(Unit)
        advanceUntilIdle()
        assertEquals(2, starts)
        assertEquals(2, assertIs<EarthTexture.Ready<Int>>(loader.peek(jobs.single().decision.request)).image)
        loader.close()
    }

    @Test
    fun noTimerOrStationaryRetryAndReentryNeedsFifteenSeconds() = runTest {
        val loader = loader()
        var calls = 0
        val jobs = listOf(job(1) { calls++; EarthResponse() })
        fun request(retry: Boolean = false) {
            loader.request(jobs, true, retry)
            advanceUntilIdle()
        }
        request()
        now = 15_000
        request()
        assertEquals(1, calls)
        loader.request(emptyList(), true)
        request()
        assertEquals(2, calls)
        loader.request(emptyList(), true)
        now += 14_999
        request()
        assertEquals(2, calls)
        request(true)
        assertEquals(3, calls)
        loader.close()
    }

    @Test
    fun denialSurvivesRecreationAndRateLimitCoversOtherKeysAndExplicitRetry() = runTest {
        for (code in listOf(401, 403, 429)) {
            val state = EarthSession()
            fun create() = EarthTileLoader(this, budget, state, { now }, { 1 })
            now = 0
            var calls = 0
            val jobs = (0..6).map { job(it) { calls++; EarthResponse(code, retryAfter = "30") } }
            val first = create()
            first.request(jobs, true)
            advanceUntilIdle()
            first.close()
            val next = create()
            now = 29_999
            next.request(jobs, true, retry = true)
            advanceUntilIdle()
            assertEquals(1, calls)
            now++
            next.request(jobs, true, retry = true)
            advanceUntilIdle()
            assertEquals(if (code == 429) 2 else 1, calls)
            next.close()
        }
        assertEquals(30_000L, retryDeadline("Thu, 01 Jan 1970 00:00:30 GMT", 0))
        assertEquals(Long.MAX_VALUE, retryDeadline("999999999999999999999999", 1))
    }

    @Test
    fun sourceDenialPurgesDecodedImagesAcrossOpenSurfacesAndOfflinePurgesLocalCache() = runTest {
        val first = loader()
        val second = loader()
        val saved = job(1) { EarthResponse(200, byteArrayOf(1)) }
        first.request(listOf(saved), true)
        advanceUntilIdle()
        assertIs<EarthTexture.Ready<Int>>(first.peek(saved.decision.request))
        assertEquals(EARTH_TILE_BYTES, budget.used)
        val originalVersion = first.version
        second.request(listOf(job(2) { EarthResponse(403) }), true)
        advanceUntilIdle()
        // The other surface is invalidated even if it has not drawn another frame.
        assertEquals(0L, budget.used)
        assertTrue(first.version > originalVersion)
        assertEquals(EarthTexture.Unavailable, first.peek(saved.decision.request))
        first.close()
        second.close()

        val offline = EarthTileLoader(this, budget, EarthSession(), { now }, { 1 })
        offline.request(listOf(saved), true)
        advanceUntilIdle()
        assertEquals(EARTH_TILE_BYTES, budget.used)
        offline.request(emptyList(), false)
        assertEquals(0L, budget.used)
        offline.close()
    }

    @Test
    fun sourceWideResponseStillAppliesWhenTheRequestLeaseExpiresDuringFetch() = runTest {
        for (status in listOf(401, 403, 429)) {
            now = 0
            val state = EarthSession()
            val images = ImageBudget(4 * EARTH_TILE_BYTES)
            fun create() = EarthTileLoader(this, images, state, { now }, { 1 })
            val first = create()
            val second = create()
            val saved = job(1) { EarthResponse(200, byteArrayOf(1)) }
            first.request(listOf(saved), true)
            advanceUntilIdle()
            assertIs<EarthTexture.Ready<Int>>(first.peek(saved.decision.request))
            val gate = CompletableDeferred<Unit>()
            val expiring = job(2, validUntil = 100) {
                gate.await()
                EarthResponse(status, retryAfter = "30")
            }
            second.request(listOf(expiring), true)
            runCurrent()
            now = 100
            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(EarthTexture.Unavailable, second.peek(expiring.decision.request))
            var newCalls = 0
            val newer = job(3, edition = "new") { newCalls++; EarthResponse(200, byteArrayOf(1)) }
            second.request(listOf(newer), true, retry = true)
            advanceUntilIdle()
            assertEquals(0, newCalls)
            if (status == 429) {
                assertIs<EarthTexture.Ready<Int>>(first.peek(saved.decision.request))
                now = 30_099
                second.request(listOf(newer), true, retry = true)
                advanceUntilIdle()
                assertEquals(0, newCalls)
                now = 30_100
                second.request(listOf(newer), true, retry = true)
                advanceUntilIdle()
                assertEquals(1, newCalls)
            } else {
                assertEquals(EarthTexture.Unavailable, first.peek(saved.decision.request))
                assertEquals(0L, images.used)
                now = 30_100
                second.request(listOf(newer), true, retry = true)
                advanceUntilIdle()
                assertEquals(0, newCalls)
            }
            first.close()
            second.close()
            assertEquals(0L, images.used)
        }
    }

    @Test
    fun localBudgetPressureDoesNotCreateProviderCooldownOrAutomaticRetries() = runTest {
        now = 0
        val images = ImageBudget(EARTH_TILE_BYTES)
        val state = EarthSession()
        val globe = requireNotNull(images.reserve(images.limit))
        var decodes = 0
        var calls = 0
        val first = EarthTileLoader(this, images, state, { now }, { decodes++; 1 })
        val requested = job(1) { calls++; EarthResponse(200, byteArrayOf(1)) }
        first.request(listOf(requested), true)
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals(0, decodes)
        assertEquals(images.limit, images.used)
        assertFalse(state.cooling(requested.decision.request, now))
        globe.release()
        first.request(listOf(requested), true)
        advanceUntilIdle()
        assertEquals(1, calls, "A stationary viewport does not automatically retry under pressure")
        first.request(emptyList(), true)
        first.request(listOf(requested), true)
        advanceUntilIdle()
        assertEquals(2, calls)
        assertEquals(1, decodes)
        assertIs<EarthTexture.Ready<Int>>(first.peek(requested.decision.request))
        assertEquals(EARTH_TILE_BYTES, images.used)
        first.close()
        assertEquals(0L, images.used)
    }

    @Test
    fun expiredOffscreenEntryIsNotRetainedWhenAnotherViewportIsRequested() = runTest {
        val loader = loader()
        loader.request(listOf(job(1) { EarthResponse(200, byteArrayOf(1)) }), true)
        advanceUntilIdle()
        loader.request(emptyList(), true)
        assertEquals(EARTH_TILE_BYTES, budget.used)
        now = 100_000
        loader.request(emptyList(), true)
        assertEquals(0L, budget.used)
        loader.close()
    }

    @Test
    fun reentryDuringRateLimitDoesNotRetryWhenStationaryAfterDeadline() = runTest {
        val loader = loader()
        var calls = 0
        val jobs = listOf(job(1) { calls++; EarthResponse(429, retryAfter = "30") })
        loader.request(jobs, true)
        advanceUntilIdle()
        loader.request(emptyList(), true)
        now = 5_000
        loader.request(jobs, true)
        advanceUntilIdle()
        now = 30_000
        loader.request(jobs, true)
        advanceUntilIdle()
        assertEquals(1, calls)
        loader.request(jobs, true, retry = true)
        advanceUntilIdle()
        assertEquals(2, calls)
        loader.close()
    }

    @Test
    fun globeReservationAndExploreShareEarthEvictionBeforeDecode() = runTest {
        assertEquals(64L * 1024 * 1024, mapImageLimitBytes)
        val globe = assertNotNull(budget.reserve(10 * EARTH_TILE_BYTES))
        val carto = OsmTileController(
            OsmTileProvider("TEST", retina = false), OsmTileFetcher { TileFetchResult.Ok(byteArrayOf(1)) },
            { assertEquals(11 * EARTH_TILE_BYTES, budget.used); 1 }, { EARTH_TILE_BYTES }, this, { now }, budget,
        )
        val tile = TileKey(2, 0, 1)
        carto.request(listOf(tile))
        advanceUntilIdle()
        assertNotNull(carto.peek(tile))
        carto.request(emptyList())
        val loader = loader()
        val jobs = (1..2).map { job(it) { EarthResponse(200, byteArrayOf(1)) } }
        loader.request(jobs, true)
        advanceUntilIdle()
        assertEquals(budget.limit, budget.used)
        assertNull(carto.peek(tile))
        assertTrue(jobs.all { loader.peek(it.decision.request) is EarthTexture.Ready })
        globe.release()
        carto.close()
        loader.close()
        assertEquals(0L, budget.used)
    }

    private fun jpeg(width: Int): ByteArray = ByteArrayOutputStream().use {
        ImageIO.write(BufferedImage(width, 256, BufferedImage.TYPE_INT_RGB), "jpeg", it)
        it.toByteArray()
    }

    @Test
    fun exactAnonymousRequestAndNoRedirectOrUntrustedDecode() = runTest {
        val url = "https://tiles.example/test/default/matrix/5/1/2.jpeg"
        val seen = mutableListOf<String>()
        var bytes = jpeg(256)
        var type = "image/jpeg"
        var status = HttpStatusCode.OK
        val client = HttpClient(MockEngine { request ->
            seen += request.url.toString()
            for (name in listOf("Authorization", "Cookie", "Referer", "X-Account", "X-GPS")) {
                assertNull(request.headers[name])
            }
            respond(bytes, status, headersOf(
                HttpHeaders.ContentType to listOf(type),
                HttpHeaders.Location to listOf("https://denied.example/tile"),
            ))
        }) { followRedirects = false }
        suspend fun fetch() = client.fetchEarth(url, "tiles.example").jpeg
        assertNull(client.fetchEarth("https://tiles.example@denied.example/x", "tiles.example").jpeg)
        assertNull(client.fetchEarth("https://tiles.example.evil.example/x", "tiles.example").jpeg)
        assertTrue(seen.isEmpty())
        assertNotNull(fetch())
        assertEquals(listOf(url), seen)
        status = HttpStatusCode.Found
        assertNull(fetch())
        assertEquals(listOf(url, url), seen)
        status = HttpStatusCode.OK
        type = "image/png"
        assertNull(fetch())
        type = "image/jpeg"
        bytes = jpeg(257)
        assertNull(fetch())
        bytes = jpeg(256)
        val sof = (0 until bytes.lastIndex).first { bytes[it].toInt() == -1 && bytes[it + 1] == 0xc0.toByte() }
        bytes[sof + 7] = -1
        assertNull(fetch())
        assertFalse(isEarthJpeg(bytes.copyOf(20)))
        bytes = ByteArray(MAX_TILE_BYTES + 1)
        assertNull(fetch())
        client.close()
    }
}
