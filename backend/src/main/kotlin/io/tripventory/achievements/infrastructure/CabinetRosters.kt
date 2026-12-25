package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.ResolvedMembership
import io.tripventory.achievements.application.TravelPatternMembership
import io.tripventory.countries.application.CountryCategoryRules
import io.tripventory.countries.application.TerritoryCatalogSyncService
import io.tripventory.geography.application.ContinentCatalogLoader
import io.tripventory.shared.api.AchievementMemberDto
import io.tripventory.shared.domain.TravelContinent
import io.tripventory.shared.resources.Utf8Properties
import tools.jackson.module.kotlin.jacksonObjectMapper

/** Static editions supply the possible members. Only the evaluator's actual member IDs earn checks. */
internal object CabinetRosters {
    private fun resource(path: String) = checkNotNull(javaClass.classLoader.getResourceAsStream(path))
        .bufferedReader(Charsets.UTF_8).use { it.readText() }

    private val labels by lazy {
        TerritoryCatalogSyncService.SUPPORTED_LOCALES.associateWith {
            Utf8Properties.parseStrict(resource("catalogue/territories-i18n/$it.properties"))
        }
    }

    private val countries by lazy {
        val continents = ContinentCatalogLoader.loadResource()
        val rows = jacksonObjectMapper().readTree(resource(TerritoryCatalogSyncService.ISO_MANIFEST_RESOURCE)).get("territories")
        val sets = mutableMapOf<String, MutableList<String>>()
        for (i in 0 until rows.size()) {
            val row = rows.get(i)
            val code = row.get("isoAlpha3").asString()
            sets.getOrPut("ISO_249_TERRITORIES") { mutableListOf() }.add(code)
            if ("UN_MEMBER_STATE" !in CountryCategoryRules.categoryCodes(row.get("isoAlpha2").asString())) continue
            sets.getOrPut("UN_193_COUNTRIES") { mutableListOf() }.add(code)
            val continent = continents.assignmentOf(code)?.productContinent ?: continue
            sets.getOrPut("UN_CONTINENT_${continent.name}") { mutableListOf() }.add(code)
        }
        sets
    }

    fun checklists(resolved: ResolvedMembership, language: String): Map<String, List<AchievementMemberDto>> = buildMap {
        val names = labels[language] ?: labels.getValue("en")
        for ((set, codes) in countries) {
            val members = resolved.collected[set] ?: continue
            val visited = members.mapNotNullTo(hashSetOf()) { resolved.countryCodes[it] }
            if (visited.size != members.size || !codes.containsAll(visited)) continue
            put(set, codes.map { AchievementMemberDto(it, names.getValue(it), it in visited) })
        }
        val pairs = resolved.collected[TravelPatternMembership.CONTINENT_PAIRS] ?: return@buildMap
        val regions = TravelContinent.entries.filter { it != TravelContinent.AN }.map { it.name }.sorted()
        put(TravelPatternMembership.CONTINENT_PAIRS, regions.flatMapIndexed { index, from ->
            regions.drop(index + 1).map { to ->
                val key = "$from:$to"
                AchievementMemberDto(key, key, key in pairs)
            }
        })
    }
}
