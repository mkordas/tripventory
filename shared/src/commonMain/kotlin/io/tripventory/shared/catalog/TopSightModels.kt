package io.tripventory.shared.catalog

data class TopSightDefinition(
    val slug: String,
    val geoEntityId: String,
    val catalogEntryId: String,
    val rank: Int,
    val categoryCode: String,
    val countryCodes: List<String>,
    val latitude: Double,
    val longitude: Double,
    val illustrationAssetKey: String,
    val localizedNames: Map<String, String>,
    val localizedDescriptions: Map<String, String>
)

object TopSightsCatalog {
    const val COLLECTION_ID = "10000000-0000-4000-8000-000000000100"
    const val COLLECTION_CODE = "TOP_1000_SIGHTS"
    val supportedLanguages: List<String> = listOf("en", "pl", "de", "es", "fr", "it", "pt")

    val entries: List<TopSightDefinition>
        get() = GeneratedTopSightsCatalogData.entries

    val byGeoEntityId: Map<String, TopSightDefinition> by lazy {
        entries.associateBy { it.geoEntityId }
    }

    val bySlug: Map<String, TopSightDefinition> by lazy {
        entries.associateBy { it.slug }
    }

    val countryNamesByLanguage: Map<String, Map<String, String>>
        get() = GeneratedTopSightsCatalogData.countryNamesByLanguage

    fun normalizeLanguageCode(languageTag: String?): String {
        val raw = languageTag?.trim()?.lowercase()?.replace('_', '-').orEmpty()
        val base = raw.substringBefore('-').trim()
        return if (base in supportedLanguages) base else "en"
    }

    fun localizedName(entry: TopSightDefinition, languageTag: String?): String {
        val lang = normalizeLanguageCode(languageTag)
        return entry.localizedNames[lang] ?: entry.localizedNames["en"] ?: entry.slug
    }

    fun localizedDescription(entry: TopSightDefinition, languageTag: String?): String {
        val lang = normalizeLanguageCode(languageTag)
        return entry.localizedDescriptions[lang] ?: entry.localizedDescriptions["en"] ?: ""
    }

    fun localizedCountryLabel(entry: TopSightDefinition, languageTag: String?): String? {
        val lang = normalizeLanguageCode(languageTag)
        val localized = countryNamesByLanguage[lang].orEmpty()
        val english = countryNamesByLanguage["en"].orEmpty()
        val names = entry.countryCodes.mapNotNull { code -> localized[code] ?: english[code] }
        return names.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }
}
