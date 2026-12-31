package io.tripventory.compose.map

import io.tripventory.compose.UiLanguage
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.resources.readBundledResourceBytes

/**
 * Translates the English country names that cached catalogues carry (the airport snapshot has no territory key). GeoNames
 * spellings that differ from the territory packs are listed in `country-name-aliases.tsv`.
 */
internal object CountryNameAliases {
    private var aliases: Map<String, String>? = null

    /** Lower-case GeoNames country name to territory key. */
    suspend fun load(): Map<String, String> = aliases ?: readBundledResourceBytes("files/country-name-aliases.tsv")
        .decodeToString().lineSequence().filter { it.isNotBlank() }
        .associate { line -> line.substringBefore('\t').lowercase() to line.substringAfter('\t').trim() }
        .also { aliases = it }
}

/** An unknown name is returned unchanged. Joined "constituent · sovereign" labels are translated part by part. */
internal suspend fun countryNameLocalizer(language: UiLanguage): (String) -> String {
    TerritoryNames.ensureLoaded(language)
    val english = TerritoryNames.allFor(UiLanguages.fromTag("en")).entries.associate { it.value.lowercase() to it.key }
    val keys = english + CountryNameAliases.load()
    return { name ->
        name.split(" · ").joinToString(" · ") { part ->
            keys[part.trim().lowercase()]?.let { TerritoryNames.nameFor(it, language) } ?: part
        }
    }
}
