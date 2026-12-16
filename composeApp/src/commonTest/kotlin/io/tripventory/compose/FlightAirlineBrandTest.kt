package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FlightAirlineBrandTest {
    private val sha = "a".repeat(40)
    private val catalogue = FlightAirlineIdentities(listOf(
        AirlineIdentity("air-france", "Air France", "AF", "AFR", 1933, null, null, sha),
        AirlineIdentity("delta", "Delta", "DL", "DAL", 1925, null, null, "b".repeat(40)),
        AirlineIdentity("old", "Old airline", "AZ", "AZA", 1946, 2021, null, sha),
        AirlineIdentity("new", "New airline", "AZ", "ITY", 2020, null, null, "c".repeat(40))
    ))

    @Test
    fun onlySupportedCarrierAndValidDateReceiveMark() {
        fun mark(code: String?, number: String, rawDate: String?): AirlineRaster? {
            val date = airlineDepartureDate(rawDate)
            val carrier = catalogue.resolve(code, number, date) ?: return null
            val rasters = parseAirlineRasters("slug\tmark_sha\tvalid_from\tvalid_through\nair-france\t$sha\t2009-01-01\t\n")
            return airlineRasterFor(rasters, carrier, date)
        }
        assertNotNull(mark("af", "AF123", "2026-03-01"))
        assertNotNull(mark("AFR", "AF123", "2026-03-01T10:00"))
        assertNotNull(mark(null, "AF 123", "2009-01-01"))
        assertNull(mark("XX", "AF123", "2026-03-01"))
        assertNull(mark("AF", "AF123", "2008-12-31"))
        for (invalid in listOf(null, "2026", "2026-02-31", "2026-03-01garbage", "2026-03-01Tgarbage", "9999-03-01")) {
            assertNull(mark("AF", "AF123", invalid))
        }
    }

    @Test
    fun oneIdentityOwnsBothNameAndMark() {
        val date = airlineDepartureDate("2026-03-01")
        val carrier = assertNotNull(catalogue.resolve(" af ", "DL123", date))
        assertEquals("Air France", carrier.name)
        assertEquals(sha, carrier.identity?.markSha)
        assertEquals("XX", catalogue.resolve("XX", "AF123", date)?.name)
        assertNull(catalogue.resolve("INVALID", "AF123", date))
        assertEquals("AFR", airlineBrandCode("AFR", "DL123"))
        assertEquals("AFR", airlineBrandCode(null, "AFR 123"))
        assertEquals("U2", airlineBrandCode(null, "U21234"))
        assertNull(airlineBrandCode(null, "AF"))
        assertNull(airlineBrandCode(null, "1234"))
        assertNull(airlineBrandCode(null, "AF12345"))
    }

    @Test
    fun reusedCodesRequireUnambiguousDateQualifiedIdentity() {
        assertEquals("old", catalogue.resolve("AZ", "", airlineDepartureDate("2010-01-01"))?.identity?.slug)
        assertEquals("new", catalogue.resolve("AZ", "", airlineDepartureDate("2026-01-01"))?.identity?.slug)
        assertNull(catalogue.resolve("AZ", "", airlineDepartureDate("2021-01-01"))?.identity)
        assertNull(catalogue.resolve("AZ", "", null)?.identity)
        assertEquals("new", catalogue.resolve("ITY", "", airlineDepartureDate("2021-01-01"))?.identity?.slug)
    }

    @Test
    fun rasterRequiresExactIdentityHashAndApprovedDate() {
        val data = "slug\tmark_sha\tvalid_from\tvalid_through\nair-france\t$sha\t2020-01-01\t2026-12-31\n"
        val rasters = parseAirlineRasters(data)
        val date = assertNotNull(airlineDepartureDate("2026-03-01"))
        val carrier = assertNotNull(catalogue.resolve("AF", "DL123", date))
        assertEquals("files/catalogue/airline-marks/$sha.png", airlineRasterFor(rasters, carrier, date)?.path)
        assertNull(airlineRasterFor(rasters, carrier, airlineDepartureDate("2019-12-31")))
        assertNull(airlineRasterFor(rasters, carrier, airlineDepartureDate("2027-01-01")))
        assertNull(airlineRasterFor(rasters, carrier, null))
        assertNull(airlineRasterFor(parseAirlineRasters(data.replace(sha, "b".repeat(40))), carrier, date))
        assertFailsWith<IllegalArgumentException> { parseAirlineRasters(data + data.substringAfter('\n')) }
    }

    @Test
    fun sharedBrandRequiresEveryCandidateToHaveTheSameApprovedMark() {
        val identities = FlightAirlineIdentities(listOf(
            AirlineIdentity("main", "Lufthansa", "LH", "DLH", 1953, null, 2018, sha),
            AirlineIdentity("cargo", "Lufthansa Cargo", "LH", "GEC", 1977, null, null, sha)
        ))
        val date = assertNotNull(airlineDepartureDate("2026-03-01"))
        val carrier = assertNotNull(identities.resolve("LH", "", date, mapOf("LH" to "Lufthansa")))
        assertNull(carrier.identity)
        assertEquals("Lufthansa", carrier.name)
        assertEquals(2, carrier.sharedIdentities.size)
        val header = "slug\tmark_sha\tvalid_from\tvalid_through\n"
        val main = "main\t$sha\t2018-01-01\t\n"
        val cargo = "cargo\t$sha\t2018-01-01\t\n"
        assertNull(airlineRasterFor(parseAirlineRasters(header + main), carrier, date))
        assertEquals("files/catalogue/airline-marks/$sha.png",
            airlineRasterFor(parseAirlineRasters(header + main + cargo), carrier, date)?.path)
    }

    @Test
    fun correctHistoricalHawaiianAndAlaskaDesignators() {
        val identities = FlightAirlineIdentities(listOf(
            AirlineIdentity("alaska-airlines", "Alaska Airlines", "AS", "ASA", 1932, null, null, sha),
            AirlineIdentity("hawaiian-airlines", "Hawaiian Airlines", "AS", "ASA", 1929, null, null, "b".repeat(40))
        ))
        fun resolve(code: String, date: String?) = identities.resolve(code, "", airlineDepartureDate(date))
        assertEquals("alaska-airlines", resolve("AS", "2026-04-21")?.identity?.slug)
        assertEquals("hawaiian-airlines", resolve("HA", "2026-04-21")?.identity?.slug)
        assertNull(resolve("HA", "2026-04-22")?.identity)
        assertNull(resolve("AS", "2026-04-22")?.identity)
        assertEquals("alaska-airlines", resolve("ASA", "2025-10-28")?.identity?.slug)
        assertEquals("hawaiian-airlines", resolve("HAL", "2025-10-28")?.identity?.slug)
        assertNull(resolve("ASA", "2025-10-29")?.identity)
        assertNull(resolve("HAL", "2025-10-29")?.identity)
        assertNull(resolve("AS", null)?.identity)
        assertEquals("Hawaiian Airlines", resolve("HA", "2020-03-01")?.name)
    }

    @Test
    fun wizzMaltaUsesApprovedGroupMarkOnlyAfterLaunch() {
        val identities = FlightAirlineIdentities(listOf(
            AirlineIdentity("wizz-air", "Wizz Air", "W6", "WZZ", 2003, null, 2015, sha)
        ))
        val rasters = parseAirlineRasters("slug\tmark_sha\tvalid_from\tvalid_through\nwizz-air\t$sha\t2015-01-01\t\n")
        val date = assertNotNull(airlineDepartureDate("2022-09-27"))
        for (code in listOf("W4", "WMT")) {
            val carrier = assertNotNull(identities.resolve(code, "", date))
            assertEquals("Wizz Air Malta", carrier.name)
            assertEquals(sha, airlineRasterFor(rasters, carrier, date)?.sha)
            assertNull(identities.resolve(code, "", airlineDepartureDate("2022-09-26"))?.identity)
            assertNull(identities.resolve(code, "", null)?.identity)
        }
    }

    @Test
    fun currentMarketAliasesAndReusedCodesAreSafe() {
        val market = parseAirlineNameExceptions("kind\tcode\ticao\tname\tfrom\tthrough_or_target\nM\t3Z\tTVP\tSmartwings Poland\t2012\textra-tvs\nM\t4M\tMGH\tMavi Gök Airlines\t2022\t\nM\t\tAMQ\tAMC Aviation\t\t\n").market
        val identities = FlightAirlineIdentities(listOf(
            AirlineIdentity("extra-tvs", "Smartwings", "QS", "TVS", 1997, null, null, sha),
            AirlineIdentity("latam-airlines-argentina", "LATAM Airlines Argentina", "4M", "DSM", 2005, 2020, null, "b".repeat(40))
        ), market)
        val current = airlineDepartureDate("2026-12-15")
        assertEquals("Smartwings Poland", identities.resolve("3Z", "", current)?.name)
        assertEquals("extra-tvs", identities.resolve("TVP", "", current)?.identity?.slug)
        assertEquals("LATAM Airlines Argentina", identities.resolve("4M", "", airlineDepartureDate("2019-01-01"))?.name)
        assertEquals("Mavi Gök Airlines", identities.resolve("4M", "", current)?.name)
        assertEquals("AMC Aviation", identities.resolve("AMQ", "", current)?.name)
        assertNull(identities.resolve("AMQ", "", current)?.identity)
        val parsed = parseFlightAirlineIdentities("slug\tname\tiata\ticao\tfounded\tceased\tbrand_since\tmark_sha\tvalid_from\tvalid_through\tlegacy_codes\tmarket_member\nextra-amq\tAMC Aviation\t\tAMQ\t\t\t2026\t$sha\t\t\t\t\n")
        assertEquals("AMC Aviation", parsed.resolve("AMQ", "", current)?.name)
    }

    @Test
    fun largeTextStacksWithoutCompressingWordmark() {
        assertEquals(false, airlineMarkStacks(340f, 112f, 1f))
        assertEquals(true, airlineMarkStacks(340f, 112f, 2f))
        assertEquals(true, airlineMarkStacks(240f, 144f, 1f))
        assertEquals(false, airlineMarkStacks(800f, 144f, 2f))
    }

    @Test
    fun wideRasterBadgeUsesAvailablePhysicalPixelsAtHighDensity() {
        val style = AirlineBadgeStyle(128f, 48f, 4f, androidx.compose.ui.graphics.Color.Transparent)
        assertEquals(128f, airlineSourceLimitedBadgeWidth(style, 410f, 117f))
        assertEquals(128f, airlineSourceLimitedBadgeWidth(style, 410f / 3, 117f / 3))
        assertEquals(110.5f, airlineSourceLimitedBadgeWidth(style, 410f / 4, 117f / 4))
        assertEquals(111f, airlineSourceLimitedBadgeWidth(style, 412f / 4, 138f / 4))
        assertEquals(128f, airlineSourceLimitedBadgeWidth(style, null, null))
        assertEquals(128f, airlineSourceLimitedBadgeWidth(style, 20f, 40f))
        assertEquals(128f, airlineSourceLimitedBadgeWidth(style, 100f, 45f)) // height already limits fitting
    }

    @Test
    fun exactEpochGatesEveryArtworkRepresentation() {
        val raw = "slug\tname\tiata\ticao\tfounded\tceased\tbrand_since\tmark_sha\tvalid_from\tvalid_through\tlegacy_codes\tmarket_member\nair-france\tAir France\tAF\tAFR\t1933\t\t\t$sha\t2009-01-01\t\t\t\n"
        val identities = parseFlightAirlineIdentities(raw)
        val date = assertNotNull(airlineDepartureDate("2026-03-01"))
        val carrier = assertNotNull(identities.resolve("AF", "AF123", date))
        assertNull(airlineRasterFor(carrier, airlineDepartureDate("2008-12-31")))
        assertNotNull(airlineRasterFor(carrier, date))
        val excluded = parseFlightAirlineIdentities(raw.replace("2009-01-01", ""))
        assertNull(airlineRasterFor(assertNotNull(excluded.resolve("AF", "AF123", date)), date))
        assertFailsWith<IllegalArgumentException> { parseFlightAirlineIdentities(raw.replace("2009-01-01", "invalid")) }
    }

    @Test
    fun vectorAndQualityMetadataRejectMalformedValues() {
        val header = "mark_sha\tformat\tleft\ttop\twidth\theight\tdark_bg\tlight_bg\tshape\tbadge_width\tbadge_height\tpadding\n"
        val row = "$sha\tV\t0\t0\t160\t80\t00000000\tFF202A3E\toriginal\t72\t40\t5\n"
        val mark = parseAirlineArtwork(header + row).getValue(sha)
        assertEquals("files/catalogue/airline-vectors/$sha.tsv", mark.path)
        assertEquals(androidx.compose.ui.graphics.Color.Transparent, mark.badge(true).background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFF202A3E), mark.badge(false).background)
        assertEquals(AirlineInkBounds(0, 0, 160, 80), mark.ink)
        assertFailsWith<IllegalArgumentException> { parseAirlineArtwork(header + row + row) }
        assertFailsWith<IllegalArgumentException> { parseAirlineArtwork(header + row.replace("\tV\t", "\tX\t")) }
        assertFailsWith<IllegalArgumentException> { parseAirlineArtwork(header + row.replace("00000000", "bad")) }
        assertFailsWith<IllegalArgumentException> { parseAirlineArtwork(header + row.replace("\t160\t80\t", "\t161\t80\t")) }
        assertFailsWith<IllegalArgumentException> { parseAirlineArtwork(header + row.replace("\t72\t", "\t999\t")) }
        val raw = "width\theight\tx\ty\n24\t12\t0\t6\nfill\tfill_rule\tpath\n#112233\tnonzero\tM0 6H24V18H0Z\n"
        val v = parseAirlineVector(raw)
        assertEquals(24f, v.viewportWidth)
        assertEquals(12f, v.viewportHeight)
        assertFailsWith<IllegalArgumentException> { parseAirlineVector(raw.replace("24\t12", "NaN\t12")) }
    }

    @Test
    fun controlledDuplicateRequiresExplicitIdentity() {
        val identities = FlightAirlineIdentities(listOf(
            AirlineIdentity("sas-connect", "SAS Connect", "SL", "SZS", 2017, null, null, sha),
            AirlineIdentity("thai-lion-air", "Thai Lion Air", "SL", "TLM", 2013, null, null, "b".repeat(40))
        ))
        val date = airlineDepartureDate("2026-01-01")
        assertNull(identities.resolve("SL", "", date)?.identity)
        assertEquals("sas-connect", identities.resolve("SZS", "", date)?.identity?.slug)
        assertEquals("thai-lion-air", identities.resolve("TLM", "", date)?.identity?.slug)
    }

    @Test
    fun highContrastVectorSymbolsAndRecentHistory() {
        val historical = parseAirlineNameExceptions("kind\tcode\ticao\tname\tfrom\tthrough_or_target\n" +
            "H\tNK\tNKS\tSpirit Airlines\t1992\t2026-05-01\n" +
            "H\tUK\tVTI\tVistara\t2015\t2024-11-11\n").historical
        val catalogue = FlightAirlineIdentities(listOf(
            AirlineIdentity("spirit-airlines", "Spirit Airlines", "NK", "NKS", 1964, 2026, null, sha)
        ), historical = historical)
        assertNotNull(catalogue.resolve("NK", "", airlineDepartureDate("2026-05-01"))?.identity)
        assertEquals("NK", catalogue.resolve("NK", "", airlineDepartureDate("2026-05-02"))?.name)
        val vistara = assertNotNull(catalogue.resolve("UK", "", airlineDepartureDate("2024-11-11")))
        assertEquals("Vistara", vistara.name)
        assertNull(vistara.identity)
        assertEquals("UK", catalogue.resolve("UK", "", airlineDepartureDate("2024-11-12"))?.name)
    }

    @Test
    fun reusedCodesAndCargoDivisionsKeepPassengerIdentity() {
        val history = listOf(
            HistoricalCarrier("KM", "AMC", "Air Malta", 1974, kotlinx.datetime.LocalDate(2024, 3, 30)),
            HistoricalCarrier("AZ", "AZA", "Alitalia", 1947, kotlinx.datetime.LocalDate(2021, 10, 14))
        )
        val list = listOf(
            AirlineIdentity("air-malta", "Air Malta", "KM", "AMC", 1973, 2024, null, sha),
            AirlineIdentity("km-malta-airlines", "KM Malta Airlines", "KM", "KMM", 2023, null, null, "b".repeat(40)),
            AirlineIdentity("alitalia", "Alitalia", "AZ", "AZA", 1946, 2021, null, sha),
            AirlineIdentity("ita-airways", "ITA Airways", "AZ", "ITY", 2020, null, null, "b".repeat(40)),
            AirlineIdentity("etihad-airways", "Etihad Airways", "EY", "ETD", 2003, null, null, sha),
            AirlineIdentity("etihad-cargo", "Etihad Cargo", "EY", "ETD", null, null, null, "b".repeat(40)),
            AirlineIdentity("lufthansa", "Lufthansa", "LH", "DLH", 1953, null, null, sha),
            AirlineIdentity("lufthansa-cargo", "Lufthansa Cargo", "LH", "GEC", 1977, null, null, sha),
            AirlineIdentity("extra-wcg", "Warsaw Cargo", "", "WCG", 2025, null, null, sha)
        )
        val identities = FlightAirlineIdentities(list, historical = history)
        fun name(code: String, date: String) = identities.resolve(code, "", airlineDepartureDate(date))?.name
        assertEquals("Air Malta", name("KM", "2024-03-30"))
        assertEquals("KM Malta Airlines", name("KM", "2024-03-31"))
        assertEquals("Alitalia", name("AZ", "2021-10-14"))
        assertEquals("ITA Airways", name("AZ", "2021-10-15"))
        assertEquals("Etihad Airways", name("EY", "2026-12-15"))
        assertEquals("Etihad Airways", name("ETD", "2026-12-15"))
        assertEquals("Lufthansa", name("LH", "2026-12-15"))
        assertEquals("Lufthansa Cargo", name("GEC", "2026-12-15"))
        assertEquals("Warsaw Cargo", name("WCG", "2026-12-15"))
    }


    @Test
    fun historicalTextRecordsCannotBeOverriddenByCurrentNamesOrMarks() {
        val history = listOf(
            HistoricalCarrier("SR", "SWR", "Swissair", 1931, kotlinx.datetime.LocalDate(2002, 3, 31)),
            HistoricalCarrier("BA", "BOA", "BOAC", 1940, kotlinx.datetime.LocalDate(1974, 3, 31)),
            HistoricalCarrier("D8", "IBK", "Norwegian Air International", 2015, kotlinx.datetime.LocalDate(2021, 4, 30))
        )
        val identities = FlightAirlineIdentities(listOf(
            AirlineIdentity("swiss-international-air-lines", "SWISS", "LX", "SWR", 2002, null, null, sha),
            AirlineIdentity("extra-sdr", "Sundair", "SR", "SDR", 2017, null, null, sha),
            AirlineIdentity("british-airways", "British Airways", "BA", "BAW", 1974, null, null, sha),
            AirlineIdentity("norwegian-air-sweden", "Norwegian Air Sweden", "D8", "NSZ", 2018, null, null, sha)
        ), market = listOf(MarketCarrier("SR", "SDR", "Sundair", 2017, "")), historical = history)
        val legacy = mapOf("D8" to "Norwegian Air International", "SR" to "Sundair")
        fun resolve(code: String, date: String?) = assertNotNull(identities.resolve(code, "", airlineDepartureDate(date), legacy))
        fun unknown(code: String, date: String?) {
            val result = resolve(code, date)
            assertEquals(code, result.name)
            assertNull(result.identity)
            assertTrue(result.sharedIdentities.isEmpty())
        }
        assertEquals("Swissair", resolve("SR", "1999-01-01").name)
        assertEquals("Swissair", resolve("SWR", "2002-03-30").name)
        unknown("SWR", "2002-03-31")
        assertEquals("SWISS", resolve("SWR", "2002-04-01").name)
        assertEquals("SWISS", resolve("LX", "2002-03-31").name)
        assertEquals("Sundair", resolve("SR", "2020-01-01").name)
        unknown("SR", "2010-01-01")
        unknown("SR", null)
        unknown("SWR", null)
        assertEquals("BOAC", resolve("BA", "1970-01-01").name)
        unknown("BA", "1974-03-31")
        assertEquals("British Airways", resolve("BA", "1974-04-01").name)
        unknown("BA", null)
        assertEquals("Norwegian Air International", resolve("D8", "2019-01-01").name)
        assertEquals("Norwegian Air International", resolve("IBK", "2021-04-30").name)
        unknown("D8", "2014-12-31")
        unknown("D8", "2021-05-01")
        unknown("D8", "2021-10-31")
        assertEquals("Norwegian Air Sweden", resolve("D8", "2021-11-01").name)
        unknown("D8", null)
    }

    @Test
    fun nameOnlyMarketSuccessorDoesNotDisambiguateAnUndatedReusedCode() {
        val identities = FlightAirlineIdentities(
            listOf(AirlineIdentity("old-4m", "Old operator", "4M", "DSM", 2005, 2020, null, sha)),
            listOf(MarketCarrier("4M", "MGH", "New operator", 2022, ""))
        )
        val unresolved = assertNotNull(identities.resolve("4M", "", null))
        assertEquals("4M", unresolved.name)
        assertNull(unresolved.identity)
        assertEquals("Old operator", identities.resolve("4M", "", airlineDepartureDate("2019-01-01"))?.name)
        assertEquals("New operator", identities.resolve("4M", "", airlineDepartureDate("2023-01-01"))?.name)
    }

    private fun airlineRasterFor(rasters: Map<String, AirlineRaster>, carrier: ResolvedFlightCarrier, date: kotlinx.datetime.LocalDate?) =
        airlineRasterFor(carrier, date) { rasters[it.slug] }

    private fun parseAirlineRasters(raw: String): Map<String, AirlineRaster> {
        val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
        require(lines.first() == "slug\tmark_sha\tvalid_from\tvalid_through")
        val rows = lines.drop(1).map { line ->
            val f = line.split('\t')
            require(f.size == 4 && Regex("[a-z0-9-]+").matches(f[0]) && Regex("[0-9a-f]{40}").matches(f[1]))
            val from = requireNotNull(airlineDepartureDate(f[2]))
            val through = f[3].takeIf(String::isNotEmpty)?.let { requireNotNull(airlineDepartureDate(it)) }
            require(through == null || through >= from)
            AirlineRaster(f[0], f[1], from, through)
        }
        require(rows.map { it.slug }.distinct().size == rows.size)
        return rows.associateBy { it.slug }
    }
}
