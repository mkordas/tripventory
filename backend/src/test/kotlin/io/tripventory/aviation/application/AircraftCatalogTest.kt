package io.tripventory.aviation.application

import io.tripventory.shared.domain.AircraftRarity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AircraftCatalogTest {
    private val typeHeader = "icao\tmanufacturer\tfamily\tmodel\tpropulsion\tproduced\tproduction_status\tclassic\tsource\n"
    private val airlineHeader = "icao\tiata\tname\tcountry\tactive_from\tactive_to\tsource\n"
    private fun resource(name: String) = javaClass.getResourceAsStream("/catalogue/$name")!!.readBytes().toString(Charsets.UTF_8)

    @Test
    fun parsesAValidAircraftRow() {
        val rows = AircraftCatalog.parse(typeHeader + "b738\tBoeing\t737\t737-800\tJET\t5000\tOUT_OF_PRODUCTION\tfalse\tsynthetic\n")
        assertEquals(AircraftTypeEntry("B738", "Boeing", "737", "737-800", "JET", 5000, "OUT_OF_PRODUCTION", false, "synthetic"), rows.single())
    }

    @Test
    fun rejectsBadAircraftRows() {
        listOf(
            "B738\tBoeing\t737\tm\tROCKET\t1\tOUT_OF_PRODUCTION\tfalse\ts",
            "B738\tBoeing\t737\tm\tJET\t0\tOUT_OF_PRODUCTION\tfalse\ts",
            "B738\tBoeing\t737\tm\tJET\tx\tOUT_OF_PRODUCTION\tfalse\ts",
            "B738\tBoeing\t737\tm\tJET\t1\tMAYBE\tfalse\ts",
            "B738\tBoeing\t737\tm\tJET\t1\tOUT_OF_PRODUCTION\tyes\ts",
            "B738\tBoeing\t737\tm\tJET\t1\tIN_PRODUCTION\ttrue\ts",
            "B738\t\t737\tm\tJET\t1\tOUT_OF_PRODUCTION\tfalse\ts",
            "B738\tBoeing\t737\tm\tJET\t1\tOUT_OF_PRODUCTION\tfalse\t",
            "B\tBoeing\t737\tm\tJET\t1\tOUT_OF_PRODUCTION\tfalse\ts",
            "B738\tBoeing\t737\tm\tJET\t1\tOUT_OF_PRODUCTION\tfalse"
        ).forEach { row -> assertThrows<IllegalArgumentException>(row) { AircraftCatalog.parse(typeHeader + row + "\n") } }
        val dup = "B738\tBoeing\t737\tm\tJET\t1\tOUT_OF_PRODUCTION\tfalse\ts\n"
        assertThrows<IllegalArgumentException> { AircraftCatalog.parse(typeHeader + dup + dup) }
        assertThrows<IllegalArgumentException> { AircraftCatalog.parse("icao\tx\n") }
    }

    @Test
    fun errorsReportTheRealFileLine() {
        val text = "# note\n\n" + typeHeader + "B738\tBoeing\t737\tm\tJET\t1\tOUT_OF_PRODUCTION\tfalse\ts\nBAD\tBoeing\t737\tm\tJET\tx\tOUT_OF_PRODUCTION\tfalse\ts\n"
        val error = assertThrows<IllegalArgumentException> { AircraftCatalog.parse(text) }
        assertTrue(error.message!!.contains("row 5"), error.message)
    }

    @Test
    fun parsesAirlinesIncludingHistoricAndReusedDesignators() {
        val rows = AirlineCatalog.parse(
            airlineHeader + "SWR\tLX\tSwiss\tCH\t2002\t\ts\nSWR\tSR\tSwissair\tCH\t1931\t2002\ts\nPAA\t\tPan Am\tUS\t1927\t1991\ts\n"
        )
        assertEquals(3, rows.size)
        assertNull(rows[0].activeTo)
        assertEquals(2002, rows[1].activeTo)
        assertNull(rows[2].iata)
    }

    @Test
    fun rejectsBadAirlineRows() {
        listOf(
            "SW\tLX\tn\tCH\t2002\t\ts", "SWR\tLXX\tn\tCH\t2002\t\ts", "SWR\tLX\t\tCH\t2002\t\ts", "SWR\tLX\tn\tCHE\t2002\t\ts",
            "SWR\tLX\tn\tCH\t1800\t\ts", "SWR\tLX\tn\tCH\t2002\t1990\ts", "SWR\tLX\tn\tCH\t2002\t\t"
        ).forEach { row -> assertThrows<IllegalArgumentException>(row) { AirlineCatalog.parse(airlineHeader + row + "\n") } }
        val dup = "SWR\tLX\tn\tCH\t2002\t\ts\n"
        assertThrows<IllegalArgumentException> { AirlineCatalog.parse(airlineHeader + dup + dup) }
    }

    @Test
    fun shippedAircraftCatalogueIsLargeEnoughAndSpansEveryRarityTier() {
        val types = AircraftCatalog.parse(resource("aircraft-types.tsv"))
        assertTrue(types.size in 140..200, "expected ~150 types, got ${types.size}")
        val tiers = types.mapNotNull { AircraftRarity.of(it.produced, it.classic && it.productionStatus == "OUT_OF_PRODUCTION") }.toSet()
        assertEquals(AircraftRarity.entries.toSet(), tiers)
        val byIcao = types.associateBy { it.icao }
        assertEquals(AircraftRarity.MYTHIC, AircraftRarity.of(byIcao.getValue("CONC").produced, byIcao.getValue("CONC").classic))
        assertEquals(AircraftRarity.COMMON, AircraftRarity.of(byIcao.getValue("B738").produced))
        assertEquals(AircraftRarity.MYTHIC, AircraftRarity.of(byIcao.getValue("A225").produced))
    }

    @Test
    fun original737VariantsHaveSeparateDesignatorsAndProductionCounts() {
        val types = AircraftCatalog.parse(resource("aircraft-types.tsv")).associateBy { it.icao }
        assertEquals("737-100", types.getValue("B731").model)
        assertEquals(30, types.getValue("B731").produced)
        assertEquals("737-200", types.getValue("B732").model)
        assertEquals(1114, types.getValue("B732").produced)
    }

    @Test
    fun md80ProductionIsPartitionedByVariantRatherThanRepeated() {
        val types = AircraftCatalog.parse(resource("aircraft-types.tsv")).filter { it.family == "MD-80" }
        assertEquals(mapOf("MD81" to 132, "MD82" to 569, "MD83" to 265, "MD87" to 75, "MD88" to 150),
            types.associate { it.icao to it.produced })
        assertEquals(1191, types.sumOf { it.produced })
        assertTrue(types.all { it.productionStatus == "OUT_OF_PRODUCTION" && it.source.startsWith("https://") })
    }

    @Test
    fun a220AndDreamlinerHaveDatedVariantDeliveryProxies() {
        val types = AircraftCatalog.parse(resource("aircraft-types.tsv")).associateBy { it.icao }
        val expected = mapOf("BCS1" to 75, "BCS3" to 494, "B788" to 401, "B789" to 782, "B78X" to 146)
        expected.forEach { (icao, count) ->
            assertEquals(count, types.getValue(icao).produced)
            assertEquals("IN_PRODUCTION", types.getValue(icao).productionStatus)
            assertTrue(types.getValue(icao).source.startsWith("https://"))
        }
        assertEquals(569, types.getValue("BCS1").produced + types.getValue("BCS3").produced)
        assertEquals(1329, listOf("B788", "B789", "B78X").sumOf { types.getValue(it).produced })
    }

    @Test
    fun charterCarriersHaveCanonicalOperatorRecords() {
        val airlines = AirlineCatalog.parse(resource("airlines.tsv")).associateBy { it.icao }
        val expected = mapOf("ENT" to "E4", "RYS" to "RR", "TVS" to "QS", "SQP" to "PQ", "SEH" to "GQ",
            "CAI" to "XC", "FHY" to "FH", "SXS" to "XQ", "EAF" to "3E")
        expected.forEach { (icao, iata) -> assertEquals(iata, airlines.getValue(icao).iata) }
    }

    @Test
    fun continentalAndChinaAirlinesHaveDistinctDesignators() {
        val airlines = AirlineCatalog.parse(resource("airlines.tsv"))
        assertEquals("CO", airlines.single { it.icao == "COA" }.iata)
        assertEquals("CI", airlines.single { it.icao == "CAL" }.iata)
        assertEquals(2, airlines.count { it.iata == "KM" })
        assertEquals(2, airlines.count { it.iata == "D8" })
    }

    @Test
    fun supplementalOperatorsHaveDistinctIataAndIcaoIdentities() {
        val airlines = AirlineCatalog.parse(resource("airlines.tsv")).associateBy { it.icao }
        val expected = mapOf(
            "SKW" to "OO", "CQH" to "9C", "FAD" to "F3", "SVR" to "U6", "OCN" to "4Y",
            "EDW" to "WK", "WIF" to "WF", "XAX" to "D7", "TAX" to "XJ", "BTK" to "ID",
            "MXD" to "OD", "CTV" to "QG", "CSH" to "FM", "FDX" to "FX", "RPA" to "YX",
            "ENY" to "MQ", "MSC" to "SM", "LBT" to "BJ", "SDM" to "FV", "PBD" to "DP"
        )
        expected.forEach { (icao, iata) ->
            assertEquals(iata, airlines.getValue(icao).iata)
            assertTrue(airlines.getValue(icao).source.startsWith("https://"))
        }
        assertEquals("ID", airlines.getValue("BTK").country)
        assertEquals("MY", airlines.getValue("MXD").country)
    }

    @Test
    fun shippedAirlineCatalogueHasHistoricAndActiveCarriers() {
        val airlines = AirlineCatalog.parse(resource("airlines.tsv"))
        assertTrue(airlines.any { it.name == "Pan American World Airways" && it.activeTo == 1991 })
        assertTrue(airlines.any { it.name == "Lufthansa" && it.activeTo == null })
    }

    @Test
    fun dc8Series50UsesItsOwnOriginalDeliveryCount() {
        val types = AircraftCatalog.parse(resource("aircraft-types.tsv")).associateBy { it.icao }
        assertEquals(142, types.getValue("DC85").produced)
        assertEquals(262, types.getValue("DC86").produced)
        // Series 70 is a conversion of Series 60 aircraft, not additional original production.
        assertEquals(110, types.getValue("DC87").produced)
        assertEquals(556, listOf(29, 34, 57, 32, types.getValue("DC85").produced, types.getValue("DC86").produced).sum())
    }

    @Test
    fun classic707And720HaveDistinctTypeEntriesAndDeliveryProxies() {
        val types = AircraftCatalog.parse(resource("aircraft-types.tsv")).associateBy { it.icao }
        val expected = mapOf("B701" to 146, "B703" to 617, "B720" to 154)
        expected.forEach { (code, produced) ->
            val type = types.getValue(code)
            assertEquals(produced, type.produced, code)
            assertEquals("OUT_OF_PRODUCTION", type.productionStatus, code)
            assertTrue(type.classic, code)
            assertEquals("https://www.howmany.travel/pages/prod/boeing707pl.php", type.source, code)
        }
        // The separate military-designator series are outside these three commercial model groups.
        assertEquals(1010, expected.keys.sumOf { types.getValue(it).produced } + 93)
        assertEquals(AircraftRarity.EPIC, AircraftRarity.of(types.getValue("B701").produced, true))
        assertEquals(AircraftRarity.UNCOMMON, AircraftRarity.of(types.getValue("B703").produced, true))
        assertEquals(AircraftRarity.RARE, AircraftRarity.of(types.getValue("B720").produced, true))
    }

    @Test
    fun unsupportedHistoricalCodesRemainRawAndDoNotAwardInventedRarity() {
        val types = AircraftCatalog.parse(resource("aircraft-types.tsv")).associate {
            it.icao to io.tripventory.shared.flight.AircraftTypeInfo(it.icao, "${it.manufacturer} ${it.model}", it.produced, it.classic)
        }
        val flights = listOf("TU95", "DC82").map { io.tripventory.shared.flight.FlownAircraft(it, "TEST-TAIL") }
        val fleet = io.tripventory.shared.flight.PersonalFleet.build(flights, types).associateBy { it.typeCode }
        assertEquals(setOf("TU95", "DC82"), fleet.keys)
        fleet.values.forEach {
            assertEquals(it.typeCode, it.label)
            assertNull(it.rarity)
            assertEquals(1, it.flights)
            assertEquals(listOf("TEST-TAIL" to 1), it.tails)
        }
    }
}
