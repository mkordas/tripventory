package io.tripventory.compose.map

import io.tripventory.compose.UiLanguage
import io.tripventory.compose.resources.readBundledResourceBytes
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.shared.resources.Utf8Properties

/**
 * Offline localized names for all 270 world territories (249 ISO 3166-1 entities + 21 curated/disputed/expanded
 * territories) loaded from `composeResources/files/territories/<lang>.properties`.
 */
internal object TerritoryNames {
    private const val DEFAULT_LANGUAGE_CODE = "en"
    private val loadedPacks: MutableMap<String, Map<String, String>> = linkedMapOf()

    fun isLoaded(language: UiLanguage): Boolean = language.code in loadedPacks

    suspend fun ensureLoaded(language: UiLanguage) {
        ensureLoaded(language.code)
    }

    suspend fun ensureLoaded(code: String) {
        if (code !in loadedPacks) {
            loadedPacks[code] = parsePack(readBundledResourceBytes(resourcePath(code)))
        }
        if (code != DEFAULT_LANGUAGE_CODE && DEFAULT_LANGUAGE_CODE !in loadedPacks) {
            loadedPacks[DEFAULT_LANGUAGE_CODE] = parsePack(readBundledResourceBytes(resourcePath(DEFAULT_LANGUAGE_CODE)))
        }
    }

    fun allFor(language: UiLanguage): Map<String, String> = packFor(language.code)

    fun nameFor(mapKey: String, language: UiLanguage): String =
        packFor(language.code)[mapKey] ?: packFor(DEFAULT_LANGUAGE_CODE)[mapKey] ?: mapKey

    private var keysByEnglishName: Map<String, String>? = null

    /**
     * Translates an English territory name from saved or server data ("Vatican City" -> "Watykan").
     * Anything that is not a known territory name comes back unchanged.
     */
    fun localize(englishName: String, language: UiLanguage): String {
        if (language.code == DEFAULT_LANGUAGE_CODE) return englishName
        val keys = keysByEnglishName ?: packFor(DEFAULT_LANGUAGE_CODE)
            .entries.associate { (key, name) -> name to key }
            .also { if (it.isNotEmpty()) keysByEnglishName = it }
        return keys[englishName]?.let { packFor(language.code)[it] } ?: englishName
    }

    private fun packFor(code: String): Map<String, String> {
        loadedPacks[code]?.let { return it }
        val bytes = readBundledResourceBytesSyncOrNull(resourcePath(code)) ?: return emptyMap()
        return parsePack(bytes).also { loadedPacks[code] = it }
    }

    private fun resourcePath(code: String): String = "files/territories/$code.properties"

    private fun parsePack(bytes: ByteArray): Map<String, String> =
        Utf8Properties.parseStrict(bytes.decodeToString())
}
