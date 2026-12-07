package io.tripventory.shared.api

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CountryItemCountsTest {
    private fun item(categories: List<String>, replacedBy: List<String> = emptyList()) = CountryItemDto(
        geoEntityId = "id", name = "n", mapKey = "K", categoryCodes = categories, replacedByCategories = replacedBy
    )

    @Test
    fun `counts when an included category matches`() {
        assertTrue(item(listOf("UN_MEMBER_STATE")).counts(setOf("UN_MEMBER_STATE", "ISO_EXPANDED")))
    }

    @Test
    fun `does not count when no category matches`() {
        assertFalse(item(listOf("ISO_EXPANDED")).counts(setOf("UN_MEMBER_STATE")))
        assertFalse(item(emptyList()).counts(setOf("UN_MEMBER_STATE")))
        assertFalse(item(listOf("UN_MEMBER_STATE")).counts(emptySet()))
    }

    @Test
    fun `replacedByCategories excludes the entry once a replacing category is on`() {
        val gb = item(listOf("UN_MEMBER_STATE"), replacedBy = listOf("UK_CONSTITUENT_COUNTRY"))
        assertTrue(gb.counts(setOf("UN_MEMBER_STATE")))
        assertFalse(gb.counts(setOf("UN_MEMBER_STATE", "UK_CONSTITUENT_COUNTRY")))
        val england = item(listOf("UK_CONSTITUENT_COUNTRY"))
        assertEquals(false, england.counts(setOf("UN_MEMBER_STATE")))
        assertTrue(england.counts(setOf("UN_MEMBER_STATE", "UK_CONSTITUENT_COUNTRY")))
    }
}
