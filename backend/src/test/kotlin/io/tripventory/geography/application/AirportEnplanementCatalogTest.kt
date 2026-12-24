package io.tripventory.geography.application

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Metric semantics, source precedence and missing data for airport passenger figures (TV-1011). */
class AirportEnplanementCatalogTest {
    private val header = "iata\tpassengers\tyear\tsource\tmetric\n"
    private val faa = "https://www.faa.gov/airports/planning_capacity/passenger_allcargo_stats/passenger/arp-cy2025-all-enplanements.pdf"
    private val shipped = javaClass.getResourceAsStream("/catalogue/airport-passengers.tsv")!!
        .bufferedReader(Charsets.UTF_8).use { it.readText() }
        .let { AirportPassengerCatalog.parse(it) }

    @Test
    fun `FAA boarding reports cannot be assigned to totals even with a page fragment`() {
        for (url in listOf(faa, "$faa#page=1", "$faa?download=1")) {
            assertThrows<IllegalArgumentException> {
                AirportPassengerCatalog.parse(header + "FMN\t7643\t2025\t$url\tTOTAL_PASSENGERS\n")
            }
        }
    }

    @Test
    fun `every row must state its metric and an unknown metric fails`() {
        assertThrows<IllegalArgumentException> { AirportPassengerCatalog.parse("iata\tpassengers\tyear\tsource\n") }
        assertThrows<IllegalArgumentException> { AirportPassengerCatalog.parse(header + "EUF\t1\t2025\t$faa\tBOARDINGS\n") }
    }

    @Test
    fun `an enplanement row keeps its original value, year, source and metric`() {
        val row = AirportPassengerCatalog.parse(header + "EUF\t1\t2025\t$faa\tENPLANEMENTS\n").single()
        assertEquals(AirportPassengerFigure("EUF", 1, 2025, faa, PassengerMetric.ENPLANEMENTS), row)
    }

    @Test
    fun `one airport may carry a total and an enplanement count as separate figures`() {
        val rows = AirportPassengerCatalog.parse(
            header + "EUF\t1000\t2025\thttps://example.org/total\tTOTAL_PASSENGERS\n" +
                "EUF\t400\t2025\t$faa\tENPLANEMENTS\n",
        )
        assertEquals(setOf(PassengerMetric.TOTAL_PASSENGERS, PassengerMetric.ENPLANEMENTS), rows.map { it.metric }.toSet())
    }

    @Test
    fun `a duplicate of the same metric is rejected`() {
        assertThrows<IllegalArgumentException> {
            AirportPassengerCatalog.parse(
                header + "XYZ\t1000\t2025\thttps://example.org/a\tTOTAL_PASSENGERS\n" +
                    "XYZ\t1100\t2025\thttps://example.org/b\tTOTAL_PASSENGERS\n",
            )
        }
    }

    @Test
    fun `a zero enplanement count requires a direct source like a zero total`() {
        assertThrows<IllegalArgumentException> { AirportPassengerCatalog.parse(header + "XYZ\t0\t2025\twikidata\tENPLANEMENTS\n") }
        val zero = AirportPassengerCatalog.parse(header + "EUF\t0\t2025\t$faa\tENPLANEMENTS\n").single()
        assertEquals(0L, zero.passengers)
        assertTrue(!zero.hasCommercialBoardings)
        assertTrue(zero.copy(passengers = 1).hasCommercialBoardings)
        assertTrue(!zero.copy(passengers = 1, metric = PassengerMetric.TOTAL_PASSENGERS).hasCommercialBoardings)
    }

    @Test
    fun `a non-zero enplanement count still requires an https source to match the schema`() {
        assertThrows<IllegalArgumentException> { AirportPassengerCatalog.parse(header + "EUF\t1200\t2025\twikidata\tENPLANEMENTS\n") }
    }

    @Test
    fun `Eurostat sources cannot carry an enplanement count`() {
        val eurostat = "https://ec.europa.eu/eurostat/api/dissemination/statistics/1.0/data/avia_paoa?lang=EN&freq=A&unit=PAS&" +
            "schedule=TOTAL&tra_meas=PAS_CRD&tra_cov=TOTAL&time=2025&rep_airp=PT_LPPT"
        assertThrows<IllegalArgumentException> { AirportPassengerCatalog.parse(header + "LIS\t36083879\t2025\t$eurostat\tENPLANEMENTS\n") }
    }

    @Test
    fun `A-F shard ships exactly the reinstated FAA enplanements`() {
        // This regression belongs to the reviewed A-F shard, not an inventory cap for later shards.
        val enplanements = shipped.filter {
            it.metric == PassengerMetric.ENPLANEMENTS && it.iataCode.first() in 'A'..'F'
        }
        assertEquals(30, enplanements.size)
        assertTrue(enplanements.all { it.year == 2025 && it.source == faa }, "every A-F enplanement row is FAA CY2025")
        // The 30 locations independently bound to specific airports in the pinned catalogue.
        assertEquals(
            setOf(
                "AST", "ATS", "AXV", "BGE", "BTL", "CKU", "DVN", "EKX", "EMT", "ANP", "CNO", "FKN", "AXX", "BCE",
                "BPI", "CBF", "DYL", "ADM", "AKO", "ARA", "CLS", "CNW", "CUB", "FMN", "CBE", "CHP", "CKM", "DNL", "EUF", "FFT",
            ),
            enplanements.map { it.iataCode }.toSet(),
        )
        assertEquals(7643L, enplanements.single { it.iataCode == "FMN" }.passengers)
        assertEquals("KFMN", enplanements.single { it.iataCode == "FMN" }.faaSourceIdent)
        assertEquals("CKU", enplanements.single { it.iataCode == "CKU" }.faaSourceIdent)
        assertThrows<IllegalArgumentException> { AirportPassengerCatalog.parse(header + "BFK\t430\t2025\t$faa\tENPLANEMENTS\n") }
    }

