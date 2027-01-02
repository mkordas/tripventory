package io.tripventory.offlinemaps

import org.junit.jupiter.api.Test
import java.net.URI
import java.nio.ByteBuffer
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Flow
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.test.*

class OfflineMapRelayTest {
    private val date = "20261231"
    private val digest = "a".repeat(64)
    private val pack = ApprovedCountryPack(date, "POL", 100)
    private val range = checkNotNull(PackRange.parse(listOf("bytes=10-12"), pack.bytes))

    private fun index(date: String = this.date, country: String = "POL", size: Int = 100): ByteArray =
        """{"hosting":"github-release-proxy","approvedBucket":null,"baseUrl":"https://tripventory.app/api/v1/offline-maps/countries/$date","countries":{"$country":{"edition":"$date","head":10,"headSha256":"$digest","packBytes":$size,"packSha256":"$digest","levels":[[3,${((size - 10L) + 2 * 1024 * 1024 - 1) / (2 * 1024 * 1024)},${size - 10}]]}}}""".encodeToByteArray()

    private fun fixtureCatalogue(indexes: List<Pair<String?, ByteArray>>) = OfflineMapRelayCatalogue.decode(indexes, requiredCountries = setOf("POL"))

    @Test
    fun `only byte-exact approved editions enable exact country assets`() {
        val empty = """{"baseUrl":null,"approvedBucket":null,"countries":{}}""".encodeToByteArray()
        assertNull(OfflineMapRelayCatalogue.decode(listOf(null to empty), setOf("POL")).find(date, "POL"))
        assertFails { OfflineMapRelayCatalogue.decode(listOf(null to index()), setOf("POL", "DEU")) } // staged partial index must not activate
        assertFails { fixtureCatalogue(listOf(null to index(size = 64 * 1024 * 1024))) }
        val catalogue = fixtureCatalogue(listOf(null to index(), "20261230" to index("20261230")))
        assertEquals(pack, catalogue.find(date, "POL"))
        assertEquals(100L, catalogue.find("20261230", "POL")?.bytes)
        assertNull(catalogue.find(date, "POL.pack"))
        assertNull(catalogue.find(date, "../POL"))
        assertNull(catalogue.find("20261229", "POL"))
        assertFails { fixtureCatalogue(listOf(null to index(), date to index(size = 101))) }
        assertFails { fixtureCatalogue(listOf(null to index(), "20261230" to index())) }
        assertFails { fixtureCatalogue(listOf(null to index(country = "../POL"))) }
        assertFails { fixtureCatalogue(listOf(null to index().decodeToString().replace("tripventory.app", "attacker.invalid").encodeToByteArray())) }
        assertFails { fixtureCatalogue(listOf(null to index().decodeToString().replace("\"packBytes\":100", "\"packBytes\":100,\"packBytes\":99").encodeToByteArray())) }
        assertFails { fixtureCatalogue(listOf(null to index().decodeToString().replace("\"packBytes\":100", "\"packBytes\":99").encodeToByteArray())) }
        // Bundled index never accepts an unreviewed path, even after an edition is activated.
        assertNull(OfflineMapRelayCatalogue.bundled().find(date, "../POL"))
    }

