package io.tripventory.story.application

import io.tripventory.common.regionalFlagEmoji
import io.tripventory.shared.api.StoryCandidatePlaceDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * Bounded indexed candidate resolver (TV-1170, §4.8, §8).
 *
 * 1. Exact case-insensitive match on `geo_entity.canonical_name` or `geo_entity_name.name` (scoped by country hint when present).
 * 2. Bounded `pg_trgm` similarity fallback (`LIMIT 8`, uses `V37` GIN indexes) to recover Polish inflection, exonyms,
 *    and speech errors (e.g., "Mariacel" -> `Mariazell, Austria`).
 * Never loads the full `geo_entity` graph; never forces a wrong ambiguous match (returns candidates for picker).
 */
@Repository
class JdbcPlaceCandidateResolver(private val jdbc: JdbcTemplate) {

    data class Resolution(
        val bestMatch: StoryCandidatePlaceDto?,
        val candidates: List<StoryCandidatePlaceDto>,
        val needsUserPicker: Boolean
    )

    fun resolve(rawMention: String, canonicalHint: String? = null, countryHint: String? = null, limit: Int = 8): Resolution {
        val queries = listOfNotNull(canonicalHint?.trim(), rawMention.trim())
            .filter { it.isNotEmpty() && it.length <= 120 }
            .distinctBy { it.lowercase() }
        if (queries.isEmpty()) return Resolution(null, emptyList(), false)

        // Stage 1: Exact name lookup
        for (q in queries) {
            val exact = findExact(q, countryHint, limit)
            if (exact.isNotEmpty()) {
                val filtered = filterByCountry(exact, countryHint)
                val pool = filtered.ifEmpty { exact }
                // Single unique match (or a country sharing name with a sight) resolves cleanly.
                pool.singleOrNull()?.let { return Resolution(it, pool, needsUserPicker = false) }
                pool.filter { it.entityType == "TERRITORIAL_UNIT" }.singleOrNull()?.let {
                    return Resolution(it, pool, needsUserPicker = false)
                }
                // Multiple candidates in the same pool -> return picker so user never gets a silently wrong city.
                return Resolution(pool.first(), pool, needsUserPicker = true)
            }
        }

        // Stage 2: Bounded pg_trgm similarity lookup for typos/inflection/speech errors (e.g. "Mariacel" -> "Mariazell")
        val primary = queries.first()
        val fuzzy = findFuzzy(primary, countryHint, limit)
        if (fuzzy.isNotEmpty()) {
            val top = fuzzy.first()
            val runnerUpSim = fuzzy.getOrNull(1)?.similarity ?: 0.0
            val clearWinner = top.similarity >= 0.72 && (top.similarity - runnerUpSim) >= 0.15
            return Resolution(top, fuzzy, needsUserPicker = !clearWinner)
        }

        return Resolution(null, emptyList(), needsUserPicker = false)
    }

    /** Convenience lookup for a country or city used as a Travel Base or origin. */
    fun resolveTerritoryOrCity(name: String, countryHint: String? = null): StoryCandidatePlaceDto? =
        resolve(name, name, countryHint).bestMatch

    private fun findExact(name: String, countryHint: String?, limit: Int): List<StoryCandidatePlaceDto> = jdbc.query(
        """SELECT e.id, e.canonical_name, e.entity_type,
                  coalesce(c.population, 0) AS pop,
                  (SELECT ST_Y(ST_PointOnSurface(g.geom)) FROM geo_entity_geometry g WHERE g.geo_entity_id = e.id AND g.geometry_role = 'PRIMARY' LIMIT 1) AS lat,
                  (SELECT ST_X(ST_PointOnSurface(g.geom)) FROM geo_entity_geometry g WHERE g.geo_entity_id = e.id AND g.geometry_role = 'PRIMARY' LIMIT 1) AS lon,
                  (SELECT p.canonical_name FROM geo_entity_relationship r JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                    WHERE r.child_geo_entity_id = e.id AND p.entity_type = 'TERRITORIAL_UNIT' LIMIT 1) AS country_name,
                  (SELECT t.iso_3166_1_alpha2 FROM geo_entity_relationship r JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                    WHERE r.child_geo_entity_id = e.id AND t.iso_3166_1_alpha2 IS NOT NULL LIMIT 1) AS country_code,
                  (SELECT e2.external_id FROM geo_entity_external_id e2
                    WHERE e2.geo_entity_id = e.id AND e2.source_code = 'TRIPVENTORY_CURATED_SIGHT' LIMIT 1) AS art_slug,
                  EXISTS(SELECT 1 FROM collection_member cm JOIN collection col ON col.id = cm.collection_id
                          WHERE cm.geo_entity_id = e.id AND col.system_code IN ('WORLD_CAPITALS','TOP_CITIES_250')) AS is_visible_city
             FROM geo_entity e
             LEFT JOIN city_detail c ON c.geo_entity_id = e.id
            WHERE e.entity_type IN ('CITY','ATTRACTION','TERRITORIAL_UNIT')
              AND e.canonical_entity_id IS NULL
              AND e.lifecycle_status = 'ACTIVE'
              AND e.id IN (
                  SELECT id FROM geo_entity WHERE lower(canonical_name) = lower(?)
                  UNION
                  SELECT geo_entity_id FROM geo_entity_name WHERE lower(name) = lower(?)
              )
            ORDER BY (e.entity_type = 'TERRITORIAL_UNIT') DESC, coalesce(c.population, 0) DESC, e.canonical_name
            LIMIT ?""".trimIndent(),
        { rs, _ -> mapCandidate(rs, similarity = 1.0) },
        name, name, limit
    ).let { rows ->
        if (countryHint.isNullOrBlank()) rows
        else filterByCountry(rows, countryHint).ifEmpty { rows }
    }

