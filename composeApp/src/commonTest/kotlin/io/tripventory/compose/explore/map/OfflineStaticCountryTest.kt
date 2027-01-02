package io.tripventory.compose.explore.map

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.tripventory.shared.common.contentSha256Hex
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Real wire protocol with synthetic bytes; no providers. */
internal class VerifiedRangeFixture(
    val key: String, val edition: String, val tiles: List<ByteArray>, val runs: String, val levels: String,
) {
    private val payload = """{"key":"$key","edition":"$edition","runs":$runs,"sizes":[${tiles.joinToString(",") { it.size.toString() }}],"hashes":[${tiles.joinToString(",") { "\""+contentSha256Hex(it)+"\"" }}]}""".encodeToByteArray()
    val head = "TVP1".encodeToByteArray() + ByteArray(4) { (payload.size ushr (24 - 8 * it)).toByte() } + payload
    val file = tiles.fold(head) { all, tile -> all + tile }
    val entry = """{"head":${head.size},"headSha256":"${contentSha256Hex(head)}","packBytes":${file.size},"packSha256":"${contentSha256Hex(file)}","edition":"$edition","levels":$levels}"""
    val base = "https://storage.googleapis.com/maps-example/countries/$edition"
    fun index(vararg more: VerifiedRangeFixture): String = """{"baseUrl":"$base","approvedBucket":"maps-example","countries":{${(listOf(this) + more).joinToString(",") { "\""+it.key+"\":"+it.entry }}}}"""
    val catalogue get() = assertNotNull(OfflineCountryCatalogue.decode(index()))
    fun bounds(range: String) = range.removePrefix("bytes=").split('-').map(String::toInt)
    fun contentRange(range: String): String = "bytes ${range.removePrefix("bytes=")}/${file.size}"
    fun slice(range: String): ByteArray = bounds(range).let { (a,b) -> file.copyOfRange(a,b+1) }
}

