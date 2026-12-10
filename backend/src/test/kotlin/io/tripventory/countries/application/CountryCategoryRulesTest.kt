package io.tripventory.countries.application

import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CountryCategoryRulesTest {
    @Test
    fun `country settings expose separate UN ISO UK expanded de facto and disputed definitions`() {
        val v14 = requireNotNull(javaClass.classLoader.getResource("db/migration/V14__country_definitions_flags_and_progress.sql")).readText()
        val v16 = requireNotNull(javaClass.classLoader.getResource("db/migration/V16__country_definitions_expanded_disputed_and_user_policy.sql")).readText()
        val definitions = listOf(
            "UN_MEMBER_STATE", "UN_OBSERVER_STATE", "SOVEREIGN_STATE", "ISO_3166_1_ENTITY",
            "UK_CONSTITUENT_COUNTRY", "ISO_EXPANDED", "DEPENDENT_TERRITORY", "DE_FACTO_ENTITY",
            "DISPUTED_AREA", "SPECIAL_AREA", "CROWN_DEPENDENCY", "ASSOCIATED_STATE",
            "SPECIAL_ADMINISTRATIVE_REGION"
        )
        definitions.forEach { code ->
            assertTrue(v14.contains("'$code'") || v16.contains("'$code'"), "Missing category toggle $code")
        }
        assertTrue(v14.contains("user_country_category_preference"), "Category toggles must be saved per user")
    }

    @Test
    fun `UN definition contains 193 member states and observer states are separate`() {
        assertEquals(193, CountryCategoryRules.unMemberStateCount())
        assertTrue("UN_OBSERVER_STATE" in CountryCategoryRules.categoryCodes("VA"))
        assertTrue("UN_OBSERVER_STATE" in CountryCategoryRules.categoryCodes("PS"))
        assertFalse("UN_MEMBER_STATE" in CountryCategoryRules.categoryCodes("VA"))
        assertFalse("UN_MEMBER_STATE" in CountryCategoryRules.categoryCodes("PS"))
    }

    @Test
    fun `Montserrat is ISO coded and dependent`() {
        assertTrue(setOf("ISO_3166_1_ENTITY", "DEPENDENT_TERRITORY").all { it in CountryCategoryRules.categoryCodes("MS") })
        assertEquals("DEPENDENT_TERRITORY", CountryCategoryRules.unitKind("MS"))
    }

    @Test
    fun `Antarctica is an ISO territory and a special area`() {
        assertEquals(listOf("ISO_3166_1_ENTITY", "SPECIAL_AREA"), CountryCategoryRules.categoryCodes("AQ").filter { it == "ISO_3166_1_ENTITY" || it == "SPECIAL_AREA" })
    }

    @Test
    fun `GeoNames Kosovo pseudo-code is not mislabelled as ISO`() {
        val codes = CountryCategoryRules.categoryCodes("XK")
        assertFalse("ISO_3166_1_ENTITY" in codes)
        assertFalse("UN_MEMBER_STATE" in codes)
        assertTrue("DE_FACTO_ENTITY" in codes)
        assertTrue("DE_FACTO_KOSOVO" in codes)
        assertTrue("DE_FACTO_TAIWAN" in CountryCategoryRules.categoryCodes("TW"))
        assertTrue("DISPUTED_AREA" in codes)
    }

    @Test
    fun `special ISO relationships remain selectable as independent definitions`() {
        assertTrue("DEPENDENT_TERRITORY" in CountryCategoryRules.categoryCodes("BL"))
        assertTrue("CROWN_DEPENDENCY" in CountryCategoryRules.categoryCodes("GG"))
        assertTrue("ASSOCIATED_STATE" in CountryCategoryRules.categoryCodes("CK"))
        assertTrue("ASSOCIATED_STATE" in CountryCategoryRules.categoryCodes("NU"))
        assertTrue("SPECIAL_ADMINISTRATIVE_REGION" in CountryCategoryRules.categoryCodes("HK"))
        assertTrue("SPECIAL_ADMINISTRATIVE_REGION" in CountryCategoryRules.categoryCodes("MO"))
        assertEquals("OTHER", CountryCategoryRules.unitKind("CK"))
    }

    @Test
    fun `curated non-ISO territories have dedicated catalogue names and flag keys`() {
        val migration = requireNotNull(javaClass.classLoader.getResource("db/migration/V14__country_definitions_flags_and_progress.sql"))
            .readText()
        listOf("NORTHERN_CYPRUS", "TRANSNISTRIA", "SABA", "KOSOVO", "SOMALILAND").forEach { key ->
            assertTrue(migration.contains("'$key', '$key'"), "Missing flag asset key for $key")
        }
        assertTrue(migration.contains("'10000000-0000-4000-8000-000000000004', 'DEPENDENT_TERRITORY'"))
        assertTrue(migration.contains("'10000000-0000-4000-8000-000000000007', 'SPECIAL_AREA'"))
    }

    @Test
    fun `visits to Saba and Transnistria are attributed to their own catalogue entities`() {
        assertEquals(
            "SABA",
            CountryCategoryRules.specialTerritoryForPopulatedPlace("BQ", "SB", 3513083L, 17.62864, -63.23136)
        )
        assertEquals(
            "TRANSNISTRIA",
            CountryCategoryRules.specialTerritoryForPopulatedPlace("MD", "58", 617239L, 46.84275, 29.62840)
        )
    }

    @Test
    fun `GeoNames Kosovo populated places are always attributed to the curated Kosovo entity`() {
        assertEquals(
            "KOSOVO",
            CountryCategoryRules.specialTerritoryForPopulatedPlace("XK", null, 0L, 42.6629, 21.1655)
        )
    }

    @Test
    fun `Somaliland populated places are attributed to its curated territory`() {
        assertEquals(
            "SOMALILAND",
            CountryCategoryRules.specialTerritoryForPopulatedPlace("SO", "06", 0L, 9.56, 44.06)
        )
        assertEquals(
            null,
            CountryCategoryRules.specialTerritoryForPopulatedPlace("SO", "06", 0L, -1.68, 41.58)
        )
    }

    @Test
    fun `Somaliland is independently selectable as de facto and disputed`() {
        val migration = requireNotNull(javaClass.classLoader.getResource("db/migration/V18__classify_somaliland_as_disputed.sql")).readText()
        assertTrue(migration.contains("DISPUTED_AREA"))
        assertTrue(migration.contains("10000000-0000-4000-8000-000000000009"))
    }

    @Test
    fun `North Cyprus city coordinates are attributed separately while Nicosia remains ambiguous`() {
        assertEquals(
            "NORTHERN_CYPRUS",
            CountryCategoryRules.specialTerritoryForPopulatedPlace("CY", "02", 146412L, 35.33634, 33.31729)
        )
        assertEquals(
            null,
            CountryCategoryRules.specialTerritoryForPopulatedPlace("CY", "04", 146268L, 35.17284, 33.35397)
        )
    }

    @Test
    fun `one visited territory in several enabled definitions counts once`() {
        val country = CountryItem(
            geoEntityId = UUID.fromString("10000000-0000-4000-8000-000000000001"),
            name = "Montserrat", isoAlpha2 = "MS", isoAlpha3 = "MSR", mapKey = "MSR",
            flagEmoji = "🇲🇸", flagAssetKey = null, mapLatitude = 16.7, mapLongitude = -62.2,
            categoryCodes = listOf("ISO_3166_1_ENTITY", "DEPENDENT_TERRITORY"),
            visited = true, lastVisitedOn = "2026-01-01"
        )
        assertEquals(1, CountryCategoryRules.uniqueVisitedCount(listOf(country), setOf("ISO_3166_1_ENTITY", "DEPENDENT_TERRITORY")))
        assertEquals(0, CountryCategoryRules.uniqueVisitedCount(listOf(country), setOf("UN_MEMBER_STATE")))
    }

    @Test
    fun `UK constituent parts and composite ISO parts are separately attributed`() {
        assertEquals("ENGLAND", CountryCategoryRules.specialTerritoryForPopulatedPlace("GB", "ENG", 1L, 52.0, -1.5))
        assertEquals("SCOTLAND", CountryCategoryRules.specialTerritoryForPopulatedPlace("GB", "SCT", 2L, 56.0, -4.0))
        assertEquals("WALES", CountryCategoryRules.specialTerritoryForPopulatedPlace("GB", "WLS", 3L, 52.3, -3.7))
        assertEquals("NORTHERN_IRELAND", CountryCategoryRules.specialTerritoryForPopulatedPlace("GB", "NIR", 4L, 54.6, -6.7))
        assertEquals("BONAIRE", CountryCategoryRules.specialTerritoryForPopulatedPlace("BQ", "BO", 5L, 12.16, -68.28))
        assertEquals("SINT_EUSTATIUS", CountryCategoryRules.specialTerritoryForPopulatedPlace("BQ", "SE", 6L, 17.49, -62.98))
        assertEquals("SABA", CountryCategoryRules.specialTerritoryForPopulatedPlace("BQ", "SB", 7L, 17.63, -63.23))
        assertEquals("GUERNSEY_ISLAND", CountryCategoryRules.specialTerritoryForPopulatedPlace("GG", "00", 8L, 49.454, -2.576))
        assertEquals("ALDERNEY", CountryCategoryRules.specialTerritoryForPopulatedPlace("GG", "00", 9L, 49.71, -2.20))
        assertEquals("SARK", CountryCategoryRules.specialTerritoryForPopulatedPlace("GG", "00", 10L, 49.43, -2.36))
        assertEquals("SAINT_HELENA_ISLAND", CountryCategoryRules.specialTerritoryForPopulatedPlace("SH", "00", 11L, -15.965, -5.708))
        assertEquals("ASCENSION_ISLAND", CountryCategoryRules.specialTerritoryForPopulatedPlace("SH", "00", 12L, -7.95, -14.36))
        assertEquals("TRISTAN_DA_CUNHA", CountryCategoryRules.specialTerritoryForPopulatedPlace("SH", "00", 13L, -37.10, -12.28))
        assertEquals("SVALBARD", CountryCategoryRules.specialTerritoryForPopulatedPlace("SJ", "21", 14L, 78.20, 15.60))
        assertEquals("JAN_MAYEN", CountryCategoryRules.specialTerritoryForPopulatedPlace("SJ", "22", 15L, 70.99, -8.53))
    }

    @Test
    fun `Abkhazia and South Ossetia are explicit de facto and disputed entries`() {
        assertEquals("ABKHAZIA", CountryCategoryRules.specialTerritoryForPopulatedPlace("GE", "02", 16L, 43.00, 41.02))
        assertEquals("SOUTH_OSSETIA", CountryCategoryRules.specialTerritoryForPopulatedPlace("GE", "Shida Kartli", 17L, 42.23, 43.97))
        val migration = requireNotNull(javaClass.classLoader.getResource("db/migration/V16__country_definitions_expanded_disputed_and_user_policy.sql")).readText()
        assertTrue("'ABKHAZIA', 'ABKHAZIA'" in migration)
        assertTrue("'SOUTH_OSSETIA', 'SOUTH_OSSETIA'" in migration)
    }

    @Test
    fun `Western Sahara has a city visit policy and Dakhla does not require a drive-through`() {
        val migration = requireNotNull(javaClass.classLoader.getResource("db/migration/V16__country_definitions_expanded_disputed_and_user_policy.sql")).readText()
        assertTrue(migration.contains("count_western_sahara_city_visits BOOLEAN NOT NULL DEFAULT TRUE"))
        assertTrue(migration.contains("A city stop is an explicit visit"))
        assertTrue(migration.contains("flag_asset_key = 'WESTERN_SAHARA'"))
        assertTrue("ISO_3166_1_ENTITY" in CountryCategoryRules.categoryCodes("EH"))
        assertTrue("DISPUTED_AREA" in CountryCategoryRules.categoryCodes("EH"))
    }

    @Test
    fun `UK constituent and ISO expanded definitions are separate selectable categories`() {
        val migration = requireNotNull(javaClass.classLoader.getResource("db/migration/V16__country_definitions_expanded_disputed_and_user_policy.sql")).readText()
        assertTrue(migration.contains("'UK_CONSTITUENT_COUNTRY'"))
        assertTrue(migration.contains("'ISO_EXPANDED'"))
        val expanded = requireNotNull(javaClass.classLoader.getResource("db/migration/V17__iso_expanded_guernsey_and_saint_helena.sql")).readText()
        assertTrue(expanded.contains("'GUERNSEY_ISLAND'"))
        assertTrue(expanded.contains("'SAINT_HELENA_ISLAND'"))
        assertTrue("CROWN_DEPENDENCY" in CountryCategoryRules.categoryCodes("JE"))
        assertTrue("CROWN_DEPENDENCY" in CountryCategoryRules.categoryCodes("GG"))
        assertTrue("CROWN_DEPENDENCY" in CountryCategoryRules.categoryCodes("IM"))
        assertTrue("ISO_3166_1_ENTITY" in CountryCategoryRules.categoryCodes("JE"))
        assertTrue("ISO_3166_1_ENTITY" in CountryCategoryRules.categoryCodes("GG"))
    }

    @Test
    fun `all requested disputed and Crown Dependency entities have explicit catalogue entries and flags`() {
        val v14 = requireNotNull(javaClass.classLoader.getResource("db/migration/V14__country_definitions_flags_and_progress.sql")).readText()
        val v16 = requireNotNull(javaClass.classLoader.getResource("db/migration/V16__country_definitions_expanded_disputed_and_user_policy.sql")).readText()
        val v17 = requireNotNull(javaClass.classLoader.getResource("db/migration/V17__iso_expanded_guernsey_and_saint_helena.sql")).readText()
        val v18 = requireNotNull(javaClass.classLoader.getResource("db/migration/V18__classify_somaliland_as_disputed.sql")).readText()
        listOf("NORTHERN_CYPRUS", "TRANSNISTRIA", "SABA", "KOSOVO", "SOMALILAND").forEach { key ->
            assertTrue(v14.contains("'$key', '$key'"), "Missing bundled flag for $key")
        }
        listOf("ABKHAZIA", "SOUTH_OSSETIA", "BONAIRE", "SINT_EUSTATIUS").forEach { key ->
            assertTrue(v16.contains("'$key', '$key'"), "Missing bundled flag for $key")
        }
        listOf(
            "ALDERNEY" to "GUERNSEY", "SARK" to "GUERNSEY",
            "ASCENSION_ISLAND" to "SAINT_HELENA", "TRISTAN_DA_CUNHA" to "SAINT_HELENA",
            "SVALBARD" to "NORWAY", "JAN_MAYEN" to "NORWAY"
        ).forEach { (key, flag) ->
            assertTrue(v16.contains("'$key', '$flag'"), "Missing bundled flag for $key")
        }
        listOf("GUERNSEY_ISLAND", "SAINT_HELENA_ISLAND").forEach { key ->
            assertTrue(v17.contains("'$key'"), "Missing ISO Expanded entity $key")
        }
        assertTrue(v17.contains("flag_asset_key = 'ALDERNEY'"))
        assertTrue(v17.contains("flag_asset_key = 'SARK'"))
        assertTrue(v18.contains("WHEN 'JE' THEN 'JERSEY'"))
        assertTrue(v18.contains("WHEN 'IM' THEN 'ISLE_OF_MAN'"))
        assertTrue(v18.contains("WHEN 'GG' THEN 'GUERNSEY'"))
        assertTrue("CROWN_DEPENDENCY" in CountryCategoryRules.categoryCodes("JE"))
        assertTrue("CROWN_DEPENDENCY" in CountryCategoryRules.categoryCodes("GG"))
        assertTrue("CROWN_DEPENDENCY" in CountryCategoryRules.categoryCodes("IM"))
    }

    @Test
    fun `country classification properties and special territory rules json are valid externalized catalogue files`() {
        val propsText = requireNotNull(javaClass.classLoader.getResource("catalogue/country-classifications.properties"))
            .readText(Charsets.UTF_8)
        val parsedProps = io.tripventory.shared.resources.Utf8Properties.parseStrict(propsText)
        assertTrue(parsedProps.containsKey("un.non_member.iso2"))
        assertTrue(parsedProps.containsKey("dependent.iso2"))

        val rulesText = requireNotNull(javaClass.classLoader.getResource("catalogue/special-territory-rules.json"))
            .readText(Charsets.UTF_8)
        val root = tools.jackson.module.kotlin.jacksonObjectMapper().readTree(rulesText)
        assertEquals(1, root.get("schemaVersion").asInt())
        val rules = root.get("rules")
        assertTrue(rules.isArray && rules.size() >= 21, "Expected all curated special territory attribution rules")
        rules.forEach { rule ->
            assertTrue(rule.get("territoryKey").asString().isNotBlank())
            assertTrue(rule.get("countryAlpha2").asString().length == 2)
        }
    }

    @Test
    fun `de facto groups and UK replacement are defined by migration V31`() {
        val v31 = requireNotNull(javaClass.classLoader.getResource("db/migration/V31__de_facto_groups_and_category_replacements.sql")).readText()
        listOf("DE_FACTO_KOSOVO", "DE_FACTO_NORTHERN_CYPRUS", "DE_FACTO_CAUCASUS", "DE_FACTO_TAIWAN", "DE_FACTO_TRANSNISTRIA", "DE_FACTO_SOMALILAND")
            .forEach { assertTrue(v31.contains("'$it'"), "Missing de facto group $it") }
        assertTrue(v31.contains("country_category_replacement") && v31.contains("UK_CONSTITUENT_COUNTRY"))
    }
}
