package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.AchievementArtworkResolver
import io.tripventory.achievements.application.TierEvidenceArt
import io.tripventory.geography.infrastructure.jdbc.placeArtKeySql
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcAchievementArtworkResolver(private val jdbc: JdbcTemplate) : AchievementArtworkResolver {
    override fun resolve(entityIds: Set<String>): Map<String, TierEvidenceArt> {
        val ids = entityIds.mapNotNull { id -> runCatching { UUID.fromString(id) }.getOrNull() }.toSet()
        if (ids.isEmpty()) return emptyMap()
        return jdbc.query(
            """SELECT e.id, e.canonical_name AS display_name, pd.category_code,
                      ${placeArtKeySql("e.id", "pd.unesco_ref")} AS art_key
                 FROM geo_entity e
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
                WHERE e.entity_type = 'ATTRACTION'
                  AND e.id = ANY(?::uuid[])""".trimIndent(),
            { resultSet, _ ->
                TierEvidenceArt(
                    id = resultSet.getObject("id", UUID::class.java).toString(),
                    name = resultSet.getString("display_name"),
                    artKey = resultSet.getString("art_key"),
                    categoryCode = resultSet.getString("category_code")
                )
            },
            ids.toTypedArray()
        ).associateBy { it.id }
    }
}
