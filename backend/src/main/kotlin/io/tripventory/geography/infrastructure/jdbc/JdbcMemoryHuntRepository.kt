package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.MemoryHuntItemDto
import io.tripventory.shared.api.MemoryHuntPageDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * Memory Hunt (TV-353): the uncollected attractions of one confirmed destination, read-only. Walks down only the edges a visit
 * propagates over (territorial units, `WITHIN_CITY_BOUNDARY`), `O(U)`-style: bounded depth, indexed relationship lookups, never
 * the whole `geo_entity` graph. Nothing is staged, ranked by likelihood or written; a place becomes a visit only when the user
 * confirms it through the normal check-in.
 */
@Repository
class JdbcMemoryHuntRepository(private val jdbc: JdbcTemplate, private val extras: JdbcEntityCardExtras) {
    /** Whether [id] may host a hunt: a country or an OD-11 city. [ancestorCountries] are its territorial parents. */
    fun offered(id: UUID, type: String, canonicalName: String, ancestorCountries: List<UUID>): Boolean = when (type) {
        "TERRITORIAL_UNIT" -> jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM territorial_unit_detail WHERE geo_entity_id = ? AND unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY'))",
            Boolean::class.java, id
        ) == true
        "CITY" -> extras.isCuratedCity(canonicalName, ancestorCountries)
        else -> false
    }

    /** Collected at read time: the user's own live visits, or visits to something inside it (at most three hops up, RV-01). */
    fun collected(userId: UUID, id: UUID): Boolean = jdbc.queryForObject(
        """WITH RECURSIVE up(id, depth) AS (
               SELECT DISTINCT v.geo_entity_id, 0
                 FROM visit_episode v JOIN activity a ON a.id = v.activity_id
                WHERE v.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
               UNION
               SELECT r.parent_geo_entity_id, up.depth + 1
                 FROM up JOIN geo_entity_relationship r ON r.child_geo_entity_id = up.id
                 JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                WHERE up.depth < 3 AND (p.entity_type = 'TERRITORIAL_UNIT' OR r.relationship_type = 'WITHIN_CITY_BOUNDARY')
           )
           SELECT EXISTS(SELECT 1 FROM up WHERE id = ?)""".trimIndent(),
        Boolean::class.java, userId, id
    ) == true

    /** Entity type and canonical name plus territorial parents, or null when the place does not exist. */
    fun describe(id: UUID): Triple<String, String, List<UUID>>? {
        val row = jdbc.query(
            "SELECT entity_type, canonical_name FROM geo_entity WHERE id = ? AND lifecycle_status = 'ACTIVE'",
            { rs, _ -> rs.getString(1) to rs.getString(2) }, id
        ).firstOrNull() ?: return null
        val parents = jdbc.query(
            """WITH RECURSIVE up(id, depth) AS (
                   SELECT ?::uuid, 0
                   UNION
                   SELECT r.parent_geo_entity_id, up.depth + 1 FROM up
                     JOIN geo_entity_relationship r ON r.child_geo_entity_id = up.id
                     JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                    WHERE up.depth < 3 AND (p.entity_type = 'TERRITORIAL_UNIT' OR r.relationship_type = 'WITHIN_CITY_BOUNDARY')
               )
               SELECT DISTINCT u.id FROM up u JOIN geo_entity e ON e.id = u.id WHERE e.entity_type = 'TERRITORIAL_UNIT'""".trimIndent(),
            { rs, _ -> UUID.fromString(rs.getString(1)) }, id
        )
        return Triple(row.first, row.second, parents)
    }

    /** Best set rank first, then id; [cursor] is `<rank>:<id>`. Fetches one extra row to know whether another page exists. */
    fun page(userId: UUID, rootId: UUID, cursor: String?, limit: Int, language: LanguagePreferences): MemoryHuntPageDto {
        val (cursorRank, cursorId) = parseCursor(cursor)
        val rows = jdbc.query(
            """WITH RECURSIVE down(id, depth) AS (
                   SELECT ?::uuid, 0
                   UNION
                   SELECT r.child_geo_entity_id, d.depth + 1
                     FROM down d JOIN geo_entity p ON p.id = d.id
                     JOIN geo_entity_relationship r ON r.parent_geo_entity_id = d.id
                    WHERE d.depth < $MAX_DEPTH AND p.entity_type <> 'ATTRACTION'
                      AND (p.entity_type = 'TERRITORIAL_UNIT' OR r.relationship_type = 'WITHIN_CITY_BOUNDARY')
               ), cand AS (
                   SELECT a.id, a.canonical_name, ${JdbcEntityDetailRepository.nameSql("a")} AS display_name, pd.category_code,
                          (SELECT COALESCE(MIN(s.rank), 2147483647) FROM sight_catalog_entry s WHERE s.geo_entity_id = a.id AND s.active) AS best_rank
                     FROM (SELECT DISTINCT id FROM down) d JOIN geo_entity a ON a.id = d.id
                     LEFT JOIN place_detail pd ON pd.geo_entity_id = a.id
                    WHERE a.entity_type = 'ATTRACTION' AND a.lifecycle_status = 'ACTIVE'
                      AND EXISTS (SELECT 1 FROM sight_catalog_entry s WHERE s.geo_entity_id = a.id AND s.active)
                      AND NOT EXISTS (SELECT 1 FROM visit_episode v JOIN activity ac ON ac.id = v.activity_id
                                       WHERE v.user_id = ? AND v.geo_entity_id = a.id AND ac.deleted_at IS NULL AND ac.status <> 'SOFT_DELETED')
               )
               SELECT id, display_name, category_code, best_rank FROM cand
                WHERE (?::int IS NULL OR (best_rank, id) > (?::int, ?::uuid))
                ORDER BY best_rank, id LIMIT ?""".trimIndent(),
            { rs, _ -> Triple(rs.getString("id"), rs.getString("display_name") to rs.getString("category_code"), rs.getInt("best_rank")) },
            rootId, language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            userId, cursorRank, cursorRank, cursorId, limit + 1
        )
        val pageRows = rows.take(limit)
        val next = if (rows.size > limit) pageRows.last().let { "${it.third}:${it.first}" } else null
        return MemoryHuntPageDto(pageRows.map { MemoryHuntItemDto(it.first, it.second.first, it.second.second) }, next)
    }

    private fun parseCursor(cursor: String?): Pair<Int?, UUID?> {
        if (cursor.isNullOrBlank()) return null to null
        val parts = cursor.split(':')
        require(parts.size == 2) { "Invalid cursor" }
        return (parts[0].toIntOrNull() ?: throw IllegalArgumentException("Invalid cursor")) to
            (runCatching { UUID.fromString(parts[1]) }.getOrNull() ?: throw IllegalArgumentException("Invalid cursor"))
    }

    private companion object {
        const val MAX_DEPTH = 5
    }
}
