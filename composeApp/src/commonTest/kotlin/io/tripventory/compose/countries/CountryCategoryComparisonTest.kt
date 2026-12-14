package io.tripventory.compose.countries

import io.tripventory.shared.api.CountryItemDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CountryCategoryComparisonTest {
    private fun country(id: String, codes: List<String>, visited: Boolean = false, replacedBy: List<String> = emptyList()) = CountryItemDto(
        geoEntityId = id, name = id.uppercase(), mapKey = id, categoryCodes = codes, visited = visited, replacedByCategories = replacedBy
    )

    private val un = CountryCategoryCodes.UN_MEMBER_STATE
    private val observer = CountryCategoryCodes.UN_OBSERVER_STATE

    @Test
    fun `unloaded or empty selections are unavailable, not zero`() {
        val catalogue = listOf(country("a", listOf(un)))
        assertNull(compareCategorySelections(catalogue, saved = emptySet(), other = setOf(un)))
        assertNull(compareCategorySelections(catalogue, saved = setOf(un), other = emptySet()))
        assertNull(compareCategorySelections(emptyList(), saved = setOf(un), other = setOf(observer)))
    }

    @Test
    fun `equal sized sets with different members still list the differences`() {
        val catalogue = listOf(
            country("a", listOf(un), visited = true),
            country("b", listOf(un)),
            country("c", listOf(observer), visited = true),
            country("d", listOf(observer))
        )
        val result = compareCategorySelections(catalogue, saved = setOf(un), other = setOf(observer))!!
        assertEquals(CountedSide(2, 1), result.saved)
        assertEquals(CountedSide(2, 1), result.other)
        assertEquals(listOf("a", "b"), result.onlySaved.map { it.item.geoEntityId })
        assertEquals(listOf("c", "d"), result.onlyOther.map { it.item.geoEntityId })
        assertEquals(listOf(un, un), result.onlySaved.map { it.categoryCode })
        assertTrue(!result.sameCountries)
    }

    @Test
    fun `visited members that only the alternative counts are reported as its own`() {
        val catalogue = listOf(
            country("a", listOf(un)),
            country("x", listOf(observer), visited = true)
        )
        val result = compareCategorySelections(catalogue, saved = setOf(un), other = setOf(un, observer))!!
        assertEquals(CountedSide(1, 0), result.saved)
        assertEquals(CountedSide(2, 1), result.other)
        assertEquals(emptyList(), result.onlySaved)
        assertEquals(listOf("x"), result.onlyOther.map { it.item.geoEntityId })
        assertEquals(observer, result.onlyOther.single().categoryCode)
    }

    @Test
    fun `a replaced entry counts on one side only and is listed as a difference`() {
        val catalogue = listOf(
            country("gb", listOf(un), replacedBy = listOf(CountryCategoryCodes.UK_CONSTITUENT_COUNTRY)),
            country("england", listOf(CountryCategoryCodes.UK_CONSTITUENT_COUNTRY))
        )
        val result = compareCategorySelections(
            catalogue,
            saved = setOf(un),
            other = setOf(un, CountryCategoryCodes.UK_CONSTITUENT_COUNTRY)
        )!!
        assertEquals(CountedSide(1, 0), result.saved)
        assertEquals(CountedSide(1, 0), result.other)
        assertEquals(listOf("gb"), result.onlySaved.map { it.item.geoEntityId })
        assertEquals(listOf("england"), result.onlyOther.map { it.item.geoEntityId })
    }

    @Test
    fun `identical selections report the same countries and zero differences`() {
        val catalogue = listOf(country("a", listOf(un), visited = true), country("b", listOf(observer)))
        val result = compareCategorySelections(catalogue, saved = setOf(un), other = setOf(un))!!
        assertEquals(result.saved, result.other)
        assertTrue(result.sameCountries)
    }

    @Test
    fun `a selection that counts nothing gives zero totals, not unavailable`() {
        val catalogue = listOf(country("a", listOf(un)))
        val result = compareCategorySelections(catalogue, saved = setOf("NO_SUCH_CODE"), other = setOf(observer))!!
        assertEquals(CountedSide(0, 0), result.saved)
        assertEquals(CountedSide(0, 0), result.other)
        assertTrue(result.sameCountries)
    }

    @Test
    fun `duplicate catalogue rows are counted once`() {
        val catalogue = listOf(country("a", listOf(un), visited = true), country("a", listOf(un), visited = true))
        val result = compareCategorySelections(catalogue, saved = setOf(un), other = setOf(un))!!
        assertEquals(CountedSide(1, 1), result.saved)
    }
}
