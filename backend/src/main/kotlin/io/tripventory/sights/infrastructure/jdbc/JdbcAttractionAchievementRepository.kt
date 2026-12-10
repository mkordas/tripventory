package io.tripventory.sights.infrastructure.jdbc

import io.tripventory.sights.application.AttractionAchievementRepository
import io.tripventory.sights.domain.AchievementConfirmation
import io.tripventory.sights.domain.AchievementObservation
import io.tripventory.sights.domain.AttractionAchievement
import io.tripventory.sights.domain.AttractionAchievementKey
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.LocalDate
import java.util.UUID

@Repository
class JdbcAttractionAchievementRepository(private val jdbc: JdbcTemplate) : AttractionAchievementRepository {
    override fun list(userId: UUID, parentId: UUID, language: String): List<AttractionAchievement> = jdbc.query(
        """SELECT a.slug, COALESCE(t.title, en.title) AS title, COALESCE(t.criterion, en.criterion) AS criterion,
                  c.id, c.confirmed_at, c.observed_on, c.observed_territory_id, c.observed_elevation_meters
             FROM published_attraction_achievement a
             JOIN attraction_achievement_text en USING (parent_geo_entity_id, slug)
             LEFT JOIN attraction_achievement_text t
               ON t.parent_geo_entity_id = a.parent_geo_entity_id AND t.slug = a.slug AND t.language_tag = ?
             LEFT JOIN attraction_achievement_confirmation c
               ON c.parent_geo_entity_id = a.parent_geo_entity_id AND c.slug = a.slug
                  AND c.user_id = ? AND c.revoked_at IS NULL
            WHERE a.parent_geo_entity_id = ? AND en.language_tag = 'en'
            ORDER BY a.slug""".trimIndent(),
        { rs, _ -> AttractionAchievement(rs.getString("slug"), rs.getString("title"), rs.getString("criterion"), rs.confirmation()) },
        language, userId, parentId
    )

    override fun isTerritorialUnit(id: UUID): Boolean = jdbc.queryForObject(
        "SELECT EXISTS(SELECT 1 FROM geo_entity WHERE id = ? AND entity_type = 'TERRITORIAL_UNIT')",
        Boolean::class.java, id
    ) == true

    override fun confirm(userId: UUID, key: AttractionAchievementKey, observation: AchievementObservation): Boolean =
        jdbc.query(
            """INSERT INTO attraction_achievement_confirmation AS current_confirmation
                   (id, user_id, parent_geo_entity_id, slug, observed_on, observed_territory_id, observed_elevation_meters)
               SELECT ?, ?, a.parent_geo_entity_id, a.slug, ?, ?, ?
                 FROM published_attraction_achievement a
                WHERE a.parent_geo_entity_id = ? AND a.slug = ?
               ON CONFLICT (user_id, parent_geo_entity_id, slug) DO UPDATE SET
                   confirmed_at = CASE WHEN current_confirmation.revoked_at IS NULL THEN current_confirmation.confirmed_at ELSE now() END,
                   revoked_at = NULL,
                   observed_on = EXCLUDED.observed_on,
                   observed_territory_id = EXCLUDED.observed_territory_id,
                   observed_elevation_meters = EXCLUDED.observed_elevation_meters
               RETURNING id""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, UUID.randomUUID(), userId, observation.observedOn,
            observation.observedTerritoryId, observation.observedElevationMeters, key.parentGeoEntityId, key.slug
        ).isNotEmpty()

    override fun revoke(userId: UUID, key: AttractionAchievementKey) {
        jdbc.update(
            """UPDATE attraction_achievement_confirmation SET revoked_at = now()
                WHERE user_id = ? AND parent_geo_entity_id = ? AND slug = ? AND revoked_at IS NULL""".trimIndent(),
            userId, key.parentGeoEntityId, key.slug
        )
    }

    private fun ResultSet.confirmation(): AchievementConfirmation? =
        getObject("id", UUID::class.java)?.let { id ->
            AchievementConfirmation(
                id,
                getTimestamp("confirmed_at").toInstant(),
                AchievementObservation(
                    getObject("observed_on", LocalDate::class.java),
                    getObject("observed_territory_id", UUID::class.java),
                    getObject("observed_elevation_meters", Int::class.javaObjectType),
                ),
            )
        }
}