    @Test
    fun `full release can use only the six gigabyte budget`() {
        val keys = OfflineMapRelayCatalogue.bundledCountryKeys()
        assertEquals(254, keys.size)
        assertTrue("POL" in keys)
        fun fullIndex(size: Int, countryKeys: Set<String> = keys): ByteArray {
            val entries = countryKeys.sorted().joinToString(",") { key ->
                val entry = index(country = key, size = size).decodeToString().substringAfter("\"countries\":{").dropLast(2)
                entry
            }
            return """{"hosting":"github-release-proxy","approvedBucket":null,"baseUrl":"https://tripventory.app/api/v1/offline-maps/countries/$date","countries":{$entries}}""".encodeToByteArray()
        }
        assertEquals(23_000_000L, OfflineMapRelayCatalogue.decode(listOf(null to fullIndex(23_000_000)), keys).find(date, "POL")?.bytes)
        assertFails { OfflineMapRelayCatalogue.decode(listOf(null to fullIndex(24_000_000)), keys) }
        // An equally sized, well-shaped but noncanonical set is rejected for live and archived editions.
        val replacement = keys - "POL" + "NOT_A_COUNTRY"
        assertEquals(254, replacement.size)
        val forged = fullIndex(23_000_000, replacement)
        assertFails { OfflineMapRelayCatalogue.decode(listOf(null to forged), keys) }
        assertFails { OfflineMapRelayCatalogue.decode(listOf(date to forged), keys) }
        val canonical = keys.sorted().joinToString("\n", postfix = "\n").encodeToByteArray()
        assertEquals(keys, OfflineMapRelayCatalogue.decodeCountryKeys(canonical))
        assertFails { OfflineMapRelayCatalogue.decodeCountryKeys((keys.sorted().dropLast(1) + keys.sorted().first()).joinToString("\n").encodeToByteArray()) }
    }

    @Test
    fun `only one bounded explicit inclusive range fits approved pack bytes`() {
        val max = OFFLINE_MAP_MAX_RANGE.toLong()
        assertEquals(max.toInt(), PackRange.parse(listOf("bytes=0-${max - 1}"), max + 1)?.length)
        for (header in listOf("", "bytes=0-", "bytes=-1", "bytes=1-0", "bytes=0-100", "bytes=0-1,4-5",
            "bytes=0-9223372036854775807", "bytes=9223372036854775808-9223372036854775809", "bytes=+0-1", "items=0-1")) {
            assertNull(PackRange.parse(listOf(header), pack.bytes), header)
        }
        assertNull(PackRange.parse(emptyList(), pack.bytes))
        assertNull(PackRange.parse(listOf("bytes=0-1", "bytes=2-3"), pack.bytes))
        assertNull(PackRange.parse(listOf("bytes=0-$max"), max + 1))
    }

    private fun exact(body: ByteArray = byteArrayOf(1, 2, 3), headers: Map<String, List<String>> = mapOf(
        "Content-Range" to listOf(range.contentRange), "Content-Length" to listOf("3"),
    )) = RelayUpstreamResponse(206, headers, body)

    @Test
    fun `fixed release path and exact approved redirect produce bounded 206 bytes`() {
        val seen = mutableListOf<URI>()
        val good = "https://release-assets.githubusercontent.com/github-production-release-asset/123/00000000-0000-4000-8000-000000000001?synthetic=1"
        val relay = OfflineMapRelay(RelayUpstream { uri, requested, timeout ->
            assertEquals(range, requested)
            assertTrue(timeout <= Duration.ofSeconds(15))
            seen += uri
            if (seen.size == 1) RelayUpstreamResponse(302, mapOf("Location" to listOf(good)), ByteArray(0))
            else exact()
        })
        val response = relay.read(pack, range)
        assertEquals(206, response.status)
        assertContentEquals(byteArrayOf(1, 2, 3), response.body)
        assertEquals(listOf("https://github.com/mkordas/tripventory/releases/download/map-tiles-$date/POL.pack", good), seen.map(URI::toString))
    }

