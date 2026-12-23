package io.tripventory.compose

import io.tripventory.shared.api.AirportFactDto
import io.tripventory.shared.api.AirportKnowledgeDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AirportKnowledgeTest {
    private val en = UiStrings(UiLanguages.fromTag("en"))

    @Test
    fun `synthetic fixture with one supported fact per group renders all six groups in order`() {
        val dto = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto("WATER_REFILL", "YES", listOf("https://example.test/water"), "2026-12-20", stale = false),
                AirportFactDto("SIGNATURE_AMENITY", "changi.jewel", listOf("https://example.test/jewel"), "2026-11-15", stale = false, localizedText = "Jewel Changi Rain Vortex"),
                AirportFactDto("CITY_RAIL_MIN", "28", listOf("https://example.test/rail"), "2026-10-01", stale = false),
                AirportFactDto("AIRSIDE_LOUNGES", "3", listOf("https://example.test/lounges"), "2026-09-10", stale = false),
                AirportFactDto("OPEN_24H", "NO", listOf("https://example.test/hours"), "2026-08-05", stale = false),
                AirportFactDto("MIN_CONNECTION_MIN", "45", listOf("https://example.test/mct"), "2026-07-01", stale = false),
            )
        )

        val groups = buildAirportKnowledgeGroups(dto, en)
        assertEquals(
            listOf(
                AirportKnowledgeGroupKey.TRANSIT,
                AirportKnowledgeGroupKey.REST,
                AirportKnowledgeGroupKey.LOUNGES,
                AirportKnowledgeGroupKey.GETTING_THERE,
                AirportKnowledgeGroupKey.HIGHLIGHTS,
                AirportKnowledgeGroupKey.PRACTICAL,
            ),
            groups.map { it.group },
        )
        assertEquals("45 min", groups[0].facts.single().valueText)
        assertEquals("No", groups[1].facts.single().valueText)
        assertEquals("3 lounges", groups[2].facts.single().valueText)
        assertEquals("28 min", groups[3].facts.single().valueText)
        assertEquals("Jewel Changi Rain Vortex", groups[4].facts.single().valueText)
        assertTrue(groups[4].facts.single().isMultiline)
        assertEquals("Yes", groups[5].facts.single().valueText)
    }

    @Test
    fun `unresolved localized keys never leak to visitors`() {
        val dto = AirportKnowledgeDto(listOf(
            AirportFactDto("ARCHITECTURE", "airport.architecture", listOf("https://example.test"), "2026-12-20", false),
            AirportFactDto("SIGNATURE_AMENITY", "changi.jewel", listOf("https://example.test"), "2026-12-20", false, "changi.jewel"),
        ))
        assertTrue(buildAirportKnowledgeGroups(dto, en).isEmpty())
    }

    @Test
    fun `knowledge does not follow a reused IATA code to a different physical airport`() {
        fun airport(id: String, lifecycle: String) = io.tripventory.shared.api.AirportDirectoryItemDto(
            geoEntityId = id, iataCode = "SIN", name = "Fixture", lifecycleStatus = lifecycle,
        )
        val current = airport("current", "ACTIVE")
        val historic = airport("historic", "CLOSED")
        assertEquals("SIN", airportKnowledgeIata(current, current))
        assertEquals(null, airportKnowledgeIata(historic, current))
        assertEquals(null, airportKnowledgeIata(historic, historic))
        assertEquals(null, airportKnowledgeIata(airport("other", "ACTIVE"), current))
    }

    @Test
    fun `real Changi seed shows only published groups with no empty headings`() {
        val changi = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto(
                    code = "PAY_PER_USE_LOUNGE",
                    value = "YES",
                    sourceUrls = listOf("https://www.changiairport.com/en/at-changi/facilities-and-services-directory/shower-and-spa-services.html"),
                    verifiedOn = "2026-12-20",
                    stale = false,
                ),
                AirportFactDto(
                    code = "CITY_RAIL_LINK",
                    value = "YES",
                    sourceUrls = listOf("https://www.changiairport.com/en/at-changi/transport-and-directions/leaving-the-airport.html"),
                    verifiedOn = "2026-12-20",
                    stale = false,
                ),
            )
        )

        val groups = buildAirportKnowledgeGroups(changi, en)
        assertEquals(listOf(AirportKnowledgeGroupKey.LOUNGES, AirportKnowledgeGroupKey.GETTING_THERE), groups.map { it.group })
        assertEquals("Pay-per-use lounge", groups[0].facts.single().label)
        assertEquals("Yes", groups[0].facts.single().valueText)
        assertEquals("Checked December 2026", groups[0].checkedLabel)
        assertEquals("Rail link to city centre", groups[1].facts.single().label)
        assertEquals("Yes", groups[1].facts.single().valueText)
        assertEquals("Checked December 2026", groups[1].checkedLabel)
    }

    @Test
    fun `empty payload null DTO and all-stale facts hide slot 5`() {
        assertTrue(buildAirportKnowledgeGroups(null, en).isEmpty())
        assertTrue(buildAirportKnowledgeGroups(AirportKnowledgeDto(emptyList()), en).isEmpty())
        val onlyStaleOrNull = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto("FREE_WIFI", null, listOf("https://example.test/wifi"), "2024-01-01", stale = true),
                AirportFactDto("OPEN_24H", "YES", listOf("https://example.test/24h"), "2024-01-01", stale = true),
                AirportFactDto("AIRSIDE_SHOWERS", null, listOf("https://example.test/showers"), "2026-12-20", stale = false),
            )
        )
        assertTrue(buildAirportKnowledgeGroups(onlyStaleOrNull, en).isEmpty())
    }

    @Test
    fun `stale or null facts are omitted while genuine numeric zero is shown with unit`() {
        val dto = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto("AIRSIDE_LOUNGES", "0", listOf("https://example.test/lounges"), "2026-12-10", stale = false),
                AirportFactDto("PAY_PER_USE_LOUNGE", null, listOf("https://example.test/ppu"), "2024-01-01", stale = true),
                AirportFactDto("CITY_RAIL_LINK", "YES", listOf("https://example.test/rail"), "2024-01-01", stale = true),
            )
        )

        val groups = buildAirportKnowledgeGroups(dto, en)
        assertEquals(listOf(AirportKnowledgeGroupKey.LOUNGES), groups.map { it.group })
        val fact = groups.single().facts.single()
        assertEquals("AIRSIDE_LOUNGES", fact.code)
        assertEquals("0 lounges", fact.valueText)
    }

    @Test
    fun `all seven locales provide non-empty airport knowledge headings labels and metadata`() {
        assertEquals(7, UiLanguages.supported.size)
        val keys = listOf(
            "airport.knowledge.group.transit",
            "airport.knowledge.group.rest",
            "airport.knowledge.group.lounges",
            "airport.knowledge.group.getting_there",
            "airport.knowledge.group.highlights",
            "airport.knowledge.group.practical",
            "airport.knowledge.fact.airside_transfer",
            "airport.knowledge.fact.transit_visa_required",
            "airport.knowledge.fact.min_connection_min",
            "airport.knowledge.fact.airside_sleep_area",
            "airport.knowledge.fact.airside_transit_hotel",
            "airport.knowledge.fact.airside_showers",
            "airport.knowledge.fact.open_24h",
            "airport.knowledge.fact.airside_lounges",
            "airport.knowledge.fact.pay_per_use_lounge",
            "airport.knowledge.fact.city_rail_link",
            "airport.knowledge.fact.city_rail_min",
            "airport.knowledge.fact.observation_deck",
            "airport.knowledge.fact.architecture",
            "airport.knowledge.fact.signature_amenity",
            "airport.knowledge.fact.free_wifi",
            "airport.knowledge.fact.water_refill",
            "airport.knowledge.unit.minutes",
            "airport.knowledge.unit.lounges_one",
            "airport.knowledge.unit.lounges_few",
            "airport.knowledge.unit.lounges_many",
            "airport.knowledge.checked",
            "airport.knowledge.sources",
        )
        val placeholderRegex = Regex("\\{\\d+}")
        val enTranslations = UiStrings(UiLanguages.fromTag("en")).ownTranslations()
        for (locale in UiLanguages.supported) {
            val translations = UiStrings(locale).ownTranslations()
            for (key in keys) {
                val value = translations[key]
                assertTrue(!value.isNullOrBlank(), "Missing $key in ${locale.code}")
                val expectedPlaceholders = placeholderRegex.findAll(enTranslations.getValue(key)).map { it.value }.toSet()
                val actualPlaceholders = placeholderRegex.findAll(value).map { it.value }.toSet()
                assertEquals(expectedPlaceholders, actualPlaceholders, "Placeholder mismatch for $key in ${locale.code}")
            }
        }
    }

    @Test
    fun `lounge counts use singular and plural forms across locales`() {
        fun format(lang: String, count: Int): String =
            buildAirportKnowledgeGroups(
                AirportKnowledgeDto(listOf(AirportFactDto("AIRSIDE_LOUNGES", count.toString(), listOf("https://example.test/l"), "2026-12-01", false))),
                UiStrings(UiLanguages.fromTag(lang)),
            ).single().facts.single().valueText

        assertEquals("1 lounge", format("en", 1))
        assertEquals("0 lounges", format("en", 0))
        assertEquals("1 Lounge", format("de", 1))
        assertEquals("2 Lounges", format("de", 2))
        assertEquals("1 sala", format("es", 1))
        assertEquals("1 salon", format("fr", 1))
        assertEquals("1 sala", format("pt", 1))
        assertEquals("1 lounge", format("it", 1))
        assertEquals("1 salonik", format("pl", 1))
        assertEquals("2 saloniki", format("pl", 2))
        assertEquals("5 saloników", format("pl", 5))
        assertEquals("12 saloników", format("pl", 12))
    }

    @Test
    fun `oldest fresh verified date wins while stale dates and unsafe URLs are excluded`() {
        val dto = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto("AIRSIDE_LOUNGES", "2", listOf("https://www.example.test/lounges", "javascript:alert(1)", "http://example.test/insecure"), "2026-10-15", stale = false),
                AirportFactDto("PAY_PER_USE_LOUNGE", "YES", listOf("https://www.example.test/lounges", "https://www.example.test/ppu"), "2026-06-05", stale = false),
                AirportFactDto("OPEN_24H", "YES", listOf("https://stale.example.test/24h"), "2024-01-01", stale = true),
            )
        )
        val group = buildAirportKnowledgeGroups(dto, en).single()
        assertEquals("Checked June 2026", group.checkedLabel)
        assertEquals(
            listOf("https://www.example.test/lounges", "https://www.example.test/ppu"),
            group.sourceUrls,
        )
        val labels = airportKnowledgeSourceLabels(group.sourceUrls).map { it.second }
        assertEquals(2, labels.distinct().size)
        assertTrue(labels.all { it.startsWith("example.test · ") })
    }

    @Test
    fun `invalid dates, negative numbers, unknown codes, and duplicate codes are handled safely`() {
        val dto = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto("AIRSIDE_LOUNGES", "-1", listOf("https://example.test/a"), "2026-12-01", false),
                AirportFactDto("CITY_RAIL_MIN", "abc", listOf("https://example.test/b"), "2026-12-01", false),
                AirportFactDto("UNKNOWN_CODE", "YES", listOf("https://example.test/c"), "2026-12-01", false),
                AirportFactDto("FREE_WIFI", "MAYBE", listOf("https://example.test/d"), "2026-12-01", false),
                AirportFactDto("WATER_REFILL", "YES", listOf("https://example.test/first"), "2026-02-31", false),
                AirportFactDto("WATER_REFILL", "NO", listOf("https://example.test/second"), "2026-12-20abc", false),
            )
        )
        val group = buildAirportKnowledgeGroups(dto, en).single()
        assertEquals(AirportKnowledgeGroupKey.PRACTICAL, group.group)
        assertEquals("Yes", group.facts.single().valueText)
        assertEquals(AirportKnowledgePolarity.YES, group.facts.single().polarity)
        assertEquals(null, group.checkedLabel)
        assertEquals(listOf("https://example.test/first"), group.sourceUrls)
    }

    @Test
    fun `transit visa required YES uses warning polarity instead of positive success`() {
        val dto = AirportKnowledgeDto(
            facts = listOf(
                AirportFactDto("TRANSIT_VISA_REQUIRED", "YES", listOf("https://example.test/visa"), "2026-12-20", stale = false),
            )
        )
        val fact = buildAirportKnowledgeGroups(dto, en).single().facts.single()
        assertEquals(AirportKnowledgePolarity.WARNING, fact.polarity)
        assertEquals("Yes", fact.valueText)
    }

    @Test
    fun `unvisited airport with only knowledge facts does not open empty right column on desktop`() {
        val hasClock = false
        val hasWeather = false
        val hasKnowledge = true
        assertEquals(false, airportPassportUsesTwoColumns(widthDp = 1280f, fontScale = 1f, hasCompanionCards = hasClock || hasWeather || (false && hasKnowledge)))
        assertEquals(true, airportPassportUsesTwoColumns(widthDp = 1280f, fontScale = 1f, hasCompanionCards = hasClock || hasWeather || (true && hasKnowledge)))
    }
}
