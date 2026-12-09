package io.tripventory.countries.application

import io.tripventory.shared.resources.Utf8Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConstituentAirportRulesTest {
    private val rules = ConstituentAirportRules.load()

    private fun resolve(iso2: String?, iata: String? = null, icao: String? = null, ident: String? = null) =
        rules.constituentMapKey(iso2, AirportIdentifiers(iata, icao, ident))

    @Test
    fun theUkAirportsOfEachNationLandInTheirConstituent() {
        assertEquals("ENGLAND", resolve("GB", "LHR", "EGLL"))
        assertEquals("ENGLAND", resolve("GB", "MAN", "EGCC"))
        assertEquals("SCOTLAND", resolve("GB", "EDI", "EGPH"))
        assertEquals("SCOTLAND", resolve("GB", "SYY", "EGPO"))
        assertEquals("SCOTLAND", resolve("GB", icao = null, ident = "EGEC")) // Campbeltown, matched on the OurAirports ident alone
        assertEquals("NORTHERN_IRELAND", resolve("GB", "BFS", "EGAA"))
        assertEquals("WALES", resolve("GB", "CWL", "EGFF"))
        assertEquals("WALES", resolve("GB", icao = "EGOV")) // exact ICAO rule beats the English default
        assertEquals("WALES", resolve("GB", icao = "EGCK")) // an EGC.. field that is nevertheless Welsh
    }

    @Test
    fun anUnlistedUkAirportDefaultsToEnglandAndAMissingCodeStillResolves() {
        assertEquals("ENGLAND", resolve("GB", "XYZ", "EGZZ"))
        assertEquals("ENGLAND", resolve("gb", null, null, null))
    }

    @Test
    fun theIsoExpandedAirportsLandInTheirIslandUnit() {
        assertEquals("BONAIRE", resolve("BQ", "BON", "TNCB"))
        assertEquals("SABA", resolve("BQ", "SAB", "TNCS"))
        assertEquals("SINT_EUSTATIUS", resolve("BQ", "EUX", "TNCE"))
        assertEquals("GUERNSEY_ISLAND", resolve("GG", "GCI", "EGJB"))
        assertEquals("ALDERNEY", resolve("GG", "ACI", "EGJA"))
        assertEquals("SAINT_HELENA_ISLAND", resolve("SH", "HLE", "FHSH"))
        assertEquals("ASCENSION_ISLAND", resolve("SH", "ASI", "FHAW"))
        assertEquals("SVALBARD", resolve("SJ", "LYR", "ENSB"))
        assertEquals("JAN_MAYEN", resolve("SJ", null, "ENJA"))
    }

    @Test
    fun countriesWithoutRulesAndUnmatchedBqAirportsHaveNoConstituent() {
        assertNull(resolve("DE", "FRA", "EDDF"))
        assertNull(resolve("BQ", "ZZZ", "TNCX")) // BQ has no default: an unknown airfield stays on the ISO country
        assertNull(resolve(null, "LHR", "EGLL"))
    }

    @Test
    fun theLongestPrefixWinsAndExactCodesBeatPrefixes() {
        val custom = ConstituentAirportRules.parse(
            "iso_country\tmatch_type\tmatch_value\tconstituent_map_key\n" +
                "GB\tICAO_PREFIX\tEG\tENGLAND\nGB\tICAO_PREFIX\tEGP\tSCOTLAND\nGB\tICAO\tEGPX\tWALES\nGB\tIATA\tABC\tNORTHERN_IRELAND\n"
        )
        assertEquals("SCOTLAND", custom.constituentMapKey("GB", AirportIdentifiers(null, "EGPH", null)))
        assertEquals("ENGLAND", custom.constituentMapKey("GB", AirportIdentifiers(null, "EGLL", null)))
        assertEquals("WALES", custom.constituentMapKey("GB", AirportIdentifiers(null, "EGPX", null)))
        assertEquals("NORTHERN_IRELAND", custom.constituentMapKey("GB", AirportIdentifiers("ABC", "EGPH", null)))
    }

    @Test
    fun malformedRulesAreRejected() {
        val header = "iso_country\tmatch_type\tmatch_value\tconstituent_map_key\n"
        assertFailsWith<IllegalArgumentException> { ConstituentAirportRules.parse("GB\tDEFAULT\t*\tENGLAND\n") } // no header
        assertFailsWith<IllegalArgumentException> { ConstituentAirportRules.parse(header + "GB\tDEFAULT\t*\n") } // missing column
        assertFailsWith<IllegalArgumentException> { ConstituentAirportRules.parse(header + "GBR\tDEFAULT\t*\tENGLAND\n") }
        assertFailsWith<IllegalArgumentException> { ConstituentAirportRules.parse(header + "GB\tREGEX\tEG.*\tENGLAND\n") }
        assertFailsWith<IllegalArgumentException> { ConstituentAirportRules.parse(header + "GB\tDEFAULT\tEGLL\tENGLAND\n") }
        assertFailsWith<IllegalArgumentException> { ConstituentAirportRules.parse(header + "GB\tICAO\tegll\tENGLAND\n") }
        assertFailsWith<IllegalArgumentException> { ConstituentAirportRules.parse(header + "GB\tDEFAULT\t*\tENGLAND\nGB\tDEFAULT\t*\tWALES\n") }
    }

    @Test
    fun everyShippedConstituentIsACatalogueTerritory() {
        val english = Utf8Properties.parseStrict(
            requireNotNull(javaClass.classLoader.getResourceAsStream("catalogue/territories-i18n/en.properties")).use { String(it.readBytes(), Charsets.UTF_8) }
        )
        assertEquals(emptySet(), rules.constituentMapKeys - english.keys)
        assertEquals(setOf("BQ", "GB", "GG", "SH", "SJ"), rules.isoCodes)
        assertTrue(rules.constituentMapKeys.containsAll(listOf("ENGLAND", "SCOTLAND", "WALES", "NORTHERN_IRELAND", "BONAIRE", "SABA", "SVALBARD")))
    }
}
