package io.tripventory.explore.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.geography.unesco.UnescoCuratedLink
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.springframework.core.io.ClassPathResource
import java.util.UUID

/** Audited scope replacements; an independent visitor point never inherits a broad GeoEntity's score. */
internal object OfficialSightScopeAudit {
    private const val HEADER = "previous_research_id\tsubject_id\tprevious_binding"
    private val researchId = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
    private val unescoKey = Regex("unesco:[1-9][0-9]*")
    private val curatedKey = Regex("curated:[a-z0-9]+(?:-[a-z0-9]+)*")
    private val sightKey = Regex("sight:[a-z0-9]+(?:-[a-z0-9]+)*")

    data class Replacement(val previousResearchId: String, val subjectId: String, val previousBinding: String?)

    val rows: List<Replacement> by lazy {
        ClassPathResource("catalogue/official-sight-scope-audit.tsv").inputStream
            .bufferedReader(Charsets.UTF_8).use { parse(it.readLines()) }
    }

    /** Use former score publication identities, not the broad alias suggested by any visitor geometry. */
    fun retiredCanonicalIds(links: List<UnescoCuratedLink>): Set<UUID> {
        val retained = ApprovedSightScoreSeeds.entries.mapTo(hashSetOf()) { it.subjectId }
        val curatedByRef = links.associate { it.unescoRef to it.slug }
        return buildSet {
            for (row in rows) {
                val key = row.previousBinding ?: continue
                require(key !in retained) { "Retired score binding $key is still an official subject" }
                val externalId = key.substringAfter(':')
                if (key.startsWith("unesco:")) {
                    add(UnescoCatalogLoader.entityId(externalId))
                    curatedByRef[externalId]?.let { add(CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$it")) }
                } else {
                    add(CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$externalId"))
                }
            }
        }
    }

    fun parse(lines: List<String>): List<Replacement> {
        require(lines.firstOrNull() == HEADER && lines.size in 1..5001)
        val rows = lines.drop(1).map { line ->
            val cells = line.split('\t')
            require(cells.size == 3 && researchId.matches(cells[0]))
            val (previous, next, priorKey) = cells
            require(sightKey.matches(next) || unescoKey.matches(next) || curatedKey.matches(next))
            require(priorKey.isEmpty() || unescoKey.matches(priorKey) ||
                (curatedKey.matches(priorKey) && previous == priorKey.substringAfter(':')))
            require(next != priorKey) { "An exact replacement cannot retain the old binding" }
            Replacement(previous, next, priorKey.ifEmpty { null })
        }
        require(rows.map { it.previousResearchId }.distinct().size == rows.size)
        require(rows.map { it.subjectId }.distinct().size == rows.size)
        val priorKeys = rows.mapNotNull { it.previousBinding }
        require(priorKeys.distinct().size == priorKeys.size)
        return rows
    }
}