    private fun findFuzzy(name: String, countryHint: String?, limit: Int): List<StoryCandidatePlaceDto> = jdbc.query(
        """WITH matches AS (
               SELECT e.id, GREATEST(similarity(lower(e.canonical_name), lower(?)), coalesce(max(similarity(lower(n.name), lower(?))), 0)) AS sim
                 FROM geo_entity e
                 LEFT JOIN geo_entity_name n ON n.geo_entity_id = e.id
                WHERE e.entity_type IN ('CITY','ATTRACTION','TERRITORIAL_UNIT')
                  AND e.canonical_entity_id IS NULL
                  AND e.lifecycle_status = 'ACTIVE'
                  AND (lower(e.canonical_name) % lower(?) OR lower(n.name) % lower(?))
                GROUP BY e.id, e.canonical_name
                ORDER BY sim DESC
                LIMIT 24
           )
           SELECT e.id, e.canonical_name, e.entity_type, m.sim,
                  (SELECT ST_Y(ST_PointOnSurface(g.geom)) FROM geo_entity_geometry g WHERE g.geo_entity_id = e.id AND g.geometry_role = 'PRIMARY' LIMIT 1) AS lat,
                  (SELECT ST_X(ST_PointOnSurface(g.geom)) FROM geo_entity_geometry g WHERE g.geo_entity_id = e.id AND g.geometry_role = 'PRIMARY' LIMIT 1) AS lon,
                  (SELECT p.canonical_name FROM geo_entity_relationship r JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                    WHERE r.child_geo_entity_id = e.id AND p.entity_type = 'TERRITORIAL_UNIT' LIMIT 1) AS country_name,
                  (SELECT t.iso_3166_1_alpha2 FROM geo_entity_relationship r JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                    WHERE r.child_geo_entity_id = e.id AND t.iso_3166_1_alpha2 IS NOT NULL LIMIT 1) AS country_code,
                  (SELECT e2.external_id FROM geo_entity_external_id e2
                    WHERE e2.geo_entity_id = e.id AND e2.source_code = 'TRIPVENTORY_CURATED_SIGHT' LIMIT 1) AS art_slug,
                  EXISTS(SELECT 1 FROM collection_member cm JOIN collection col ON col.id = cm.collection_id
                          WHERE cm.geo_entity_id = e.id AND col.system_code IN ('WORLD_CAPITALS','TOP_CITIES_250')) AS is_visible_city
             FROM matches m
             JOIN geo_entity e ON e.id = m.id
             LEFT JOIN city_detail c ON c.geo_entity_id = e.id
            WHERE m.sim >= 0.35
            ORDER BY m.sim DESC, coalesce(c.population, 0) DESC, e.canonical_name
            LIMIT ?""".trimIndent(),
        { rs, _ -> mapCandidate(rs, similarity = rs.getDouble("sim")) },
        name, name, name, name, limit
    ).let { rows ->
        if (countryHint.isNullOrBlank()) rows
        else filterByCountry(rows, countryHint).ifEmpty { rows }
    }

    private fun filterByCountry(candidates: List<StoryCandidatePlaceDto>, countryHint: String?): List<StoryCandidatePlaceDto> {
        val wanted = countryHint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return candidates
        return candidates.filter { it.countryName?.lowercase() == wanted || it.countryCode?.lowercase() == wanted }
    }

    private fun mapCandidate(rs: java.sql.ResultSet, similarity: Double): StoryCandidatePlaceDto {
        val code = rs.getString("country_code")
        return StoryCandidatePlaceDto(
            geoEntityId = rs.getObject("id", UUID::class.java).toString(),
            canonicalName = rs.getString("canonical_name"),
            displayName = rs.getString("canonical_name"),
            entityType = rs.getString("entity_type"),
            countryName = rs.getString("country_name"),
            countryCode = code,
            flagEmoji = regionalFlagEmoji(code),
            isVisibleCity = rs.getBoolean("is_visible_city"),
            similarity = similarity,
            latitude = rs.getObject("lat")?.let { (it as Number).toDouble() },
            longitude = rs.getObject("lon")?.let { (it as Number).toDouble() },
            artSlug = rs.getString("art_slug")
        )
    }
}
