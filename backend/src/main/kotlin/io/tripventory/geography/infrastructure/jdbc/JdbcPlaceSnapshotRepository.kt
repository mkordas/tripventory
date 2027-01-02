package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.explore.application.EditorialCandidateScores
import io.tripventory.geography.application.AttractionSnapshotRow
import io.tripventory.geography.application.CitySnapshotRow
import io.tripventory.geography.application.PlaceSnapshotRepository
import io.tripventory.geography.application.SnapshotCountryParent
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.SnapshotPoint
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.RowCallbackHandler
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
class JdbcPlaceSnapshotRepository(
    private val jdbc: JdbcTemplate,
    private val unesco: UnescoCatalogLoader,
    private val editorialScores: EditorialCandidateScores,
) : PlaceSnapshotRepository {
    override fun loadWorldSetAttractions(): List<AttractionSnapshotRow> {
        val raw = jdbc.query(
            """SELECT e.id,
                      COALESCE(
                        (SELECT n.name FROM geo_entity_name n
                          WHERE n.geo_entity_id = e.id AND lower(n.language_tag) = 'en'
                            AND NOT COALESCE(n.is_colloquial, FALSE) AND n.name_type <> 'HISTORICAL'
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
                      best.prominence, ${placeArtKeySql("e.id", "pd.unesco_ref")} AS illustration_asset_key,
                      ARRAY(
                        SELECT DISTINCT ON (lower(n.language_tag)) lower(n.language_tag) || ':' || n.name
                          FROM geo_entity_name n
                         WHERE n.geo_entity_id = e.id
                           AND lower(n.language_tag) IN ('pl','de','es','fr','it','pt')
                           -- Never show a nickname or a former name as the translation.
                           AND NOT COALESCE(n.is_colloquial, FALSE) AND n.name_type <> 'HISTORICAL'
                         ORDER BY lower(n.language_tag), n.is_preferred_name DESC, n.name_type, n.name
                      ) AS translations,
                      ARRAY(
                        SELECT t.language_tag || ':' || t.short_description
                          FROM standalone_sight_text t
                          JOIN standalone_sight s ON s.geo_entity_id = t.geo_entity_id
                         WHERE t.geo_entity_id = e.id
                         ORDER BY t.language_tag
                      ) AS standalone_descriptions,
                      (EXISTS (SELECT 1 FROM sight_catalog_entry sce WHERE sce.geo_entity_id = e.id AND sce.active)
                       OR pd.unesco_ref IS NOT NULL
                       OR EXISTS (SELECT 1 FROM standalone_sight st WHERE st.geo_entity_id = e.id AND st.active)) AS catalogue_published,
                      ARRAY(
                        SELECT ST_Y(c.geom)::text || ':' || ST_X(c.geom)::text
                          FROM geo_entity_geometry c
                         WHERE c.geo_entity_id = e.id AND c.geometry_role = 'COMPONENT_POINT'
                           AND c.source_code = 'UNESCO_WHC' AND NOT ST_IsEmpty(c.geom)
                         ORDER BY c.id
                      ) AS components,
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
                     SELECT sce.rank + CASE sc.collection_code
                                WHEN 'WORLD_ICONS_250' THEN 0
                                WHEN 'WORLD_UNESCO' THEN 1000 ELSE 250 END AS prominence,
                            sce.illustration_asset_key
                       FROM sight_catalog_entry sce
                       JOIN sight_collection sc ON sc.id = sce.collection_id
                      WHERE sce.geo_entity_id = e.id AND sce.active
                      ORDER BY prominence, sc.collection_code LIMIT 1
                 ) best ON TRUE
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
                      OR EXISTS (SELECT 1 FROM standalone_sight s WHERE s.geo_entity_id = e.id)
                  )""".trimIndent(),
            { rs, _ ->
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
                    parentCountries = emptyList(),
                    explore = ExploreMetadata(
                        prominence = rs.getObject("prominence") as? Int ?: Int.MAX_VALUE,
                        artKey = rs.getString("illustration_asset_key"),
                        localizedNames = (rs.getArray("translations").array as Array<*>).associate {
                            it.toString().substringBefore(':') to it.toString().substringAfter(':')
                        },
                        cataloguePublished = rs.getBoolean("catalogue_published"),
                        localizedDescriptions = (rs.getArray("standalone_descriptions").array as Array<*>).associate {
                            it.toString().substringBefore(':') to it.toString().substringAfter(':')
                        },
                        componentPoints = (rs.getArray("components").array as Array<*>).map {
                            SnapshotPoint(it.toString().substringBefore(':').toDouble(), it.toString().substringAfter(':').toDouble())
                        }
                    )
                )
            }
        )
        if (raw.isEmpty()) return emptyList()

        // Preserve both records for search. Block map publication until the owner resolves a split identity.
        val links = unesco.curatedLinks.associate { it.slug to it.unescoRef }
        val holders = raw.filter { it.lifecycleStatus == "ACTIVE" && it.unescoRef != null }
            .groupBy { it.unescoRef }
        val conflicts = holders.values.filter { it.size > 1 }.flatten().mapTo(hashSetOf()) { it.geoEntityId }
        val externalRefs = jdbc.query(
            "SELECT geo_entity_id, external_id FROM geo_entity_external_id WHERE source_code = 'UNESCO_WHC'",
            { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getString(2) }
        ).groupBy({ it.first }, { it.second })
        raw.filter { it.lifecycleStatus == "ACTIVE" && it.unescoRef?.let { ref -> ref in unesco.kindsByRef } == true }.forEach { row ->
            if (externalRefs[row.geoEntityId] != listOf(row.unescoRef) || "WORLD_UNESCO" !in row.worldSetCodes) conflicts.add(row.geoEntityId)
        }
        jdbc.query(
            "SELECT slug, geo_entity_id FROM sight_catalog_entry WHERE active AND slug = ANY(?)",
            RowCallbackHandler { rs ->
                val id = rs.getObject("geo_entity_id", UUID::class.java)
                val owners = holders[links[rs.getString("slug")]].orEmpty()
                if (owners.any { it.geoEntityId != id }) {
                    conflicts.add(id)
                    conflicts.addAll(owners.map { it.geoEntityId })
                }
            },
            links.keys.toTypedArray()
        )
        val lookupIds = buildSet {
            raw.forEach {
                add(it.geoEntityId)
                it.withinCityBoundaryParentId?.let(::add)
            }
        }
        val parentsByChild = loadParentCountries(lookupIds)
        val scores = JdbcPublishedSightScores(jdbc, editorialScores).forEntities(raw.map { it.geoEntityId })
        val activeProminenceById = raw.asSequence()
            .filter { it.lifecycleStatus == "ACTIVE" }
            .associate { it.geoEntityId to it.explore.prominence }
        val priorityOverrides = SightLinks.mapPriorities.mapNotNull { (leader, before) ->
            val adjusted = activeProminenceById[before]?.takeIf { it in 2 until Int.MAX_VALUE }?.minus(1)
            adjusted?.let { leader to it }
        }.toMap()
        return raw.map { row ->
            val direct = parentsByChild[row.geoEntityId].orEmpty()
            val viaCity = row.withinCityBoundaryParentId?.let { parentsByChild[it].orEmpty() }.orEmpty()
            val combined = (direct + viaCity).distinctBy { it.geoEntityId }
            row.copy(
                parentCountries = combined,
                explore = row.explore.copy(
                    prominence = priorityOverrides[row.geoEntityId] ?: row.explore.prominence,
                    unescoKind = row.unescoRef?.let { unesco.kindsByRef[it]?.name },
                    aliasConflict = row.geoEntityId in conflicts,
                    publishedScore = scores[row.geoEntityId]
                )
            )
        }
    }

    override fun loadCuratedAndTopCities(
        curatedIso3: Set<String>,
        curatedLowerNames: Set<String>,
        curatedGeoNamesIds: Set<Long>,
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

        // 2a. National capitals with pinned GeoNames ids (TV-1015).
        if (curatedGeoNamesIds.isNotEmpty()) {
            val idStrings = curatedGeoNamesIds.map { it.toString() }.toTypedArray()
            ids.addAll(
                jdbc.query(
                    """SELECT DISTINCT e.id
                         FROM geo_entity e
                         JOIN geo_entity_external_id ex ON ex.geo_entity_id = e.id
                              AND ex.source_code = 'GEONAMES'
                              AND ex.external_id = ANY(?)
                        WHERE e.entity_type = 'CITY'
                          AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')""".trimIndent(),
                    { rs, _ -> rs.getObject(1, UUID::class.java) },
                    idStrings
                )
            )
        }

        // 2b. World Top Cities 250 matched by territory ISO3 + lowercase English/canonical name.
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
                            AND NOT COALESCE(n.is_colloquial, FALSE) AND n.name_type <> 'HISTORICAL'
                          ORDER BY n.is_preferred_name DESC, n.name_type, n.name
                          LIMIT 1),
                        e.canonical_name
                      ) AS display_name,
                      e.lifecycle_status,
                      cd.population,
                      ST_Y(ST_PointOnSurface(g.geom)) AS latitude,
                      ST_X(ST_PointOnSurface(g.geom)) AS longitude,
                      ARRAY(
                        SELECT ex.external_id FROM geo_entity_external_id ex
                         WHERE ex.geo_entity_id = e.id AND ex.source_code = 'GEONAMES'
                      ) AS geonames_ids,
                      ARRAY(
                        SELECT DISTINCT ON (lower(n.language_tag)) lower(n.language_tag) || ':' || n.name
                          FROM geo_entity_name n
                         WHERE n.geo_entity_id = e.id
                           AND lower(n.language_tag) IN ('pl','de','es','fr','it','pt')
                           -- Never show a nickname or a former name as the translation.
                           AND NOT COALESCE(n.is_colloquial, FALSE) AND n.name_type <> 'HISTORICAL'
                         ORDER BY lower(n.language_tag), n.is_preferred_name DESC, n.name_type, n.name
                      ) AS translations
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
                    geoNamesIds = (rs.getArray("geonames_ids").array as Array<*>)
                        .mapNotNull { (it as? String)?.toLongOrNull() }.toSet(),
                    parentCountries = parentsByCity[id].orEmpty(),
                    localizedNames = (rs.getArray("translations").array as Array<*>).associate {
                        it.toString().substringBefore(':') to it.toString().substringAfter(':')
                    }.filterValues { it != rs.getString("display_name") }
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
                            AND NOT COALESCE(n.is_colloquial, FALSE) AND n.name_type <> 'HISTORICAL'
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