    @Test
    fun `G-M shard ships exactly the reinstated FAA enplanements`() {
        val enplanements = shipped.filter {
            it.metric == PassengerMetric.ENPLANEMENTS && it.iataCode.first() in 'G'..'M'
        }
        assertEquals(24, enplanements.size)
        assertTrue(enplanements.all { it.year == 2025 && it.source == faa }, "every G-M enplanement row is FAA CY2025")
        assertEquals(
            setOf(
                "GDC", "GIF", "GKT", "GLE", "GYR", "HAF", "HIE", "HQM", "HUM", "IGM", "ISQ", "IWS", "JVI", "LCQ", "LGC",
                "LWT", "LYU", "MGJ", "MIV", "MLT", "MRN", "MSC", "MXY", "MYV",
            ),
            enplanements.map { it.iataCode }.toSet(),
        )
        assertEquals("KGYH", enplanements.single { it.iataCode == "GDC" }.faaSourceIdent)
        assertEquals("PAMX", enplanements.single { it.iataCode == "MXY" }.faaSourceIdent)
    }

    @Test
    fun `N-S shard ships exactly the reinstated FAA enplanements`() {
        val enplanements = shipped.filter {
            it.metric == PassengerMetric.ENPLANEMENTS && it.iataCode.first() in 'N'..'S'
        }
        assertEquals(25, enplanements.size)
        assertTrue(enplanements.all { it.year == 2025 && it.source == faa }, "every N-S enplanement row is FAA CY2025")
        assertEquals(
            setOf(
                "NOT", "OBE", "OCE", "OFK", "OLE", "ONH", "ONP", "OWA", "PIM", "PNX", "POC", "PTD", "RBD", "RIE", "RKH", "RMG",
                "SPA", "SPG", "SPW", "SQA", "SQV", "STE", "SUO", "SUW", "SXQ",
            ),
            enplanements.map { it.iataCode }.toSet(),
        )
        assertEquals("KDVO", enplanements.single { it.iataCode == "NOT" }.faaSourceIdent)
        val sequim = enplanements.single { it.iataCode == "SQV" }
        assertEquals(2L, sequim.passengers)
        assertEquals("KW28", sequim.faaSourceIdent)
    }

    @Test
    fun `T-Z shard ships exactly the reinstated FAA enplanements`() {
        val enplanements = shipped.filter {
            it.metric == PassengerMetric.ENPLANEMENTS && it.iataCode.first() in 'T'..'Z'
        }
        assertEquals(12, enplanements.size)
        assertTrue(enplanements.all { it.year == 2025 && it.source == faa }, "every T-Z enplanement row is FAA CY2025")
        assertEquals(
            setOf("TKI", "TMA", "TOC", "TTD", "ULM", "UTO", "UVA", "VDI", "VKS", "WDR", "WMH", "YKN"),
            enplanements.map { it.iataCode }.toSet(),
        )
        // Independently cross-checked exact FAA CY2025 figures and physical OurAirports pin.
        // TKI is Tokeen (57A, AK), not McKinney National (KTKI, TX / IATA DTX).
        val exact = mapOf(
            "TKI" to (5L to "57A"), "TMA" to (3L to "KTMA"),
            "TOC" to (33L to "KTOC"), "TTD" to (10L to "KTTD"),
            "ULM" to (3L to "KULM"), "UTO" to (48L to "PAIM"),
            "UVA" to (10L to "KUVA"), "VDI" to (78L to "KVDI"),
            "VKS" to (2L to "KVKS"), "WDR" to (4L to "KWDR"),
            "WMH" to (8L to "KBPK"), "YKN" to (4L to "KYKN"),
        )
        assertEquals(exact, enplanements.associate { it.iataCode to (it.passengers to it.faaSourceIdent) })
    }

    @Test
    fun `airports absent from the FAA table get no figure and no zero`() {
        // Absence from the CY2025 table means no reported enplanements, not a verified zero and not a total.
        listOf(
            "CEY", "DGW", "ETB", "AHD", "AUM", "AUZ", "BDE", "BMC", "BVX", "DUC", "EDE", "ENL", "FLB", "AEL", "ALE", "AXS", "CBK", "EVM", "FET", "FFM", "ACB", "AYS", "BFP", "BWD", "BYG", "CGZ", "CLG", "CNU", "COA", "CSN", "DMT", "DTL", "ECS", "FBL", "ARQ", "CCI", "COH", "BMX", "BNW", "CAD", "CIL", "CRT", "ETN", "FXY", "DAK", "EPA",
            "THA", "THM", "TKA", "TLR", "TOP", "TRX", "TTM", "UBT", "UCY", "UCZ", "UIL", "UTI", "VHN", "VLG", "WAH", "WIB", "WRL", "WWR", "WYB", "YAI", "ZPC", "ZZO", "ZZV",
        ).forEach { code ->
            assertTrue(shipped.none { it.iataCode == code }, "$code must stay unknown")
        }
    }

    @Test
    fun `a removed airport stays eligible for a later verified figure from any authoritative source`() {
        // Removal is a data decision for the current file, not a block: a future verified total is accepted.
        val later = "https://www.cab.mlit.go.jp/wcab/file/pdf/riyousyukei202612.pdf#page=1"
        val figures = AirportPassengerCatalog.parse(header + "CEY\t12345\t2026\t$later\tTOTAL_PASSENGERS\n")
        assertEquals(listOf("CEY"), figures.map { it.iataCode })
        assertEquals(PassengerMetric.TOTAL_PASSENGERS, figures.single().metric)
    }
}
