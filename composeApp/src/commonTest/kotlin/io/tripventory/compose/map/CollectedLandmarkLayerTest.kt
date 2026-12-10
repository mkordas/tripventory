package io.tripventory.compose.map

import io.tripventory.compose.icons.CollectibleCategory
import kotlin.test.Test
import kotlin.test.assertEquals

class CollectedLandmarkLayerTest {
    @Test
    fun entitySubcategoryNamingAnEmblemWins() {
        assertEquals(CollectibleCategory.VOLCANO, collectibleCategoryFor("NATURAL", "volcano"))
        assertEquals(CollectibleCategory.WATERFALL, collectibleCategoryFor("natural", " WATERFALL "))
    }

    @Test
    fun unknownOrMissingSubcategoryFallsBackToCatalogueSplit() {
        assertEquals(CollectibleCategory.MONUMENT, collectibleCategoryFor("CULTURAL", null))
        assertEquals(CollectibleCategory.MONUMENT, collectibleCategoryFor("CULTURAL", "CULTURAL"))
        assertEquals(CollectibleCategory.NATIONAL_PARK, collectibleCategoryFor("NATURAL", ""))
        assertEquals(CollectibleCategory.NATIONAL_PARK, collectibleCategoryFor("NATURAL", "SOMETHING_NEW"))
    }

    @Test
    fun everyPlaceCategoryGetsItsOwnPin() {
        val expected = mapOf(
            "LANDMARK" to CollectibleCategory.LANDMARK, "PARK" to CollectibleCategory.NATIONAL_PARK, "ISLAND" to CollectibleCategory.ISLAND,
            "PEAK" to CollectibleCategory.MOUNTAIN_PEAK, "VOLCANO" to CollectibleCategory.VOLCANO, "WATERFALL" to CollectibleCategory.WATERFALL,
            "CAVE" to CollectibleCategory.CAVE, "GLACIER" to CollectibleCategory.GLACIER, "DESERT" to CollectibleCategory.DESERT,
            "CANYON" to CollectibleCategory.CANYON, "CAPE" to CollectibleCategory.CAPE
        )
        expected.forEach { (code, pin) -> assertEquals(pin, collectibleCategoryFor("CULTURAL", code), code) }
        assertEquals(expected.values.toSet().size, expected.size, "no two place categories share a pin")
    }

    @Test
    fun unknownSightCategoryDefaultsToLandmark() {
        assertEquals(CollectibleCategory.LANDMARK, collectibleCategoryFor("", null))
    }
}
