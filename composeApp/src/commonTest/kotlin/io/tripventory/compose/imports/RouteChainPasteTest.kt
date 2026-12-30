package io.tripventory.compose.imports

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class RouteChainPasteTest {

    private fun legsOf(text: String): List<RouteLeg> {
        val parsed = parseRouteChain(text)
        assertIs<RouteChainParse.Legs>(parsed, "expected legs for '$text'")
        return parsed.legs
    }

    @Test
    fun `editing a built route immediately invalidates the previously valid review payload`() {
        val old = listOf(RouteLegDraft("KRK", "WAW", "2026-07-10"))
        assertEquals("Date,From,To,Flight_Number\n2026-07-10,KRK,WAW,\n", routeDraftReviewCsv("KRK-WAW", "KRK-WAW", old))
        assertNull(routeDraftReviewCsv("KRK-FRA", "KRK-WAW", old))
        assertNull(routeDraftReviewCsv("KRK-WAW", null, old), "Returning to old text still requires rebuilding")
        val edited = listOf(RouteLegDraft("KRK", "FRA"))
        assertNull(routeDraftReviewCsv("KRK-FRA", "KRK-FRA", edited))
    }

    @Test
    fun `chain with unicode arrows yields one row per leg`() {
        assertEquals(
            listOf(RouteLeg("KRK", "WAW"), RouteLeg("WAW", "TPE")),
            legsOf("KRK→WAW→TPE")
        )
    }

    @Test
    fun `mixed separators whitespace and lowercase codes are accepted and uppercased`() {
        assertEquals(
            listOf(RouteLeg("KRK", "WAW"), RouteLeg("WAW", "TPE"), RouteLeg("TPE", "HND")),
            legsOf("  krk - WAW –\tTPE > hnd  ")
        )
    }

    @Test
    fun `invalid tokens are rejected rather than guessed`() {
        listOf(
            "",
            "   ",
            "KRK",                // a single code is not a route
            "KRK WAW",            // no separator
            "KRK-",               // trailing separator
            "-KRK-WAW",           // leading separator
            "KRK--WAW",           // doubled separator
            "KRK-WA",             // short code
            "KRK-WAWW",           // long code
            "KRK-W1W",            // digit inside a code
            "KRK-WAW\nWAW-TPE",   // newline is not part of the grammar
            "Warsaw-Tokyo",       // country or city names are not codes
            "KRK,WAW",            // comma is not a separator
        ).forEach { text ->
            assertIs<RouteChainParse.Invalid>(parseRouteChain(text), "expected invalid for '$text'")
        }
    }

    @Test
    fun `leg count cap is exact at 5000 and one more is refused`() {
        val atCap = (0..ROUTE_PASTE_MAX_LEGS).joinToString("-") { "AAA" }
        assertEquals(ROUTE_PASTE_MAX_LEGS, legsOf(atCap).size)
        val overCap = (0..ROUTE_PASTE_MAX_LEGS + 1).joinToString("-") { "AAA" }
        assertIs<RouteChainParse.TooManyLegs>(parseRouteChain(overCap))
    }

    @Test
    fun `character cap is exact at 5 MB and one more is refused before tokenising`() {
        val atCap = "KRK-WAW" + " ".repeat(ROUTE_PASTE_MAX_CHARS - "KRK-WAW".length)
        assertEquals(listOf(RouteLeg("KRK", "WAW")), legsOf(atCap))
        val overCap = "KRK-WAW" + " ".repeat(ROUTE_PASTE_MAX_CHARS - "KRK-WAW".length + 1)
        assertIs<RouteChainParse.TooLong>(parseRouteChain(overCap))
    }

    @Test
    fun `csv has one dated date-only row per leg with an empty flight number`() {
        val legs = listOf(
            RouteLegDraft("KRK", "WAW", "2027-03-14"),
            RouteLegDraft("WAW", "TPE", "2027-03-15"),
        )
        assertEquals(
            "Date,From,To,Flight_Number\n2027-03-14,KRK,WAW,\n2027-03-15,WAW,TPE,\n",
            routeLegsToCsv(legs)
        )
    }

    @Test
    fun `csv is withheld until every leg has its own day`() {
        assertNull(routeLegsToCsv(listOf(RouteLegDraft("KRK", "WAW", "2027-03-14"), RouteLegDraft("WAW", "TPE"))))
        assertNull(routeLegsToCsv(listOf(RouteLegDraft("KRK", "WAW", "14.03.2027"))))
        assertNull(routeLegsToCsv(emptyList()))
    }
}
