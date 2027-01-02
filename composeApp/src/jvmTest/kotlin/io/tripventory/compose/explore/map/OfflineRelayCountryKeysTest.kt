package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.common.contentSha256Hex
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val VerifiedRangeFixture.relayBase get() = "https://tripventory.app/api/v1/offline-maps/countries/$edition"
private fun VerifiedRangeFixture.relayIndex(
    keys: Set<String> = assertNotNull(verifiedOfflineMapRelayKeys()),
    metadata: String = entry,
    overrides: Map<String, String> = emptyMap(),
): String =
    """{"hosting":"github-release-proxy","baseUrl":"$relayBase","approvedBucket":null,"countries":{""" +
        keys.sorted().joinToString(",") { "\"$it\":${overrides[it] ?: metadata}" } + "}}"
private val VerifiedRangeFixture.relayCatalogue get() = assertNotNull(OfflineCountryCatalogue.decode(relayIndex()))

class OfflineRelayCountryKeysTest {
    private val fixture = verifiedOfflineRangeFixture()
    private val tiles get() = fixture.tiles
    private val head get() = fixture.head
    private fun offset(index: Int): Long = head.size.toLong() + tiles.take(index).sumOf { it.size }

    @BeforeTest
    fun loadCanonicalOutlines() = runBlocking {
        WorldMapData.ensureLoaded()
        Unit
    }

    @Test
    fun exactRelayKeysMatchTheBundledCountryOutlines() = runBlocking {
        val expected = WorldMapData.ensureLoaded().map { it.countryKey }.toSet() - WorldMapData.SUBUNIT_KEYS - "ATA"
        assertEquals(254, expected.size)
        assertEquals(expected, verifiedOfflineMapRelayKeys())
    }

    @Test
    fun relayIndexPinsExactOriginHostingFullEditionAndBoundedDigests() {
        val index = fixture.relayIndex()
        val catalogue = fixture.relayCatalogue
        assertTrue(catalogue.isPinned)
        assertTrue(catalogue.usesRelay)
        assertEquals(254, catalogue.packs.size)
        assertEquals(assertNotNull(verifiedOfflineMapRelayKeys()), catalogue.packs.keys)
        assertFalse(fixture.catalogue.usesRelay)
        for (bad in listOf(
            index.replace("https://tripventory.app", "http://tripventory.app"),
            index.replace("tripventory.app", "tripventory.app.evil.example"),
            index.replace("tripventory.app", "tripventory.app:443"),
            index.replace("tripventory.app", "tripventory.app@evil.example"),
            index.replace("/api/v1/offline-maps/countries/", "/api/v1/other/countries/"),
            index.replace("/api/v1/offline-maps/countries/", "/api/v1/offline-maps/../offline-maps/countries/"),
            index.replace(fixture.relayBase, fixture.relayBase + "?redirect=evil"),
            index.replace(fixture.relayBase, fixture.relayBase + "#fragment"),
            index.replace("github-release-proxy", "other-host"),
            index.replace("\"hosting\":\"github-release-proxy\",", ""),
            index.replace("\"approvedBucket\":null,", ""),
            index.replace("\"approvedBucket\":null", "\"approvedBucket\":\"maps-example\""),
            fixture.index().replace("\"baseUrl\":", "\"hosting\":\"github-release-proxy\",\"baseUrl\":"),
            fixture.relayIndex(assertNotNull(verifiedOfflineMapRelayKeys()) - "POL"),
            fixture.relayIndex(assertNotNull(verifiedOfflineMapRelayKeys()) - "POL" + "FAKE"),
            index.replace(contentSha256Hex(head), "0"),
            index.replace(contentSha256Hex(fixture.file), "not-a-digest"),
            index.replace("\"packBytes\":${fixture.file.size}", "\"packBytes\":${fixture.file.size + 1}"),
        )) assertNull(OfflineCountryCatalogue.decode(bad), "Rejected malformed relay metadata")

        val digest = "a".repeat(64)
        // Each pack is individually within metadata bounds, but the complete edition is > 6 GB.
        val oversized = """{"head":100,"headSha256":"$digest","packSha256":"$digest","packBytes":25000100,"edition":"${fixture.edition}","levels":[[3,20,25000000]]}"""
        assertNull(OfflineCountryCatalogue.decode(fixture.relayIndex(metadata = oversized)))

        // One pack at the exclusive 64 MiB limit is invalid even when the rest is tiny.
        // The matching lower boundary is valid and does not approach the total cap.
        val packLimit = 64 * 1024 * 1024
        fun nearLimit(bytes: Int): String =
            """{"head":100,"headSha256":"$digest","packSha256":"$digest","packBytes":$bytes,"edition":"${fixture.edition}","levels":[[3,32,${bytes - 100}]]}"""
        assertNotNull(OfflineCountryCatalogue.decode(fixture.relayIndex(overrides = mapOf("POL" to nearLimit(packLimit - 1)))))
        assertNull(OfflineCountryCatalogue.decode(fixture.relayIndex(overrides = mapOf("POL" to nearLimit(packLimit)))))
        assertNull(OfflineCountryCatalogue.decode(fixture.relayIndex(overrides = mapOf("POL" to nearLimit(packLimit + 1)))))
        // Legacy GCS is not silently reclassified or constrained by the relay's per-pack limit.
        assertNotNull(OfflineCountryCatalogue.decode(fixture.index().replace(fixture.entry, nearLimit(packLimit))))
    }