internal fun verifiedOfflineRangeFixture(): VerifiedRangeFixture {
    /** Four distinct, complete 512×512 solid-color lossy WebP fixtures (q50). No map/provider data. */
    val tiles = listOf(
        "UklGRggCAABXRUJQVlA4IPwBAABQOgCdASoAAgACPtFosVMoJiSioAgBABoJaW7hd2EbQAnsA99snIe+2TkPfbJyHvtk5D32ych77ZOQ99sn" +
            "Ie+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk" +
            "5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99s" +
            "nIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvt" +
            "k5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99" +
            "snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHv" +
            "tk5D32ych6wAAP7/xgYAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        "UklGRmoCAABXRUJQVlA4IF4CAADQOwCdASoAAgACPtFosVMoJiSioAgBABoJaW7hd2Eaw9iAAAJ7APfbJyHvtk5D32ych8H7rRjc37Citj30" +
            "P3gN9f9LeNaqkF2lQLJdrxcnIe+2TkPfbJyHvtk5D32ych+CUu0qBZLteLk5D32ydMto3NrxcnIe+2TkPfbJyP+eTkPfbJyHvtk5D32ych77" +
            "ZOQ99snIe+2Tku3tk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2Ue50QXaVAsl2vFych77ZOQ99snIe+2TkPfbJyHvt" +
            "k5D32ych77ZOQ99so9zogu0qBZLteLk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZR7nRBdpUCyXa8XJyHvtk5D32ych77ZOQ99sn" +
            "Ie+2TkPfbJyHvtk5D32yj3OiC7SoFku14uTkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtlHudEF2lQLJdrxcnIe+2TkPfbJyHvtk5D" +
            "32ych77ZOQ99snIe+2TkPfbKPc6ILtKgWS7Xi5OQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2Ue50QXaVAsl2vFych77ZOQ99snIe+" +
            "2TkPfbJyHvtk5D32ych77ZOQ99qwAP7/nyq/+6G0NoF7//+hJ//ibP/xNnwdZR2XM42XM42XM42XM42XM42XM42XM42RB80GxbgZXLkGNMCc" +
            "wF55dgKdgEAP7LAswCAILLAswCAILLAswCAILLAswCAILLAswCAILLAswCAILLAswCAILLAswCAAAAA=",
        "UklGRoYCAABXRUJQVlA4IHoCAACQOwCdASoAAgACPtFosVMoJiSioAgBABoJaW7hd1tI7AH4AAAE9gHvtk5D32ych77ZOQ99veZW+1u63pD/" +
            "3q3kImoHt7FYb5eLk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIfAfpdrxcnIe+2TkPfbJyIgeTkPfbJyHvtk5D32ych77" +
            "ZOQ99snIe+2TkPoX0u14uTkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ycj/nk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32" +
            "ych77ZOQ99snIe+2UDLxcnIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D325l+ntk5D32ych77ZOQ99snIe+2TkPfbJyHvt" +
            "k5D32ych77ZOQ99snIfAfpdrxcnIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5EQPJyHvtk5D32ych77ZOQ99snIe+2TkPfb" +
            "JyHvtk5D32ych77ZOQ99snOIi5OQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtmMtPbJyHvtk5D32ych77ZOQ99snIe+2" +
            "TkPfbJyHvtk5D32ych77ZOQ9YAD+/y43//5BjLrbNt2//+bA91fD3vp6e1SGOM6iuqQxxnUV1SGOM6iuqQxxnUV1SGOM6iuqQxxnUV1SGOM6" +
            "iuqQm8fI4PSA3TgTqugR0DkJzo2EmNKSKAA6FwomNGEACV5hxy3QIAGWuFExowgASvMOOW6BAAy1womNGEACV5hxy3QIAGWuFExowgASvMOO" +
            "W6BAAAAA",
        "UklGRmYCAABXRUJQVlA4IFoCAACQOwCdASoAAgACPtFosVMoJiSioAgBABoJaW7hd2Eaw4AAnsA99snIe+2TkPfbJyHvwBAPtvMp8UVsi67a" +
            "nCC+tcPJ0UyHvtk5D32ych77ZOQ99snIe+2TkPfbJyH4MoYB77ZOQ99snIe+2UekqQXaVAsl2vFych77ZOcRFych77ZOQ99snIe+2TkPfbJy" +
            "Hvtk5D32ydM9SC7SoFku14uTkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk6Z6kF2lQLJdrxcnIe+2TkPfbJyHvtk5D32ych77ZOQ9" +
            "9snIe+2TkPfbJ0z1ILtKgWS7Xi5OQ99snIe+2TkPfbJyHvtk5D32ych77ZOQ99snIe+2TpnqQXaVAsl2vFych77ZOQ99snIe+2TkPfbJyHvt" +
            "k5D32ych77ZOQ99snTPUgu0qBZLteLk5D32ych77ZOQ99snIe+2TkPfbJyHvtk5D32ych77ZOmepBdpUCyXa8XJyHvtk5D32ych77ZOQ99sn" +
            "Ie+2TkPfbJyHvtk5D32ydM9SC7SoFku14uTkPfbJyHvtk5D32ych77ZOQ99snIe+2TkPfbJyHvtk6Z6kF2lQLJdrxcnIe+2TkPfbJyHvtk5D" +
            "32ych77ZOQ99snIe+2TkPfbHAAD+/7ge///6En//4mz//xNnwiv6T1tzCacWszjZczjZczjZczjZczjZczjZczjZarjMOBNgXllgWKBOQC8s" +
            "uwFO0CAH5lgWaBAEBlgWaBAEBlgWaBAEBlgWaBAEBlgWaBAEBlgWaBAEBlgWaBAEBlgWaBAAAA==",
    ).map { kotlin.io.encoding.Base64.decode(it) }
    val runs = "[[3,2,4,6],[4,5,9,9]]"
    val levels = "[[3,3,${tiles.take(3).sumOf { it.size }}],[4,1,${tiles.last().size}]]"
    return VerifiedRangeFixture("POL", "20261231", tiles, runs, levels)
}

class OfflineStaticCountryTest {
    private val fixture = verifiedOfflineRangeFixture()
    private val tiles get() = fixture.tiles
    private val runs get() = fixture.runs
    private val levels get() = fixture.levels
    private val head get() = fixture.head
    private fun offset(index: Int): Long = head.size.toLong() + tiles.take(index).sumOf { it.size }

    @Test
    fun fixturesAreDistinctCompleteLossyWebpTiles() {
        assertEquals(4, tiles.map(::contentSha256Hex).distinct().size)
        for (tile in tiles) {
            assertEquals(512 to 512, tileDimensions(tile))
            assertNull(tileDimensions(tile.copyOf(tile.size - 1)))
        }
    }

