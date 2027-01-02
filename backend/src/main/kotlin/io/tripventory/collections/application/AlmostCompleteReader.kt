package io.tripventory.collections.application

import io.tripventory.geography.infrastructure.jdbc.placeArtKeySql

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** One contributing set of a [LastMemberRow]; clients localize with [nameKey] and fall back to [name]. */
data class LastMemberSet(val collectionId: UUID, val name: String, val nameKey: String?, val total: Int)

/**
 * One canonical entity that is the only missing member of [setCount] started system sets (TV-335).
 * [sets] holds at most three contributing sets; [setCount] is exact.
 */
data class LastMemberRow(
    val geoEntityId: UUID,
    val entityType: String,
    val name: String,
    val setCount: Int,
    val sets: List<LastMemberSet>,
    val categoryCode: String?,
    val artKey: String?
)

/**
 * Finds the last missing member of almost-complete system sets in one grouped statement over the
 * collected IDs the caller already loaded. Only started, AVAILABLE system sets with exactly one member
 * left are considered; EMPTY, unstarted, complete, private, and `COUNTRY_SEAL_*` sets never match.
 * Country seals are excluded because they use fixed canonical ISO-249 membership (independent of
 * personal footprint lens toggles), provide their own "Within reach" filter in Country Seals, and
 * their `COUNTRY` members are not rendered on the Explore sight hunt map.
 */
@Component
class AlmostCompleteReader(private val jdbc: JdbcTemplate) {
    @Transactional(readOnly = true)
    fun lastMembers(collected: Set<UUID>, language: String, baseLanguage: String, limit: Int, userId: UUID? = null): List<LastMemberRow> {
        val ids = collected.toTypedArray()
        return jdbc.query(
            """WITH almost AS (
                   SELECT c.id, c.name, c.name_key, COUNT(*)::int AS total
                     FROM collection c
                     JOIN collection_member cm ON cm.collection_id = c.id AND cm.removed_at IS NULL
                    WHERE c.collection_kind = 'SYSTEM_SET'
                      AND COALESCE(c.system_code, '') NOT LIKE 'COUNTRY_SEAL_%'
                      AND c.id IN (SELECT t.collection_id FROM collection_member t
                                    WHERE t.removed_at IS NULL AND t.geo_entity_id = ANY (?::uuid[]))
                    GROUP BY c.id, c.name, c.name_key
                   HAVING COUNT(*) FILTER (WHERE cm.geo_entity_id = ANY (?::uuid[])) >= 1
                      AND COUNT(*) FILTER (WHERE NOT (cm.geo_entity_id = ANY (?::uuid[]))) = 1
               ), last AS (
                   SELECT a.id AS set_id, a.name AS set_name, a.name_key, a.total, cm.geo_entity_id
                     FROM almost a
                     JOIN collection_member cm ON cm.collection_id = a.id AND cm.removed_at IS NULL
                    WHERE NOT (cm.geo_entity_id = ANY (?::uuid[]))
               ), grouped AS (
                   SELECT geo_entity_id, COUNT(*) AS set_count,
                          (array_agg(set_id ORDER BY set_name, set_id))[1:3] AS set_ids,
                          (array_agg(set_name ORDER BY set_name, set_id))[1:3] AS set_names,
                          (array_agg(name_key ORDER BY set_name, set_id))[1:3] AS set_keys,
                          (array_agg(total ORDER BY set_name, set_id))[1:3] AS set_totals
                     FROM last GROUP BY geo_entity_id
                    ), ranked AS (
                   SELECT g.*, e.entity_type, e.canonical_name,
                          EXISTS (SELECT 1 FROM place_want_episode w
                                   WHERE w.user_id = ?::uuid AND w.geo_entity_id = g.geo_entity_id AND w.closed_at IS NULL) AS wanted
                     FROM grouped g JOIN geo_entity e ON e.id = g.geo_entity_id
                    ORDER BY g.set_count DESC, wanted DESC, lower(e.canonical_name), g.geo_entity_id LIMIT ?
               )
               SELECT g.*, pd.category_code,
                      ${placeArtKeySql("g.geo_entity_id", "pd.unesco_ref")} AS art_key,
                      COALESCE((SELECT n.name FROM geo_entity_name n
                                 WHERE n.geo_entity_id = g.geo_entity_id AND lower(n.language_tag) IN (?, ?, 'en')
                                 ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                          n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), g.canonical_name) AS display_name
                 FROM ranked g LEFT JOIN place_detail pd ON pd.geo_entity_id = g.geo_entity_id
                ORDER BY g.set_count DESC, g.wanted DESC, lower(g.canonical_name), g.geo_entity_id""".trimIndent(),
            { rs, _ ->
                val setIds = rs.getArray("set_ids").array as Array<*>
                val names = rs.getArray("set_names").array as Array<*>
                val keys = rs.getArray("set_keys").array as Array<*>
                val totals = rs.getArray("set_totals").array as Array<*>
                LastMemberRow(
                    rs.getObject("geo_entity_id", UUID::class.java), rs.getString("entity_type"), rs.getString("display_name"),
                    rs.getInt("set_count"),
                    setIds.indices.map { LastMemberSet(setIds[it] as UUID, names[it] as String, keys[it] as String?, (totals[it] as Number).toInt()) },
                    rs.getString("category_code"), rs.getString("art_key")
                )
            },
            ids, ids, ids, ids, userId, limit, language, baseLanguage, language, baseLanguage
        )
    }
}