    @Test
    fun `SSRF, redirect chains and invalid upstream responses cannot leak bytes`() {
        for (bad in listOf("https://release-assets.githubusercontent.com.attacker.invalid/github-production-release-asset/id",
            "https://release-assets.githubusercontent.com@attacker.invalid/github-production-release-asset/id",
            "http://release-assets.githubusercontent.com/github-production-release-asset/id",
            "https://release-assets.githubusercontent.com:8443/github-production-release-asset/id",
            "https://release-assets.githubusercontent.com:/github-production-release-asset/123/00000000-0000-4000-8000-000000000001",
            "https://release-assets.githubusercontent.com/github-production-release-asset/../id",
            "https://release-assets.githubusercontent.com/github-production-release-asset/123/%2e%2e",
            "https://release-assets.githubusercontent.com/other/path",
            "https://127.0.0.1/github-production-release-asset/id")) {
            var calls = 0
            val relay = OfflineMapRelay(RelayUpstream { _, _, _ ->
                calls++; RelayUpstreamResponse(302, mapOf("Location" to listOf(bad)), byteArrayOf(9))
            })
            assertEquals(502, relay.read(pack, range).status)
            assertEquals(1, calls)
        }
        val redirect = RelayUpstreamResponse(302, mapOf("Location" to listOf("https://release-assets.githubusercontent.com/github-production-release-asset/123/00000000-0000-4000-8000-000000000001")), ByteArray(0))
        var redirects = 0
        assertEquals(502, OfflineMapRelay(RelayUpstream { _, _, _ -> redirects++; redirect }).read(pack, range).status)
        assertEquals(2, redirects)
        val invalid = listOf(
            RelayUpstreamResponse(200, emptyMap(), byteArrayOf(9)),
            exact(byteArrayOf(1, 2, 3, 4)), exact(byteArrayOf(1, 2)),
            exact(headers = mapOf("Content-Range" to listOf("bytes 10-12/101"), "Content-Length" to listOf("3"))),
            exact(headers = mapOf("Content-Range" to listOf(range.contentRange), "Content-Length" to listOf("3", "3"))),
            exact(headers = mapOf("Content-Range" to listOf(range.contentRange), "Content-Length" to listOf("3"), "Content-Encoding" to listOf("gzip")))
        )
        for (result in invalid) {
            val response = OfflineMapRelay(RelayUpstream { _, _, _ -> result }).read(pack, range)
            assertEquals(502, response.status)
            assertTrue(response.body.isEmpty())
        }
        for ((upstream, expected) in listOf(401 to 401, 403 to 403, 429 to 429)) {
            val response = OfflineMapRelay(RelayUpstream { _, _, _ -> RelayUpstreamResponse(upstream, emptyMap(), byteArrayOf(9)) }).read(pack, range)
            assertEquals(expected, response.status)
            if (upstream == 429) assertEquals("60", response.retryAfter)
            assertTrue(response.body.isEmpty())
        }
        assertEquals(504, OfflineMapRelay(RelayUpstream { _, _, _ -> throw TimeoutException() }).read(pack, range).status)
    }

    @Test
    fun `controller rejects absent index malformed Range and full reads before upstream IO`() {
        var calls = 0
        val relay = OfflineMapRelay(RelayUpstream { _, _, _ -> calls++; exact() })
        val empty = OfflineMapRelayController(OfflineMapRelayCatalogue.disabled(), relay)
        val controller = OfflineMapRelayController(fixtureCatalogue(listOf(null to index())), relay)
        fun request(vararg headers: String) = org.springframework.mock.web.MockHttpServletRequest("GET", "/api/v1/offline-maps/countries/$date/POL.pack").apply {
            headers.forEach { addHeader("Range", it) }
        }
        assertEquals(404, empty.country(date, "POL", request("bytes=10-12")).statusCode.value())
        assertEquals(404, controller.country(date, "../POL", request("bytes=10-12")).statusCode.value())
        assertEquals(416, controller.country(date, "POL", request()).statusCode.value())
        assertEquals(416, controller.country(date, "POL", request("bytes=0-1", "bytes=10-12")).statusCode.value())
        assertEquals(0, calls)
        val result = controller.country(date, "POL", request("bytes=10-12"))
        assertEquals(206, result.statusCode.value())
        assertEquals(range.contentRange, result.headers.getFirst("Content-Range"))
        assertEquals(3L, result.headers.contentLength)
        assertContentEquals(byteArrayOf(1, 2, 3), result.body)
        assertEquals(1, calls)
    }

