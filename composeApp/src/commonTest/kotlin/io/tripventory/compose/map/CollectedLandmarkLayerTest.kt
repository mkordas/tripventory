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
        assertEquals(CollectibleCategory.LANDMARK, collectibleCategoryFor("CULTURAL", null))
        assertEquals(CollectibleCategory.LANDMARK, collectibleCategoryFor("CULTURAL", "CULTURAL"))
        assertEquals(CollectibleCategory.NATIONAL_PARK, collectibleCategoryFor("NATURAL", ""))
        assertEquals(CollectibleCategory.NATIONAL_PARK, collectibleCategoryFor("NATURAL", "SOMETHING_NEW"))
    }

    @Test
    fun unknownSightCategoryDefaultsToLandmark() {
        assertEquals(CollectibleCategory.LANDMARK, collectibleCategoryFor("", null))
    }
}
