package io.tripventory.shared.flight

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConnectionAnalyzerTest {
    private val places = mapOf(
        "WAW" to ConnectionPlace("WAW", "Warsaw", "PL"), "KRK" to ConnectionPlace("KRK", "Krakow", "PL"), "GDN" to ConnectionPlace("GDN", "Gdansk", "PL"),
        "FRA" to ConnectionPlace("FRA", "Frankfurt", "DE"), "LHR" to ConnectionPlace("LHR", "London", "GB"), "LGW" to ConnectionPlace("LGW", "London", "GB"),
        "JFK" to ConnectionPlace("JFK", "New York", "US")
    )
    private val min = 60_000L
    private fun leg(id: String, from: String, to: String, dep: Long?, arr: Long?) = ConnectionLeg(id, from, to, dep?.times(min), arr?.times(min))

    @Test
    fun tightDomesticUnderSixtyMinutes() {
        val risks = ConnectionAnalyzer.analyze(listOf(leg("a", "KRK", "WAW", 0, 60), leg("b", "WAW", "GDN", 100, 160)), places)
        assertEquals(listOf(ConnectionRisk("a", "b", ConnectionRiskKind.TIGHT_DOMESTIC, 40)), risks)
    }

    @Test
    fun exactlySixtyMinutesDomesticIsFine() {
        assertTrue(ConnectionAnalyzer.analyze(listOf(leg("a", "KRK", "WAW", 0, 60), leg("b", "WAW", "GDN", 120, 180)), places).isEmpty())
    }

    @Test
    fun internationalNeedsNinety() {
        val legs = listOf(leg("a", "WAW", "FRA", 0, 90), leg("b", "FRA", "JFK", 170, 600))
        assertEquals(ConnectionRiskKind.TIGHT_INTERNATIONAL, ConnectionAnalyzer.analyze(legs, places).single().kind)
        assertTrue(ConnectionAnalyzer.analyze(listOf(leg("a", "WAW", "FRA", 0, 90), leg("b", "FRA", "JFK", 180, 600)), places).isEmpty())
    }

    @Test
    fun differentAirportsOfOneCityAreACoTerminalTransfer() {
        val risks = ConnectionAnalyzer.analyze(listOf(leg("a", "WAW", "LHR", 0, 150), leg("b", "LGW", "JFK", 600, 1000)), places)
        assertEquals(ConnectionRiskKind.CO_TERMINAL_TRANSFER, risks.single().kind)
    }

    @Test
    fun differentCitiesAndLongGapsAreNotConnections() {
        assertTrue(ConnectionAnalyzer.analyze(listOf(leg("a", "WAW", "KRK", 0, 60), leg("b", "GDN", "WAW", 100, 160)), places).isEmpty())
        assertTrue(ConnectionAnalyzer.analyze(listOf(leg("a", "KRK", "WAW", 0, 60), leg("b", "WAW", "GDN", 60 + 25 * 60, 60 + 26 * 60)), places).isEmpty())
    }

    @Test
    fun legsWithoutKnownTimesAreSkippedNeverGuessed() {
        assertTrue(ConnectionAnalyzer.analyze(listOf(leg("a", "KRK", "WAW", 0, null), leg("b", "WAW", "GDN", 10, 70)), places).isEmpty())
    }

    @Test
    fun unknownCountryOnOnwardLegIsTreatedAsInternational() {
        val legs = listOf(leg("a", "KRK", "WAW", 0, 60), leg("b", "WAW", "XXX", 100, 200))
        assertEquals(ConnectionRiskKind.TIGHT_INTERNATIONAL, ConnectionAnalyzer.analyze(legs, places).single().kind)
    }
}
