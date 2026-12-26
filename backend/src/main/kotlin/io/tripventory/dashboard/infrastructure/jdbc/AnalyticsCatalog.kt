package io.tripventory.dashboard.infrastructure.jdbc

import io.tripventory.countries.infrastructure.jdbc.VISITED_PARENT_LOOKUP
import io.tripventory.sets.application.WorldSetCatalogLoader
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class AnalyticsCatalog(private val jdbc: JdbcTemplate, private val worldSets: WorldSetCatalogLoader) {
    fun visibleCities(ids: Set<String>): Set<String> {
        val catalog = worldSets.catalog
        return jdbc.query(CITIES, { rs, _ ->
            val countries = (rs.getArray("countries").array as Array<*>).map { it.toString().trim() }
            val sources = (rs.getArray("geonames").array as Array<*>).mapNotNull { it.toString().toLongOrNull() }.toSet()
            val names = setOfNotNull(rs.getString("canonical_name"), rs.getString("display_name"))
            rs.getString("id").takeIf {
                catalog.isNationalCapital(countries, sources) || catalog.isTopCity(countries, sources, names)
            }
        }, ids.map(UUID::fromString).toTypedArray()).filterNotNull().toSet()
    }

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
        const val CITIES = """
            SELECT e.id, e.canonical_name,
                   (SELECT n.name FROM geo_entity_name n WHERE n.geo_entity_id = e.id AND lower(n.language_tag) = 'en'
                     ORDER BY n.is_preferred_name DESC, n.name_type, n.name LIMIT 1) AS display_name,
                   ARRAY(SELECT x.external_id FROM geo_entity_external_id x
                          WHERE x.geo_entity_id = e.id AND x.source_code = 'GEONAMES') AS geonames,
                   ARRAY(SELECT u.iso_3166_1_alpha3 FROM geo_entity_relationship r
                           JOIN territorial_unit_detail u ON u.geo_entity_id = r.parent_geo_entity_id
                          WHERE r.child_geo_entity_id = e.id AND r.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                            AND u.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')) AS countries
              FROM geo_entity e WHERE e.id = ANY(?::uuid[]) AND e.entity_type = 'CITY'"""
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
               AND c.system_code IN ('WORLD_UNESCO','TOP_1000_SIGHTS')
               AND m.geo_entity_id = ANY(?::uuid[])
             GROUP BY m.geo_entity_id"""
    }
}
