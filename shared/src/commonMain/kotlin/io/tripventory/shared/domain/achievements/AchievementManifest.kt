package io.tripventory.shared.domain.achievements

import io.tripventory.shared.domain.RarityTier
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Declarative Achievement catalogue (`catalogue/achievements.json`, TV-240).
 *
 * A family is a ladder of six [RarityTier] trophies, or an explicitly declared one-shot milestone. A family counts the distinct members of one named [AchievementSet]
 * (the backend resolves membership from canonical `GeoEntity` / airport / aircraft IDs; this model never sees the graph).
 * The manifest is data only: changing a threshold or adding a family never touches the evaluator.
 */
@Serializable
data class AchievementManifest(
    val version: Int,
    val sets: List<AchievementSet>,
    val families: List<AchievementFamily>,
    /** Keyed one-shot award families (e.g. `country_seals`, TV-349), separate from threshold ladders. */
    val keyedFamilies: List<KeyedAwardFamily> = emptyList(),
) {
    /** Sets keyed by id, for O(1) lookups by the evaluator and validator. */
    val setsById: Map<String, AchievementSet> get() = sets.associateBy { it.id }

    companion object {
        private val json = Json { ignoreUnknownKeys = false }

        /** Parses and validates a manifest; throws [IllegalArgumentException] naming the first rule it breaks. */
        fun parse(text: String): AchievementManifest {
            val manifest = json.decodeFromString<AchievementManifest>(text)
            manifest.validate()
            return manifest
        }
    }

    /** Structural rules a catalogue must hold before the evaluator may trust it. */
    fun validate() {
        require(version >= 1) { "Achievement manifest version must be >= 1, was $version" }
        requireUnique(sets.map { it.id }, "set id")
        requireUnique(families.map { it.id } + keyedFamilies.map { it.id }, "family id")
        requireUnique(families.map { it.titleKey } + keyedFamilies.map { it.titleKey }, "family titleKey")
        sets.forEach { set ->
            require(set.id.isNotBlank()) { "Achievement set id must not be blank" }
            set.total?.let { require(it > 0) { "Set ${set.id} total must be positive, was $it" } }
        }
        keyedFamilies.forEach { family ->
            require(family.id.isNotBlank()) { "Keyed family id must not be blank" }
            require(family.setId.isNotBlank()) { "Keyed family ${family.id} setId must not be blank" }
        }
        families.forEach { family ->
            require(family.setId in setsById) { "Family ${family.id} references unknown set ${family.setId}" }
            val total = setsById.getValue(family.setId).total
            val tiers = family.tiers.map { it.tier }
            if (family.oneShot) {
                require(tiers.size == 1) { "One-shot family ${family.id} must define exactly one trophy" }
            } else {
                val expectedSize = if (total != null && total < RarityTier.entries.size) total else RarityTier.entries.size
                require(expectedSize >= 2) {
                    "Progressive family ${family.id} requires a set total >= 2, was $total"
                }
                require(tiers.size == expectedSize) {
                    "Family ${family.id} must define $expectedSize contiguous tiers, was $tiers"
                }
                val start = RarityTier.entries.indexOf(tiers.first())
                require(
                    start >= 0 &&
                        start + tiers.size <= RarityTier.entries.size &&
                        tiers == RarityTier.entries.subList(start, start + tiers.size)
                ) {
                    "Family ${family.id} tiers must be a contiguous ascending slice of ${RarityTier.entries}, was $tiers"
                }
            }
            family.tiers.zipWithNext().forEach { (lower, higher) ->
                require(higher.threshold > lower.threshold) {
                    "Family ${family.id} thresholds must strictly increase: ${lower.tier}=${lower.threshold}, ${higher.tier}=${higher.threshold}"
                }
            }
            family.tiers.forEach { tier ->
                require(tier.threshold >= 1) { "Family ${family.id} ${tier.tier} threshold must be >= 1" }
                if (total != null) {
                    require(tier.threshold <= total) {
                        "Family ${family.id} ${tier.tier} threshold ${tier.threshold} exceeds set ${family.setId} total $total"
                    }
                }
            }
        }
    }

    private fun requireUnique(ids: List<String>, what: String) {
        val duplicates = ids.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        require(duplicates.isEmpty()) { "Duplicate $what: ${duplicates.joinToString()}" }
    }
}

/**
 * A named set of canonical members a family counts. [total] is the fixed size of a closed canonical baseline
 * (for example 193 UN members); it is null for open sets such as "airports that are RARE or better".
 */
@Serializable
data class AchievementSet(
    val id: String,
    val description: String,
    val total: Int? = null,
    /** Only explicit scalar measurements may override distinct member counts. */
    val measure: AchievementMeasure = AchievementMeasure.MEMBERS,
)

@Serializable
enum class AchievementMeasure { MEMBERS, DISTANCE_KM }

/** One Achievement Family, identified by [id], localised through [titleKey] and counting members of [setId]. */
@Serializable
data class AchievementFamily(
    val id: String,
    val titleKey: String,
    val setId: String,
    val tiers: List<AchievementTier>,
    val oneShot: Boolean = false,
)

/** A trophy tier unlocks once at least [threshold] distinct set members are collected. */
@Serializable
data class AchievementTier(
    val tier: RarityTier,
    val threshold: Int,
)

/** A keyed one-shot award family (e.g. `country_seals`) where each completed key pays its own tier's OD-05 bonus once. */
@Serializable
data class KeyedAwardFamily(
    val id: String,
    val titleKey: String,
    val setId: String,
    val oneShot: Boolean = true,
)
