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

    private data class ExactScore(val entityId: UUID, val score: SightScore, val reviewedOn: String)
    private data class RankedSubject(
        val subjectId: String,
        val researchId: String,
        val catalogueEntityId: UUID?,
        val publishedEntityId: UUID?,
        val publishedScore: PublishedSightScore,
    )

    fun current(): Map<String, SightScore> =
        ApprovedSightScoreSeeds.initialEditorialPreviewScores + currentExact().mapValues { it.value.score }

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
        val exact = currentExact()
        val targetsByResearch = targets.associateBy { it.entry.researchId }
        val entries = ApprovedSightScoreSeeds.entries.associateBy { it.subjectId }
        val ranking = SightRanking.reviewed(entries.mapValues { (_, entry) -> exact[entry.researchId]?.score ?: entry.score })
        return ranking.map { ranked ->
            val entry = entries.getValue(ranked.id)
            val actual = exact[entry.researchId]
            val catalogueEntityId = targetsByResearch[entry.researchId]?.let { target ->
                target.reconciledId ?: target.binding.expectedId
            }
            RankedSubject(
                entry.subjectId, entry.researchId, catalogueEntityId, actual?.entityId,
                PublishedSightScore(
                    ranked.score, ranked.rank, ranked.ordinal, ranking.size,
                    actual?.reviewedOn ?: ApprovedSightScoreSeeds.REVIEWED_ON,
                ),
            )
        }
    }

    private fun currentExact(): Map<String, ExactScore> {
        if (targets.isEmpty()) return emptyMap()
        // Match the exact catalogue identity used by startup, including audited UNESCO reconciliations.
        val current = jdbc.query(
            """
            SELECT target.preview_id, s.geo_entity_id, s.wow, s.uniqueness, s.significance,
                   s.atmosphere, s.experience, s.rationale, s.source, s.reviewed_on
            FROM unnest(?::text[], ?::text[], ?::text[], ?::uuid[], ?::uuid[])
                AS target(preview_id, source_code, external_id, expected_id, reconciled_id)
            JOIN geo_entity_external_id x ON x.source_code = target.source_code AND x.external_id = target.external_id
                AND x.geo_entity_id IN (target.expected_id, target.reconciled_id)
            JOIN current_sight_score s ON s.geo_entity_id = x.geo_entity_id
            """.trimIndent(),
            { row, _ ->
                row.getString("preview_id") to ExactScore(
                    entityId = row.getObject("geo_entity_id", UUID::class.java),
                    score = SightScore(
                        wow = row.getInt("wow"), uniqueness = row.getInt("uniqueness"),
                        significance = row.getInt("significance"), atmosphere = row.getInt("atmosphere"),
                        experience = row.getInt("experience"), rationale = row.getString("rationale"),
                        source = row.getString("source"), status = SightScoreStatus.REVIEWED,
                    ),
                    reviewedOn = row.getString("reviewed_on"),
                )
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
