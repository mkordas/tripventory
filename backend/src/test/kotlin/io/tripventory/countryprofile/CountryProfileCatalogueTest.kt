package io.tripventory.countryprofile

import io.tripventory.shared.countryprofile.DrivingSide
import io.tripventory.shared.countryprofile.EntryOutcome
import io.tripventory.shared.countryprofile.FactState
import io.tripventory.shared.countryprofile.TapWaterVerdict
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CountryProfileCatalogueTest {
    private val catalogue = CountryProfileCatalogue()
    private val uninhabited = setOf("BVT", "HMD", "ATA", "ATF", "SGS", "IOT", "UMI")
    private val closedReserves = setOf("BVT", "HMD", "IOT", "UMI")

    @Test
    fun `loads all 270 canonical destinations with complete core reference, seasonality, and headlines`() {
        assertEquals(270, catalogue.byMapKey.size)
        for ((key, entry) in catalogue.byMapKey) {
            assertTrue(!entry.essentials.primaryTimeZoneId.isNullOrBlank(), "Missing primaryTimeZoneId for $key")
            assertTrue(entry.essentials.currencies.isNotEmpty(), "Missing currency for $key")
            assertNotNull(entry.atlas.areaTotalKm2, "Missing areaTotalKm2 for $key")
            assertTrue(!entry.headline.isNullOrBlank(), "Missing headline for $key")
            assertTrue(!entry.atlas.memorableFact.isNullOrBlank(), "Missing memorableFact for $key")
            assertEquals(12, entry.seasonality.size, "Expected 12 seasonality months for $key")
            if (key !in uninhabited) {
                assertTrue(entry.essentials.phrases.size >= 4, "Missing phrases for inhabited $key")

            }
        }
        assertEquals("ISL", catalogue.resolveKey("is"))
        assertEquals("ISL", catalogue.resolveKey("isl"))
        assertEquals("JPN", catalogue.resolveKey("JP"))
        assertEquals("NORTHERN_CYPRUS", catalogue.resolveKey("northern_cyprus"))
        assertNull(catalogue.resolveKey("🇮🇸"))
    }

    @Test
    fun `emergency contacts require their own official service evidence`() {
        val verified = catalogue.byMapKey.values.map { it.essentials.emergency }
            .filter { it.provenance?.state == FactState.VERIFIED }
        assertEquals(257, verified.size)
        for (key in listOf("ABKHAZIA", "JAN_MAYEN", "SOUTH_OSSETIA", "TKL", "TRANSNISTRIA")) {
            val emergency = catalogue.byMapKey[key]!!.essentials.emergency
            assertEquals(FactState.UNKNOWN, emergency.provenance?.state)
            assertTrue(listOf(emergency.general, emergency.police, emergency.fire, emergency.ambulance).all { it == null })
        }
        assertEquals(TapWaterVerdict.UNKNOWN, catalogue.byMapKey["TRISTAN_DA_CUNHA"]!!.essentials.tapWater.verdict)
        assertEquals(FactState.ESTIMATED, catalogue.byMapKey["SOUTH_OSSETIA"]!!.essentials.power.provenance!!.state)
        val notApplicable = catalogue.byMapKey.values.map { it.essentials.emergency }
            .filter { it.provenance?.state == FactState.NOT_APPLICABLE }
        assertEquals(7, notApplicable.size)
        assertTrue(verified.all { it.provenance?.sourceUrl?.startsWith("https://") == true && it.reviewDue != null })
        assertEquals("112", catalogue.byMapKey["POL"]!!.essentials.emergency.general)
        assertEquals("999", catalogue.byMapKey["BGD"]!!.essentials.emergency.general)
        val switzerland = catalogue.byMapKey["CHE"]!!.essentials.emergency
        assertEquals("112", switzerland.general)
        assertEquals("117", switzerland.police)
        assertEquals("144", switzerland.ambulance)
        assertEquals("118", switzerland.fire)
        val uae = catalogue.byMapKey["ARE"]!!.essentials.emergency
        assertNull(uae.general)
        assertEquals("999", uae.police)
        assertEquals("998", uae.ambulance)
        assertEquals("997", uae.fire)
        val japan = catalogue.byMapKey["JPN"]!!.essentials.emergency
        assertNull(japan.general)
        assertEquals("110", japan.police)
        assertEquals("119", japan.fire)
        assertEquals("119", japan.ambulance)
        val fiji = catalogue.byMapKey["FJI"]!!.essentials.emergency
        assertEquals(FactState.VERIFIED, fiji.provenance?.state)
        assertEquals("917", fiji.police)
        assertEquals("911", fiji.ambulance)
        assertEquals("910", fiji.fire)
        val prk = catalogue.byMapKey["PRK"]!!.essentials.emergency
        assertEquals(FactState.UNKNOWN, prk.provenance?.state)
        assertTrue(listOf(prk.general, prk.police, prk.fire, prk.ambulance).all { it == null })
        val comoros = catalogue.byMapKey["COM"]!!.essentials.emergency
        assertEquals(FactState.VERIFIED, comoros.provenance?.state)
        assertEquals("17", comoros.police)
        assertEquals("18", comoros.fire)
        assertNull(comoros.ambulance)
    }

    @Test
    fun `computes accurate global competition rankings across all 270 entries`() {
        val rusArea = catalogue.byMapKey["RUS"]!!.atlas.indicators.first { it.metricKey == "area_total_km2" }
        assertEquals(1, rusArea.worldRank)

        val vatArea = catalogue.byMapKey["VAT"]!!.atlas.indicators.first { it.metricKey == "area_total_km2" }
        assertEquals(1, vatArea.worldReverseRank)

        // China and Nepal tie at 8,848 m (Everest) -> both rank #1
        val chnHigh = catalogue.byMapKey["CHN"]!!.atlas.indicators.first { it.metricKey == "highest_point_m" }
        val nplHigh = catalogue.byMapKey["NPL"]!!.atlas.indicators.first { it.metricKey == "highest_point_m" }
        assertEquals(1, chnHigh.worldRank)
        assertEquals(1, nplHigh.worldRank)
    }

    @Test
    fun `entry source leads do not become verified travel advice`() {
        val rules = catalogue.byMapKey.values.flatMap { it.essentials.entryRules }
        val unresolved = rules.filter { it.officialPortalUrl?.startsWith("https://odyseusz.gov.pl/") == true }
        assertTrue(unresolved.isNotEmpty())
        for (rule in unresolved) {
            assertEquals(EntryOutcome.UNKNOWN, rule.outcome)
            assertEquals(FactState.UNKNOWN, rule.provenance!!.state)
            assertNull(rule.provenance!!.reviewedAt)
            assertNull(rule.reviewDue)
            assertNull(rule.stayLimitDays)
            assertNull(rule.minValidityMonths)
            val actual = io.tripventory.shared.countryprofile.CountryEssentialsEvaluators
                .evaluateEntryRule(listOf(rule), "PL", "2026-12-25")
            assertEquals(EntryOutcome.UNKNOWN, actual.outcome)
            assertEquals(rule.officialPortalUrl, actual.officialPortalUrl)
        }
        fun entry(key: String) = catalogue.byMapKey.getValue(key).essentials.entryRules.single()
        assertEquals(180, entry("QAT").rollingWindowDays)
        assertNull(entry("MEX").minValidityMonths)
        assertEquals(180, entry("MEX").stayLimitDays)
        assertEquals("from entry", entry("VNM").validityReferenceEvent)
        assertEquals(EntryOutcome.PASSPORT_E_VISA, entry("RUS").outcome)
        assertEquals(30, entry("RUS").stayLimitDays)
        assertEquals(EntryOutcome.VISA_ON_ARRIVAL, entry("TZA").outcome)
        assertEquals(1, entry("TZA").blankPagesRequired)
        assertNull(entry("TZA").stayLimitDays)
        assertEquals(true, entry("TZA").onwardProofRequired)
        for (key in listOf("THA", "OMN", "PHL")) assertEquals(true, entry(key).onwardProofRequired)
        assertEquals("https://portal.gov.gy/services/SVC-A59EC2", entry("GUY").mfaUrl)
        val korea = entry("KOR")
        assertEquals(EntryOutcome.PASSPORT_VISA_FREE, io.tripventory.shared.countryprofile.CountryEssentialsEvaluators
            .evaluateEntryRule(listOf(korea), "PL", "2026-12-31").outcome)
        assertEquals(EntryOutcome.UNKNOWN, io.tripventory.shared.countryprofile.CountryEssentialsEvaluators
            .evaluateEntryRule(listOf(korea), "PL", "2027-01-01").outcome)
    }

    @Test
    fun `emergency dispatch and water scope follow dedicated service sources`() {
        fun emergency(key: String) = catalogue.byMapKey.getValue(key).essentials.emergency
        fun numbers(key: String) = emergency(key).let { listOf(it.general, it.police, it.ambulance, it.fire) }
        assertEquals(listOf(null, "100", "911", "911"), numbers("ABW"))
        assertEquals(listOf(null, "984 0141", null, null), numbers("PCN"))
        assertEquals(listOf("999", null, null, null), numbers("COK"))
        assertEquals(listOf("999", null, null, null), numbers("NIU"))
        assertEquals(listOf(null, "911", "999", "000"), numbers("TUV"))
        assertEquals(listOf(null, "110", "119", "119"), numbers("TWN"))
        assertEquals(listOf(null, "10111", "10177", "10177"), numbers("ZAF"))
        assertEquals(listOf(null, "102", "103", "101"), numbers("BLR"))
        assertEquals(listOf("112", null, null, null), numbers("GRL"))
        assertTrue(emergency("PCN").provenance!!.sourceUrl!!.contains("pitcairn-island/getting-help"))
        assertEquals(TapWaterVerdict.BOIL_FIRST, catalogue.byMapKey.getValue("TUV").essentials.tapWater.verdict)
        for (key in listOf("VIR", "SJM", "SVALBARD")) {
            assertEquals(TapWaterVerdict.CHECK_LOCAL_NOTICE, catalogue.byMapKey.getValue(key).essentials.tapWater.verdict)
        }
        for (key in listOf("ABW", "ARE", "LUX")) {
            assertEquals(TapWaterVerdict.SAFE_TO_DRINK, catalogue.byMapKey.getValue(key).essentials.tapWater.verdict)
        }
    }

    @Test
    fun `keeps closed reserves honest and enforces official-evidence entry and water rules`() {
        val vat = catalogue.byMapKey["VAT"]!!
        assertEquals(FactState.VERIFIED, vat.score.state)
        assertTrue(vat.score.singleIconFloorApplied)

        val isl = catalogue.byMapKey["ISL"]!!
        assertNotNull(isl.score.total)
        assertEquals(4, isl.score.recommendedDaysMin)
        assertEquals(14, isl.score.recommendedDaysMax)
        // English source remains canonical; shipped Polish editorial copy is locale-specific.
        assertEquals(isl.headline, catalogue.headline(isl, "en-US"))
        assertEquals(isl.headline, catalogue.headline(isl, null))
        assertEquals(
            "Przejedź obwodnicą Islandii wśród wodospadów, plaż z czarnym piaskiem i lodowców.",
            catalogue.headline(isl, "pl-PL"),
        )
        assertEquals(catalogue.headline(isl, "pl-PL"), catalogue.headline(isl, "pl"))
        val localizedIceland = catalogue.localize(isl, "pl-PL")
        assertEquals(catalogue.headline(isl, "pl-PL"), localizedIceland.headline)
        assertTrue(!localizedIceland.machineTranslated)
        assertTrue(catalogue.byMapKey.values.flatMap { it.essentials.currencies }
            .all { io.tripventory.shared.countryprofile.SupportedFiatCurrencies.isSupported(it.code) })
        assertEquals(TapWaterVerdict.SAFE_TO_DRINK, isl.essentials.tapWater.verdict)

        val abw = catalogue.byMapKey["ABW"]!!
        assertEquals("AWG", abw.essentials.currencies.first().code)
        assertEquals(DrivingSide.RIGHT, abw.essentials.driving.side)
        assertEquals(FactState.VERIFIED, abw.score.state)
        assertNotNull(abw.score.total)

        // Closed uninhabited reserves have NOT_APPLICABLE scores
        for (key in closedReserves) {
            val e = catalogue.byMapKey[key]!!
            assertEquals(FactState.NOT_APPLICABLE, e.score.state, "$key score must be NOT_APPLICABLE")
            assertNull(e.score.total)
        }

        // Uninhabited territories never claim SAFE_TO_DRINK; unverified legal rules stay unknown
        for (key in uninhabited) {
            val e = catalogue.byMapKey[key]!!
            assertNotEquals(TapWaterVerdict.SAFE_TO_DRINK, e.essentials.tapWater.verdict, "$key must not claim SAFE_TO_DRINK")
            assertEquals(EntryOutcome.UNKNOWN, e.essentials.entryRules.first().outcome, "$key entry rule needs direct authority evidence")
        }

        // EU citizens do not have a Schengen third-country 90/180 visa limit.
        val france = catalogue.byMapKey["FRA"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.ID_ONLY_OR_PASSPORT, france.outcome)
        assertNull(france.rollingWindowDays)
        assertNull(france.stayLimitDays)
        assertTrue(france.officialPortalUrl!!.contains("europa.eu"))
        val janMayen = catalogue.byMapKey["JAN_MAYEN"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.RESTRICTED_OR_SPECIAL_PERMIT, janMayen.outcome)
        assertNull(janMayen.nationalIdAccepted)
        assertNull(janMayen.passportAccepted)
        assertNull(janMayen.stayLimitDays)
        assertTrue(janMayen.officialPortalUrl!!.contains("jan.mayen.no"))
        val newCaledonia = catalogue.byMapKey["NCL"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.ID_ONLY_OR_PASSPORT, newCaledonia.outcome)
        assertNull(newCaledonia.stayLimitMonths)
        assertTrue(newCaledonia.officialPortalUrl!!.contains("nouvelle-caledonie.gouv.fr"))
        for (key in listOf("GNQ", "LBR")) {
            val rule = catalogue.byMapKey[key]!!.essentials.entryRules.first()
            assertEquals(EntryOutcome.UNKNOWN, rule.outcome)
            assertNull(rule.stayLimitDays)
            assertNull(rule.minValidityMonths)
        }
        val japan = catalogue.byMapKey["JPN"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.PASSPORT_VISA_FREE, japan.outcome)
        assertEquals(90, japan.stayLimitDays)

        val uk = catalogue.byMapKey["GBR"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.PASSPORT_ETA, uk.outcome)
        assertEquals(6, uk.stayLimitMonths)
        assertNull(uk.stayLimitDays)
        val montenegro = catalogue.byMapKey["MNE"]!!.essentials.entryRules.first()
        assertEquals(30, montenegro.nationalIdStayLimitDays)
        assertEquals(90, montenegro.stayLimitDays)
        assertEquals("MONTENEGRO_ID", montenegro.caveatKey)
        val canada = catalogue.byMapKey["CAN"]!!.essentials.entryRules.first()
        assertEquals("CANADA_TRANSPORT", canada.caveatKey)
        assertEquals("2027-01-23", canada.reviewDue)
        val bangladesh = catalogue.byMapKey["BGD"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.VISA_ON_ARRIVAL, bangladesh.outcome)
        assertEquals("BANGLADESH_DAC", bangladesh.caveatKey)
        assertEquals(30, bangladesh.stayLimitDays)
        assertEquals(6, bangladesh.minValidityMonths)
        assertTrue(bangladesh.onwardProofRequired == true)
        assertTrue(bangladesh.mfaUrl!!.contains("paris.mofa.gov.bd"))
        val japanPower = catalogue.byMapKey["JPN"]!!.essentials.power
        assertEquals(50, japanPower.frequencyHz)
        assertEquals(60, japanPower.additionalFrequencyHz)
        assertEquals(FactState.VERIFIED, japanPower.provenance!!.state)
        val liberiaPower = catalogue.byMapKey["LBR"]!!.essentials.power
        assertEquals(60, liberiaPower.frequencyHz)
        assertEquals(50, liberiaPower.additionalFrequencyHz)
        assertEquals(FactState.VERIFIED, liberiaPower.provenance!!.state)
        val angolaEntry = catalogue.byMapKey["AGO"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.PASSPORT_VISA_FREE, angolaEntry.outcome)
        assertEquals(30, angolaEntry.stayLimitDays)
        assertNull(angolaEntry.rollingWindowDays)
        assertEquals("ANGOLA_ANNUAL", angolaEntry.caveatKey)
        assertTrue(angolaEntry.officialPortalUrl!!.contains("governo.gov.ao"))
        val grenadaEmergency = catalogue.byMapKey["GRD"]!!.essentials.emergency
        assertEquals("911", grenadaEmergency.police)
        assertNull(grenadaEmergency.ambulance)
        assertTrue(grenadaEmergency.provenance!!.sourceUrl!!.contains("grenada/getting-help"))
        val uaeEntry = catalogue.byMapKey["ARE"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.PASSPORT_VISA_FREE, uaeEntry.outcome)
        assertEquals(false, uaeEntry.nationalIdAccepted)
        assertEquals(true, uaeEntry.passportAccepted)
        assertEquals(false, uaeEntry.temporaryPassportAccepted)
        assertEquals(6, uaeEntry.minValidityMonths)
        assertEquals("at entry", uaeEntry.validityReferenceEvent)
        assertEquals(90, uaeEntry.stayLimitDays)
        assertEquals(180, uaeEntry.rollingWindowDays)
        assertEquals("https://www.gov.pl/web/zea/praca-i-pobyt", uaeEntry.officialPortalUrl)
        assertTrue(uaeEntry.mfaUrl!!.contains("mofa.gov.ae"))
        val brazil = catalogue.byMapKey["BRA"]!!.essentials.entryRules.first()
        assertEquals(EntryOutcome.UNKNOWN, brazil.outcome)
        assertNull(brazil.stayLimitDays)
        assertNull(brazil.temporaryPassportAccepted)
        assertTrue(brazil.officialPortalUrl!!.contains("odyseusz.gov.pl"))
        assertEquals(TapWaterVerdict.BOTTLED_ONLY, catalogue.byMapKey["CHN"]!!.essentials.tapWater.verdict)
        val thailand = catalogue.byMapKey["THA"]!!
        assertEquals(EntryOutcome.PASSPORT_VISA_FREE, thailand.essentials.entryRules.first().outcome)
        assertEquals(30, thailand.essentials.entryRules.first().stayLimitDays)
        assertEquals(TapWaterVerdict.BOTTLED_ONLY, thailand.essentials.tapWater.verdict)
        assertEquals("191", thailand.essentials.emergency.police)
        assertEquals("1669", thailand.essentials.emergency.ambulance)
        val korea = catalogue.byMapKey["KOR"]!!
        assertEquals(EntryOutcome.PASSPORT_VISA_FREE, korea.essentials.entryRules.first().outcome)
        assertEquals(TapWaterVerdict.SAFE_TO_DRINK, korea.essentials.tapWater.verdict)
        assertEquals(60, korea.essentials.power.frequencyHz)
        assertEquals(FactState.VERIFIED, korea.essentials.power.provenance!!.state)
        val southAfrica = catalogue.byMapKey["ZAF"]!!
        assertEquals(FactState.VERIFIED, southAfrica.essentials.power.provenance!!.state)
        assertEquals("10111", southAfrica.essentials.emergency.police)
        assertEquals(EntryOutcome.PASSPORT_VISA_FREE, catalogue.byMapKey["MNG"]!!.essentials.entryRules.first().outcome)
        assertEquals(FactState.ESTIMATED, abw.essentials.power.provenance!!.state)
        assertEquals(FactState.ESTIMATED, catalogue.byMapKey["IOT"]!!.essentials.power.provenance!!.state)
        // Disputed territories keep PL entry honestly UNKNOWN
        for (key in listOf("ABKHAZIA", "SOUTH_OSSETIA", "TRANSNISTRIA", "SOMALILAND", "NORTHERN_CYPRUS", "ESH")) {
            val e = catalogue.byMapKey[key]!!
            assertEquals(EntryOutcome.UNKNOWN, e.essentials.entryRules.first().outcome, "$key disputed entry must be UNKNOWN")
        }

        // Svalbard astronomical daylight produces genuine midnight sun and polar night
        val svalbard = catalogue.byMapKey["SVALBARD"]!!
        assertEquals(24.0, svalbard.seasonality.first { it.month == 6 }.daylightHours)
        assertEquals(0.0, svalbard.seasonality.first { it.month == 12 }.daylightHours)
    }

    @Test
    fun `joins real repo sight highlights, v04 seed ratings, and airport passenger figures`() {
        val pol = catalogue.byMapKey["POL"]!!
        assertTrue(pol.highlights.isNotEmpty(), "POL should have real highlights")
        assertTrue(pol.highlights.any { it.rating != null }, "POL should include v0.4 rated sights")
        assertTrue(pol.score.count90Plus >= 1, "POL should count rated 9+ sights")

        val ita = catalogue.byMapKey["ITA"]!!
        assertTrue(ita.highlights.any { it.title.contains("Colosseum", ignoreCase = true) })

        val jpn = catalogue.byMapKey["JPN"]!!
        assertTrue(jpn.highlights.isNotEmpty())

        assertTrue(catalogue.passengersByIata.size > 1000, "Expected airport passenger lookup map")
    }
}
