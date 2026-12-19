package io.tripventory.shared.offline.airports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AirportSearchIndexTest {
    private val index = AirportSearchIndex(
        listOf(
            airport("KRK", "John Paul II International Airport", "Kraków", "Poland", icao = "EPKK"),
            airport("WAW", "Warsaw Chopin Airport", "Warsaw", "Poland", icao = "EPWA"),
            airport("LCJ", "Łódź Władysław Reymont Airport", "Łódź", "Poland", icao = "EPLL"),
            airport("ZRH", "Zürich Airport", "Zürich", "Switzerland", icao = "LSZH"),
            airport("FRA", "Frankfurt Airport", "Frankfurt am Main", "Germany", icao = "EDDF"),
            airport("CDG", "Charles de Gaulle Airport", "Paris", "France", icao = "LFPG"),
            airport("ORY", "Paris Orly Airport", "Paris", "France", icao = "LFPO"),
            airport("XYZ", "Closed Field", "Kraków", "Poland", status = "CLOSED")
        )
    )

    private fun codes(query: String, limit: Int = 8) = index.search(query, limit).map { it.iataCode }

    @Test
    fun `exact IATA beats everything and is case insensitive`() {
        assertEquals("KRK", codes("krk").first())
        assertEquals("KRK", codes(" KRK ").first())
    }

    @Test
    fun `ICAO code is found`() {
        assertEquals(listOf("FRA"), codes("EDDF"))
    }

    @Test
    fun `diacritics are ignored in the query and in the data`() {
        assertEquals("KRK", codes("krakow").first())
        assertEquals("KRK", codes("Kraków").first())
        assertEquals(listOf("LCJ"), codes("lodz"))
        assertEquals("ZRH", codes("zurich").first())
        assertEquals("ZRH", codes("Zürich").first())
    }

    @Test
    fun `a city starting with the query ranks above a name containing it`() {
        val result = codes("paris")
        assertEquals(setOf("CDG", "ORY"), result.toSet())
        assertEquals(listOf("CDG", "ORY"), result, "equal scores are ordered by IATA code")
    }

    @Test
    fun `a word that starts inside a multi word city matches`() {
        assertEquals(listOf("FRA"), codes("main"))
    }

    @Test
    fun `active airports come before closed ones with the same score`() {
        val result = codes("krak")
        assertEquals(listOf("KRK", "XYZ"), result)
    }

    @Test
    fun `country search works but ranks last`() {
        val result = codes("poland")
        assertTrue("KRK" in result && "WAW" in result && "LCJ" in result)
    }

    @Test
    fun `limit blank query and no match are handled`() {
        assertEquals(2, codes("poland", limit = 2).size)
        assertTrue(codes("   ").isEmpty())
        assertTrue(codes("zzzzqq").isEmpty())
        assertTrue(codes("krk", limit = 0).isEmpty())
    }

    @Test
    fun `partial IATA and ICAO codes match`() {
        assertEquals("KRK", codes("rk").first())
        assertEquals(listOf("FRA"), codes("ddf"))
    }

    @Test
    fun `Turkish dotted I, Vietnamese letters and decomposed accents are folded`() {
        val i = AirportSearchIndex(
            listOf(
                airport("IST", "İstanbul Airport", "İstanbul", "Türkiye"),
                airport("SGN", "Tân Sơn Nhất", "Hồ Chí Minh", "Việt Nam"),
                airport("PRG", "Václav Havel", "Prague", "Czechia")
            )
        )
        assertEquals("IST", i.search("istanbul").first().iataCode)
        assertEquals("SGN", i.search("ho chi minh").first().iataCode)
        assertEquals("SGN", i.search("son nhat").first().iataCode)
        assertEquals("PRG", i.search("Va\u0301clav").first().iataCode)
    }

    @Test
    fun `concurrent Basel aliases find one verified physical airport offline`() {
        val basel = airport("BSL", icao = "LFSB")
        val unrelated = airport("KRK", icao = "EPKK")
        val index = AirportSearchIndex(listOf(basel, unrelated))
        for (code in listOf("BSL", "MLH", " eap ")) {
            assertEquals(listOf(basel), index.search(code))
        }
        assertEquals(2, index.size)
        assertTrue(AirportSearchIndex(listOf(basel.copy(icaoCode = "LSZH"))).search("MLH").isEmpty())
        assertTrue(AirportSearchIndex(listOf(basel, airport("MLH", icao = "TEST"))).search("MLH").isEmpty())
        assertEquals(setOf(basel.geoEntityId, unrelated.geoEntityId),
            VisitedAirports.ids(listOf(basel, unrelated), listOf(FlightEndpoints("COMPLETED", "MLH", "KRK"),
                FlightEndpoints("COMPLETED", "EAP", "BSL")), emptyList()))
        assertTrue(VisitedAirports.ids(listOf(basel, airport("MLH", icao = "TEST")),
            listOf(FlightEndpoints("COMPLETED", "MLH", "ZZZ")), emptyList()).isEmpty())
    }

    @Test
    fun `bounded ranking preserves full-sort prefixes for broad queries and ties`() {
        val crowded = bigSnapshot("search-ranking-fixture", 540).airports.reversed()
        val twin = airport("ZZZ", name = "Airport twin", country = "Country 0")
        val ranked = AirportSearchIndex(crowded + listOf(twin, twin.copy(name = "Airport twin two")))
        for (query in listOf("airport", "city 1", "country 0", "zzz", "airport twin")) {
            val full = ranked.search(query, limit = 1000)
            for (limit in listOf(1, 6, 8, 32, 33)) {
                assertEquals(full.take(limit), ranked.search(query, limit), "$query limit=$limit")
            }
        }
        assertEquals(listOf("Airport twin", "Airport twin two"), ranked.search("airport twin", 2).map { it.name })
    }

    @Test
    fun `an empty index finds nothing`() {
        assertTrue(AirportSearchIndex(emptyList()).search("krk").isEmpty())
    }
}
