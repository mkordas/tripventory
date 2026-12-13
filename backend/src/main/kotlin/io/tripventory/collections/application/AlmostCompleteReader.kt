package io.tripventory.collections.application

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** One contributing set of a [LastMemberRow]; clients localize with [nameKey] and fall back to [name]. */
data class LastMemberSet(val collectionId: UUID, val name: String, val nameKey: String?)

/**
 * One canonical entity that is the only missing member of [setCount] started system sets (TV-335).
 * [sets] holds at most three contributing sets; [setCount] is exact.
 */
data class LastMemberRow(
    val geoEntityId: UUID,
    val entityType: String,
    val name: String,
    val setCount: Int,
    val sets: List<LastMemberSet>
)

/**
 * Finds the last missing member of almost-complete system sets in one grouped statement over the
 * collected IDs the caller already loaded. Only started, AVAILABLE system sets with exactly one member
 * left are considered; EMPTY, unstarted, complete and private sets never match.
 */
@Component
class AlmostCompleteReader(private val jdbc: JdbcTemplate) {
    @Transactional(readOnly = true)
    fun lastMembers(collected: Set<UUID>, language: String, baseLanguage: String, limit: Int): List<LastMemberRow> {
        val ids = collected.toTypedArray()
        return jdbc.query(
            """WITH almost AS (
                   SELECT c.id, c.name, c.name_key
                     FROM collection c
                     JOIN collection_member cm ON cm.collection_id = c.id AND cm.removed_at IS NULL
                    WHERE c.collection_kind = 'SYSTEM_SET'
                      AND c.id IN (SELECT t.collection_id FROM collection_member t
                                    WHERE t.removed_at IS NULL AND t.geo_entity_id = ANY (?::uuid[]))
                    GROUP BY c.id, c.name, c.name_key
                   HAVING COUNT(*) FILTER (WHERE cm.geo_entity_id = ANY (?::uuid[])) >= 1
                      AND COUNT(*) FILTER (WHERE NOT (cm.geo_entity_id = ANY (?::uuid[]))) = 1
               ), last AS (
                   SELECT a.id AS set_id, a.name AS set_name, a.name_key, cm.geo_entity_id
                     FROM almost a
                     JOIN collection_member cm ON cm.collection_id = a.id AND cm.removed_at IS NULL
                    WHERE NOT (cm.geo_entity_id = ANY (?::uuid[]))
               ), grouped AS (
                   SELECT geo_entity_id, COUNT(*) AS set_count,
                          (array_agg(set_id ORDER BY set_name, set_id))[1:3] AS set_ids,
                          (array_agg(set_name ORDER BY set_name, set_id))[1:3] AS set_names,
                          (array_agg(name_key ORDER BY set_name, set_id))[1:3] AS set_keys
                     FROM last GROUP BY geo_entity_id
                    ORDER BY COUNT(*) DESC, geo_entity_id LIMIT ?
               )
               SELECT g.*, e.entity_type,
                      COALESCE((SELECT n.name FROM geo_entity_name n
                                 WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                                 ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                          n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), e.canonical_name) AS display_name
                 FROM grouped g JOIN geo_entity e ON e.id = g.geo_entity_id
                ORDER BY g.set_count DESC, g.geo_entity_id""".trimIndent(),
            { rs, _ ->
                val setIds = rs.getArray("set_ids").array as Array<*>
                val names = rs.getArray("set_names").array as Array<*>
                val keys = rs.getArray("set_keys").array as Array<*>
                LastMemberRow(
                    rs.getObject("geo_entity_id", UUID::class.java), rs.getString("entity_type"), rs.getString("display_name"),
                    rs.getInt("set_count"),
                    setIds.indices.map { LastMemberSet(setIds[it] as UUID, names[it] as String, keys[it] as String?) }
                )
            },
            ids, ids, ids, ids, limit, language, baseLanguage, language, baseLanguage
        )
    }
}
