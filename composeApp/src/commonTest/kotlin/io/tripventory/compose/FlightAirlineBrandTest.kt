package io.tripventory.compose

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FlightAirlineBrandTest {
    private val header = "slug\tfirst_year\tviewport\tfill\tfill_rule\tpath\n"
    private val row = "air-france\t2009\t24\t#ff0000\tnonzero\tM0 0H24V24Z\n"
    private val brands = parseAirlineBrands(header + row)
    private val sha = "a".repeat(40)
    private val catalogue = FlightAirlineIdentities(listOf(
        AirlineIdentity("air-france", "Air France", "AF", "AFR", 1933, null, null, sha),
        AirlineIdentity("delta", "Delta", "DL", "DAL", 1925, null, null, "b".repeat(40)),
        AirlineIdentity("old", "Old airline", "AZ", "AZA", 1946, 2021, null, sha),
        AirlineIdentity("new", "New airline", "AZ", "ITY", 2020, null, null, "c".repeat(40))
    ))

    @Test
    fun onlySupportedCarrierAndValidDateReceiveMark() {
        fun mark(code: String?, number: String, rawDate: String?): AirlineBrand? {
            val date = airlineDepartureDate(rawDate)
            val carrier = catalogue.resolve(code, number, date) ?: return null
            return airlineBrandFor(brands, carrier, date)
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
        assertNotNull(airlineBrandFor(brands, carrier, date))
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
    fun marksUseTransparentBackgroundOrContrastMatte() {
        val header = "mark_sha\tdark\tlight\tshape\n"
        val row = "$sha\tN\tD\tcircle\n"
        val tone = assertNotNull(parseAirlineMarkTones(header + row)[sha])
        assertEquals(AirlineMatte.NONE, tone.matte(true))
        assertEquals(AirlineMatte.DARK, tone.matte(false))
        assertEquals(true, tone.circular)
        assertFailsWith<IllegalArgumentException> { parseAirlineMarkTones(header + row + row) }
        assertFailsWith<IllegalArgumentException> { parseAirlineMarkTones(header + "$sha\tW\tN\toriginal\n") }
        assertFailsWith<IllegalArgumentException> { parseAirlineMarkTones(header + "$sha\tN\tN\tinvalid\n") }
    }

    @Test
    fun currentMarketAliasesAndReusedCodesAreSafe() {
        val market = parseMarketCarriers("iata\ticao\tname\tfrom\ttarget\n3Z\tTVP\tSmartwings Poland\t2012\textra-tvs\n4M\tMGH\tMavi Gök Airlines\t2022\t\n\tAMQ\tAMC Aviation\t\t\n")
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
        val parsed = parseFlightAirlineIdentities("slug\tname\tiata\ticao\tfounded\tceased\tbrand_since\tmark_sha\nextra-amq\tAMC Aviation\t\tAMQ\t\t\t2026\t$sha\n")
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
    fun exactEpochGatesEveryArtworkRepresentation() {
        val date = assertNotNull(airlineDepartureDate("2026-03-01"))
        val carrier = assertNotNull(catalogue.resolve("AF", "AF123", date))
        val rasters = parseAirlineRasters("slug\tmark_sha\tvalid_from\tvalid_through\nair-france\t$sha\t1933-01-01\t\n")
        val epochs = parseAirlineEpochs("slug\tfrom\tevidence\nair-france\t2009-01-01\thttps://example.invalid/review\n")
        val meta = AirlineArtworkMetadata(rasters, emptyMap(), emptyMap(), emptyMap(), epochs)
        assertNull(reviewedAirlineRaster(meta, carrier, airlineDepartureDate("2008-12-31")))
        assertNotNull(reviewedAirlineRaster(meta, carrier, date))
    }

    @Test
    fun vectorAndQualityMetadataRejectMalformedValues() {
        val header = "mark_sha\tvector_sha256\thd_sha256\n"
        val hash = "b".repeat(64)
        val q = parseAirlineQuality(header + "$sha\t$hash\t\n").getValue(sha)
        assertEquals("files/catalogue/airline-vectors/$sha.tsv", q.vectorPath)
        assertFailsWith<IllegalArgumentException> { parseAirlineQuality(header + "$sha\tbad\t\n") }
        val raw = "width\theight\tx\ty\n24\t12\t0\t6\nfill\tfill_rule\tpath\n#112233\tnonzero\tM0 6H24V18H0Z\n"
        val v = parseAirlineVector(raw)
        assertEquals(24f, v.viewportWidth)
        assertEquals(12f, v.viewportHeight)
        assertFailsWith<IllegalArgumentException> { parseAirlineVector(raw.replace("24\t12", "NaN\t12")) }
        assertEquals(144f, airlineBadgeWidth(16f))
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
        assertEquals(48f, airlineVectorBadgeWidth(1f, true))
        assertEquals(40f, airlineVectorBadgeWidth(1f, false))
        assertEquals(72f, airlineVectorBadgeWidth(2f, true))
        assertEquals(androidx.compose.ui.graphics.Color(0xFFDCE3ED),
            airlineBadgeBackground(AirlineMatte.LIGHT, "220df903291006f6913b9915f50e75aec55880a8"))
        assertEquals(AirlineMatte.LIGHT.color, airlineBadgeBackground(AirlineMatte.LIGHT, sha))
        val historical = parseHistoricalCarriers("iata\ticao\tname\tcountry\tfrom_year\tthrough\tsource\n" +
            "NK\tNKS\tSpirit Airlines\tUS\t1992\t2026-05-01\thttps://example.com\n" +
            "UK\tVTI\tVistara\tIN\t2015\t2024-11-11\thttps://example.com\n")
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
    fun reviewedBadgePresentationPreservesBrandAndImprovesSmallMarks() {
        val wizz = airlineBadgeStyle(160f / 74, true, AirlineMatte.NONE,
            "c82fc285e5f0853f5090ca6679d873b9a3e1710a", true)
        assertEquals(108f, wizz.width)
        assertEquals(48f, wizz.height)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF7E8F0), wizz.background)
        assertEquals(AirlineMatte.NONE.color, airlineBadgeStyle(160f / 74, true, AirlineMatte.NONE,
            "c82fc285e5f0853f5090ca6679d873b9a3e1710a", false).background)
        assertEquals(androidx.compose.ui.graphics.Color(0xFFF1F3F7), airlineBadgeBackground(AirlineMatte.LIGHT,
            "201f69278f64daabd88517b8cca230e83844af61"))
        val caledonie = airlineBadgeStyle(160f / 46, false, AirlineMatte.LIGHT,
            "030f901e671c8e0c35c00a6761e3f8447a02b6a7", true)
        assertEquals(AirlineBadgeStyle(112f, 40f, 5f, androidx.compose.ui.graphics.Color(0xFFE0E7F0)), caledonie)
        val samoa = airlineBadgeStyle(160f / 49, false, AirlineMatte.NONE,
            "244cfe08f893ab373d623fc1ce1bb96fb0210da5", true)
        assertEquals(AirlineBadgeStyle(100f, 40f, 5f, androidx.compose.ui.graphics.Color.White), samoa)
        for (white in listOf(
            "e2638b66ce99f316d8d4b7f4cd727ecc949da6a8",
            "5dc57e420708d9911bb90c9ad050517b8afb7a95",
            "7acc08047ea0c328f55ac845701588cf6266c433",
            "4d41e61f3166658d6187fb1206bad53e04850767"
        )) {
            val style = airlineBadgeStyle(2.4f, false, AirlineMatte.NONE, white, true)
            assertEquals(androidx.compose.ui.graphics.Color.White, style.background)
            assertEquals(40f, style.height)
        }
        assertEquals(AirlineBadgeStyle(72f, 40f, 5f, AirlineMatte.NONE.color),
            airlineBadgeStyle(2f, true, AirlineMatte.NONE, sha, true))
        assertTrue(airlineMarkStacks(200f, wizz.width, 2f))
        assertEquals(AirlineBadgeStyle(112f, 48f, 5f, androidx.compose.ui.graphics.Color(0xFF9BAAC0)),
            airlineBadgeStyle(412f / 138, false, AirlineMatte.LIGHT, "6b8802236273dbc36ab2cf9169137fd8e62043b1", true))
        assertEquals(AirlineBadgeStyle(128f, 40f, 5f, androidx.compose.ui.graphics.Color(0xFFE0E7F0)),
            airlineBadgeStyle(543f / 118, false, AirlineMatte.LIGHT, "21ec06a60c9c02e7aa1d987cf5813d067446ee5a", true))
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
        assertEquals(false, passengerArtworkEligible(list.single { it.slug == "lufthansa-cargo" }, setOf("lufthansa-cargo")))
        assertEquals("Warsaw Cargo", name("WCG", "2026-12-15"))
        assertEquals(false, passengerArtworkEligible(list.last(), setOf("extra-wcg")))
        assertEquals(true, passengerArtworkEligible(list.first(), setOf("extra-wcg")))
    }

    @Test
    fun badgeUsesVisibleInkAndAspectWithoutDistortion() {
        val header = "mark_sha\tleft\ttop\twidth\theight\n"
        val row = "$sha\t10\t72\t140\t16\n"
        val ink = assertNotNull(parseAirlineInkBounds(header + row)[sha])
        assertEquals(AirlineInkBounds(10, 72, 140, 16), ink)
        assertEquals(112f, airlineBadgeWidth(ink.aspect))
        assertEquals(40f, airlineBadgeWidth(1f))
        assertEquals(72f, airlineBadgeWidth(2f))
        assertFailsWith<IllegalArgumentException> { parseAirlineInkBounds(header + row + row) }
        assertFailsWith<IllegalArgumentException> { parseAirlineInkBounds(header + "$sha\t30\t0\t140\t16\n") }
        assertFailsWith<IllegalArgumentException> { parseAirlineInkBounds(header + "$sha\t0\t0\t0\t16\n") }
    }

    @Test
    fun multiplePathsPreserveColorAndViewportAndRejectMalformedRows() {
        val multi = parseAirlineBrands(header + row + "air-france\t2009\t24\t#112233\tevenodd\tM1 1L2 2Z\n")
        assertEquals(2, multi.getValue("air-france").paths.size)
        assertEquals("evenodd", multi.getValue("air-france").paths.last().rule)
        assertEquals(64, parseAirlineBrands(header + row.replace("\t24\t", "\t64\t")).getValue("air-france").viewport)
        assertFailsWith<IllegalArgumentException> { parseAirlineBrands(header + row + row.replace("\t24\t", "\t64\t")) }
        assertFailsWith<IllegalArgumentException> { parseAirlineBrands(header + row.replace("#ff0000", "red")) }
        assertFailsWith<IllegalArgumentException> { parseAirlineBrands(header + row + row.replace("2009", "2010")) }
    }
}
