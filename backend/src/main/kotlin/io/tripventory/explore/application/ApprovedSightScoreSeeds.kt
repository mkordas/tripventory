package io.tripventory.explore.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.geography.unesco.UnescoCuratedLink
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.springframework.core.io.ClassPathResource
import java.util.UUID

/** Owner-approved editorial scores. Publication and canonical identity are separate decisions. */
internal object ApprovedSightScoreSeeds {
    const val REVIEWED_ON = "2026-12-18"
    const val REVIEW_REFERENCE = "TV-902 owner-approved editorial batch"
    private const val RESOURCE = "catalogue/approved-sight-score-seeds.tsv"
    private const val HEADER = "id\tbinding\tdecision\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale"

    val entries: List<Entry> by lazy {
        ClassPathResource(RESOURCE).inputStream.bufferedReader(Charsets.UTF_8).use { parse(it.readLines()) }
    }

    val ownerScores: Map<String, SightScore> by lazy { entries.associate { it.researchId to it.score } }

    data class Binding(val sourceCode: String, val externalId: String, val expectedId: UUID)
    data class Entry(val researchId: String, val binding: Binding?, val score: SightScore)

    data class PublicationTarget(val entry: Entry, val binding: Binding, val reconciledId: UUID?)

    /** The external ID is authoritative; only an audited identity link may point it at a different UUID. */
    fun publicationTargets(links: List<UnescoCuratedLink>, source: List<Entry> = entries): List<PublicationTarget> {
        val curatedByRef = links.associate { link ->
            link.unescoRef to CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:${link.slug}")
        }
        val targets = source.mapNotNull { entry ->
            val binding = entry.binding ?: return@mapNotNull null
            val reconciledId = curatedByRef[binding.externalId].takeIf {
                binding.sourceCode == UnescoCatalogLoader.SOURCE_CODE
            }
            PublicationTarget(entry, binding, reconciledId)
        }
        val allowedIds = targets.flatMap { listOfNotNull(it.binding.expectedId, it.reconciledId).distinct() }
        require(allowedIds.distinct().size == allowedIds.size) { "Duplicate canonical approved score target" }
        return targets
    }

    fun parse(lines: List<String>): List<Entry> {
        require(lines.firstOrNull() == HEADER && lines.size in 2..5001)
        val rows = lines.drop(1).map { line ->
            val cells = line.split('\t')
            require(cells.size == 10 && cells[0].matches(Regex("[a-z0-9]+(?:-[a-z0-9]+)*")) && cells[2].isNotBlank())
            val binding = when {
                cells[1].isEmpty() -> null
                cells[1] == "curated:${cells[0]}" -> Binding(
                    "TRIPVENTORY_CURATED_SIGHT", cells[0],
                    CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:${cells[0]}"),
                )
                cells[1].matches(Regex("unesco:[1-9][0-9]*")) -> {
                    val ref = cells[1].substringAfter(':')
                    Binding(UnescoCatalogLoader.SOURCE_CODE, ref, UnescoCatalogLoader.entityId(ref))
                }
                else -> error("Invalid approved score binding")
            }
            require(cells[8].length <= 512 && cells[9].length <= 800)
            require(cells[8].startsWith("https://") || cells[8].startsWith("catalogue:"))
            Entry(
                cells[0], binding,
                SightScore(
                    cells[3].toInt(), cells[4].toInt(), cells[5].toInt(), cells[6].toInt(), cells[7].toInt(),
                    rationale = cells[9], source = cells[8], status = SightScoreStatus.REVIEWED,
                ),
            )
        }
        require(rows.map { it.researchId }.distinct().size == rows.size)
        val boundIds = rows.mapNotNull { it.binding?.expectedId }
        require(boundIds.distinct().size == boundIds.size)
        return rows
    }
}
