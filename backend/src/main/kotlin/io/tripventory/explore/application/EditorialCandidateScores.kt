package io.tripventory.explore.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.api.EditorialSightDto
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightRanking
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.util.UUID

/** One official editorial ranking; only reviewed exact catalogue bindings can resolve to a GeoEntity. */
@Service
class EditorialCandidateScores(
    private val jdbc: JdbcTemplate,
    private val unesco: UnescoCatalogLoader,
) {
    private val targets by lazy { ApprovedSightScoreSeeds.publicationTargets(unesco.curatedLinks) }
    private val retiredCanonicalIds by lazy { OfficialSightScopeAudit.retiredCanonicalIds(unesco.curatedLinks) }

    internal fun isRetiredCanonical(id: UUID): Boolean = id in retiredCanonicalIds

    private data class ExactScore(val score: SightScore, val reviewedOn: String)
    private data class CatalogueBinding(val entityId: UUID, val published: ExactScore?)
    private data class RankedSubject(
        val subjectId: String,
        val researchId: String,
        val catalogueEntityId: UUID?,
        val publishedEntityId: UUID?,
        val publishedScore: PublishedSightScore,
    )

    fun current(): Map<String, SightScore> =
        ApprovedSightScoreSeeds.initialEditorialPreviewScores + currentBindings().mapNotNull { (id, binding) ->
            binding.published?.score?.let { id to it }
        }.toMap()

    fun official(geometry: CandidatePreviewSnapshotDto): List<EditorialSightDto> {
        val placesById = geometry.places.associateBy { it.id }
        return rankedSubjects().map { entry ->
            val place = checkNotNull(OfficialSightPoints.bySubjectId[entry.subjectId] ?: placesById[entry.researchId]) {
                "Missing exact visitor geometry for ${entry.subjectId}"
            }
            val visitorPointName = visitorPointDisplayNames[entry.subjectId]
            EditorialSightDto(
                subjectId = entry.subjectId,
                place = place.copy(
                    name = visitorPointName ?: place.name,
                    aliases = if (visitorPointName != null) (listOf(place.name) + place.aliases).distinct() else place.aliases,
                    canonicalIdentity = entry.subjectId.takeIf { entry.catalogueEntityId != null },
                    score = null,
                ),
                canonicalEntityId = entry.catalogueEntityId?.toString(),
                publishedScore = entry.publishedScore,
                canRecordVisit = entry.catalogueEntityId != null,
            )
        }
    }

    fun forCanonicalEntities(ids: Collection<UUID>): Map<UUID, PublishedSightScore> {
        val requested = ids.toHashSet()
        if (targets.none { it.binding.expectedId in requested || it.reconciledId?.let(requested::contains) == true }) return emptyMap()
        return rankedSubjects().mapNotNull { item ->
            item.publishedEntityId?.takeIf { it in requested }?.let { it to item.publishedScore }
        }.toMap()
    }

    // Disambiguate reviewed physical points from the overlapping UNESCO catalogue entry.
    // The research fixture is generated independently and is not the public display contract.
    private val visitorPointDisplayNames = mapOf(
        "sight:colosseum" to "Colosseum Amphitheatre",
        "sight:machu-picchu" to "Machu Picchu Citadel",
        "sight:sagrada-familia" to "Sagrada Família Basilica",
    )

    private fun rankedSubjects(): List<RankedSubject> {
        val bindings = currentBindings()
        val entries = ApprovedSightScoreSeeds.entries.associateBy { it.subjectId }
        val ranking = SightRanking.reviewed(entries.mapValues { (_, entry) -> bindings[entry.researchId]?.published?.score ?: entry.score })
        return ranking.map { ranked ->
            val entry = entries.getValue(ranked.id)
            val binding = bindings[entry.researchId]
            val published = binding?.published
            RankedSubject(
                entry.subjectId, entry.researchId, binding?.entityId,
                binding?.entityId?.takeIf { published != null },
                PublishedSightScore(
                    ranked.score, ranked.rank, ranked.ordinal, ranking.size,
                    published?.reviewedOn ?: entry.reviewedOn,
                ),
            )
        }
    }

    private fun currentBindings(): Map<String, CatalogueBinding> {
        if (targets.isEmpty()) return emptyMap()
        // Match the exact catalogue identity used by startup, including audited UNESCO reconciliations.
        val byPreviewId = targets.associateBy { it.entry.researchId }
        val current = jdbc.query(
            """
            SELECT target.preview_id, e.id AS catalogue_id, s.geo_entity_id AS score_id, s.wow, s.uniqueness, s.significance,
                   s.atmosphere, s.experience, s.rationale, s.source, s.reviewed_on, s.review_reference
            FROM unnest(?::text[], ?::text[], ?::text[], ?::uuid[], ?::uuid[])
                AS target(preview_id, source_code, external_id, expected_id, reconciled_id)
            JOIN geo_entity_external_id x ON x.source_code = target.source_code AND x.external_id = target.external_id
                AND x.geo_entity_id IN (target.expected_id, target.reconciled_id)
            JOIN geo_entity e ON e.id = x.geo_entity_id
            LEFT JOIN current_sight_score s ON s.geo_entity_id = e.id
            WHERE ${ExploreIdentity.PUBLISHED}
            """.trimIndent(),
            { row, _ ->
                val published = row.getObject("score_id", UUID::class.java)?.let {
                    ExactScore(
                        score = SightScore(
                            wow = row.getInt("wow"), uniqueness = row.getInt("uniqueness"),
                            significance = row.getInt("significance"), atmosphere = row.getInt("atmosphere"),
                            experience = row.getInt("experience"), rationale = row.getString("rationale"),
                            source = row.getString("source"), status = SightScoreStatus.REVIEWED,
                            publicExplanations = byPreviewId.getValue(row.getString("preview_id")).entry.score.publicExplanations,
                            methodology = PublishedScoreMethodology.forReviewReference(row.getString("review_reference")),
                        ),
                        reviewedOn = row.getString("reviewed_on"),
                    )
                }
                row.getString("preview_id") to CatalogueBinding(row.getObject("catalogue_id", UUID::class.java), published)
            },
            targets.map { it.entry.researchId }.toTypedArray(),
            targets.map { it.binding.sourceCode }.toTypedArray(),
            targets.map { it.binding.externalId }.toTypedArray(),
            targets.map { it.binding.expectedId }.toTypedArray(),
            targets.map { it.reconciledId ?: it.binding.expectedId }.toTypedArray(),
        ).toMap()
        return current
    }
}
