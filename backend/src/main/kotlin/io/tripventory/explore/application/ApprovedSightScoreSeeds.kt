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
    const val REVIEWED_ON = "2026-12-24"
    const val REVIEW_REFERENCE = "TV-1034 rating guide v0.4 re-score"
    private const val RESOURCE = "catalogue/approved-sight-score-seeds.tsv"
    private const val SHARD_DIR = "catalogue/sight-score-seeds"
    private const val HEADER = "place_key\tpreview_id_override\tdecision\twow\tuniqueness\tsignificance\tatmosphere\texperience\tsource\trationale"
    private val previewIdPattern = Regex("[a-z0-9]+(?:-[a-z0-9]+)*")
    private val unescoRefPattern = Regex("[1-9][0-9]*")

    private const val ANCHOR_RESOURCE = "catalogue/standalone-score-anchors.tsv"
    private const val ANCHOR_HEADER = "$HEADER\treviewed_on\treview_reference"
    private val isoDatePattern = Regex("\\d{4}-\\d{2}-\\d{2}")

    val entries: List<Entry> by lazy {
        // Keep the frozen TV-902 research manifest stable while deriving promotions from standalone-sights.tsv.
        val original = CatalogueShards.readTable(RESOURCE, SHARD_DIR, HEADER) { it.substringBefore('\t') }
        val additions = ClassPathResource(ANCHOR_RESOURCE).inputStream
            .bufferedReader(Charsets.UTF_8).use { it.readLines() }
        val standaloneLines = ClassPathResource("catalogue/standalone-sights.tsv").inputStream
            .bufferedReader(Charsets.UTF_8).use { it.readLines() }
        val standaloneSlugs = standaloneLines.drop(1).filter { it.isNotBlank() }
            .mapTo(mutableSetOf()) { it.substringBefore('\t') }
        loadEntries(original, additions, standaloneSlugs)
    }

    internal fun loadEntries(
        originalLines: List<String>,
        anchorLines: List<String>,
        standaloneSlugs: Set<String>,
    ): List<Entry> {
        require(anchorLines.firstOrNull() == ANCHOR_HEADER) { "Bad standalone score anchor header" }
        val promoted = originalLines.mapIndexed { index, line ->
            if (index == 0) return@mapIndexed line
            val key = line.substringBefore('\t')
            val namespace = key.substringBefore(':')
            val slug = key.substringAfter(':', "")
            if (namespace in setOf("candidate", "sight") && slug in standaloneSlugs) {
                "curated:$slug" + line.removePrefix(key)
            } else {
                line
            }
        }
        val anchorData = anchorLines.drop(1).filter { it.isNotBlank() }.map { line ->
            val cells = line.split('\t')
            require(cells.size == 12 && isoDatePattern.matches(cells[10]) && cells[11].isNotBlank()) {
                "Bad standalone score anchor row: $line"
            }
            Triple(cells.take(10).joinToString("\t"), cells[10], cells[11])
        }
        val metadataByIndex = anchorData.mapIndexed { i, (_, reviewedOn, ref) ->
            (promoted.size - 1 + i) to (reviewedOn to ref)
        }.toMap()
        return parse(promoted + anchorData.map { it.first }).mapIndexed { index, entry ->
            val meta = metadataByIndex[index] ?: return@mapIndexed entry
            entry.copy(
                reviewedOn = meta.first, reviewReference = meta.second,
                score = entry.score.copy(methodology = PublishedScoreMethodology.forReviewReference(meta.second)),
            )
        }
    }

    val initialEditorialPreviewScores: Map<String, SightScore> by lazy { entries.associate { it.researchId to it.score } }

    data class Binding(val sourceCode: String, val externalId: String, val expectedId: UUID)
    data class Entry(val subjectId: String, val researchId: String, val binding: Binding?, val score: SightScore,
        val reviewedOn: String = REVIEWED_ON,
        val reviewReference: String = REVIEW_REFERENCE,
    )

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
            require(cells.size == 10 && cells[2].isNotBlank())
            val namespace = cells[0].substringBefore(':')
            val key = cells[0].substringAfter(':', "")
            val defaultPreviewId = if (namespace == "unesco") "unesco-$key" else key
            val previewOverride = cells[1]
            require(previewOverride.isEmpty() || (
                namespace == "unesco" && previewIdPattern.matches(previewOverride) && previewOverride != defaultPreviewId
            )) { "Preview override is only for a different established UNESCO candidate ID" }
            val binding = when (namespace) {
                "candidate", "sight" -> {
                    require(previewIdPattern.matches(key))
                    null
                }
                "curated" -> {
                    require(previewIdPattern.matches(key))
                    Binding(
                        "TRIPVENTORY_CURATED_SIGHT", key,
                        CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:$key"),
                    )
                }
                "unesco" -> {
                    require(unescoRefPattern.matches(key))
                    Binding(UnescoCatalogLoader.SOURCE_CODE, key, UnescoCatalogLoader.entityId(key))
                }
                else -> error("Invalid approved score place key")
            }
            require(cells[8].length <= 512 && cells[9].length <= 800)
            require(cells[8].startsWith("https://") || cells[8].startsWith("catalogue:"))
            val subjectId = if (namespace == "candidate") "sight:$key" else cells[0]
            Entry(
                subjectId,
                previewOverride.ifEmpty { defaultPreviewId }, binding,
                SightScore(
                    cells[3].toInt(), cells[4].toInt(), cells[5].toInt(), cells[6].toInt(), cells[7].toInt(),
                    rationale = cells[9], source = cells[8], status = SightScoreStatus.REVIEWED,
                    methodology = PublishedScoreMethodology.forReviewReference(REVIEW_REFERENCE),
                    publicExplanations = PublicScoreExplanations.forSubject(subjectId),
                ),
            )
        }
        require(rows.map { it.researchId }.distinct().size == rows.size)
        require(rows.map { it.subjectId }.distinct().size == rows.size)
        val boundIds = rows.mapNotNull { it.binding?.expectedId }
        require(boundIds.distinct().size == boundIds.size)
        return rows
    }
}
