package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.geography.application.AttractionSnapshotRow
import io.tripventory.geography.application.CitySnapshotRow
import io.tripventory.geography.application.PlaceSnapshotRepository
import io.tripventory.geography.application.SnapshotCountryParent
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * Indexed SQL loader for `GET /api/v1/places/snapshot` (TV-261).
 *
 * Never loads the full `geo_entity` graph: fetches only active World Set attractions, curated Capitals/Top Cities 250,
 * and the top `maxCities` settlements ordered via `ix_city_detail_population`, then hydrates their direct territorial
 * parents in a single batch query.
 */
@Repository
class JdbcPlaceSnapshotRepository(private val jdbc: JdbcTemplate) : PlaceSnapshotRepository {
    override fun loadWorldSetAttractions(): List<AttractionSnapshotRow> {
        val raw = jdbc.query(
            """SELECT e.id,
                      COALESCE(
                        (SELECT n.name FROM geo_entity_name n
                          WHERE n.geo_entity_id = e.id AND lower(n.language_tag) = 'en'
                          ORDER BY n.is_preferred_name DESC, n.name_type, n.name
                          LIMIT 1),
                        e.canonical_name
                      ) AS display_name,
                      e.lifecycle_status,
                      ST_Y(ST_PointOnSurface(g.geom)) AS latitude,
                      ST_X(ST_PointOnSurface(g.geom)) AS longitude,
                      pd.category_code,
                      pd.annual_visitors,
                      pd.visitors_source,
                      pd.nearest_hub_km,
                      pd.elevation_meters,
                      COALESCE(pd.is_roadless_island, FALSE) AS is_roadless_island,
                      pd.unesco_ref,
                      (SELECT r.parent_geo_entity_id
                         FROM geo_entity_relationship r
                         JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                        WHERE r.child_geo_entity_id = e.id
                          AND r.relationship_type = 'WITHIN_CITY_BOUNDARY'
                          AND p.entity_type = 'CITY'
                        ORDER BY r.parent_geo_entity_id
                        LIMIT 1) AS within_city_parent_id,
                      ARRAY(
                        SELECT DISTINCT sc.collection_code
                          FROM sight_catalog_entry sce
                          JOIN sight_collection sc ON sc.id = sce.collection_id
                         WHERE sce.geo_entity_id = e.id AND sce.active = TRUE
                         ORDER BY sc.collection_code
                      ) AS world_set_codes
                 FROM geo_entity e
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
                 LEFT JOIN LATERAL (
                     SELECT geom FROM geo_entity_geometry
                      WHERE geo_entity_id = e.id AND geometry_role = 'PRIMARY'
                      ORDER BY created_at LIMIT 1
                 ) g ON TRUE
                WHERE e.entity_type = 'ATTRACTION'
                  AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                  AND (
                      EXISTS (SELECT 1 FROM sight_catalog_entry sce WHERE sce.geo_entity_id = e.id AND sce.active = TRUE)
                      OR pd.unesco_ref IS NOT NULL
                  )""".trimIndent()
        ) { rs, _ ->
            val setArray = rs.getArray("world_set_codes")?.array as? Array<*>
            AttractionSnapshotRow(
                geoEntityId = rs.getObject("id", UUID::class.java),
                name = rs.getString("display_name"),
                lifecycleStatus = rs.getString("lifecycle_status"),
                latitude = rs.getObject("latitude")?.let { (it as Number).toDouble() },
                longitude = rs.getObject("longitude")?.let { (it as Number).toDouble() },
                categoryCode = rs.getString("category_code"),
                annualVisitors = rs.getObject("annual_visitors")?.let { (it as Number).toLong() },
                visitorsSource = rs.getString("visitors_source"),
                nearestHubKm = rs.getObject("nearest_hub_km")?.let { (it as Number).toDouble() },
                elevationMeters = rs.getObject("elevation_meters")?.let { (it as Number).toInt() },
                isRoadlessIsland = rs.getBoolean("is_roadless_island"),
                unescoRef = rs.getString("unesco_ref"),
                withinCityBoundaryParentId = rs.getObject("within_city_parent_id", UUID::class.java),
                worldSetCodes = setArray?.mapNotNull { it?.toString() }.orEmpty(),
                parentCountries = emptyList()
            )
        }
        if (raw.isEmpty()) return emptyList()

        val lookupIds = buildSet {
            raw.forEach {
                add(it.geoEntityId)
                it.withinCityBoundaryParentId?.let(::add)
            }
        }
        val parentsByChild = loadParentCountries(lookupIds)
        return raw.map { row ->
            val direct = parentsByChild[row.geoEntityId].orEmpty()
            val viaCity = row.withinCityBoundaryParentId?.let { parentsByChild[it].orEmpty() }.orEmpty()
            val combined = (direct + viaCity).distinctBy { it.geoEntityId }
            row.copy(parentCountries = combined)
        }
    }

