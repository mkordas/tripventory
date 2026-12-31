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

    @Test fun milfordSoundShowsFjordWithoutRelabellingOtherLandmarks() {
        val pl = UiStrings(UiLanguages.fromTag("pl"))
        val fiord = card("ATTRACTION", "LANDMARK").copy(artKey = "sight-milford-sound")
        assertEquals("Fiord", entityKindLabel(fiord, pl))
        assertEquals("Fjord", entityKindLabel(fiord, en))
        assertEquals("Zabytek", entityKindLabel(fiord.copy(artKey = "sight-lalibela"), pl))
        assertEquals("Landmark", entityKindLabel("ATTRACTION", "LANDMARK", en))
    }

    @Test fun titicacaShowsLakeOnlyForItsLandmarkBinding() {
        val lake = card("ATTRACTION", "LANDMARK").copy(artKey = "sight-lake-titicaca")
        assertEquals("Jezioro", entityKindLabel(lake, UiStrings(UiLanguages.fromTag("pl"))))
        assertEquals("Lake", entityKindLabel(lake, en))
        assertEquals("Mountain", entityKindLabel(lake.copy(categoryCode = "PEAK"), en))
    }

    @Test fun unknownOrMissingCategoryFallsBackToTheCanonicalType() {
        assertEquals("Attraction", entityKindLabel(card("ATTRACTION", null), en))
        assertEquals("Attraction", entityKindLabel(card("ATTRACTION", "SOMETHING_NEW"), en))
        assertEquals("City", entityKindLabel(card("CITY", "PEAK"), en))
    }
}
