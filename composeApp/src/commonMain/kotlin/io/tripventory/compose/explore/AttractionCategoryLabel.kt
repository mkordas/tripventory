package io.tripventory.compose.explore

import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextEntity

private val KNOWN_CATEGORIES = setOf("LANDMARK", "PARK", "ISLAND", "PEAK", "VOLCANO", "WATERFALL", "CAVE", "GLACIER", "DESERT", "CANYON", "CAPE", "RIVER", "LAKE")

// The catalogue groups natural and built landmarks together. Refine the display label only.
internal fun attractionCategoryLabel(categoryCode: String?, artKey: String?, strings: UiStrings): String? {
    if (categoryCode == null || categoryCode !in KNOWN_CATEGORIES) return null
    val kind = when {
        categoryCode != "LANDMARK" -> categoryCode
        artKey == "sight-milford-sound" -> "FJORD"
        artKey == "sight-lake-titicaca" -> "LAKE"
        else -> categoryCode
    }
    return strings.text(UiTextEntity.CATEGORY_PREFIX + kind.lowercase())
}