    @Test
    fun exactTileBoundariesWithTargetedResume() = runTest {
        val asked = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            assertNull(request.headers[HttpHeaders.Authorization]); assertNull(request.headers[HttpHeaders.Cookie])
            assertNull(request.headers["Referer"])
            assertEquals(fixture.base + "/POL.pack", request.url.toString())
            val range = assertNotNull(request.headers[HttpHeaders.Range]); asked += range
            respond(fixture.slice(range), HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, fixture.contentRange(range)))
        })
        val reader = KtorOfflinePackReader(client, fixture.catalogue)
        assertIs<TileFetchResult.Ok>(reader.read("POL", 0, head.size))
        val decoded = assertNotNull(OfflinePackHead.decode(head))
        assertEquals(listOf(0..0, 2..3), decoded.batches(listOf(0, 2, 3), tiles[2].size + tiles[3].size))
        val result = assertIs<TileFetchResult.Ok>(reader.read("POL", offset(2), tiles[2].size))
        assertContentEquals(fixture.tiles[2], result.bytes)
        assertEquals(listOf("bytes=0-${head.size-1}", "bytes=${offset(2)}-${offset(3)-1}"), asked)
        assertIs<TileFetchResult.Denied>(reader.read("POL", head.size + 1L, tiles[0].size))
        assertEquals(2, asked.size)
    }

    @Test
    fun oldClientResumesItsImmutableUrlWhileNewClientUsesNewEdition() = runTest {
        val next = VerifiedRangeFixture("POL","20270101",fixture.tiles,runs,levels)
        val asked = mutableListOf<String>()
        val client = HttpClient(MockEngine { request ->
            val url = request.url.toString(); asked += url
            val f = if (url.startsWith(next.base)) next else fixture
            val range = assertNotNull(request.headers[HttpHeaders.Range])
            respond(f.slice(range), HttpStatusCode.PartialContent, headersOf(HttpHeaders.ContentRange, f.contentRange(range)))
        })
        val oldReader = KtorOfflinePackReader(client, fixture.catalogue)
        val newReader = KtorOfflinePackReader(client, next.catalogue)
        assertIs<TileFetchResult.Ok>(oldReader.read("POL",0,head.size))
        assertIs<TileFetchResult.Ok>(newReader.read("POL",0,next.head.size))
        assertContentEquals(fixture.tiles.last(), assertIs<TileFetchResult.Ok>(oldReader.read("POL",offset(3),tiles[3].size)).bytes)
        assertEquals(listOf(fixture.base+"/POL.pack",next.base+"/POL.pack",fixture.base+"/POL.pack"),asked)
        assertTrue(fixture.catalogue.edition != next.catalogue.edition)
    }

    @Test
    fun headerCacheIsBoundedAndDefensive() = runTest {
        val other=VerifiedRangeFixture("CHE",fixture.edition,fixture.tiles,runs,levels)
        val catalogue=assertNotNull(OfflineCountryCatalogue.decode(fixture.index(other)))
        val asked=mutableListOf<String>()
        val client=HttpClient(MockEngine { request ->
            val f=if(request.url.toString().endsWith("CHE.pack")) other else fixture
            asked+=f.key
            val range=assertNotNull(request.headers[HttpHeaders.Range])
            respond(f.slice(range),HttpStatusCode.PartialContent,headersOf(HttpHeaders.ContentRange,f.contentRange(range)))
        })
        val reader=KtorOfflinePackReader(client,catalogue)
        assertIs<TileFetchResult.Ok>(reader.read("POL",0,head.size)).bytes[0]=0
        assertContentEquals(head,assertIs<TileFetchResult.Ok>(reader.read("POL",0,head.size)).bytes)
        assertIs<TileFetchResult.Ok>(reader.read("CHE",0,other.head.size))
        assertIs<TileFetchResult.Ok>(reader.read("POL",0,head.size))
        assertEquals(listOf("POL","CHE","POL"),asked)
    }

    @Test
    fun denialWrongRangeWholeBodyAndCorruptionAreTerminal() = runTest {
        for (status in listOf(HttpStatusCode.Unauthorized,HttpStatusCode.Forbidden,HttpStatusCode.TooManyRequests,HttpStatusCode.Found,HttpStatusCode.OK,HttpStatusCode.PartialContent)) {
            var requests=0
            val client=HttpClient(MockEngine {
                requests++
                respond("",status,headersOf(HttpHeaders.Location,"https://other.example/private"))
            }) { followRedirects=false; expectSuccess=false }
            val reader=KtorOfflinePackReader(client,fixture.catalogue)
            repeat(3) { assertIs<TileFetchResult.Denied>(reader.read("POL",0,head.size)) }
            assertEquals(1,requests)
        }
        var requests=0
        val client=HttpClient(MockEngine { request ->
            requests++
            val range=assertNotNull(request.headers[HttpHeaders.Range])
            val body=fixture.slice(range).also { if(requests==2) it[32]=(it[32].toInt() xor 1).toByte() }
            respond(body,HttpStatusCode.PartialContent,headersOf(HttpHeaders.ContentRange,fixture.contentRange(range)))
        })
        val reader=KtorOfflinePackReader(client,fixture.catalogue)
        assertIs<TileFetchResult.Ok>(reader.read("POL",0,head.size))
        repeat(2) { assertIs<TileFetchResult.Denied>(reader.read("POL",head.size.toLong(),tiles[0].size)) }
        assertEquals(2,requests)
        assertNull(OfflineCountryCatalogue.decode(fixture.index().replace("storage.googleapis.com","other.example")))
        assertNull(OfflineCountryCatalogue.decode(fixture.index().replace("maps-example/countries","other-bucket/countries")))
    }
}
