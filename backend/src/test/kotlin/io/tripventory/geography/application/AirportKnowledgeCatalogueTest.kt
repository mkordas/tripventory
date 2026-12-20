package io.tripventory.geography.application

import io.tripventory.shared.api.AirportFactDto
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirportKnowledgeCatalogueTest {
    private val header = AirportKnowledgeCatalogue.HEADER
    private val activeIata = setOf("SIN", "CDG")

    private fun parse(
        text: String,
        shard: String = "anchors",
        active: Set<String> = activeIata,
        keys: Set<String> = setOf("changi.jewel"),
    ) = AirportKnowledgeCatalogue.parse(
        shards = listOf(AirportKnowledgeShard(shard, text)),
        isActiveIata = { it in active },
        hasLocalizedKey = { _, key -> key in keys },
    )

    private fun row(vararg columns: String) = columns.joinToString("\t")

    @Test
    fun `the shipped anchors shard parses with its verified Changi rows`() {
        val text = checkNotNull(javaClass.classLoader.getResourceAsStream("catalogue/airport-knowledge/anchors.tsv")) {
            "missing anchors.tsv"
        }.use { String(it.readBytes(), Charsets.UTF_8) }
        val catalogue = parse(text, shard = "anchors", active = setOf("SIN"))
        assertEquals(
            setOf(AirportFactCode.PAY_PER_USE_LOUNGE, AirportFactCode.CITY_RAIL_LINK),
            catalogue.factsOf("SIN").map { it.code }.toSet(),
        )
    }

    private fun classpath(path: String): String? =
        javaClass.classLoader.getResourceAsStream(path)?.use { String(it.readBytes(), Charsets.UTF_8) }

    @Test
    fun `the shipped catalogue loads from the classpath with the verified Changi rows`() {
        val catalogue = AirportKnowledgeCatalogue.loadShipped(::classpath, isActiveIata = { it == "SIN" })
        assertEquals(2, catalogue.factsOf("SIN").size)
    }

    @Test
    fun `a missing locale file fails the shipped load as a server fault`() {
        val read: (String) -> String? = { path ->
            if (path.endsWith("top-051-100/fr.properties")) null else classpath(path)
        }
        assertFailsWith<AirportKnowledgeContentException> { AirportKnowledgeCatalogue.loadShipped(read, { true }) }
    }

    @Test
    fun `a locale parity mismatch fails the shipped load as a server fault`() {
        val read: (String) -> String? = { path ->
            if (path.endsWith("anchors/de.properties")) "# only a key in de\nchangi.jewel=x\n" else classpath(path)
        }
        assertFailsWith<AirportKnowledgeContentException> { AirportKnowledgeCatalogue.loadShipped(read, { true }) }
    }

    @Test
    fun `a broken shipped row fails the shipped load as a server fault`() {
        val read: (String) -> String? = { path ->
            if (path.endsWith("catalogue/airport-knowledge/anchors.tsv")) {
                "$header\n" + row("SIN", "OPEN_24H", "MAYBE", "https://a.example", "2026-06-01") + "\n"
            } else classpath(path)
        }
        assertFailsWith<AirportKnowledgeContentException> { AirportKnowledgeCatalogue.loadShipped(read, { true }) }
    }

    @Test
    fun `parses a header only shard as an empty store`() {
        val catalogue = parse("$header\n")
        assertTrue(catalogue.factsOf("SIN").isEmpty())
    }

    @Test
    fun `a missing row is unknown and listed as no fact`() {
        val catalogue = parse("$header\n" + row("SIN", "OPEN_24H", "YES", "https://www.changiairport.com", "2026-06-01") + "\n")
        assertEquals(listOf(AirportFactCode.OPEN_24H), catalogue.factsOf("SIN").map { it.code })
        assertTrue(catalogue.factsOf("CDG").isEmpty())
    }

    @Test
    fun `parses YES NO, integer and localized key values`() {
        val text = "$header\n" +
            row("SIN", "AIRSIDE_LOUNGES", "7", "https://www.changiairport.com", "2026-06-01") + "\n" +
            row("SIN", "SIGNATURE_AMENITY", "changi.jewel", "https://www.changiairport.com", "2026-06-01") + "\n" +
            row("SIN", "CITY_RAIL_MIN", "30", "https://www.mrt.example", "2026-06-01") + "\n" +
            row("SIN", "MIN_CONNECTION_MIN", "60", "https://www.caa.example", "2026-06-01") + "\n"
        val facts = parse(text).factsOf("SIN")
        assertEquals(
            setOf(AirportFactCode.MIN_CONNECTION_MIN, AirportFactCode.AIRSIDE_LOUNGES, AirportFactCode.CITY_RAIL_MIN, AirportFactCode.SIGNATURE_AMENITY),
            facts.map { it.code }.toSet(),
        )
        assertEquals("7", facts.single { it.code == AirportFactCode.AIRSIDE_LOUNGES }.value)
        assertEquals("changi.jewel", facts.single { it.code == AirportFactCode.SIGNATURE_AMENITY }.value)
    }

    @Test
    fun `shards are read in file-name order and a duplicate across shards fails`() {
        val first = AirportKnowledgeShard("top-001-050", "$header\n" + row("SIN", "OPEN_24H", "YES", "https://a.example", "2026-06-01") + "\n")
        val second = AirportKnowledgeShard("anchors", "$header\n" + row("SIN", "OPEN_24H", "NO", "https://b.example", "2026-06-01") + "\n")
        val error = assertFailsWith<IllegalArgumentException> {
            AirportKnowledgeCatalogue.parse(listOf(first, second), { true }, { _, _ -> true })
        }
        // Shards are read in file-name order, so "anchors" is first and the repeat is reported in top-001-050.
        assertTrue(error.message!!.contains("top-001-050.tsv"), error.message)
        assertTrue(error.message!!.contains("duplicate SIN OPEN_24H"))
    }

    @Test
    fun `rejects a bad header`() {
        assertFailsWith<IllegalArgumentException> { parse("iata\tfact\n") }
    }

    @Test
    fun `rejects a row without five columns`() {
        assertFailsWith<IllegalArgumentException> {
            parse("$header\n" + row("SIN", "OPEN_24H", "YES", "https://www.changiairport.com") + "\n")
        }
    }

    @Test
    fun `rejects a malformed IATA code`() {
        assertFailsWith<IllegalArgumentException> {
            parse("$header\n" + row("si", "OPEN_24H", "YES", "https://a.example", "2026-06-01") + "\n")
        }
    }

    @Test
    fun `rejects an IATA code that is not an ACTIVE airport`() {
        assertFailsWith<IllegalArgumentException> {
            parse("$header\n" + row("ZZZ", "OPEN_24H", "YES", "https://a.example", "2026-06-01") + "\n")
        }
    }

    @Test
    fun `rejects an unknown fact code`() {
        assertFailsWith<IllegalArgumentException> {
            parse("$header\n" + row("SIN", "UNKNOWN", "YES", "https://a.example", "2026-06-01") + "\n")
        }
    }

    @Test
    fun `rejects UNKNOWN written as a value`() {
        assertFailsWith<IllegalArgumentException> {
            parse("$header\n" + row("SIN", "OPEN_24H", "UNKNOWN", "https://a.example", "2026-06-01") + "\n")
        }
    }

    @Test
    fun `rejects values outside their type range`() {
        listOf(
            "MIN_CONNECTION_MIN" to "9",
            "MIN_CONNECTION_MIN" to "361",
            "AIRSIDE_LOUNGES" to "201",
            "AIRSIDE_LOUNGES" to "-1",
            "CITY_RAIL_MIN" to "0",
            "CITY_RAIL_MIN" to "241",
            "OPEN_24H" to "MAYBE",
        ).forEach { (fact, value) ->
            assertFailsWith<IllegalArgumentException>("$fact=$value") {
                parse("$header\n" + row("SIN", fact, value, "https://a.example", "2026-06-01") + "\n")
            }
        }
    }

    @Test
    fun `rejects a localized key missing from the locale files`() {
        assertFailsWith<IllegalArgumentException> {
            parse("$header\n" + row("SIN", "SIGNATURE_AMENITY", "no.such.key", "https://a.example", "2026-06-01") + "\n")
        }
    }

    @Test
    fun `rejects a source that is not a URL`() {
        assertFailsWith<IllegalArgumentException> {
            parse("$header\n" + row("SIN", "OPEN_24H", "YES", "Changi website", "2026-06-01") + "\n")
        }
    }

    @Test
    fun `rejects a verified date that is not ISO`() {
        assertFailsWith<IllegalArgumentException> {
            parse("$header\n" + row("SIN", "OPEN_24H", "YES", "https://a.example", "01/06/2026") + "\n")
        }
    }

    @Test
    fun `rejects a shard over 512 KB`() {
        val oversized = "$header\n" + "#".repeat(AirportKnowledgeCatalogue.MAX_SHARD_BYTES)
        assertFailsWith<IllegalArgumentException> { parse(oversized) }
    }

    @Test
    fun `rejects a duplicate row within one shard`() {
        val text = "$header\n" +
            row("SIN", "OPEN_24H", "YES", "https://a.example", "2026-06-01") + "\n" +
            row("SIN", "OPEN_24H", "NO", "https://a.example", "2026-06-01") + "\n"
        val error = assertFailsWith<IllegalArgumentException> { parse(text) }
        assertTrue(error.message!!.contains("line 3"), error.message)
    }

    @Test
    fun `rejects an impossible calendar date`() {
        assertFailsWith<IllegalArgumentException> {
            parse("$header\n" + row("SIN", "OPEN_24H", "YES", "https://a.example", "2026-02-30") + "\n")
        }
    }

    @Test
    fun `rejects a plain http source and a signed or zero-padded integer`() {
        assertFailsWith<IllegalArgumentException> {
            parse("$header\n" + row("SIN", "OPEN_24H", "YES", "http://a.example", "2026-06-01") + "\n")
        }
        listOf("+30", "007").forEach { value ->
            assertFailsWith<IllegalArgumentException>(value) {
                parse("$header\n" + row("SIN", "MIN_CONNECTION_MIN", value, "https://a.example", "2026-06-01") + "\n")
            }
        }
    }

    @Test
    fun `accepts a BOM and CRLF line endings`() {
        val text = "\uFEFF$header\r\n" + row("SIN", "OPEN_24H", "YES", "https://a.example", "2026-06-01") + "\r\n"
        assertEquals(listOf(AirportFactCode.OPEN_24H), parse(text).factsOf("SIN").map { it.code })
    }

    @Test
    fun `locale parity requires every locale file to carry the same keys`() {
        val same = setOf("changi.jewel")
        assertEquals(same, AirportKnowledgeCatalogue.requireLocaleParity("anchors", mapOf("en" to same, "de" to same)))
        assertFailsWith<IllegalArgumentException> {
            AirportKnowledgeCatalogue.requireLocaleParity("anchors", mapOf("en" to same, "de" to emptySet()))
        }
        assertFailsWith<IllegalArgumentException> {
            AirportKnowledgeCatalogue.requireLocaleParity("anchors", mapOf("de" to same))
        }
    }

    @Test
    fun `stale threshold is 24 months, so 24 months and 1 day before is stale`() {
        val today = LocalDate.of(2026, 12, 20)
        assertTrue(isStaleFact(LocalDate.of(2024, 12, 19), today))
        assertFalse(isStaleFact(LocalDate.of(2024, 12, 20), today))
        assertFalse(isStaleFact(today, today))
    }

    @Test
    fun `a stale fact keeps its source and date but has no value`() {
        val fact = AirportFactRecord("SIN", AirportFactCode.OPEN_24H, "YES", "https://a.example", LocalDate.of(2024, 12, 19))
        val dto: AirportFactDto = fact.toDto(LocalDate.of(2026, 12, 20))
        assertTrue(dto.stale)
        assertNull(dto.value)
        assertEquals("2024-12-19", dto.verifiedOn)
        assertEquals(listOf("https://a.example"), dto.sourceUrls)
    }

    @Test
    fun `a fresh fact returns its value`() {
        val fact = AirportFactRecord("SIN", AirportFactCode.OPEN_24H, "YES", "https://a.example", LocalDate.of(2024, 12, 20))
        val dto = fact.toDto(LocalDate.of(2026, 12, 20))
        assertFalse(dto.stale)
        assertEquals("YES", dto.value)
        assertEquals("OPEN_24H", dto.code)
    }

    @Test
    fun `a missing TSV shard fails the shipped load as a content failure`() {
        val read: (String) -> String? = { path -> if (path.endsWith("top-101-200.tsv")) null else classpath(path) }
        assertFailsWith<AirportKnowledgeContentException> { AirportKnowledgeCatalogue.loadShipped(read, { true }) }
    }

    @Test
    fun `a missing en properties file fails the parity check as a content failure`() {
        val read: (String) -> String? = { path -> if (path.endsWith("anchors/en.properties")) null else classpath(path) }
        assertFailsWith<AirportKnowledgeContentException> { AirportKnowledgeCatalogue.loadShipped(read, { true }) }
    }

    @Test
    fun `a malformed locale entry fails strict properties parsing as a content failure`() {
        val read: (String) -> String? = { path ->
            if (path.endsWith("anchors/pl.properties")) "# ok\nthis line has no separator\n" else classpath(path)
        }
        assertFailsWith<AirportKnowledgeContentException> { AirportKnowledgeCatalogue.loadShipped(read, { true }) }
    }

    @Test
    fun `an airport that is not ACTIVE fails the shipped load as a content failure`() {
        val read: (String) -> String? = { path ->
            if (path.endsWith("catalogue/airport-knowledge/anchors.tsv")) {
                "$header\n" + row("SIN", "OPEN_24H", "YES", "https://a.example", "2026-06-01") + "\n"
            } else classpath(path)
        }
        assertFailsWith<AirportKnowledgeContentException> { AirportKnowledgeCatalogue.loadShipped(read, { false }) }
    }

    @Test
    fun `a runtime failure from the ACTIVE check is not a content failure, so it is not cached`() {
        val failure = assertFailsWith<RuntimeException> {
            AirportKnowledgeCatalogue.loadShipped(::classpath, { throw RuntimeException("database unavailable") })
        }
        assertFalse(failure is AirportKnowledgeContentException)
    }

    @Test
    fun `a successful load is cached and not re-read`() {
        var loads = 0
        val cache = ShippedCatalogueCache {
            loads++
            AirportKnowledgeCatalogue.loadShipped(::classpath, { it == "SIN" })
        }
        val first = cache.get()
        assertTrue(first === cache.get())
        assertEquals(1, loads)
    }

    @Test
    fun `a content failure is cached and not re-read`() {
        var loads = 0
        val cache = ShippedCatalogueCache {
            loads++
            throw AirportKnowledgeContentException("broken packaged shard")
        }
        assertFailsWith<AirportKnowledgeContentException> { cache.get() }
        assertFailsWith<AirportKnowledgeContentException> { cache.get() }
        assertEquals(1, loads)
    }

    @Test
    fun `a transient failure is not cached, so a later request recovers`() {
        var loads = 0
        val cache = ShippedCatalogueCache {
            loads++
            if (loads == 1) throw RuntimeException("database unavailable")
            AirportKnowledgeCatalogue.loadShipped(::classpath, { it == "SIN" })
        }
        assertFailsWith<RuntimeException> { cache.get() }
        assertEquals(2, cache.get().factsOf("SIN").size)
        assertEquals(2, loads)
    }

    @Test
    fun `an IllegalArgumentException from the ACTIVE check is a runtime failure, not packaged content, and is not cached`() {
        var loads = 0
        val cache = ShippedCatalogueCache {
            loads++
            AirportKnowledgeCatalogue.loadShipped(::classpath, { if (loads == 1) throw IllegalArgumentException("db driver") else it == "SIN" })
        }
        val first = assertFailsWith<IllegalArgumentException> { cache.get() }
        assertEquals(IllegalArgumentException::class.java, first.javaClass)
        assertEquals(2, cache.get().factsOf("SIN").size)
        assertEquals(2, loads)
    }
}
