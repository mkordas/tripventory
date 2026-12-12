package io.tripventory.geography.imports

import io.tripventory.imports.domain.Rfc4180Parser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class OurAirportsCommercialFilterTest {
    private val header = "\"id\",\"ident\",\"type\",\"name\",\"latitude_deg\",\"longitude_deg\",\"scheduled_service\",\"iata_code\""

    private fun idents(csv: String): List<String> =
        Rfc4180Parser.parse(csv).drop(1).map { it.values[1] }

    @Test
    fun keepsLargeAndMediumAirportsWhetherOrNotTheyAreScheduled() {
        val csv = listOf(
            header,
            "1,\"EGLL\",\"large_airport\",\"Heathrow, \"\"LHR\"\"\",51.4,-0.45,\"yes\",\"LHR\"",
            "2,\"EPKK\",\"medium_airport\",\"Krakow\",50.07,19.78,\"yes\",\"KRK\"",
            "3,\"XXM1\",\"medium_airport\",\"Unscheduled medium\",10.0,10.0,\"no\",\"\""
        ).joinToString("\n")
        assertEquals(listOf("EGLL", "EPKK", "XXM1"), idents(OurAirportsCommercialFilter.commercialAirportsCsv(csv)))
    }

    @Test
    fun keepsSmallAirportsOnlyWhenTheyHaveScheduledService() {
        val csv = listOf(
            header,
            "4,\"SMALL1\",\"small_airport\",\"Scheduled small\",1.0,1.0,\"yes\",\"\"",
            "5,\"SMALL2\",\"small_airport\",\"Private small\",2.0,2.0,\"no\",\"\""
        ).joinToString("\n")
        assertEquals(listOf("SMALL1"), idents(OurAirportsCommercialFilter.commercialAirportsCsv(csv)))
    }

    @Test
    fun dropsHeliportsSeaplaneBasesBalloonportsAndClosedAirportsEvenWhenScheduled() {
        val csv = listOf(
            header,
            "6,\"HELI\",\"heliport\",\"Heli\",1.0,1.0,\"yes\",\"\"",
            "7,\"SEA\",\"seaplane_base\",\"Sea\",1.0,1.0,\"yes\",\"\"",
            "8,\"BALL\",\"balloonport\",\"Balloon\",1.0,1.0,\"yes\",\"\"",
            "9,\"OLD\",\"closed\",\"Old\",1.0,1.0,\"yes\",\"\"",
            "10,\"BIG\",\"large_airport\",\"Big\",1.0,1.0,\"no\",\"\""
        ).joinToString("\n")
        assertEquals(listOf("BIG"), idents(OurAirportsCommercialFilter.commercialAirportsCsv(csv)))
    }

    @Test
    fun keepsOnlyCuratedClosedAirportsForHistoricalFlights() {
        val csv = listOf(
            header,
            "1,VHHX,closed,Kai Tak Airport,22.3,114.2,no,HKG",
            "2,VHHH,large_airport,Hong Kong International Airport,22.3,113.9,yes,HKG",
            "3,OLD,closed,Unknown airfield,1.0,1.0,no,"
        ).joinToString("\n")
        assertEquals(listOf("VHHX", "VHHH"), idents(OurAirportsCommercialFilter.commercialAirportsCsv(csv)))
    }

    @Test
    fun failsClearlyWhenNothingCommercialIsLeft() {
        val csv = listOf(header, "6,\"HELI\",\"heliport\",\"Heli\",1.0,1.0,\"yes\",\"\"").joinToString("\n")
        assertFailsWith<IllegalArgumentException> { OurAirportsCommercialFilter.commercialAirportsCsv(csv) }
    }

    @Test
    fun keepsTheHeaderRowSoTheImporterStillFindsEveryColumn() {
        val filtered = OurAirportsCommercialFilter.commercialAirportsCsv(listOf(header, "1,\"EPKK\",\"medium_airport\",\"K\",1.0,1.0,\"no\",\"\"").joinToString("\n"))
        val headers = Rfc4180Parser.parse(filtered).first().values
        assertTrue(headers.containsAll(listOf("ident", "type", "scheduled_service", "iata_code")))
    }
}
