package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.geography.api.PlaceResponse
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * Two-stage place search (TV-206). Stage 1 uses exact/prefix matches served by the
 * `lower(name) text_pattern_ops` indexes; stage 2 (trigram substring via `gin_trgm_ops`) runs
 * only when stage 1 returned fewer than `limit` visible rows, so the common typeahead path never
 * evaluates a leading-wildcard `ILIKE '%q%'` over the whole catalogue.
 */
@Repository
class JdbcPlaceSearchRepository(private val jdbc: JdbcTemplate) {
    fun search(query: String, type: String?, limit: Int, language: LanguagePreferences): List<PlaceResponse> {
        val q = query.trim()
        val prefix = "${escapeLike(q.lowercase())}%"
        val results = LinkedHashMap<UUID, PlaceResponse>()
        run(PREFIX_MATCH, listOf(prefix, prefix), q, prefix, type, limit, language).forEach { results.putIfAbsent(it.geoEntityId, it) }
        if (results.size < limit) {
            val contains = "%${escapeLike(q)}%"
            run(SUBSTRING_MATCH, listOf(contains, contains), q, prefix, type, limit, language)
                .forEach { results.putIfAbsent(it.geoEntityId, it) }
        }
        return results.values.take(limit)
    }

    private fun run(
        matchSql: String, matchArgs: List<String>, exact: String, prefix: String,
        type: String?, limit: Int, language: LanguagePreferences
    ): List<PlaceResponse> {
        val args = listOf<Any?>(
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            type, type
        ) + matchArgs + listOf(exact, prefix, prefix, limit * 3)
        return jdbc.query(sql(matchSql), { rs, _ ->
            if (rs.getBoolean("shadowed")) null else PlaceResponse(
                rs.getObject("id", UUID::class.java), rs.getString("entity_type"), rs.getString("display_name"),
                rs.getString("lifecycle_status"), rs.getObject("latitude", java.lang.Double::class.java)?.toDouble(),
                rs.getObject("longitude", java.lang.Double::class.java)?.toDouble(), rs.getString("country_name")
            )
        }, *args.toTypedArray()).filterNotNull().take(limit)
    }

    private fun sql(match: String) = SQL_TEMPLATE.replace("@@MATCH@@", match)

    companion object {
        private const val PREFIX_MATCH =
            "lower(e.canonical_name) LIKE ? ESCAPE '\\' OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id AND lower(n.name) LIKE ? ESCAPE '\\')"
        private const val SUBSTRING_MATCH =
            "e.canonical_name ILIKE ? ESCAPE '\\' OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id AND n.name ILIKE ? ESCAPE '\\')"

        internal fun escapeLike(value: String): String =
            value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

        private val SQL_TEMPLATE = """SELECT found.*,
                      (found.entity_type = 'CITY'
                       AND NOT EXISTS (SELECT 1 FROM geo_entity_external_id own WHERE own.geo_entity_id = found.id AND own.source_code = 'GEONAMES')
                       AND EXISTS (SELECT 1
                                     FROM geo_entity_relationship own_rel
                                     JOIN geo_entity_relationship twin_rel ON twin_rel.parent_geo_entity_id = own_rel.parent_geo_entity_id
                                                                          AND twin_rel.relationship_type = own_rel.relationship_type
                                     JOIN geo_entity twin ON twin.id = twin_rel.child_geo_entity_id
                                     JOIN geo_entity_external_id twin_id ON twin_id.geo_entity_id = twin.id AND twin_id.source_code = 'GEONAMES'
                                    WHERE own_rel.child_geo_entity_id = found.id AND twin.entity_type = 'CITY' AND twin.id <> found.id
                                      AND lower(twin.canonical_name) = lower(found.display_name))) AS shadowed
                 FROM (SELECT e.id, e.entity_type,
                      COALESCE(
                        (SELECT n.name FROM geo_entity_name n
                          WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                          ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                   n.is_preferred_name DESC, n.name_type, n.name
                          LIMIT 1), e.canonical_name) AS display_name,
                      e.lifecycle_status,
                      ST_X(ST_PointOnSurface(g.geom)) AS longitude, ST_Y(ST_PointOnSurface(g.geom)) AS latitude,
                      (SELECT string_agg(country_label, ', ' ORDER BY country_label)
                         FROM (
                           SELECT DISTINCT COALESCE(
                             (SELECT n.name FROM geo_entity_name n
                               WHERE n.geo_entity_id = country.id AND lower(n.language_tag) IN (?, ?, 'en')
                               ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                        n.is_preferred_name DESC, n.name_type, n.name
                               LIMIT 1), country.canonical_name) AS country_label
                             FROM geo_entity_relationship rel
                             JOIN geo_entity country ON country.id = rel.parent_geo_entity_id
                             JOIN territorial_unit_detail unit_detail ON unit_detail.geo_entity_id = country.id
                            WHERE rel.child_geo_entity_id = e.id AND country.entity_type = 'TERRITORIAL_UNIT'
                              AND unit_detail.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')
                              AND rel.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                         ) country_labels) AS country_name
                 FROM geo_entity e
                 LEFT JOIN city_detail city ON city.geo_entity_id = e.id
                 LEFT JOIN LATERAL (SELECT geom FROM geo_entity_geometry WHERE geo_entity_id = e.id AND geometry_role = 'PRIMARY' ORDER BY created_at LIMIT 1) g ON TRUE
                WHERE e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                  AND (CAST(? AS TEXT) IS NULL OR e.entity_type = CAST(? AS TEXT))
                  AND (@@MATCH@@)
                ORDER BY CASE WHEN lower(e.canonical_name) = lower(?) THEN 0
                              WHEN lower(e.canonical_name) LIKE ? ESCAPE '\' OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id AND lower(n.name) LIKE ? ESCAPE '\') THEN 1
                              ELSE 2 END,
                         COALESCE(city.population, 0) DESC, display_name
                LIMIT ?) found""".trimIndent()
    }
}