    override fun loadCuratedAndTopCities(
        curatedIso3: Set<String>,
        curatedLowerNames: Set<String>,
        maxCities: Int
    ): List<CitySnapshotRow> {
        val ids = LinkedHashSet<UUID>()

        // 1. GeoNames national capitals (PPLC) so small or accented capitals are never dropped by the top-N cap.
        ids.addAll(
            jdbc.query(
                """SELECT cd.geo_entity_id
                     FROM city_detail cd
                     JOIN geo_entity e ON e.id = cd.geo_entity_id
                    WHERE cd.settlement_kind = 'PPLC'
                      AND e.entity_type = 'CITY'
                      AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')""".trimIndent()
            ) { rs, _ -> rs.getObject(1, UUID::class.java) }
        )

        // 2. Curated Capitals and World Top Cities 250 matched by territory ISO3 + lowercase English/canonical name.
        if (curatedIso3.isNotEmpty() && curatedLowerNames.isNotEmpty()) {
            val iso3Array = curatedIso3.toTypedArray()
            val namesArray = curatedLowerNames.toTypedArray()
            ids.addAll(
                jdbc.query(
                    """SELECT DISTINCT e.id
                         FROM geo_entity e
                         JOIN geo_entity_relationship rel ON rel.child_geo_entity_id = e.id
                              AND rel.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                         JOIN territorial_unit_detail tud ON tud.geo_entity_id = rel.parent_geo_entity_id
                              AND tud.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')
                        WHERE e.entity_type = 'CITY'
                          AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                          AND tud.iso_3166_1_alpha3 = ANY(?)
                          AND (
                              lower(e.canonical_name) = ANY(?)
                              OR EXISTS (
                                  SELECT 1 FROM geo_entity_name n
                                   WHERE n.geo_entity_id = e.id
                                     AND lower(n.language_tag) = 'en'
                                     AND lower(n.name) = ANY(?)
                              )
                          )""".trimIndent(),
                    { rs, _ -> rs.getObject(1, UUID::class.java) },
                    iso3Array, namesArray, namesArray
                )
            )
        }

        // 3. Top core cities by population using `ix_city_detail_population` (over-fetched slightly for twin dedup).
        if (maxCities > 0) {
            val fetchLimit = maxCities + 250
            val topWithDetail = jdbc.query(
                """SELECT cd.geo_entity_id
                     FROM city_detail cd
                     JOIN geo_entity e ON e.id = cd.geo_entity_id
                    WHERE e.entity_type = 'CITY'
                      AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                    ORDER BY cd.population DESC NULLS LAST, cd.geo_entity_id ASC
                    LIMIT ?""".trimIndent(),
                { rs, _ -> rs.getObject(1, UUID::class.java) },
                fetchLimit
            )
            ids.addAll(topWithDetail)
            if (topWithDetail.size < maxCities) {
                ids.addAll(
                    jdbc.query(
                        """SELECT e.id
                             FROM geo_entity e
                            WHERE e.entity_type = 'CITY'
                              AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                              AND NOT EXISTS (SELECT 1 FROM city_detail cd WHERE cd.geo_entity_id = e.id)
                            ORDER BY e.canonical_name ASC, e.id ASC
                            LIMIT ?""".trimIndent(),
                        { rs, _ -> rs.getObject(1, UUID::class.java) },
                        maxCities - topWithDetail.size
                    )
                )
            }
        }

        if (ids.isEmpty()) return emptyList()

        val idArray = ids.toTypedArray()
        val parentsByCity = loadParentCountries(ids)
        return jdbc.query(
            """SELECT e.id,
                      e.canonical_name,
                      COALESCE(
                        (SELECT n.name FROM geo_entity_name n
                          WHERE n.geo_entity_id = e.id AND lower(n.language_tag) = 'en'
                          ORDER BY n.is_preferred_name DESC, n.name_type, n.name
                          LIMIT 1),
                        e.canonical_name
                      ) AS display_name,
                      e.lifecycle_status,
                      cd.population,
                      ST_Y(ST_PointOnSurface(g.geom)) AS latitude,
                      ST_X(ST_PointOnSurface(g.geom)) AS longitude,
                      EXISTS (
                        SELECT 1 FROM geo_entity_external_id ex
                         WHERE ex.geo_entity_id = e.id AND ex.source_code = 'GEONAMES'
                      ) AS has_geonames_id
                 FROM geo_entity e
                 LEFT JOIN city_detail cd ON cd.geo_entity_id = e.id
                 LEFT JOIN LATERAL (
                     SELECT geom FROM geo_entity_geometry
                      WHERE geo_entity_id = e.id AND geometry_role = 'PRIMARY'
                      ORDER BY created_at LIMIT 1
                 ) g ON TRUE
                WHERE e.id = ANY(?)""".trimIndent(),
            { rs, _ ->
                val id = rs.getObject("id", UUID::class.java)
                CitySnapshotRow(
                    geoEntityId = id,
                    canonicalName = rs.getString("canonical_name"),
                    displayName = rs.getString("display_name"),
                    lifecycleStatus = rs.getString("lifecycle_status"),
                    latitude = rs.getObject("latitude")?.let { (it as Number).toDouble() },
                    longitude = rs.getObject("longitude")?.let { (it as Number).toDouble() },
                    population = rs.getObject("population")?.let { (it as Number).toLong() },
                    hasGeoNamesId = rs.getBoolean("has_geonames_id"),
                    parentCountries = parentsByCity[id].orEmpty()
                )
            },
            idArray
        )
    }

