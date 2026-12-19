package io.tripventory.explore.application

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service

/** Repository editorial scores, with current published canonical values taking precedence. */
@Service
class EditorialCandidateScores(
    private val jdbc: JdbcTemplate,
    private val unesco: UnescoCatalogLoader,
) {
    private val targets by lazy { ApprovedSightScoreSeeds.publicationTargets(unesco.curatedLinks) }

    fun current(): Map<String, SightScore> {
        val preview = ApprovedSightScoreSeeds.initialEditorialPreviewScores
        if (targets.isEmpty()) return preview
        // Match the exact catalogue identity used by startup, including audited UNESCO reconciliations.
        val current = jdbc.query(
            """
            SELECT target.preview_id, s.wow, s.uniqueness, s.significance, s.atmosphere, s.experience, s.rationale, s.source
            FROM unnest(?::text[], ?::text[], ?::text[], ?::uuid[], ?::uuid[])
                AS target(preview_id, source_code, external_id, expected_id, reconciled_id)
            JOIN geo_entity_external_id x ON x.source_code = target.source_code AND x.external_id = target.external_id
                AND x.geo_entity_id IN (target.expected_id, target.reconciled_id)
            JOIN current_sight_score s ON s.geo_entity_id = x.geo_entity_id
            """.trimIndent(),
            { row, _ ->
                row.getString("preview_id") to SightScore(
                    wow = row.getInt("wow"), uniqueness = row.getInt("uniqueness"),
                    significance = row.getInt("significance"), atmosphere = row.getInt("atmosphere"),
                    experience = row.getInt("experience"), rationale = row.getString("rationale"),
                    source = row.getString("source"), status = SightScoreStatus.REVIEWED,
                )
            },
            targets.map { it.entry.researchId }.toTypedArray(),
            targets.map { it.binding.sourceCode }.toTypedArray(),
            targets.map { it.binding.externalId }.toTypedArray(),
            targets.map { it.binding.expectedId }.toTypedArray(),
            targets.map { it.reconciledId ?: it.binding.expectedId }.toTypedArray(),
        ).toMap()
        return preview + current
    }
}
