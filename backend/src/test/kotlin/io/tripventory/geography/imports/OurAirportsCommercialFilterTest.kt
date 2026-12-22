package io.tripventory.geography.imports

import io.tripventory.geography.application.AirportPassengerCatalog
import io.tripventory.geography.application.PassengerMetric
import io.tripventory.imports.domain.Rfc4180Parser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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
    fun keepsReviewedClosedSourceRecordsEvenWithoutCurrentIataOrIcao() {
        val csv = listOf(
            header,
            "1,IL-0021,closed,Eilat Airport,29.56,34.96,no,",
            "2,KH-0003,closed,Siem Reap International Airport,13.41,103.81,no,",
            "3,VC-0001,closed,E T Joshua Airport,13.14,-61.21,no,",
            "4,MS-0001,closed,W H Bramble Airport,16.76,-62.16,no,",
            "5,PH-0283,closed,Iloilo/Mandurriao Airport,10.71,122.55,no,",
            "6,CN-0164,closed,Qingdao Liuting International Airport,36.27,120.37,no,",
            "7,ZA-0327,closed,Durban International Airport,-29.97,30.95,no,",
            "8,RPVI,large_airport,Iloilo International Airport,10.83,122.49,yes,ILO",
            "9,ZZ-0001,closed,Unrelated closed airport,1.0,1.0,no,"
        ).joinToString("\n")
        assertEquals(
            listOf("IL-0021", "KH-0003", "VC-0001", "MS-0001", "PH-0283", "CN-0164", "ZA-0327", "RPVI"),
            idents(OurAirportsCommercialFilter.commercialAirportsCsv(csv))
        )
    }

    @Test
    fun admitsUnscheduledSmallAirportsWithVerifiedCommercialEnplanements() {
        val csv = listOf(
            header,
            "1,\"KFMN\",\"small_airport\",\"Four Corners Regional\",36.7,-108.6,\"no\",\"FMN\"",
            "2,\"KXYZ\",\"small_airport\",\"Unverified small\",1.0,1.0,\"no\",\"XYZ\"",
            "3,\"KABC\",\"small_airport\",\"Incorrect IATA holder\",1.0,1.0,\"no\",\"DNL\""
        ).joinToString("\n")
        assertEquals(listOf("KFMN"), idents(OurAirportsCommercialFilter.commercialAirportsCsv(csv)))
    }

    @Test
    fun usesThePinnedSqvPhysicalIdentRatherThanTheFaaLocid() {
        assertTrue(OurAirportsCommercialFilter.hasVerifiedCommercialTraffic("small_airport", "SQV", "KW28", true))
        assertFalse(OurAirportsCommercialFilter.hasVerifiedCommercialTraffic("small_airport", "SQV", "W28", true))
    }

    @Test
    fun admitsEveryVerifiedEnplanementAirportInTheReviewedCatalogue() {
        val codes = AirportPassengerCatalog.parse(
            requireNotNull(javaClass.classLoader.getResourceAsStream("catalogue/airport-passengers.tsv"))
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
        ).filter { it.metric == PassengerMetric.ENPLANEMENTS }
        assertTrue(codes.isNotEmpty())
        val csv = (listOf(header) + codes.mapIndexed { index, figure ->
            "${index + 1},\"${requireNotNull(figure.faaSourceIdent)}\",\"small_airport\",\"Synthetic ${figure.iataCode}\",1.0,1.0,\"no\",\"${figure.iataCode}\""
        }).joinToString("\n")
        assertEquals(codes.map { it.faaSourceIdent }, idents(OurAirportsCommercialFilter.commercialAirportsCsv(csv)))
    }

    @Test
    fun verifiedTrafficNeverAdmitsClosedAirportsOrCodesSharedWithAnotherAirport() {
        val csv = listOf(
            header,
            "1,\"KFMN\",\"closed\",\"Four Corners former\",36.7,-108.6,\"no\",\"FMN\"",
            "2,\"KFMX\",\"small_airport\",\"Shared code small\",1.0,1.0,\"no\",\"FMN\"",
            "3,\"KFMY\",\"medium_airport\",\"Shared code medium\",2.0,2.0,\"no\",\"FMN\"",
            "4,\"EGLL\",\"large_airport\",\"Heathrow\",51.4,-0.45,\"yes\",\"LHR\""
        ).joinToString("\n")
        assertEquals(listOf("KFMY", "EGLL"), idents(OurAirportsCommercialFilter.commercialAirportsCsv(csv)))
    }

    @Test
    fun unscheduledSmallAirportsWithoutVerifiedTrafficStayOutOfTheImport() {
        val csv = listOf(
            header,
            "1,\"KXYZ\",\"small_airport\",\"Unverified small\",1.0,1.0,\"no\",\"XYZ\"",
            "2,\"EGLL\",\"large_airport\",\"Heathrow\",51.4,-0.45,\"yes\",\"LHR\""
        ).joinToString("\n")
        assertEquals(listOf("EGLL"), idents(OurAirportsCommercialFilter.commercialAirportsCsv(csv)))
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
