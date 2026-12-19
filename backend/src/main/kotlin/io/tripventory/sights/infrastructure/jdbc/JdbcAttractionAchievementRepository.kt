package io.tripventory.sights.infrastructure.jdbc

import io.tripventory.shared.api.AchievementElevationExtremaDto
import io.tripventory.shared.api.AchievementElevationExtremeDto
import io.tripventory.shared.api.AchievementElevationSiteDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.sights.application.AttractionAchievementDefinition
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
        """SELECT d.slug, d.tier, d.latitude, d.longitude,
                  COALESCE(t.title, en.title) AS title, COALESCE(t.criterion, en.criterion) AS criterion,
                  c.id, c.confirmed_at, c.observed_on, c.observed_territory_id, c.observed_elevation_meters,
                  a.slug IS NULL AS archived, effective.id IS NOT NULL AS counts_toward_progress
             FROM attraction_achievement d
             LEFT JOIN published_attraction_achievement a
               ON a.parent_geo_entity_id = d.parent_geo_entity_id AND a.slug = d.slug
             JOIN attraction_achievement_text en
               ON en.parent_geo_entity_id = d.parent_geo_entity_id AND en.slug = d.slug AND en.language_tag = 'en'
             LEFT JOIN attraction_achievement_text t
               ON t.parent_geo_entity_id = d.parent_geo_entity_id AND t.slug = d.slug AND t.language_tag = ?
             LEFT JOIN attraction_achievement_confirmation c
               ON c.parent_geo_entity_id = d.parent_geo_entity_id AND c.slug = d.slug
                  AND c.user_id = ? AND c.revoked_at IS NULL
             LEFT JOIN effective_attraction_achievement_confirmation effective ON effective.id = c.id
            WHERE d.parent_geo_entity_id = ? AND (a.slug IS NOT NULL OR c.id IS NOT NULL)
            ORDER BY (a.slug IS NULL), d.slug""".trimIndent(),
        { rs, _ -> AttractionAchievement(
            rs.getString("slug"), rs.getString("title"), rs.getString("criterion"), rs.getString("tier"),
            RarityTier.valueOf(rs.getString("tier")).entityTp, rs.nullableDouble("latitude"), rs.nullableDouble("longitude"),
            rs.confirmation(), rs.getBoolean("archived"), rs.getBoolean("counts_toward_progress")
        ) },
        language, userId, parentId
    )

    override fun isTerritorialUnit(id: UUID): Boolean = jdbc.queryForObject(
        "SELECT EXISTS(SELECT 1 FROM geo_entity WHERE id = ? AND entity_type = 'TERRITORIAL_UNIT')",
        Boolean::class.java, id
    ) == true

    /** Both directions share one statement snapshot, even during concurrent edits or revocations. */
    override fun elevationExtrema(userId: UUID, language: String, tieSample: Int): AchievementElevationExtremaDto {
        require(tieSample > 0)
        data class Row(val direction: String, val id: UUID, val name: String, val meters: Int, val total: Int)
        val rows = jdbc.query(
            """WITH observed AS (
                   SELECT DISTINCT c.parent_geo_entity_id AS site_id, c.observed_elevation_meters AS meters
                     FROM effective_attraction_achievement_confirmation c
                    WHERE c.user_id = ? AND c.observed_elevation_meters IS NOT NULL
               ), best(direction, meters) AS (
                   SELECT 'highest', max(meters) FROM observed
                   UNION ALL
                   SELECT 'lowest', min(meters) FROM observed
               ), candidates AS (
                   SELECT best.direction, o.site_id, o.meters,
                          COALESCE((SELECT n.name FROM geo_entity_name n
                                     WHERE n.geo_entity_id = o.site_id AND lower(n.language_tag) IN (?, 'en')
                                     ORDER BY (lower(n.language_tag) = ?) DESC, n.is_preferred_name DESC, n.name
                                     LIMIT 1), ge.canonical_name) AS name
                     FROM observed o
                     JOIN best ON best.meters = o.meters
                     JOIN geo_entity ge ON ge.id = o.site_id
               ), ranked AS (
                   SELECT *, count(*) OVER (PARTITION BY direction) AS total,
                          row_number() OVER (PARTITION BY direction ORDER BY name, site_id) AS sample_rank
                     FROM candidates
               )
               SELECT direction, site_id, name, meters, total
                 FROM ranked WHERE sample_rank <= ?
                ORDER BY direction, sample_rank""".trimIndent(),
            { rs, _ ->
                Row(rs.getString("direction"), rs.getObject("site_id", UUID::class.java),
                    rs.getString("name"), rs.getInt("meters"), rs.getInt("total"))
            },
            userId, language, language, tieSample
        ).groupBy { it.direction }
        fun extreme(direction: String): AchievementElevationExtremeDto? {
            val sites = rows[direction].orEmpty()
            val first = sites.firstOrNull() ?: return null
            return AchievementElevationExtremeDto(
                first.meters, first.total, sites.map { AchievementElevationSiteDto(it.id.toString(), it.name) }
            )
        }
        return AchievementElevationExtremaDto(highest = extreme("highest"), lowest = extreme("lowest"))
    }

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

    override fun syncCatalog(definitions: List<AttractionAchievementDefinition>) {
        // A confirmed criterion must not silently acquire a new meaning. Serialize
        // catalogue changes with writes to confirmations (normally startup only).
        jdbc.execute("LOCK TABLE attraction_achievement_confirmation IN SHARE ROW EXCLUSIVE MODE")
        val definitionsByKey = definitions.associateBy { AttractionAchievementKey(it.parentGeoEntityId, it.slug) }
        val copyReviews = AchievementCriterionCopyReviews.load()
        jdbc.query(
            """SELECT a.parent_geo_entity_id, a.slug, a.tier, a.latitude, a.longitude,
                      t.language_tag, t.criterion
                 FROM attraction_achievement a
                 JOIN attraction_achievement_text t USING (parent_geo_entity_id, slug)
                WHERE EXISTS (SELECT 1 FROM attraction_achievement_confirmation c
                              WHERE (c.parent_geo_entity_id, c.slug) = (a.parent_geo_entity_id, a.slug))""".trimIndent(),
            org.springframework.jdbc.core.RowCallbackHandler { rs ->
                val key = AttractionAchievementKey(rs.getObject("parent_geo_entity_id", UUID::class.java), rs.getString("slug"))
                val current = definitionsByKey[key]
                if (current != null) {
                    check(current.tier.name == rs.getString("tier") &&
                        current.latitude == rs.nullableDouble("latitude") &&
                        current.longitude == rs.nullableDouble("longitude") &&
                        copyReviews.permits(key, rs.getString("language_tag"), rs.getString("criterion"),
                            current.criteria.getValue(rs.getString("language_tag")))) {
                        "Confirmed achievement ${key.slug} changed criterion, rarity or point; use a new version key"
                    }
                }
            }
        )
        val keys = definitions.map { "${it.parentGeoEntityId}/${it.slug}" }
        jdbc.update(
            "UPDATE attraction_achievement SET published = false WHERE published AND (parent_geo_entity_id::text || '/' || slug) <> ALL (?::text[])",
            { ps -> ps.setArray(1, ps.connection.createArrayOf("text", keys.toTypedArray())) }
        )
        definitions.forEach { d ->
            jdbc.update(
                """INSERT INTO attraction_achievement (parent_geo_entity_id, slug, published, tier, latitude, longitude) VALUES (?, ?, false, ?, ?, ?)
                   ON CONFLICT (parent_geo_entity_id, slug) DO UPDATE SET
                     tier = EXCLUDED.tier, latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude""".trimIndent(),
                d.parentGeoEntityId, d.slug, d.tier.name, d.latitude, d.longitude
            )
            d.titles.forEach { (lang, title) ->
                jdbc.update(
                    """INSERT INTO attraction_achievement_text (parent_geo_entity_id, slug, language_tag, title, criterion)
                       VALUES (?, ?, ?, ?, ?)
                       ON CONFLICT (parent_geo_entity_id, slug, language_tag)
                       DO UPDATE SET title = EXCLUDED.title, criterion = EXCLUDED.criterion""".trimIndent(),
                    d.parentGeoEntityId, d.slug, lang, title, d.criteria.getValue(lang)
                )
            }
            // Publish only after all seven locales exist (the published view also enforces this).
            jdbc.update("UPDATE attraction_achievement SET published = true WHERE parent_geo_entity_id = ? AND slug = ?", d.parentGeoEntityId, d.slug)
        }
        // Verify the exact canonical keys, not only the total number of rows.
        // A missing locale or parent must fail the atomic import rather than leave an empty checklist.
        val published = jdbc.query(
            "SELECT parent_geo_entity_id::text || '/' || slug FROM published_attraction_achievement",
            { rs, _ -> rs.getString(1) }
        ).toSet()
        val expected = keys.toSet()
        check(published == expected) {
            "Achievement publication mismatch: missing=${expected - published}, unexpected=${published - expected}"
        }
    }

    private fun ResultSet.nullableDouble(column: String): Double? = getDouble(column).takeUnless { wasNull() }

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
