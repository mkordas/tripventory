package io.tripventory.compose.map

import io.tripventory.compose.OfflineMode
import io.tripventory.compose.UiLanguage
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.resources.readBundledResourceBytes

internal object CountryNameAliases {
    private var aliases: Map<String, String>? = null

    suspend fun load(): Map<String, String> = aliases ?: readBundledResourceBytes("files/country-name-aliases.tsv")
        .decodeToString().lineSequence().filter { it.isNotBlank() }
        .associate { line -> line.substringBefore('\t').lowercase() to line.substringAfter('\t').trim() }
        .also { aliases = it }

    fun cached(): Map<String, String> = aliases.orEmpty()
}

/** A name can be a valid label for more than one territory across languages; never guess. */
internal fun unambiguousCountryKeys(labels: List<Pair<String, String>>): Map<String, String> =
    labels.groupBy({ it.first.trim().lowercase() }, { it.second })
        .mapNotNull { (name, keys) -> keys.distinct().singleOrNull()?.let { name to it } }.toMap()

internal suspend fun countryNameLocalizer(language: UiLanguage, cachedSourceMayBeLocalized: Boolean = false): (String) -> String {
    // Missing public translation resources must not make all local travel records unavailable.
    if (!OfflineMode.disconnected.value) cancellableRunCatching { TerritoryNames.ensureLoaded(language) }
    val english = TerritoryNames.allFor(UiLanguages.fromTag("en")).entries.map { it.value to it.key }
    val aliasMap = if (OfflineMode.disconnected.value) CountryNameAliases.cached()
        else cancellableRunCatching { CountryNameAliases.load() }.getOrElse { CountryNameAliases.cached() }
    val aliasPairs = aliasMap.entries.map { it.key to it.value }
    val keys = if (!cachedSourceMayBeLocalized) unambiguousCountryKeys(english + aliasPairs) else {
        // Unlike the airport snapshot, cached sight labels are already localized by the backend.
        // Ensure all known packs when online; if they are unavailable, preserve the original label.
        if (!OfflineMode.disconnected.value) UiLanguages.supported.forEach { pack ->
            if (!OfflineMode.disconnected.value) cancellableRunCatching { TerritoryNames.ensureLoaded(pack) }
        }
        if (UiLanguages.supported.all(TerritoryNames::isLoaded)) {
            val labels = UiLanguages.supported.flatMap { pack -> TerritoryNames.allFor(pack).entries.map { it.value to it.key } }
            unambiguousCountryKeys(labels + aliasPairs)
        } else emptyMap()
    }
    val localized = TerritoryNames.allFor(language)
    return { name -> name.split(" · ").joinToString(" · ") { part ->
        keys[part.trim().lowercase()]?.let(localized::get) ?: part
    } }
}
