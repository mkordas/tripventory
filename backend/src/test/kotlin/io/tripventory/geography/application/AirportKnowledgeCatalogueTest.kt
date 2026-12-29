package io.tripventory.geography.application

import io.tripventory.shared.api.AirportFactDto
import java.time.LocalDate
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirportKnowledgeCatalogueTest {
    private val header = AirportKnowledgeCatalogue.HEADER
    private val activeIata = setOf("SIN", "CDG")
    private val AS_OF: LocalDate = LocalDate.of(2026, 12, 29)
    private val changiCodes = setOf(
        AirportFactCode.PAY_PER_USE_LOUNGE, AirportFactCode.CITY_RAIL_LINK,
        AirportFactCode.AIRSIDE_SLEEP_AREA, AirportFactCode.AIRSIDE_TRANSIT_HOTEL,
        AirportFactCode.AIRSIDE_SHOWERS, AirportFactCode.FREE_WIFI, AirportFactCode.WATER_REFILL,
    )


    private fun shipped(read: (String) -> String?, isActiveIata: (String) -> Boolean) =
        AirportKnowledgeCatalogue.loadShipped(read, isActiveIata, AS_OF)

    private fun parse(
        text: String,
        shard: String = "anchors",
        active: Set<String> = activeIata,
        keys: Set<String> = setOf("changi.jewel"),
        today: LocalDate = AS_OF,
    ) = AirportKnowledgeCatalogue.parse(
        shards = listOf(AirportKnowledgeShard(shard, text)),
        isActiveIata = { it in active },
        hasLocalizedKey = { _, key -> key in keys },
        today = today,
    )

    private fun row(vararg columns: String) = columns.joinToString("\t")

    @Test
    fun `physical bindings reject ambiguous airport assignments`() {
        val changi = UUID.nameUUIDFromBytes("OURAIRPORTS:WSSS".toByteArray(Charsets.UTF_8))
        val header = "iata\tgeo_entity_id\n"
        assertEquals(mapOf("SIN" to changi), parseAirportKnowledgeBindings(header + "SIN\t$changi\n"))
        assertFailsWith<IllegalArgumentException> {
            parseAirportKnowledgeBindings(header + "SIN\t$changi\nSIN\t${UUID.randomUUID()}\n")
        }
        assertFailsWith<IllegalArgumentException> {
            parseAirportKnowledgeBindings(header + "SIN\t$changi\nCDG\t$changi\n")
        }
    }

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

    private val shippedBindings: Map<String, UUID> by lazy {
        parseAirportKnowledgeBindings(checkNotNull(classpath("catalogue/airport-knowledge-identities.tsv")))
    }

    @Test
    fun `the shipped catalogue loads from the classpath with the verified Changi rows`() {
        val catalogue = shipped(::classpath, isActiveIata = { it in shippedBindings })
        assertEquals(changiCodes, catalogue.factsOf("SIN").map { it.code }.toSet())
        assertEquals(shippedBindings.keys, catalogue.recordedIataCodes)
        // Boryspil passenger flights are suspended; historical infrastructure is not a current passenger amenity.
        assertFalse("KBP" in shippedBindings)
        assertTrue(catalogue.factsOf("KBP").isEmpty())
    }

    @Test
    fun `top fifty facts cover the reviewed passenger ranking snapshot without extra airports`() {
        // Freeze the research shard membership rather than silently reranking the historical shard
        // whenever independently maintained annual passenger figures change.
        val expected = setOf(
            "ATL", "DXB", "HND", "DFW", "PVG", "ORD", "LHR", "IST", "CAN", "DEN",
            "DEL", "ICN", "LAX", "CDG", "PEK", "SIN", "AMS", "MAD", "SZX", "KUL",
            "FRA", "BKK", "JFK", "HKG", "MCO", "BCN", "TFU", "BOM", "MIA", "LAS",
            "CGK", "SFO", "DOH", "PKX", "CLT", "JED", "SEA", "MNL", "PHX", "FCO",
            "HGH", "SHA", "CKG", "KMG", "XIY", "SAW", "IAH", "TPE", "GRU", "EWR",
        )
        val anchor = AirportKnowledgeShard("anchors", checkNotNull(classpath("catalogue/airport-knowledge/anchors.tsv")))
        val top = AirportKnowledgeShard("top-001-050", checkNotNull(classpath("catalogue/airport-knowledge/top-001-050.tsv")))
        val catalogue = AirportKnowledgeCatalogue.parse(
            listOf(anchor, top), { it in shippedBindings }, { _, _ -> true }, today = AS_OF,
        )
        assertEquals(50, expected.size)
        assertEquals(expected, catalogue.recordedIataCodes)
    }

    @Test
    fun `a missing locale file fails the shipped load as a server fault`() {
        val read: (String) -> String? = { path ->
            if (path.endsWith("top-051-100/fr.properties")) null else classpath(path)
        }
        assertFailsWith<AirportKnowledgeContentException> { shipped(read, { true }) }
    }

    @Test
    fun `a locale parity mismatch fails the shipped load as a server fault`() {
        val read: (String) -> String? = { path ->
            if (path.endsWith("anchors/de.properties")) "# only a key in de\nchangi.jewel=x\n" else classpath(path)
        }
        assertFailsWith<AirportKnowledgeContentException> { shipped(read, { true }) }
    }

    @Test
    fun `a broken shipped row fails the shipped load as a server fault`() {
        val read: (String) -> String? = { path ->
            if (path.endsWith("catalogue/airport-knowledge/anchors.tsv")) {
                "$header\n" + row("SIN", "OPEN_24H", "MAYBE", "https://a.example", "2026-06-01") + "\n"
            } else classpath(path)
        }
        assertFailsWith<AirportKnowledgeContentException> { shipped(read, { true }) }
    }

    @Test
    fun `parses a header only shard as an empty store`() {
        val catalogue = parse("$header\n")
        assertTrue(catalogue.factsOf("SIN").isEmpty())
    }

    @Test
    fun `localized text is retained by its own shard and selected by requested language`() {
        val read: (String) -> String? = { path ->
            when {
                path.endsWith("airport-knowledge/anchors.tsv") ->
                    "$header\n" + row("SIN", "SIGNATURE_AMENITY", "changi.jewel", "https://example.test", "2026-06-01") + "\n"
                path.contains("airport-knowledge-i18n/anchors/") ->
                    "changi.jewel=" + if (path.endsWith("pl.properties")) "Wodospad w terminalu" else "Terminal waterfall"
                else -> classpath(path)
            }
        }
        val record = shipped(read, { true }).factsOf("SIN").single { it.code == AirportFactCode.SIGNATURE_AMENITY }
        assertEquals("changi.jewel", record.toDto(AS_OF, "pl-PL").value)
        assertEquals("Wodospad w terminalu", record.toDto(AS_OF, "pl-PL").localizedText)
        assertEquals("Terminal waterfall", record.toDto(AS_OF, "ja").localizedText)
        val stale = record.toDto(AS_OF.plusYears(3), "pl")
        assertNull(stale.value)
        assertNull(stale.localizedText)
        assertTrue(stale.stale)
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
            AirportKnowledgeCatalogue.parse(listOf(first, second), { true }, { _, _ -> true }, today = AS_OF)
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
        listOf("Changi website", "https://?q=1", "https://user@a.example", "https://a.example:bad").forEach { source ->
            assertFailsWith<IllegalArgumentException> {
                parse("$header\n" + row("SIN", "OPEN_24H", "YES", source, "2026-06-01") + "\n")
            }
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
        assertFailsWith<AirportKnowledgeContentException> { shipped(read, { true }) }
    }

    @Test
    fun `a missing en properties file fails the parity check as a content failure`() {
        val read: (String) -> String? = { path -> if (path.endsWith("anchors/en.properties")) null else classpath(path) }
        assertFailsWith<AirportKnowledgeContentException> { shipped(read, { true }) }
    }

    @Test
    fun `a malformed locale entry fails strict properties parsing as a content failure`() {
        val read: (String) -> String? = { path ->
            if (path.endsWith("anchors/pl.properties")) "# ok\nthis line has no separator\n" else classpath(path)
        }
        assertFailsWith<AirportKnowledgeContentException> { shipped(read, { true }) }
    }

    @Test
    fun `an airport that is not ACTIVE fails the shipped load as a content failure`() {
        val read: (String) -> String? = { path ->
            if (path.endsWith("catalogue/airport-knowledge/anchors.tsv")) {
                "$header\n" + row("SIN", "OPEN_24H", "YES", "https://a.example", "2026-06-01") + "\n"
            } else classpath(path)
        }
        assertFailsWith<AirportKnowledgeContentException> { shipped(read, { false }) }
    }

    @Test
    fun `a runtime failure from the ACTIVE check is not a content failure, so it is not cached`() {
        val failure = assertFailsWith<RuntimeException> {
            shipped(::classpath, { throw RuntimeException("database unavailable") })
        }
        assertFalse(failure is AirportKnowledgeContentException)
    }

    @Test
    fun `a successful load is cached and not re-read`() {
        var loads = 0
        val cache = ShippedCatalogueCache {
            loads++
            shipped(::classpath, { it in shippedBindings })
        }
        val first = cache.get(AS_OF)
        assertTrue(first === cache.get(AS_OF))
        assertEquals(1, loads)
    }

    @Test
    fun `a content failure is cached and not re-read`() {
        var loads = 0
        val cache = ShippedCatalogueCache {
            loads++
            throw AirportKnowledgeContentException("broken packaged shard")
        }
        assertFailsWith<AirportKnowledgeContentException> { cache.get(AS_OF) }
        assertFailsWith<AirportKnowledgeContentException> { cache.get(AS_OF) }
        assertEquals(1, loads)
    }

    @Test
    fun `a transient failure is not cached, so a later request recovers`() {
        var loads = 0
        val cache = ShippedCatalogueCache {
            loads++
            if (loads == 1) throw RuntimeException("database unavailable")
            shipped(::classpath, { it in shippedBindings })
        }
        assertFailsWith<RuntimeException> { cache.get(AS_OF) }
        assertEquals(changiCodes, cache.get(AS_OF).factsOf("SIN").map { it.code }.toSet())
        assertEquals(2, loads)
    }

    @Test
    fun `an IllegalArgumentException from the ACTIVE check is a runtime failure, not packaged content, and is not cached`() {
        var loads = 0
        val cache = ShippedCatalogueCache {
            loads++
            shipped(::classpath, { if (loads == 1) throw IllegalArgumentException("db driver") else it in shippedBindings })
        }
        val first = assertFailsWith<IllegalArgumentException> { cache.get(AS_OF) }
        assertEquals(IllegalArgumentException::class.java, first.javaClass)
        assertEquals(changiCodes, cache.get(AS_OF).factsOf("SIN").map { it.code }.toSet())
        assertEquals(2, loads)
    }

    @Test
    fun `verified_on yesterday and today are accepted, and tomorrow is rejected`() {
        fun verifiedOn(date: String) = parse(
            header + "\n" + row("SIN", "CITY_RAIL_LINK", "YES", "https://www.changiairport.com/a", date) + "\n",
            today = AS_OF,
        ).factsOf("SIN").single().verifiedOn

        assertEquals(AS_OF.minusDays(1), verifiedOn(AS_OF.minusDays(1).toString()))
        assertEquals(AS_OF, verifiedOn(AS_OF.toString()))
        val error = assertFailsWith<IllegalArgumentException> { verifiedOn(AS_OF.plusDays(1).toString()) }
        assertTrue(error.message!!.contains("is after $AS_OF"), error.message)
    }

    @Test
    fun `a shipped row verified after the request day is a content failure, retried on the day it becomes valid`() {
        var loads = 0
        val cache = ShippedCatalogueCache { today ->
            loads++
            AirportKnowledgeCatalogue.loadShipped(::classpath, { it in shippedBindings }, today)
        }
        val dayBefore = AS_OF.minusDays(1)
        assertFailsWith<AirportKnowledgeContentException> { cache.get(dayBefore) }
        assertFailsWith<AirportKnowledgeContentException> { cache.get(dayBefore) }
        assertEquals(1, loads)

        assertEquals(changiCodes, cache.get(AS_OF).factsOf("SIN").map { it.code }.toSet())
        assertEquals(2, loads)
    }
}
