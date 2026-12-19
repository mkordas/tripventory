package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.explore.application.EditorialCandidateScores
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import org.springframework.jdbc.core.JdbcTemplate
import java.util.UUID

/** Read-only projection. Nothing auto-promotes candidates or derives new visits or memberships. */
internal class JdbcPublishedSightScores(
    private val jdbc: JdbcTemplate,
    private val editorial: EditorialCandidateScores,
) {
    fun forEntities(ids: Collection<UUID>): Map<UUID, PublishedSightScore> {
        if (ids.isEmpty()) return emptyMap()
        val official = editorial.forCanonicalEntities(ids)
        val remaining = ids.filterNot { it in official || editorial.isRetiredCanonical(it) }
        if (remaining.isEmpty()) return official
        // Preserve separately approved exact scores, not stale repository-managed or explicitly retired scopes.
        return official + jdbc.query(
            """SELECT s.* FROM current_sight_score s
                JOIN sight_score origin ON origin.geo_entity_id = s.geo_entity_id
                WHERE s.geo_entity_id = ANY(?) AND origin.repository_managed IS NOT TRUE""".trimIndent(),
            { rs, _ ->
                rs.getObject("geo_entity_id", UUID::class.java) to PublishedSightScore(
                    score = SightScore(
                        wow = rs.getInt("wow"), uniqueness = rs.getInt("uniqueness"),
                        significance = rs.getInt("significance"), atmosphere = rs.getInt("atmosphere"),
                        experience = rs.getInt("experience"), rationale = rs.getString("rationale"),
                        source = rs.getString("source"), status = SightScoreStatus.REVIEWED,
                    ),
                    rank = rs.getInt("score_rank"), ordinal = rs.getInt("score_ordinal"),
                    rankedCount = rs.getInt("ranked_count"), reviewedOn = rs.getString("reviewed_on"),
                    officialRank = false,
                )
            },
            remaining.toTypedArray(),
        ).toMap()
    }
}
