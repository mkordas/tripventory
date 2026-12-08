package io.tripventory.geography.api

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/places")
class PlaceController(private val jdbc: JdbcTemplate) {
    @GetMapping
    fun search(
        @RequestParam query: String,
        @RequestParam(required = false) type: String?,
        @RequestParam(defaultValue = "20") limit: Int,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): List<PlaceResponse> {
        require(query.isNotBlank()) { "Place query must not be blank" }
        require(limit in 1..100) { "Limit must be between 1 and 100" }
        val normalizedType = type?.uppercase()?.also {
            require(it in setOf("CITY", "ATTRACTION", "TERRITORIAL_UNIT", "TRANSPORT_HUB", "AIRPORT")) { "Unsupported place type" }
        }
        val language = LanguagePreferences.fromAcceptLanguage(acceptLanguage)
        return jdbc.query(
            """SELECT found.*,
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
                  AND (e.canonical_name ILIKE ? OR EXISTS (
                      SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id AND n.name ILIKE ?))
                ORDER BY CASE WHEN lower(e.canonical_name) = lower(?) THEN 0
                              WHEN e.canonical_name ILIKE ? OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id AND n.name ILIKE ?) THEN 1
                              ELSE 2 END,
                         COALESCE(city.population, 0) DESC, display_name
                LIMIT ?) found""".trimIndent(),
            { rs, _ -> if (rs.getBoolean("shadowed")) null else PlaceResponse(
                rs.getObject("id", UUID::class.java), rs.getString("entity_type"), rs.getString("display_name"),
                rs.getString("lifecycle_status"), rs.getObject("latitude", java.lang.Double::class.java)?.toDouble(),
                rs.getObject("longitude", java.lang.Double::class.java)?.toDouble(), rs.getString("country_name")
            ) },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            normalizedType, normalizedType, "%$query%", "%$query%", query.trim(), "${query.trim()}%", "${query.trim()}%", limit * 3
        ).filterNotNull().take(limit)
    }
}

data class PlaceResponse(
    val geoEntityId: UUID,
    val entityType: String,
    val name: String,
    val lifecycleStatus: String,
    val latitude: Double?,
    val longitude: Double?,
    val countryName: String? = null
)
