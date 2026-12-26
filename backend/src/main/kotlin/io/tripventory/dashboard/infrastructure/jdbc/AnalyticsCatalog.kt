package io.tripventory.dashboard.infrastructure.jdbc

import io.tripventory.countries.infrastructure.jdbc.VISITED_PARENT_LOOKUP
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class AnalyticsCatalog(private val jdbc: JdbcTemplate) {
    fun memberships(ids: Set<String>): Map<String, Set<String>> = jdbc.query(
        MEMBERSHIPS, { rs, _ -> rs.getString(1) to (rs.getArray(2).array as Array<*>).map { it.toString() }.toSet() },
        ids.map(UUID::fromString).toTypedArray()
    ).toMap()

    /** Use the catalogue's indexed hierarchy and integral-overseas switch for reached units only. */
    fun countriesFrom(units: Set<String>, includeOverseas: Boolean): Map<String, Set<String>> = jdbc.query(
        UNIT_PATHS,
        { rs, _ -> rs.getString(1) to rs.getString(2) }, units.map(UUID::fromString).toTypedArray(), includeOverseas
    ).groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }

    fun preferenceVersion(userId: UUID): String = jdbc.queryForObject(
        PREFERENCES,
        String::class.java, userId, userId
    )!!

    companion object {
        const val PREFERENCES = """SELECT concat(
               (SELECT string_agg(category_code || included::text || updated_at::text, ',' ORDER BY category_code)
                  FROM user_country_category_preference WHERE user_id = ?), '/',
               (SELECT updated_at FROM user_country_counting_options WHERE user_id = ?))"""

        const val UNIT_PATHS = """WITH RECURSIVE paths(root, geo_entity_id) AS (
               SELECT id, id FROM unnest(?::uuid[]) AS u(id)
               UNION
               SELECT visited.root, relation.parent_geo_entity_id FROM paths visited
               $VISITED_PARENT_LOOKUP
           )
           SELECT root, geo_entity_id FROM paths"""

        const val MEMBERSHIPS = """
            SELECT m.geo_entity_id, array_agg(DISTINCT c.system_code)
              FROM collection_member m JOIN collection c ON c.id = m.collection_id
             WHERE m.removed_at IS NULL AND c.collection_kind = 'SYSTEM_SET'
               AND c.system_code IN ('WORLD_UNESCO','TOP_1000_SIGHTS','WORLD_CAPITALS','TOP_CITIES_250')
               AND m.geo_entity_id = ANY(?::uuid[])
             GROUP BY m.geo_entity_id"""
    }
}