    @Test
    fun `bounded subscriber refuses full or oversized responses and detects truncation`() {
        class Subscription : Flow.Subscription {
            var cancelled = false
            override fun request(n: Long) = Unit
            override fun cancel() { cancelled = true }
        }
        val rejected = BoundedRangeBody(null)
        val rejectedSubscription = Subscription()
        rejected.onSubscribe(rejectedSubscription)
        assertTrue(rejectedSubscription.cancelled)
        assertContentEquals(ByteArray(0), rejected.getBody().toCompletableFuture().get())
        val over = BoundedRangeBody(3)
        val overSubscription = Subscription()
        over.onSubscribe(overSubscription)
        over.onNext(listOf(ByteBuffer.wrap(byteArrayOf(1, 2)), ByteBuffer.wrap(byteArrayOf(3, 4))))
        assertTrue(overSubscription.cancelled)
        assertTrue(over.getBody().toCompletableFuture().isCompletedExceptionally)
        val short = BoundedRangeBody(3)
        short.onSubscribe(Subscription())
        short.onNext(listOf(ByteBuffer.wrap(byteArrayOf(1, 2))))
        short.onComplete()
        assertTrue(short.getBody().toCompletableFuture().isCompletedExceptionally)
        val valid = BoundedRangeBody(3)
        valid.onSubscribe(Subscription())
        valid.onNext(listOf(ByteBuffer.wrap(byteArrayOf(1, 2)), ByteBuffer.wrap(byteArrayOf(3))))
        valid.onComplete()
        assertContentEquals(byteArrayOf(1, 2, 3), valid.getBody().toCompletableFuture().get())
    }

    @Test
    fun `real JDK transport rejects full body and reads exact local range without hidden redirects`() {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress(java.net.InetAddress.getByName("127.0.0.1"), 0), 0)
        server.createContext("/full") { exchange ->
            exchange.sendResponseHeaders(200, 10_000_000)
            try { exchange.responseBody.write(ByteArray(4096)) } catch (_: java.io.IOException) { } finally { exchange.close() }
        }
        server.createContext("/range") { exchange ->
            assertEquals(range.requestHeader, exchange.requestHeaders.getFirst("Range"))
            assertNull(exchange.requestHeaders.getFirst("Authorization"))
            assertNull(exchange.requestHeaders.getFirst("Cookie"))
            assertNull(exchange.requestHeaders.getFirst("Referer"))
            exchange.responseHeaders.add("Content-Range", range.contentRange)
            exchange.sendResponseHeaders(206, 3)
            exchange.responseBody.use { it.write(byteArrayOf(1, 2, 3)) }
        }
        server.createContext("/redirect") { exchange ->
            exchange.responseHeaders.add("Location", "http://localhost:${server.address.port}/range")
            exchange.sendResponseHeaders(302, -1)
            exchange.close()
        }
        server.start()
        try {
            val transport = GitHubRangeUpstream()
            val base = "http://127.0.0.1:${server.address.port}"
            val full = transport.get(URI.create("$base/full"), range, Duration.ofSeconds(4))
            assertEquals(200, full.status)
            assertTrue(full.body.isEmpty())
            val redirected = transport.get(URI.create("$base/redirect"), range, Duration.ofSeconds(4))
            assertEquals(302, redirected.status)
            assertTrue(redirected.body.isEmpty())
            val good = transport.get(URI.create("$base/range"), range, Duration.ofSeconds(4))
            assertTrue(good.matches(range))
            assertContentEquals(byteArrayOf(1, 2, 3), good.body)
        } finally { server.stop(0) }
    }

    @Test
    fun `concurrency admission fails immediately and releases on completion`() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val relay = OfflineMapRelay(RelayUpstream { _, _, _ ->
            entered.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            exact()
        }, maximumConcurrent = 1)
        val first = java.util.concurrent.atomic.AtomicInteger()
        val active = thread { first.set(relay.read(pack, range).status) }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val busy = relay.read(pack, range)
            assertEquals(503, busy.status)
            assertEquals("5", busy.retryAfter)
        } finally { release.countDown(); active.join(5000) }
        assertFalse(active.isAlive)
        assertEquals(206, first.get())
        assertEquals(206, relay.read(pack, range).status)
    }
}
