package io.tripventory.story.application

import io.tripventory.common.regionalFlagEmoji
import io.tripventory.geography.infrastructure.jdbc.placeArtKeySql
import io.tripventory.shared.api.StoryCandidatePlaceDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * Bounded indexed candidate resolver (TV-1170, §3.4, §8).
 *
 * - Reuses canonical [placeArtKeySql] instead of duplicating curated-sight SQL.
 * - Resolves replacement links (`canonical_entity_id`) and excludes unlinked duplicate city twins
 *   matching `JdbcPlaceSearchRepository`.
 * - Pushes `countryHint` priority INTO SQL `ORDER BY` **before** `LIMIT` so a smaller city in the
 *   hinted country is never truncated behind a more populous homonym elsewhere.
 * - Never silently picks an ambiguous city purely by population (`needsUserPicker = true` whenever
 *   multiple distinct candidates remain without a disambiguating hint).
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
        val normalizedHint = countryHint?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

        // Stage 1: Exact name lookup (canonical name, multilingual exonyms, historical names/aliases).
        for (q in queries) {
            val exact = findExact(q, normalizedHint, limit)
            if (exact.isNotEmpty()) {
                val filtered = if (normalizedHint != null) filterByCountry(exact, normalizedHint) else emptyList()
                val pool = filtered.ifEmpty { exact }
                pool.singleOrNull()?.let { return Resolution(it, pool, needsUserPicker = false) }
                pool.filter { it.entityType == "TERRITORIAL_UNIT" }.singleOrNull()?.let {
                    return Resolution(it, pool, needsUserPicker = false)
                }
                // Multiple distinct matches remain -> always let the user confirm via picker.
                return Resolution(pool.first(), pool, needsUserPicker = true)
            }
        }

        // Stage 2: Bounded pg_trgm similarity lookup for typos/inflection/speech errors (e.g. "Mariacel" -> "Mariazell").
        val fuzzy = findFuzzy(queries.first(), normalizedHint, limit)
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

    /** A structured import may resolve an exact alias but must never choose a fuzzy match. */
    fun exactImportPlace(name: String, country: String, type: String): String? {
        if (name.isBlank() || name.length > 120 || !country.matches(Regex("[A-Z]{2}"))) return null
        val exact = findExact(name.trim(), country.lowercase(), 100)
        if (exact.size == 100) return null
        return exact
            .filter { it.countryCode == country && it.entityType == type }
            .singleOrNull()?.geoEntityId
    }

    private fun findExact(name: String, countryHintLower: String?, limit: Int): List<StoryCandidatePlaceDto> {
        val artSql = placeArtKeySql("e.id", "pd.unesco_ref")
        val hintClause = countryHintMatchSql()
        val sql = """
            WITH matched AS (
                SELECT DISTINCT COALESCE(raw_e.canonical_entity_id, raw_e.id) AS target_id
                  FROM geo_entity raw_e
                 WHERE raw_e.entity_type IN ('CITY','ATTRACTION','TERRITORIAL_UNIT')
                   AND raw_e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                   AND raw_e.id IN (
                       SELECT id FROM geo_entity WHERE lower(canonical_name) = lower(?)
                       UNION
                       SELECT geo_entity_id FROM geo_entity_name WHERE lower(name) = lower(?)
                   )
            )
            SELECT e.id, e.canonical_name, e.entity_type,
                   COALESCE(c.population, 0) AS pop,
                   ($hintClause) AS country_hint_match,
                   (SELECT ST_Y(ST_PointOnSurface(g.geom)) FROM geo_entity_geometry g WHERE g.geo_entity_id = e.id AND g.geometry_role = 'PRIMARY' LIMIT 1) AS lat,
                   (SELECT ST_X(ST_PointOnSurface(g.geom)) FROM geo_entity_geometry g WHERE g.geo_entity_id = e.id AND g.geometry_role = 'PRIMARY' LIMIT 1) AS lon,
                   (SELECT p.canonical_name FROM geo_entity_relationship r JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                     WHERE r.child_geo_entity_id = e.id AND p.entity_type = 'TERRITORIAL_UNIT' LIMIT 1) AS country_name,
                   (SELECT t.iso_3166_1_alpha2 FROM geo_entity_relationship r JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                     WHERE r.child_geo_entity_id = e.id AND t.iso_3166_1_alpha2 IS NOT NULL LIMIT 1) AS country_code,
                   (SELECT t.iso_3166_1_alpha3 FROM geo_entity_relationship r JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                     WHERE r.child_geo_entity_id = e.id AND t.iso_3166_1_alpha3 IS NOT NULL LIMIT 1) AS country_code3,
                   ($artSql) AS art_slug,
                   EXISTS(SELECT 1 FROM collection_member cm JOIN collection col ON col.id = cm.collection_id
                           WHERE cm.geo_entity_id = e.id AND col.system_code IN ('WORLD_CAPITALS','TOP_CITIES_250')) AS is_visible_city,
                   $SHADOWED_CITY_SQL AS shadowed
              FROM matched m
              JOIN geo_entity e ON e.id = m.target_id
              LEFT JOIN city_detail c ON c.geo_entity_id = e.id
              LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
             WHERE e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
               AND e.canonical_entity_id IS NULL
             ORDER BY country_hint_match DESC,
                      (e.entity_type = 'TERRITORIAL_UNIT') DESC,
                      (e.lifecycle_status = 'ACTIVE') DESC,
                      COALESCE(c.population, 0) DESC,
                      e.canonical_name
             LIMIT ?
        """.trimIndent()
        return jdbc.query(
            sql,
            { rs, _ -> if (rs.getBoolean("shadowed")) null else mapCandidate(rs, similarity = 1.0) },
            name, name, countryHintLower, countryHintLower, countryHintLower, countryHintLower, (limit * 2).coerceAtLeast(16)
        ).filterNotNull().take(limit)
    }

    private fun findFuzzy(name: String, countryHintLower: String?, limit: Int): List<StoryCandidatePlaceDto> {
        val artSql = placeArtKeySql("e.id", "pd.unesco_ref")
        val hintClause = countryHintMatchSql()
        val sql = """
            WITH matches AS (
                SELECT COALESCE(raw_e.canonical_entity_id, raw_e.id) AS target_id,
                       MAX(GREATEST(similarity(lower(raw_e.canonical_name), lower(?)), COALESCE(n_sim.sim, 0))) AS sim
                  FROM geo_entity raw_e
                  LEFT JOIN LATERAL (
                      SELECT MAX(similarity(lower(n.name), lower(?))) AS sim
                        FROM geo_entity_name n
                       WHERE n.geo_entity_id = raw_e.id AND lower(n.name) % lower(?)
                  ) n_sim ON TRUE
                 WHERE raw_e.entity_type IN ('CITY','ATTRACTION','TERRITORIAL_UNIT')
                   AND raw_e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                   AND (lower(raw_e.canonical_name) % lower(?) OR n_sim.sim IS NOT NULL)
                 GROUP BY COALESCE(raw_e.canonical_entity_id, raw_e.id)
                 ORDER BY sim DESC
                 LIMIT 48
            )
            SELECT e.id, e.canonical_name, e.entity_type, m.sim,
                   ($hintClause) AS country_hint_match,
                   (SELECT ST_Y(ST_PointOnSurface(g.geom)) FROM geo_entity_geometry g WHERE g.geo_entity_id = e.id AND g.geometry_role = 'PRIMARY' LIMIT 1) AS lat,
                   (SELECT ST_X(ST_PointOnSurface(g.geom)) FROM geo_entity_geometry g WHERE g.geo_entity_id = e.id AND g.geometry_role = 'PRIMARY' LIMIT 1) AS lon,
                   (SELECT p.canonical_name FROM geo_entity_relationship r JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                     WHERE r.child_geo_entity_id = e.id AND p.entity_type = 'TERRITORIAL_UNIT' LIMIT 1) AS country_name,
                   (SELECT t.iso_3166_1_alpha2 FROM geo_entity_relationship r JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                     WHERE r.child_geo_entity_id = e.id AND t.iso_3166_1_alpha2 IS NOT NULL LIMIT 1) AS country_code,
                   (SELECT t.iso_3166_1_alpha3 FROM geo_entity_relationship r JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                     WHERE r.child_geo_entity_id = e.id AND t.iso_3166_1_alpha3 IS NOT NULL LIMIT 1) AS country_code3,
                   ($artSql) AS art_slug,
                   EXISTS(SELECT 1 FROM collection_member cm JOIN collection col ON col.id = cm.collection_id
                           WHERE cm.geo_entity_id = e.id AND col.system_code IN ('WORLD_CAPITALS','TOP_CITIES_250')) AS is_visible_city,
                   $SHADOWED_CITY_SQL AS shadowed
              FROM matches m
              JOIN geo_entity e ON e.id = m.target_id
              LEFT JOIN city_detail c ON c.geo_entity_id = e.id
              LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
             WHERE m.sim >= 0.35 AND e.canonical_entity_id IS NULL
             ORDER BY country_hint_match DESC,
                      m.sim DESC,
                      (e.lifecycle_status = 'ACTIVE') DESC,
                      COALESCE(c.population, 0) DESC,
                      e.canonical_name
             LIMIT ?
        """.trimIndent()
        return jdbc.query(
            sql,
            { rs, _ -> if (rs.getBoolean("shadowed")) null else mapCandidate(rs, similarity = rs.getDouble("sim")) },
            name, name, name, name, countryHintLower, countryHintLower, countryHintLower, countryHintLower, (limit * 2).coerceAtLeast(16)
        ).filterNotNull().take(limit)
    }

    private fun countryHintMatchSql(): String = """
        CASE WHEN CAST(? AS TEXT) IS NOT NULL AND EXISTS (
            SELECT 1 FROM geo_entity_relationship r
              JOIN geo_entity p ON p.id = r.parent_geo_entity_id
              LEFT JOIN territorial_unit_detail t ON t.geo_entity_id = p.id
             WHERE r.child_geo_entity_id = e.id
               AND p.entity_type = 'TERRITORIAL_UNIT'
               AND (lower(p.canonical_name) = ? OR lower(t.iso_3166_1_alpha2) = ? OR lower(t.iso_3166_1_alpha3) = ?)
        ) THEN 1 ELSE 0 END
    """.trimIndent()

    private fun filterByCountry(candidates: List<StoryCandidatePlaceDto>, countryHintLower: String): List<StoryCandidatePlaceDto> =
        candidates.filter {
            it.countryName?.lowercase() == countryHintLower ||
                it.countryCode?.lowercase() == countryHintLower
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

    companion object {
        /** Same unlinked-twin filter used by `JdbcPlaceSearchRepository` so duplicate city rows never appear twice. */
        private val SHADOWED_CITY_SQL = """
            (e.entity_type = 'CITY'
             AND NOT EXISTS (SELECT 1 FROM geo_entity_external_id own WHERE own.geo_entity_id = e.id AND own.source_code = 'GEONAMES')
             AND EXISTS (SELECT 1
                           FROM geo_entity_relationship own_rel
                           JOIN geo_entity_relationship twin_rel ON twin_rel.parent_geo_entity_id = own_rel.parent_geo_entity_id
                                                                AND twin_rel.relationship_type = own_rel.relationship_type
                           JOIN geo_entity twin ON twin.id = twin_rel.child_geo_entity_id
                           JOIN geo_entity_external_id twin_id ON twin_id.geo_entity_id = twin.id AND twin_id.source_code = 'GEONAMES'
                          WHERE own_rel.child_geo_entity_id = e.id AND twin.entity_type = 'CITY' AND twin.id <> e.id
                            AND lower(twin.canonical_name) = lower(e.canonical_name)))
        """.trimIndent()
    }
}
