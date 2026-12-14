package io.tripventory.dashboard.infrastructure.jdbc

import io.tripventory.dashboard.application.RarestSightRepository
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.geography.infrastructure.jdbc.attractionCountryRarity
import io.tripventory.geography.infrastructure.jdbc.attractionCountryRaritySql
import io.tripventory.geography.infrastructure.jdbc.placeArtKeySql
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.api.RarestFindDto
import io.tripventory.shared.api.RarestFindKind
import io.tripventory.shared.domain.PlaceRarity
import io.tripventory.shared.domain.PlaceRarityBasis
import io.tripventory.shared.domain.PlaceRarityInputs
import io.tripventory.shared.domain.RarityTier
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/** Same PlaceRarity inputs as the place snapshot and collectible card; fetch only touched active curated sights. */
@Repository
class JdbcRarestSightRepository(
    private val jdbc: JdbcTemplate,
    private val unesco: UnescoCatalogLoader
) : RarestSightRepository {
    override fun collectedCandidates(ids: Set<UUID>, language: LanguagePreferences): List<RarestFindDto> {
        if (ids.isEmpty()) return emptyList()
        return jdbc.query(
            """SELECT e.id,
                      COALESCE((SELECT n.name FROM geo_entity_name n
                                 WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                                 ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                          n.is_preferred_name DESC, n.name_type, n.name LIMIT 1),
                               e.canonical_name) AS display_name,
                      pd.category_code, pd.annual_visitors, pd.visitors_source, pd.nearest_hub_km,
                      pd.elevation_meters, pd.is_roadless_island, pd.unesco_ref,
                      (NULLIF(btrim(pd.unesco_ref), '') IS NOT NULL OR EXISTS (
                          SELECT 1 FROM sight_catalog_entry entry
                          JOIN sight_collection sc ON sc.id = entry.collection_id
                          WHERE entry.geo_entity_id = e.id AND entry.active
                            AND sc.collection_code IN ('WORLD_UNESCO','UNESCO_SITES')
                      )) AS is_unesco,
                      ${placeArtKeySql("e.id", "pd.unesco_ref")} AS art_key,
                      ${attractionCountryRaritySql("e.id")} AS country_rarity_keys
                 FROM geo_entity e
                 JOIN place_detail pd ON pd.geo_entity_id = e.id
                WHERE e.id = ANY(?::uuid[]) AND e.entity_type = 'ATTRACTION' AND e.lifecycle_status = 'ACTIVE'
                  AND (pd.unesco_ref IS NOT NULL OR EXISTS (SELECT 1 FROM sight_catalog_entry entry
                               WHERE entry.geo_entity_id = e.id AND entry.active))""".trimIndent(),
            { rs, _ ->
                val inputs = PlaceRarityInputs(
                    annualVisitors = (rs.getObject("annual_visitors") as? Number)?.toLong(),
                    visitorsSource = rs.getString("visitors_source"),
                    countryRarity = rs.attractionCountryRarity(),
                    nearestHubKm = (rs.getObject("nearest_hub_km") as? Number)?.toDouble(),
                    elevationMeters = (rs.getObject("elevation_meters") as? Number)?.toInt(),
                    isRoadlessIsland = rs.getBoolean("is_roadless_island")
                )
                val rarity = PlaceRarity.of(inputs)
                val cited = rarity.basis == PlaceRarityBasis.CITED_VISITORS
                RarestFindDto(
                    rs.getString("id"), RarestFindKind.SIGHT, rs.getString("display_name"), rarity.tier,
                    annualVolume = inputs.annualVisitors.takeIf { cited },
                    visitorSource = inputs.visitorsSource?.trim()?.takeIf { cited },
                    hubDistanceKm = inputs.nearestHubKm?.takeIf { !cited && it.isFinite() && it >= 0 }?.toLong(),
                    elevationMeters = inputs.elevationMeters?.takeIf { !cited && it > PlaceRarity.HIGH_ELEVATION_METERS },
                    roadlessIsland = !cited && inputs.isRoadlessIsland,
                    countryRarity = inputs.countryRarity.takeUnless { cited },
                    isUnesco = rs.getBoolean("is_unesco"),
                    categoryCode = rs.getString("category_code"), artKey = rs.getString("art_key"),
                    unescoKind = rs.getString("unesco_ref")?.let { unesco.kindsByRef[it]?.name }
                )
            }, language.exactTag, language.baseTag, language.exactTag, language.baseTag, ids.toTypedArray()
        ).filter { it.tier >= RarityTier.EPIC }
    }
}
