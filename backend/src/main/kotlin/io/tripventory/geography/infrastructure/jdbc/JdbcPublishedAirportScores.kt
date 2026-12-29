package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.application.AirportScores
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.explore.application.PublicScoreExplanations
import io.tripventory.explore.application.PublishedScoreMethodology
import io.tripventory.shared.api.SightScoreStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.util.UUID

/** Read-only airport score projection for airport snapshots and entity cards. */
@Component
internal class JdbcPublishedAirportScores(private val jdbc: JdbcTemplate) : AirportScores {
    override fun published(): Map<UUID, PublishedSightScore> = query("", emptyArray())

    fun forEntities(ids: Collection<UUID>): Map<UUID, PublishedSightScore> =
        if (ids.isEmpty()) emptyMap() else query(" AND s.geo_entity_id = ANY(?)", arrayOf(ids.toTypedArray()))

    private fun query(filter: String, arguments: Array<Any>): Map<UUID, PublishedSightScore> =
        jdbc.query(
            """SELECT s.*, upper(btrim(a.current_iata_code)) AS score_iata
               FROM current_airport_score s JOIN geo_entity e ON e.id = s.geo_entity_id
               LEFT JOIN airport_detail a ON a.geo_entity_id = s.geo_entity_id
               WHERE e.lifecycle_status = 'ACTIVE'""".trimIndent() + filter,
            { rs, _ ->
                rs.getObject("geo_entity_id", UUID::class.java) to PublishedSightScore(
                    score = SightScore(
                        wow = rs.getInt("wow"), uniqueness = rs.getInt("uniqueness"),
                        significance = rs.getInt("significance"), atmosphere = rs.getInt("atmosphere"),
                        experience = rs.getInt("experience"), rationale = rs.getString("rationale"),
                        source = rs.getString("source"), status = SightScoreStatus.REVIEWED,
                        publicExplanations = rs.getString("score_iata")?.let {
                            PublicScoreExplanations.forSubject("airport:$it")
                        }.orEmpty(),
                        methodology = PublishedScoreMethodology.forReviewReference(rs.getString("review_reference")),
                    ),
                    rank = rs.getInt("score_rank"), ordinal = rs.getInt("score_ordinal"),
                    rankedCount = rs.getInt("ranked_count"), reviewedOn = rs.getString("reviewed_on"),
                )
            },
            *arguments,
        ).toMap()
}
