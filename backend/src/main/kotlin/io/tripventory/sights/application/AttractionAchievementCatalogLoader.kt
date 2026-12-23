package io.tripventory.sights.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.domain.PlaceRarity
import io.tripventory.shared.domain.PlaceRarityInputs
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.resources.Utf8Properties
import org.springframework.stereotype.Component
import java.nio.charset.StandardCharsets
import java.util.UUID

/** One approved, manually confirmed milestone of an existing attraction, with copy in every supported locale. */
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
 * Loads `catalogue/attraction-achievements.tsv` (parent slug, achievement slug, derived tier, optional exact latitude/longitude, factors and version) and
 * `catalogue/attraction-achievements-i18n/<lang>.properties` (`<parent>.<slug>.title|criterion`).
 * Parents are curated slugs or explicit UNESCO property IDs (unesco-N). No proximity matching.
 * Fails fast when a parent is unknown, a slug repeats, or any of the seven locales lacks copy,
 * so a definition can never be published half-translated.
 */
@Component
class AttractionAchievementCatalogLoader(
    private val sights: CuratedSightCatalogLoader,
    private val unesco: UnescoCatalogLoader,
) {
    companion object {
        const val TSV_RESOURCE = "catalogue/attraction-achievements.tsv"
        private val SLUG = Regex("[a-z0-9]+(-[a-z0-9]+)*")
    }

    val definitions: List<AttractionAchievementDefinition> by lazy { load() }

    /** Offline validation uses the expected snapshot IDs; sync supplies the actual imported UNESCO owners. */
    fun load(importedUnescoParents: Map<String, UUID>? = null): List<AttractionAchievementDefinition> {
        val parents = sights.allEntries.associateBy { it.slug }
        val knownUnesco = unesco.sites.mapTo(hashSetOf()) { it.unescoRef }
        val curatedUnesco = unesco.curatedLinks.associate { it.unescoRef to it.slug }
        fun parentId(parentSlug: String): UUID {
            parents[parentSlug]?.let { return it.geoEntityId }
            require(parentSlug.matches(Regex("unesco-[0-9]+"))) { "Unknown attraction '$parentSlug' in $TSV_RESOURCE" }
            val ref = parentSlug.removePrefix("unesco-")
            require(ref in knownUnesco) { "Unknown UNESCO attraction '$parentSlug' in $TSV_RESOURCE" }
            if (importedUnescoParents != null) {
                return requireNotNull(importedUnescoParents[ref]) { "UNESCO attraction '$parentSlug' has not been imported" }
            }
            return curatedUnesco[ref]?.let { parents.getValue(it).geoEntityId } ?: UnescoCatalogLoader.entityId(ref)
        }
        val copy = CuratedSightCatalogLoader.SUPPORTED_LOCALES.associateWith { lang ->
            Utf8Properties.parseStrict(readResource("catalogue/attraction-achievements-i18n/$lang.properties"))
        }
        val evidence = accessEvidence(readResource("catalogue/attraction-achievements-evidence/access.tsv")).toMutableMap()
        val lines = readResource(TSV_RESOURCE).lines().filter { it.isNotBlank() }
        require(lines.firstOrNull() == "parent_slug\tachievement_slug\ttier\tlatitude\tlongitude\taccess\teffort\tconstraints\tversion") { "Unexpected header in $TSV_RESOURCE" }
        val seen = hashSetOf<Pair<UUID, String>>()
        val published = hashSetOf<Pair<UUID, String>>()
        val expectedKeys = mutableSetOf<String>()
        val result = lines.drop(1).map { line ->
            val cols = line.split('\t')
            require(cols.size == 9) { "Expected 9 columns in $TSV_RESOURCE: '$line'" }
            val (parentSlug, slug, tierName, latText, lonText) = cols
            require((5..7).all { cols[it].length == 1 && cols[it][0] in '0'..'5' }) {
                "Invalid rarity factors for '$parentSlug/$slug'"
            }
            val floors = evidence.remove(parentSlug to slug)
            val tier = milestoneTier(
                maxOf(cols[5].toInt(), floors?.access ?: 0),
                cols[6].toInt(),
                maxOf(cols[7].toInt(), floors?.constraints ?: 0),
            )
            require(tier.name == tierName) { "Stale tier for '$parentSlug/$slug': expected $tier" }
            val version = cols[8].toInt()
            require(version >= 1 && version.toString() == cols[8]) { "Invalid version for '$parentSlug/$slug'" }
            val publishedSlug = if (version == 1) slug else "$slug-v$version"
            val parent = parentId(parentSlug)
            require(slug.matches(SLUG)) { "Invalid achievement slug '$slug' for '$parentSlug'" }
            require(seen.add(parent to slug)) { "Duplicate achievement '$parentSlug/$slug'" }
            require(published.add(parent to publishedSlug)) { "Duplicate published key '$parentSlug/$publishedSlug'" }
            expectedKeys.add("$parentSlug.$slug.title")
            expectedKeys.add("$parentSlug.$slug.criterion")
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
            AttractionAchievementDefinition(parentSlug, parent, publishedSlug, tier, latitude, longitude, text("title"), text("criterion"))
        }
        require(evidence.isEmpty()) { "Unknown milestone evidence: ${evidence.keys}" }
        require(result.isNotEmpty()) { "$TSV_RESOURCE is empty" }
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

internal data class MilestoneFloors(val access: Int, val constraints: Int)

/** Reviewed, site-specific evidence. Never infer low attendance from missing figures or score a danger rating. */
internal fun accessEvidence(text: String): Map<Pair<String, String>, MilestoneFloors> {
    val rows = text.lines().filter { it.isNotBlank() }
    require(rows.firstOrNull() == "parent_slug\tachievement_slug\tannual_visitors\tyear\tvisitors_source\tdisruption_reviewed\tdisruption_source")
    val result = mutableMapOf<Pair<String, String>, MilestoneFloors>()
    for (row in rows.drop(1)) {
        val fields = row.split('\t')
        require(fields.size == 7) { "Invalid access evidence row" }
        val (parent, slug, count, year, source) = fields
        val access = if (count.isEmpty() && year.isEmpty() && source.isEmpty()) 0 else {
            val visitors = count.toLong()
            require(visitors > 0 && year.matches(Regex("[12][0-9]{3}")) && source.startsWith("https://"))
            PlaceRarity.of(PlaceRarityInputs(annualVisitors = visitors, visitorsSource = source)).tier.ordinal
        }
        val constraints = if (fields[5].isEmpty() && fields[6].isEmpty()) 0 else {
            java.time.LocalDate.parse(fields[5])
            require(fields[6].startsWith("https://"))
            2
        }
        require(count.isNotEmpty() || constraints > 0)
        require(result.put(parent to slug, MilestoneFloors(access, constraints)) == null) { "Duplicate evidence: $parent/$slug" }
    }
    return result
}

/** Five steps per axis. Each step contributes a fifth of its weight, without rounding. */
internal fun milestoneTier(access: Int, effort: Int, constraints: Int): RarityTier {
    require(access in 0..5 && effort in 0..5 && constraints in 0..5) { "Milestone ratings must be in 0..5" }
    return when (access * 9 + effort * 7 + constraints * 4) {
        in 0..15 -> RarityTier.COMMON
        in 16..31 -> RarityTier.UNCOMMON
        in 32..48 -> RarityTier.RARE
        in 49..67 -> RarityTier.EPIC
        in 68..87 -> RarityTier.LEGENDARY
        else -> RarityTier.MYTHIC
    }
}
