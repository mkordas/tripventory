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
    val key: String, val edition: String, val tiles: List<ByteArray>, runs: String, levels: String,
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

class OfflineStaticCountryTest {
    /** The start of a 512 px lossy WebP. */
    private fun webp(marker: Byte) = ByteArray(33).also {
        "RIFF".encodeToByteArray().copyInto(it)
        it[4] = 25
        "WEBPVP8 ".encodeToByteArray().copyInto(it, 8)
        byteArrayOf(0x9d.toByte(), 0x01, 0x2a, 0, 2, 0, 2).copyInto(it, 23)
        it[32] = marker
    }
    private val fixture = VerifiedRangeFixture("POL","20261231", listOf(webp(1),webp(2),webp(3),webp(4)),
        "[[3,2,4,6],[4,5,9,9]]","[[3,3,99],[4,1,33]]")
    private val head get() = fixture.head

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
        assertEquals(listOf(0..0, 2..3), decoded.batches(listOf(0, 2, 3), 100))
        val result = assertIs<TileFetchResult.Ok>(reader.read("POL", head.size + 66L, 33))
        assertContentEquals(fixture.tiles[2], result.bytes)
        assertEquals(listOf("bytes=0-${head.size-1}", "bytes=${head.size+66}-${head.size+98}"), asked)
        assertIs<TileFetchResult.Denied>(reader.read("POL", head.size + 1L, 33))
        assertEquals(2, asked.size)
    }

    @Test
    fun oldClientResumesItsImmutableUrlWhileNewClientUsesNewEdition() = runTest {
        val next = VerifiedRangeFixture("POL","20270101",fixture.tiles,"[[3,2,4,6],[4,5,9,9]]","[[3,3,99],[4,1,33]]")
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
        assertContentEquals(fixture.tiles.last(), assertIs<TileFetchResult.Ok>(oldReader.read("POL",head.size+99L,33)).bytes)
        assertEquals(listOf(fixture.base+"/POL.pack",next.base+"/POL.pack",fixture.base+"/POL.pack"),asked)
        assertTrue(fixture.catalogue.edition != next.catalogue.edition)
    }

    @Test
    fun headerCacheIsBoundedAndDefensive() = runTest {
        val other=VerifiedRangeFixture("CHE",fixture.edition,fixture.tiles,"[[3,2,4,6],[4,5,9,9]]","[[3,3,99],[4,1,33]]")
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
            val body=fixture.slice(range).also { if(requests==2) it[32]=0 }
            respond(body,HttpStatusCode.PartialContent,headersOf(HttpHeaders.ContentRange,fixture.contentRange(range)))
        })
        val reader=KtorOfflinePackReader(client,fixture.catalogue)
        assertIs<TileFetchResult.Ok>(reader.read("POL",0,head.size))
        repeat(2) { assertIs<TileFetchResult.Denied>(reader.read("POL",head.size.toLong(),33)) }
        assertEquals(2,requests)
        assertNull(OfflineCountryCatalogue.decode(fixture.index().replace("storage.googleapis.com","other.example")))
        assertNull(OfflineCountryCatalogue.decode(fixture.index().replace("maps-example/countries","other-bucket/countries")))
    }
}
