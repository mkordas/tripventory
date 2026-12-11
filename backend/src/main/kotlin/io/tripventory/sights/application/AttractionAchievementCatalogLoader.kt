package io.tripventory.sights.application

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.resources.Utf8Properties
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.util.UUID

/** One approved, manually confirmed milestone of a curated attraction, with copy in every supported locale. */
data class AttractionAchievementDefinition(
    val parentSlug: String,
    val parentGeoEntityId: UUID,
    val slug: String,
    val tier: RarityTier,
    val latitude: Double?,
    val longitude: Double?,
    val titles: Map<String, String>,
    val criteria: Map<String, String>,
)

/**
 * Loads `catalogue/attraction-achievements.tsv` (parent slug, achievement slug, tier, optional exact latitude/longitude) and
 * `catalogue/attraction-achievements-i18n/<lang>.properties` (`<parent>.<slug>.title|criterion`).
 * Fails fast when a parent is not a curated sight, a slug repeats, or any of the seven locales lacks copy,
 * so a definition can never be published half-translated.
 */
@Component
class AttractionAchievementCatalogLoader(private val sights: CuratedSightCatalogLoader) {
    companion object {
        const val TSV_RESOURCE = "catalogue/attraction-achievements.tsv"
        private val SLUG = Regex("[a-z0-9]+(-[a-z0-9]+)*")
    }

    val definitions: List<AttractionAchievementDefinition> by lazy { load() }

    fun load(): List<AttractionAchievementDefinition> {
        val parents = sights.catalogs.flatMap { it.entries }.associateBy { it.slug }
        val copy = CuratedSightCatalogLoader.SUPPORTED_LOCALES.associateWith { lang ->
            Utf8Properties.parseStrict(readResource("catalogue/attraction-achievements-i18n/$lang.properties"))
        }
        val lines = readResource(TSV_RESOURCE).lines().filter { it.isNotBlank() }
        require(lines.firstOrNull() == "parent_slug\tachievement_slug\ttier\tlatitude\tlongitude") { "Unexpected header in $TSV_RESOURCE" }
        val seen = hashSetOf<Pair<String, String>>()
        val result = lines.drop(1).map { line ->
            val cols = line.split('\t')
            require(cols.size == 5) { "Expected 5 columns in $TSV_RESOURCE: '$line'" }
            val (parentSlug, slug, tierName, latText, lonText) = cols
            val tier = requireNotNull(RarityTier.entries.firstOrNull { it.name == tierName }) { "Unknown tier '$tierName' for '$parentSlug/$slug'" }
            val parent = requireNotNull(parents[parentSlug]) { "Unknown curated attraction '$parentSlug' in $TSV_RESOURCE" }
            require(slug.matches(SLUG)) { "Invalid achievement slug '$slug' for '$parentSlug'" }
            require(seen.add(parentSlug to slug)) { "Duplicate achievement '$parentSlug/$slug'" }
            fun text(field: String) = CuratedSightCatalogLoader.SUPPORTED_LOCALES.associateWith { lang ->
                requireNotNull(copy.getValue(lang)["$parentSlug.$slug.$field"]?.takeIf(String::isNotBlank)) {
                    "Missing '$parentSlug.$slug.$field' in catalogue/attraction-achievements-i18n/$lang.properties"
                }
            }
            require(latText.isBlank() == lonText.isBlank()) { "Latitude and longitude must both be set or both empty for '$parentSlug/$slug'" }
            val latitude = latText.takeIf(String::isNotBlank)?.let { requireNotNull(it.toDoubleOrNull()) { "Bad latitude '$it' for '$parentSlug/$slug'" } }
            val longitude = lonText.takeIf(String::isNotBlank)?.let { requireNotNull(it.toDoubleOrNull()) { "Bad longitude '$it' for '$parentSlug/$slug'" } }
            require(latitude == null || latitude in -90.0..90.0) { "Latitude out of range for '$parentSlug/$slug'" }
            require(longitude == null || longitude in -180.0..180.0) { "Longitude out of range for '$parentSlug/$slug'" }
            AttractionAchievementDefinition(parentSlug, parent.geoEntityId, slug, tier, latitude, longitude, text("title"), text("criterion"))
        }
        require(result.isNotEmpty()) { "$TSV_RESOURCE is empty" }
        val expectedKeys = result.flatMap { listOf("${it.parentSlug}.${it.slug}.title", "${it.parentSlug}.${it.slug}.criterion") }.toSet()
        copy.forEach { (lang, props) ->
            val orphans = props.keys - expectedKeys
            require(orphans.isEmpty()) { "Orphan keys in attraction-achievements-i18n/$lang.properties: $orphans" }
        }
        return result
    }

    private fun readResource(path: String): String {
        val stream = requireNotNull(javaClass.classLoader.getResourceAsStream(path)) { "Required resource not found: $path" }
        return stream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
    }
}
