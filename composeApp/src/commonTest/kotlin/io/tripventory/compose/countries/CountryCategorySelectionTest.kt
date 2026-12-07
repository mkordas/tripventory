package io.tripventory.compose.countries

import io.tripventory.shared.api.CountryCategoryProgressDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import kotlin.test.Test
import kotlin.test.assertEquals

class CountryCategorySelectionTest {
    private data class Flags(val uk: Boolean, val isoGroups: Set<String>, val disputed: Boolean)

    private fun flags(included: Set<String>) = CountryCategorySelection(included).let {
        Flags(it.includeUkConstituents, it.isoExpandedGroups, it.includeDisputedOverlays)
    }

    private fun counted(item: CountryItemDto, included: Set<String>) = CountryCategorySelection(included).isCounted(item)

    private fun item(categories: List<String>, replacedBy: List<String> = emptyList()) =
        CountryItemDto(geoEntityId = "id", name = "n", mapKey = "K", categoryCodes = categories, replacedByCategories = replacedBy)

    private val deFacto = listOf(
        "DE_FACTO_KOSOVO", "DE_FACTO_NORTHERN_CYPRUS", "DE_FACTO_CAUCASUS",
        "DE_FACTO_TAIWAN", "DE_FACTO_TRANSNISTRIA", "DE_FACTO_SOMALILAND"
    )

    @Test
    fun `constants keep the backend code strings`() {
        assertEquals(
            listOf(
                CountryCategoryCodes.DE_FACTO_KOSOVO, CountryCategoryCodes.DE_FACTO_NORTHERN_CYPRUS, CountryCategoryCodes.DE_FACTO_CAUCASUS,
                CountryCategoryCodes.DE_FACTO_TAIWAN, CountryCategoryCodes.DE_FACTO_TRANSNISTRIA, CountryCategoryCodes.DE_FACTO_SOMALILAND
            ),
            deFacto
        )
        assertEquals("UN_MEMBER_STATE", CountryCategoryCodes.UN_MEMBER_STATE)
        assertEquals("UN_OBSERVER_STATE", CountryCategoryCodes.UN_OBSERVER_STATE)
        assertEquals("ISO_3166_1_ENTITY", CountryCategoryCodes.ISO_3166_1_ENTITY)
        assertEquals("ISO_EXPANDED", CountryCategoryCodes.ISO_EXPANDED)
        assertEquals("UK_CONSTITUENT_COUNTRY", CountryCategoryCodes.UK_CONSTITUENT_COUNTRY)
        assertEquals("DISPUTED_AREA", CountryCategoryCodes.DISPUTED_AREA)
    }

    @Test
    fun `fromProgress takes the included categories and is empty without progress`() {
        assertEquals(emptySet(), CountryCategorySelection.fromProgress(null).includedCodes)
        val progress = CountryProgressDto(
            visitedCount = 0,
            categoryProgress = listOf(
                CountryCategoryProgressDto("UN_MEMBER_STATE", "n", "d", 1, 0, true),
                CountryCategoryProgressDto("ISO_EXPANDED", "n", "d", 1, 0, false),
                CountryCategoryProgressDto("DE_FACTO_TAIWAN", "n", "d", 1, 0, true)
            ),
            countries = emptyList()
        )
        val selection = CountryCategorySelection.fromProgress(progress)
        assertEquals(setOf("UN_MEMBER_STATE", "DE_FACTO_TAIWAN"), selection.includedCodes)
        assertEquals(Flags(false, emptySet(), true), Flags(selection.includeUkConstituents, selection.isoExpandedGroups, selection.includeDisputedOverlays))
    }

    @Test
    fun `empty set means no overlays and everything counts`() {
        assertEquals(Flags(false, emptySet(), false), flags(emptySet()))
        assertEquals(true, counted(item(emptyList()), emptySet()))
        assertEquals(true, counted(item(listOf("ISO_EXPANDED")), emptySet()))
    }

    @Test
    fun `UN member state alone sets no overlay`() {
        assertEquals(Flags(false, emptySet(), false), flags(setOf("UN_MEMBER_STATE")))
    }

    @Test
    fun `UK constituent code sets only the UK flag and replaces GB`() {
        val on = setOf("UN_MEMBER_STATE", "UK_CONSTITUENT_COUNTRY")
        assertEquals(Flags(true, emptySet(), false), flags(on))
        val gb = item(listOf("UN_MEMBER_STATE"), listOf("UK_CONSTITUENT_COUNTRY"))
        assertEquals(true, counted(gb, setOf("UN_MEMBER_STATE")))
        assertEquals(false, counted(gb, on))
    }

    @Test
    fun `ISO expanded groups come from the per-group codes only`() {
        assertEquals(Flags(false, setOf("BQ", "SH"), false), flags(setOf("UN_MEMBER_STATE", "ISO_EXPANDED_BQ", "ISO_EXPANDED_SH")))
        assertEquals(Flags(false, emptySet(), false), flags(setOf("UN_MEMBER_STATE", "ISO_EXPANDED")))
    }

    @Test
    fun `every DE_FACTO code and DISPUTED_AREA set the disputed flag only`() {
        deFacto.forEach { assertEquals(Flags(false, emptySet(), true), flags(setOf("UN_MEMBER_STATE", it)), it) }
        assertEquals(Flags(false, emptySet(), true), flags(setOf("DISPUTED_AREA")))
        assertEquals(Flags(false, emptySet(), false), flags(setOf("UN_OBSERVER_STATE", "ISO_3166_1_ENTITY")))
    }

    @Test
    fun `non-empty set counts only matching items`() {
        val taiwan = item(listOf("DE_FACTO_TAIWAN"))
        assertEquals(false, counted(taiwan, setOf("UN_MEMBER_STATE")))
        assertEquals(true, counted(taiwan, setOf("UN_MEMBER_STATE", "DE_FACTO_TAIWAN")))
    }
}
