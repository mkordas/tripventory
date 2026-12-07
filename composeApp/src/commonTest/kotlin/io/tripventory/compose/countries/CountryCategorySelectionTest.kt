package io.tripventory.compose.countries

import io.tripventory.shared.api.CountryItemDto
import kotlin.test.Test
import kotlin.test.assertEquals

class CountryCategorySelectionTest {
    // Oracle: verbatim copy of today's inline derivation (OverviewTravelCard, WorldCountriesCard, CountryMapPicker).
    private data class Flags(val uk: Boolean, val iso: Boolean, val disputed: Boolean)

    private fun flags(included: Set<String>) = Flags(
        uk = "UK_CONSTITUENT_COUNTRY" in included,
        iso = "ISO_EXPANDED" in included,
        disputed = included.any { it.startsWith("DE_FACTO") } || "DISPUTED_AREA" in included
    )

    private fun counted(item: CountryItemDto, included: Set<String>) = included.isEmpty() || item.counts(included)

    private fun item(categories: List<String>, replacedBy: List<String> = emptyList()) =
        CountryItemDto(geoEntityId = "id", name = "n", mapKey = "K", categoryCodes = categories, replacedByCategories = replacedBy)

    private val deFacto = listOf(
        "DE_FACTO_KOSOVO", "DE_FACTO_NORTHERN_CYPRUS", "DE_FACTO_CAUCASUS",
        "DE_FACTO_TAIWAN", "DE_FACTO_TRANSNISTRIA", "DE_FACTO_SOMALILAND"
    )

    @Test
    fun `empty set means no overlays and everything counts`() {
        assertEquals(Flags(false, false, false), flags(emptySet()))
        assertEquals(true, counted(item(emptyList()), emptySet()))
        assertEquals(true, counted(item(listOf("ISO_EXPANDED")), emptySet()))
    }

    @Test
    fun `UN member state alone sets no overlay`() {
        assertEquals(Flags(false, false, false), flags(setOf("UN_MEMBER_STATE")))
    }

    @Test
    fun `UK constituent code sets only the UK flag and replaces GB`() {
        val on = setOf("UN_MEMBER_STATE", "UK_CONSTITUENT_COUNTRY")
        assertEquals(Flags(true, false, false), flags(on))
        val gb = item(listOf("UN_MEMBER_STATE"), listOf("UK_CONSTITUENT_COUNTRY"))
        assertEquals(true, counted(gb, setOf("UN_MEMBER_STATE")))
        assertEquals(false, counted(gb, on))
    }

    @Test
    fun `ISO expanded sets only the ISO flag`() {
        assertEquals(Flags(false, true, false), flags(setOf("UN_MEMBER_STATE", "ISO_EXPANDED")))
    }

    @Test
    fun `every DE_FACTO code and DISPUTED_AREA set the disputed flag only`() {
        deFacto.forEach { assertEquals(Flags(false, false, true), flags(setOf("UN_MEMBER_STATE", it)), it) }
        assertEquals(Flags(false, false, true), flags(setOf("DISPUTED_AREA")))
        assertEquals(Flags(false, false, false), flags(setOf("UN_OBSERVER_STATE", "ISO_3166_1_ENTITY")))
    }

    @Test
    fun `non-empty set counts only matching items`() {
        val taiwan = item(listOf("DE_FACTO_TAIWAN"))
        assertEquals(false, counted(taiwan, setOf("UN_MEMBER_STATE")))
        assertEquals(true, counted(taiwan, setOf("UN_MEMBER_STATE", "DE_FACTO_TAIWAN")))
    }
}
