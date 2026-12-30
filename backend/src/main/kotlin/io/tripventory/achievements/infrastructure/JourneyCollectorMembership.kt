package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.AchievementInputs
import io.tripventory.achievements.application.JourneyCollectorRules
import io.tripventory.shared.domain.TravelMode
import io.tripventory.sights.application.AttractionAchievementCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.util.UUID

/** No trophy writes, new visit kind or proximity/name inference. Uses the same footprint and checklist as the cabinet. */
@Component
class JourneyCollectorMembership(
    private val jdbc: JdbcTemplate,
    sights: CuratedSightCatalogLoader,
    achievements: AttractionAchievementCatalogLoader,
) {
    private val roster by lazy {
        parseRoster(resource("journey-experience-trophies.tsv"),
            sights.allEntries.associate { it.slug to it.geoEntityId.toString() },
            achievements.definitions.mapTo(hashSetOf()) { "${it.parentGeoEntityId}/${it.slug}" })
    }
    private val memberNames by lazy {
        val names = sights.allEntries.associateBy { it.geoEntityId.toString() }
        val titles = achievements.definitions.associateBy { "${it.parentGeoEntityId}/${it.slug}" }
        roster.associateWith { member ->
            if (member.setId == JourneyCollectorRules.ISLANDS) names.getValue(member.memberId).localizedNames
            else titles.getValue(member.alternatives.first().single()).titles
        }
    }

    fun checklists(resolved: io.tripventory.achievements.application.ResolvedMembership, language: String) =
        roster.groupBy { it.setId }.mapValues { (set, members) ->
            members.map { member ->
                val names = memberNames.getValue(member)
                io.tripventory.shared.api.AchievementMemberDto(
                    code = member.memberId,
                    label = names[language] ?: names.getValue("en"),
                    collected = member.memberId in resolved.collected[set].orEmpty(),
                    entityId = member.alternatives.first().first().substringBefore('/'),
                )
            }
        }

    private val ferryPairs by lazy {
        parseFerryPairs(resource("journey-ferry-ports.tsv"),
            sights.catalog("WORLD_ISLANDS").entries.associate { it.slug to it.geoEntityId.toString() })
    }

    fun resolve(inputs: AchievementInputs): Map<String, Set<String>> {
        val footprint = inputs.footprint ?: return emptyMap()
        val result = JourneyCollectorRules.experiences(footprint, roster).toMutableMap()
        val ferryCityIds = footprint.transportArrivals.filter { it.mode == TravelMode.FERRY }
            .flatMap { listOf(it.fromCityId, it.toCityId) }.distinct().map(UUID::fromString)
        if (ferryCityIds.isNotEmpty()) {
            val identities = loadGeoNamesIds(jdbc, ferryCityIds)
            result[JourneyCollectorRules.ISLANDS] = result.getValue(JourneyCollectorRules.ISLANDS) +
                JourneyCollectorRules.ferryIslands(footprint, identities, ferryPairs)
        }
        return result
    }

    private fun resource(file: String) = checkNotNull(javaClass.classLoader.getResourceAsStream("catalogue/$file"))
        .bufferedReader(Charsets.UTF_8).use { it.readText() }

    companion object {
        internal fun parseRoster(text: String, parents: Map<String, String>, knownKeys: Set<String>): List<JourneyCollectorRules.ExperienceMember> {
            val rows = text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.toList()
            require(rows.first() == "set_id\tmember_id\tcriteria\tsource")
            val members = rows.drop(1).map { line ->
                val (set, member, spec, source) = line.split('\t').also { require(it.size == 4) }
                require(set in JourneyCollectorRules.EXPERIENCE_SETS && source.isNotBlank())
                val id = parents[member] ?: member
                val alternatives = spec.split('|').map { alternative ->
                    alternative.split(',').mapTo(linkedSetOf()) { key ->
                        val (parent, slug) = key.split('/').also { require(it.size == 2) }
                        "${parents.getValue(parent)}/$slug".also { require(it in knownKeys) { "Unknown effective criterion: $key" } }
                    }
                }
                require(alternatives.isNotEmpty() && alternatives.all { it.isNotEmpty() })
                JourneyCollectorRules.ExperienceMember(set, id, alternatives)
            }
            require(members.map { it.setId to it.memberId }.distinct().size == members.size)
            return members
        }

        internal fun parseFerryPairs(text: String, islands: Map<String, String>): List<JourneyCollectorRules.FerryPair> {
            val rows = text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.toList()
            require(rows.first() == "origin_geonames\tdestination_geonames\tisland_slug\tsource")
            return rows.drop(1).map { line ->
                val (from, to, island, source) = line.split('\t').also { require(it.size == 4) }
                require(from.toLong() > 0 && to.toLong() > 0 && from != to && source.startsWith("https://"))
                JourneyCollectorRules.FerryPair(from.toLong(), to.toLong(), islands.getValue(island))
            }.also { pairs -> require(pairs.map { it.originGeoname to it.destinationGeoname }.distinct().size == pairs.size) }
        }
    }
}
