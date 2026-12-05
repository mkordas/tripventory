package io.tripventory.sights.application

import io.tripventory.shared.resources.Utf8Properties
import org.springframework.stereotype.Component
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.UUID

data class CuratedSightDefinition(
    val slug: String,
    val geoEntityId: UUID,
    val catalogEntryId: UUID,
    val rank: Int,
    val categoryCode: String,
    val countryCodes: List<String>,
    val latitude: Double,
    val longitude: Double,
    val illustrationAssetKey: String?,
    val localizedNames: Map<String, String>,
    val localizedCountryLabels: Map<String, String>,
    val localizedDescriptions: Map<String, String>
)

data class CuratedSightCatalog(
    val collectionId: UUID,
    val collectionCode: String,
    val entries: List<CuratedSightDefinition>
) {
    fun localizedName(entry: CuratedSightDefinition, languageTag: String): String =
        resolveLocalized(entry.localizedNames, languageTag) ?: entry.slug

    fun localizedCountryLabel(entry: CuratedSightDefinition, languageTag: String): String? =
        resolveLocalized(entry.localizedCountryLabels, languageTag)

    fun localizedDescription(entry: CuratedSightDefinition, languageTag: String): String? =
        resolveLocalized(entry.localizedDescriptions, languageTag)

    private fun resolveLocalized(map: Map<String, String>, languageTag: String): String? {
        val normalized = languageTag.trim().replace('_', '-').lowercase()
        val base = normalized.substringBefore('-')
        return map[normalized] ?: map[base] ?: map["en"]
    }
}

/**
 * Loads the curated Top Sights catalogue from `catalogue/top-sights.json` (structured entity metadata)
 * and `catalogue/sights-i18n/<lang>.properties` (UTF-8 localized copy parsed via [Utf8Properties]).
 *
 * Follows `docs/architecture/STATIC_DATA_STORAGE.md`: no Gradle Kotlin codegen and no inline SQL dumps.
 */
@Component
class CuratedSightCatalogLoader {
    companion object {
        const val MANIFEST_RESOURCE = "catalogue/top-sights.json"
        val SUPPORTED_LOCALES = listOf("en", "pl", "de", "es", "fr", "it", "pt")

        fun deterministicUuid(seed: String): UUID {
            val bytes = MessageDigest.getInstance("MD5").digest(seed.toByteArray(StandardCharsets.UTF_8))
            val hex = bytes.joinToString("") { "%02x".format(it) }
            return UUID.fromString(
                "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
            )
        }
    }

    val catalog: CuratedSightCatalog by lazy { load() }

    fun load(): CuratedSightCatalog {
        val mapper = jacksonObjectMapper()
        val root = mapper.readTree(readResource(MANIFEST_RESOURCE))
        val collectionId = UUID.fromString(root.get("collectionId").asText())
        val collectionCode = root.get("collectionCode").asText()
        val sightsNode = requireNotNull(root.get("sights")) { "Missing 'sights' array in $MANIFEST_RESOURCE" }

        val localeMaps: Map<String, Map<String, String>> = SUPPORTED_LOCALES.associateWith { lang ->
            Utf8Properties.parseStrict(readResource("catalogue/sights-i18n/$lang.properties"))
        }

        val seenSlugs = hashSetOf<String>()
        val seenRanks = hashSetOf<Int>()
        val entries = (0 until sightsNode.size()).map { idx ->
            val node = sightsNode.get(idx)
            val slug = node.get("slug").asText()
            require(seenSlugs.add(slug)) { "Duplicate sight slug '$slug' in $MANIFEST_RESOURCE" }
            val rank = node.get("rank").asInt()
            require(rank > 0 && seenRanks.add(rank)) { "Invalid or duplicate rank $rank for '$slug'" }
            val categoryCode = node.get("categoryCode").asText()
            val countriesNode = node.get("countryCodes")
            val countryCodes = (0 until countriesNode.size()).map { countriesNode.get(it).asText().uppercase() }
            require(countryCodes.isNotEmpty()) { "Sight '$slug' must specify at least one ISO-3 country code" }
            val latitude = node.get("latitude").asDouble()
            val longitude = node.get("longitude").asDouble()
            val illustrationAssetKey = node.get("illustrationAssetKey")?.asText()?.takeIf { it.isNotBlank() }

            val localizedNames = LinkedHashMap<String, String>()
            val localizedCountryLabels = LinkedHashMap<String, String>()
            val localizedDescriptions = LinkedHashMap<String, String>()
            SUPPORTED_LOCALES.forEach { lang ->
                val props = localeMaps.getValue(lang)
                localizedNames[lang] = requireNotNull(props["$slug.name"]?.takeIf(String::isNotBlank)) {
                    "Missing '$slug.name' in catalogue/sights-i18n/$lang.properties"
                }
                localizedCountryLabels[lang] = countryCodes.joinToString(", ") { iso3 ->
                    requireNotNull(props["country.$iso3"]?.takeIf(String::isNotBlank)) {
                        "Missing 'country.$iso3' in catalogue/sights-i18n/$lang.properties"
                    }
                }
                localizedDescriptions[lang] = requireNotNull(props["$slug.description"]?.takeIf(String::isNotBlank)) {
                    "Missing '$slug.description' in catalogue/sights-i18n/$lang.properties"
                }
            }

            CuratedSightDefinition(
                slug = slug,
                geoEntityId = deterministicUuid("TRIPVENTORY_SIGHT:$slug"),
                catalogEntryId = deterministicUuid("TRIPVENTORY_SIGHT_ENTRY:$slug"),
                rank = rank,
                categoryCode = categoryCode,
                countryCodes = countryCodes,
                latitude = latitude,
                longitude = longitude,
                illustrationAssetKey = illustrationAssetKey,
                localizedNames = localizedNames,
                localizedCountryLabels = localizedCountryLabels,
                localizedDescriptions = localizedDescriptions
            )
        }.sortedBy { it.rank }

        return CuratedSightCatalog(
            collectionId = collectionId,
            collectionCode = collectionCode,
            entries = entries
        )
    }

    private fun readResource(path: String): String {
        val stream = requireNotNull(javaClass.classLoader.getResourceAsStream(path)) {
            "Required curated sight catalogue resource not found on classpath: $path"
        }
        return stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    }
}
