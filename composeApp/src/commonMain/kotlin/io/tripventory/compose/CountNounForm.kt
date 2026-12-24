package io.tripventory.compose

/** Suffix for localized count nouns that already supply singular and Polish plural forms. */
internal fun countNounForm(languageCode: String, count: Long): String = when {
    count == 1L -> ".one"
    languageCode.substringBefore('-').lowercase() == "pl" && count % 10 in 2L..4L && count % 100 !in 12L..14L -> ".few"
    languageCode.substringBefore('-').lowercase() == "pl" -> ".many"
    else -> ""
}
