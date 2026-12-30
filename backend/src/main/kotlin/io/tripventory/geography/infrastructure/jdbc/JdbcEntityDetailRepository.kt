package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.explore.application.EditorialCandidateScores
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.api.EntityCascadeDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.EntityRefDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.api.EntitySetDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.domain.PlaceRarity
import io.tripventory.shared.domain.PlaceRarityBasis
import io.tripventory.shared.domain.PlaceRarityInputs
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

/**
 * Collector card read model (TV-235). Touches only the requested entity, its 1-3 hop ancestors, a capped child list and the
 * caller's own visits, all through indexed lookups (`O(U)`, never the whole `geo_entity` graph).
 */
@Repository
class JdbcEntityDetailRepository(
    private val jdbc: JdbcTemplate,
    private val extras: JdbcEntityCardExtras,
    private val memoryHunt: JdbcMemoryHuntRepository,
    private val footprint: UserFootprintService,
    private val unesco: UnescoCatalogLoader,
    private val editorialScores: EditorialCandidateScores,
) {
    fun find(userId: UUID, id: UUID, language: LanguagePreferences): EntityDetailDto? {
        val base = jdbc.query(
            """SELECT e.id, e.entity_type, e.lifecycle_status, ${nameSql("e")} AS display_name,
                      e.canonical_name, ST_X(ST_PointOnSurface(g.geom)) AS longitude, ST_Y(ST_PointOnSurface(g.geom)) AS latitude,
                      pd.category_code, pd.annual_visitors, pd.visitors_source, pd.nearest_hub_km, pd.elevation_meters, pd.is_roadless_island, pd.unesco_ref,
                      ${placeArtKeySql("e.id", "pd.unesco_ref")} AS art_key,
                      ${attractionCountryRaritySql("e.id")} AS country_rarity_keys
                 FROM geo_entity e
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
                 LEFT JOIN LATERAL (SELECT geom FROM geo_entity_geometry WHERE geo_entity_id = e.id AND geometry_role = 'PRIMARY' ORDER BY created_at LIMIT 1) g ON TRUE
                WHERE e.id = ? AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')""".trimIndent(),
            { rs, _ -> BaseRow.of(rs) },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag, id
        ).firstOrNull() ?: return null

        val ancestors = ancestors(id, language)
        val children = jdbc.query(
            """SELECT c.id, c.entity_type, ${nameSql("c")} AS display_name
                 FROM geo_entity_relationship r JOIN geo_entity c ON c.id = r.child_geo_entity_id
                WHERE r.parent_geo_entity_id = ? AND c.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                GROUP BY c.id, c.entity_type, c.canonical_name
                ORDER BY c.canonical_name""".trimIndent(),
            { rs, _ -> EntityRefDto(rs.getString("id"), rs.getString("entity_type"), rs.getString("display_name")) },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag, id
        )
        val sets = jdbc.query(
            """SELECT c.collection_code, s.rank, col.id::text FROM sight_catalog_entry s JOIN sight_collection c ON c.id = s.collection_id
                LEFT JOIN collection col ON col.system_code = c.collection_code AND col.collection_kind = 'SYSTEM_SET'
                WHERE s.geo_entity_id = ? AND s.active ORDER BY c.collection_code""".trimIndent(),
            { rs, _ -> EntitySetDto(rs.getString(1), rs.getInt(2), rs.getString(3)) }, id
        )
        val visits = jdbc.query(
            """SELECT v.id, v.activity_id, v.geo_entity_id, v.date_precision, v.starts_on, v.ends_on, v.stay_group_id,
                      v.parent_episode_id, v.source, v.notes, v.row_version,
                      ARRAY(SELECT s.country_geo_entity_id::text FROM visit_episode_country_scope s
                             WHERE s.visit_episode_id = v.id ORDER BY s.country_geo_entity_id) AS country_sides
                 FROM visit_episode v JOIN activity a ON a.id = v.activity_id
                WHERE v.user_id = ? AND v.geo_entity_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                ORDER BY v.starts_on DESC NULLS LAST, v.created_at DESC LIMIT 50""".trimIndent(),
            { rs, _ ->
                VisitEpisodeDto(
                    id = rs.getString("id"), activityId = rs.getString("activity_id"), geoEntityId = rs.getString("geo_entity_id"),
                    placeName = base.name, precision = rs.getString("date_precision"),
                    startsOn = rs.getString("starts_on"), endsOn = rs.getString("ends_on"),
                    stayGroupId = rs.getString("stay_group_id"), parentEpisodeId = rs.getString("parent_episode_id"),
                    source = rs.getString("source"), notes = rs.getString("notes"), rowVersion = rs.getLong("row_version"),
                    countrySideIds = (rs.getArray("country_sides").array as Array<*>).map { it.toString() }
                )
            }, userId, id
        )
        // Ancestors are already limited to the city-boundary city and territorial units, exactly what a visit propagates to at read time.
        val collected = footprint.visitedEntityIds(userId).map { it.toString() }.toSet()
        val countrySides = if (base.type == "ATTRACTION") sovereignParents(id, language) else emptyList()
        // A transboundary place does not announce its countries until the user picks a side.
        val ambiguous = countrySides.map { it.id }.takeIf { it.size > 1 }.orEmpty().toSet()
        val cascade = ancestors.filter { it.id !in ambiguous }.map { EntityCascadeDto(it.id, it.entityType, it.name, it.id in collected) }

        val countryAncestorIds = ancestors.filter { it.entityType == "TERRITORIAL_UNIT" }.map { UUID.fromString(it.id) }
        val visibleCity = base.type == "CITY" && extras.isCuratedCity(id, base.canonicalName, countryAncestorIds)
        // No visitor figure and no accessibility data means no tier: an unknown is never drawn as Common (Tier E).
        val rarity: CardRarity? = when (base.type) {
            "ATTRACTION" -> {
                val inputs = PlaceRarityInputs(base.annualVisitors, base.visitorsSource, base.countryRarity, base.nearestHubKm, base.elevationMeters, base.roadless, base.spansCountries)
                PlaceRarity.of(inputs).takeIf { it.basis == PlaceRarityBasis.CITED_VISITORS || it.because != NO_DATA_BECAUSE }
                    ?.let { CardRarity(it.tier, if (language.baseTag == "pl") PolishRarityEvidence.place(inputs, it.basis) else it.because) }
            }
            "TERRITORIAL_UNIT" -> extras.countryRarity(id, language.baseTag)
            "CITY" -> extras.cityRarity(id, base.canonicalName, countryAncestorIds, language.baseTag)
            "AIRPORT" -> extras.airportRarity(id, base.lifecycle, language.baseTag)
            else -> null
        }
        val visited = id.toString() in collected
        val shortDescription = if (base.type == "ATTRACTION") jdbc.query(
            """SELECT short_description FROM standalone_sight_text
                WHERE geo_entity_id = ? AND language_tag IN (?, ?, 'en')
                ORDER BY CASE language_tag WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END
                LIMIT 1""".trimIndent(),
            { rs, _ -> rs.getString(1) },
            id, language.exactTag, language.baseTag, language.exactTag, language.baseTag
        ).firstOrNull() else null
        val links = if (base.type == "ATTRACTION" && base.lifecycle == "ACTIVE") sightLinks(id, language) else emptyMap()
        return EntityDetailDto(
            sightParents = links[SightLinkKind.PARENT].orEmpty(),
            sightParts = links[SightLinkKind.PART].orEmpty(),
            relatedSights = links[SightLinkKind.RELATED].orEmpty(),
            visibleCity = visibleCity,
            id = id.toString(), entityType = base.type, name = base.name, lifecycleStatus = base.lifecycle,
            categoryCode = base.categoryCode, latitude = base.latitude, longitude = base.longitude,
            rarityTier = rarity?.tier?.name, rarityBecause = rarity?.because, rarityEstimated = rarity?.estimated == true,
            tp = rarity?.tier?.entityTp,
            geometry = extras.geometry(id),
            unescoKind = base.unescoRef?.let { unesco.kindsByRef[it]?.name },
            artKey = base.artKey,
            shortDescription = shortDescription,
            publishedScore = when (base.type) {
                "ATTRACTION" -> JdbcPublishedSightScores(jdbc, editorialScores).forEntities(listOf(id))[id]
                "AIRPORT" -> JdbcPublishedAirportScores(jdbc).forEntities(listOf(id))[id]
                else -> null
            },
            // Collected at read time: a direct visit, or a visit to something inside this place (RV-01, nothing stored).
            visited = visited,
            ancestors = ancestors, children = children, sets = sets, visits = visits,
            cascade = cascade, countrySides = if (countrySides.size > 1) countrySides else emptyList(),
            memoryHunt = base.lifecycle == "ACTIVE" && visited && memoryHunt.offered(id, base.type, base.canonicalName, ancestors.filter { it.entityType == "TERRITORIAL_UNIT" }.map { UUID.fromString(it.id) })
        )
    }

    private fun sightLinks(id: UUID, language: LanguagePreferences): Map<SightLinkKind, List<EntityRefDto>> {
        val targets = SightLinks.byId[id] ?: return emptyMap()
        val visible = jdbc.query(
            """SELECT e.id, ${nameSql("e")} AS display_name,
                      ST_Y(g.geom) AS lat, ST_X(g.geom) AS lon
               FROM geo_entity e LEFT JOIN standalone_sight st ON st.geo_entity_id = e.id
               LEFT JOIN LATERAL (
                   SELECT geom FROM geo_entity_geometry
                   WHERE geo_entity_id = e.id AND geometry_role = 'PRIMARY' AND ST_GeometryType(geom) = 'ST_Point'
                   ORDER BY created_at LIMIT 1
               ) g ON TRUE
               WHERE e.id = ANY(?::uuid[]) AND e.entity_type = 'ATTRACTION'
                 AND e.lifecycle_status = 'ACTIVE' AND COALESCE(st.active, TRUE)
                 AND NOT EXISTS (SELECT 1 FROM standalone_sight WHERE geo_entity_id = ? AND NOT active)""".trimIndent(),
            { rs, _ ->
                val point = rs.getObject("lat")?.let { GeoPointDto(rs.getDouble("lat"), rs.getDouble("lon")) }
                rs.getObject(1, UUID::class.java) to EntityRefDto(rs.getString(1), "ATTRACTION", rs.getString(2), point)
            },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag, targets.keys.toTypedArray(), id,
        ).toMap()
        return targets.mapNotNull { (target, kind) -> visible[target]?.let { kind to it } }
            .groupBy({ it.first }, { it.second })
    }

    /** Closest first: the `WITHIN_CITY_BOUNDARY` city, then territorial units, up to three hops. */
    private fun ancestors(id: UUID, language: LanguagePreferences): List<EntityRefDto> {
        val seen = linkedSetOf(id)
        val result = mutableListOf<EntityRefDto>()
        var frontier = listOf(id)
        repeat(3) {
            if (frontier.isEmpty()) return result
            val next = mutableListOf<UUID>()
            jdbc.query(
                """SELECT p.id, p.entity_type, ${nameSql("p")} AS display_name
                     FROM geo_entity_relationship r JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                    WHERE r.child_geo_entity_id = ANY(?) AND (p.entity_type = 'TERRITORIAL_UNIT' OR r.relationship_type = 'WITHIN_CITY_BOUNDARY')
                    GROUP BY p.id, p.entity_type, p.canonical_name
                    ORDER BY (p.entity_type = 'CITY') DESC, p.canonical_name""".trimIndent(),
                { rs, _ ->
                    val parent = UUID.fromString(rs.getString("id"))
                    if (seen.add(parent)) {
                        result += EntityRefDto(parent.toString(), rs.getString("entity_type"), rs.getString("display_name"))
                        next += parent
                    }
                },
                language.exactTag, language.baseTag, language.exactTag, language.baseTag, frontier.toTypedArray()
            )
            frontier = next
        }
        return result
    }

    private fun sovereignParents(id: UUID, language: LanguagePreferences): List<EntityRefDto> = jdbc.query(
        """SELECT p.id, p.entity_type, ${nameSql("p")} AS display_name
             FROM geo_entity_relationship r JOIN geo_entity p ON p.id = r.parent_geo_entity_id
             JOIN territorial_unit_detail u ON u.geo_entity_id = p.id
            WHERE r.child_geo_entity_id = ? AND u.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')
            GROUP BY p.id, p.entity_type, p.canonical_name ORDER BY p.canonical_name""".trimIndent(),
        { rs, _ -> EntityRefDto(rs.getString("id"), rs.getString("entity_type"), rs.getString("display_name")) },
        language.exactTag, language.baseTag, language.exactTag, language.baseTag, id
    )

    private data class BaseRow(
        val type: String, val name: String, val canonicalName: String, val lifecycle: String, val latitude: Double?, val longitude: Double?,
        val categoryCode: String?, val annualVisitors: Long?, val visitorsSource: String?, val nearestHubKm: Double?,
        val elevationMeters: Int?, val roadless: Boolean, val unescoRef: String?, val artKey: String?,
        val countryRarity: io.tripventory.shared.domain.RarityTier?, val spansCountries: Boolean
    ) {
        companion object {
            fun of(rs: ResultSet) = BaseRow(
                rs.getString("entity_type"), rs.getString("display_name"), rs.getString("canonical_name"), rs.getString("lifecycle_status"),
                rs.getObject("latitude")?.let { (it as Number).toDouble() }, rs.getObject("longitude")?.let { (it as Number).toDouble() },
                rs.getString("category_code"), rs.getObject("annual_visitors")?.let { (it as Number).toLong() }, rs.getString("visitors_source"),
                rs.getObject("nearest_hub_km")?.let { (it as Number).toDouble() }, rs.getObject("elevation_meters")?.let { (it as Number).toInt() },
                rs.getBoolean("is_roadless_island"), rs.getString("unesco_ref"), rs.getString("art_key"), rs.attractionCountryRarity(), rs.attractionSpansCountries()
            )
        }
    }

    internal companion object {
        const val NO_DATA_BECAUSE = "no visitor figure or accessibility data"

        /** Localized display name: language-tagged name first, then English, then the canonical name. Takes 4 language args. */
        fun nameSql(a: String) = """COALESCE(
                 (SELECT n.name FROM geo_entity_name n
                   WHERE n.geo_entity_id = $a.id AND lower(n.language_tag) IN (?, ?, 'en')
                   ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                            n.is_preferred_name DESC, n.name_type, n.name
                   LIMIT 1), $a.canonical_name)"""
    }
}