    private fun loadParentCountries(childIds: Collection<UUID>): Map<UUID, List<SnapshotCountryParent>> {
        if (childIds.isEmpty()) return emptyMap()
        val map = HashMap<UUID, MutableList<SnapshotCountryParent>>()
        jdbc.query(
            """SELECT DISTINCT rel.child_geo_entity_id,
                      country.id AS country_id,
                      COALESCE(
                        (SELECT n.name FROM geo_entity_name n
                          WHERE n.geo_entity_id = country.id AND lower(n.language_tag) = 'en'
                          ORDER BY n.is_preferred_name DESC, n.name_type, n.name
                          LIMIT 1),
                        country.canonical_name
                      ) AS country_name,
                      tud.iso_3166_1_alpha3,
                      tud.iso_3166_1_alpha2,
                      tud.map_key
                 FROM geo_entity_relationship rel
                 JOIN geo_entity country ON country.id = rel.parent_geo_entity_id
                 JOIN territorial_unit_detail tud ON tud.geo_entity_id = country.id
                WHERE rel.child_geo_entity_id = ANY(?)
                  AND country.entity_type = 'TERRITORIAL_UNIT'
                  AND tud.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')
                  AND rel.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')""".trimIndent(),
            { rs ->
                val childId = rs.getObject("child_geo_entity_id", UUID::class.java)
                map.getOrPut(childId) { mutableListOf() }.add(
                    SnapshotCountryParent(
                        geoEntityId = rs.getObject("country_id", UUID::class.java),
                        name = rs.getString("country_name"),
                        iso3 = rs.getString("iso_3166_1_alpha3")?.trim(),
                        iso2 = rs.getString("iso_3166_1_alpha2")?.trim(),
                        mapKey = rs.getString("map_key")?.trim()
                    )
                )
            },
            childIds.toTypedArray()
        )
        return map
    }
}
