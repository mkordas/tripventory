package io.tripventory.compose.explore

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.EntityDetailDto
import kotlin.test.Test
import kotlin.test.assertEquals

class EntityKindLabelTest {
    private val en = UiStrings(UiLanguages.supported.first { it.code == "en" })

    private fun card(type: String, category: String?) =
        EntityDetailDto(id = "1", entityType = type, name = "x", lifecycleStatus = "ACTIVE", categoryCode = category)

    @Test fun attractionShowsItsSubcategoryInsteadOfAttraction() {
        assertEquals("Mountain", entityKindLabel(card("ATTRACTION", "PEAK"), en))
        assertEquals("Waterfall", entityKindLabel(card("ATTRACTION", "WATERFALL"), en))
    }

    @Test fun unknownOrMissingCategoryFallsBackToTheCanonicalType() {
        assertEquals("Attraction", entityKindLabel(card("ATTRACTION", null), en))
        assertEquals("Attraction", entityKindLabel(card("ATTRACTION", "SOMETHING_NEW"), en))
        assertEquals("City", entityKindLabel(card("CITY", "PEAK"), en))
    }
}
