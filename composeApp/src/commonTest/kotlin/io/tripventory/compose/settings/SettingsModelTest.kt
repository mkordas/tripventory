package io.tripventory.compose.settings

import io.tripventory.compose.countries.CountryCategoryCodes
import io.tripventory.compose.countingUniverseCount
import io.tripventory.shared.api.CountryCategoryProgressDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.domain.AppRoutes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SettingsModelTest {
    @Test
    fun `settings groups match audit order and route slugs`() {
        assertEquals(
            listOf(
                SettingsGroup.ACCOUNT,
                SettingsGroup.TRAVEL_COUNTING,
                SettingsGroup.PERSONAL_FIT,
                SettingsGroup.PRIVACY,
                SettingsGroup.LANGUAGE,
                SettingsGroup.DATA,
                SettingsGroup.ABOUT,
                SettingsGroup.DANGER_ZONE
            ),
            SettingsGroup.entries
        )
        assertEquals(AppRoutes.SETTINGS_GROUPS, SettingsGroup.entries.map { it.slug })
        SettingsGroup.entries.forEach { group ->
            assertEquals(group, SettingsGroup.fromSlug(group.slug))
        }
        assertNull(SettingsGroup.fromSlug(null))
        assertNull(SettingsGroup.fromSlug("unknown"))
    }

    @Test
    fun `parses legal attributions json and degrades cleanly on malformed input`() {
        val sample = """
            {
              "schemaVersion": 1,
              "sources": [
                {
                  "id": "geonames",
                  "name": "GeoNames",
                  "license": "CC BY 4.0",
                  "attribution": "GeoNames",
                  "extraFieldIgnored": true
                }
              ]
            }
        """.trimIndent()
        val parsed = parseAttributionsJson(sample)
        assertEquals(1, parsed.size)
        assertEquals("geonames", parsed.single().id)
        assertEquals("GeoNames", parsed.single().name)
        assertEquals("CC BY 4.0", parsed.single().license)

        assertEquals(emptyList(), parseAttributionsJson("not json"))
    }

    @Test
    fun `countingUniverseCount respects active categories and replacements`() {
        val progress = CountryProgressDto(
            visitedCount = 1,
            categoryProgress = listOf(
                CountryCategoryProgressDto(
                    code = CountryCategoryCodes.UN_MEMBER_STATE,
                    nameKey = "cat.un",
                    descriptionKey = "cat.un.desc",
                    totalCount = 2,
                    visitedCount = 1,
                    included = true
                ),
                CountryCategoryProgressDto(
                    code = CountryCategoryCodes.UK_CONSTITUENT_COUNTRY,
                    nameKey = "cat.uk",
                    descriptionKey = "cat.uk.desc",
                    totalCount = 2,
                    visitedCount = 0,
                    included = true
                )
            ),
            countries = listOf(
                CountryItemDto(
                    geoEntityId = "pl",
                    name = "Poland",
                    mapKey = "PL",
                    categoryCodes = listOf(CountryCategoryCodes.UN_MEMBER_STATE),
                    visited = true
                ),
                CountryItemDto(
                    geoEntityId = "gb",
                    name = "United Kingdom",
                    mapKey = "GB",
                    categoryCodes = listOf(CountryCategoryCodes.UN_MEMBER_STATE),
                    replacedByCategories = listOf(CountryCategoryCodes.UK_CONSTITUENT_COUNTRY)
                ),
                CountryItemDto(
                    geoEntityId = "gb-eng",
                    name = "England",
                    mapKey = "GB-ENG",
                    categoryCodes = listOf(CountryCategoryCodes.UK_CONSTITUENT_COUNTRY)
                ),
                CountryItemDto(
                    geoEntityId = "gb-sct",
                    name = "Scotland",
                    mapKey = "GB-SCT",
                    categoryCodes = listOf(CountryCategoryCodes.UK_CONSTITUENT_COUNTRY)
                )
            )
        )
        // Poland + England + Scotland = 3 (UK is replaced when UK_CONSTITUENT_COUNTRY is included)
        assertEquals(3, progress.countingUniverseCount())
    }
}