    @Test
    fun relayClassificationDoesNotCreateAClientOrEnableAnUnrelatedOrigin() {
        val beforeReview = kotlin.time.Instant.parse("2027-01-01T00:00:00Z")
        val now = kotlin.time.Instant.parse("2027-01-02T00:00:00Z")
        val source = OfflineTileSources.reviewed(fixture.relayCatalogue) { error("No I/O before download") }.last()
        assertNull(source.permitted(beforeReview))
        assertEquals(offlineMapRelayOriginAllowed(), source.permitted(now) != null)
        assertEquals(OFFLINE_PACK_MAX_RANGE_BYTES, assertNotNull(source.permitted(now)).batchBytes)
        val legacy = assertNotNull(OfflineTileSources.reviewed(fixture.catalogue) { error("No I/O before download") }.last().permitted(beforeReview))
        assertEquals(1024 * 1024, legacy.batchBytes)
    }

    @Test
    fun relayReadsExactVerifiedRangesWithoutCredentialsAndRejectsCorruption() = runTest {
        val asked = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            assertNull(request.headers[HttpHeaders.Authorization])
            assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers["Referer"])
            assertEquals(fixture.relayBase + "/POL.pack", request.url.toString())
            val range = assertNotNull(request.headers[HttpHeaders.Range])
            asked += range
            val body = fixture.slice(range).also { if (asked.size == 3) it[32] = (it[32].toInt() xor 1).toByte() }
            respond(body, HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, fixture.contentRange(range)))
        }) { followRedirects = false; expectSuccess = false }
        try {
            val reader = KtorOfflinePackReader(client, fixture.relayCatalogue)
            assertIs<TileFetchResult.Ok>(reader.read("POL", 0L, head.size))
            assertContentEquals(tiles[2], assertIs<TileFetchResult.Ok>(reader.read("POL", offset(2), tiles[2].size)).bytes)
            repeat(2) { assertIs<TileFetchResult.Denied>(reader.read("POL", offset(3), tiles[3].size)) }
            assertEquals(listOf("bytes=0-${head.size - 1}", "bytes=${offset(2)}-${offset(3) - 1}",
                "bytes=${offset(3)}-${fixture.file.size - 1}"), asked)
        } finally {
            client.close()
        }
    }

    @Test
    fun localRelayThrottleHonorsRetryAfterWithoutRequestsOrTerminalDenial() = runTest {
        var requests = 0
        var elapsed = 0L
        val client = HttpClient(MockEngine { request ->
            requests++
            if (requests == 1) {
                respond("", HttpStatusCode.ServiceUnavailable, headersOf(HttpHeaders.RetryAfter, "40"))
            } else {
                val range = assertNotNull(request.headers[HttpHeaders.Range])
                respond(fixture.slice(range), HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, fixture.contentRange(range)))
            }
        }) { followRedirects = false; expectSuccess = false }
        try {
            val reader = KtorOfflinePackReader(client, fixture.relayCatalogue, elapsedMillis = { elapsed })
            assertIs<TileFetchResult.RelayPaused>(reader.read("POL", 0L, head.size))
            repeat(3) { assertIs<TileFetchResult.RelayPaused>(reader.read("POL", 0L, head.size)) }
            // The rate cap covers all countries on this relay, not merely the triggering key.
            assertIs<TileFetchResult.RelayPaused>(reader.read("CHE", 0L, head.size))
            elapsed = 39_999L
            assertIs<TileFetchResult.RelayPaused>(reader.read("POL", 0L, head.size))
            assertEquals(1, requests)
            elapsed = 40_000L
            assertIs<TileFetchResult.Ok>(reader.read("POL", 0L, head.size))
            assertContentEquals(tiles[0], assertIs<TileFetchResult.Ok>(reader.read("POL", offset(0), tiles[0].size)).bytes)
            assertEquals(3, requests)
        } finally {
            client.close()
        }
    }

    @Test
    fun upstreamRelay429RemainsTerminalEvenWithRetryAfter() = runTest {
        var requests = 0
        var elapsed = 0L
        val client = HttpClient(MockEngine {
            requests++
            respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "60"))
        }) { followRedirects = false; expectSuccess = false }
        try {
            val reader = KtorOfflinePackReader(client, fixture.relayCatalogue, elapsedMillis = { elapsed })
            assertEquals(429, assertIs<TileFetchResult.Denied>(reader.read("POL", 0L, head.size)).status)
            elapsed = 120_000L
            assertEquals(429, assertIs<TileFetchResult.Denied>(reader.read("POL", 0L, head.size)).status)
            assertEquals(1, requests)
        } finally {
            client.close()
        }
    }

    @Test
    fun relayNeverFollowsRedirectOrAcceptsAFullObject() = runTest {
        for (status in listOf(HttpStatusCode.Found, HttpStatusCode.OK, HttpStatusCode.PartialContent)) {
            var requests = 0
            val client = HttpClient(MockEngine { request ->
                requests++
                assertEquals(fixture.relayBase + "/POL.pack", request.url.toString())
                respond(fixture.file, status, headersOf(HttpHeaders.Location, "https://other.example/private"))
            }) { followRedirects = false; expectSuccess = false }
            try {
                val reader = KtorOfflinePackReader(client, fixture.relayCatalogue)
                repeat(2) { assertIs<TileFetchResult.Denied>(reader.read("POL", 0L, head.size)) }
                assertEquals(1, requests)
            } finally {
                client.close()
            }
        }
    }

}
