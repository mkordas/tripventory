package io.tripventory.sights.infrastructure.jdbc

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.geography.infrastructure.jdbc.placeArtKeySql
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.geography.unesco.UnescoEditionMember
import io.tripventory.geography.unesco.validateUnescoEdition
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.geography.infrastructure.jdbc.attractionCountryRarity
import io.tripventory.geography.infrastructure.jdbc.attractionCountryRaritySql
import io.tripventory.shared.domain.PlaceRarity
import io.tripventory.shared.domain.PlaceRarityBasis
import io.tripventory.shared.domain.PlaceRarityInputs
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.sights.application.CuratedSightCatalog
import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.sights.application.CuratedSightDefinition
import io.tripventory.sights.application.SightCatalogRepository
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
class JdbcSightCatalogRepository(private val jdbc: JdbcTemplate, private val unesco: UnescoCatalogLoader) : SightCatalogRepository {
    override fun countActiveEntries(collectionCode: String): Int = jdbc.queryForObject(
        """SELECT COUNT(*)::int
             FROM sight_catalog_entry entry
             JOIN sight_collection collection ON collection.id = entry.collection_id
            WHERE collection.collection_code = ?
              AND entry.active = TRUE""".trimIndent(),
        Int::class.java,
        collectionCode
    ) ?: 0

    override fun findVisitedGeoEntityIds(userId: UUID, collectionCode: String): List<UUID> = jdbc.query(
        """SELECT entry.geo_entity_id
             FROM sight_catalog_entry entry
             JOIN sight_collection collection ON collection.id = entry.collection_id
            WHERE collection.collection_code = ?
              AND entry.active = TRUE
              AND $visited
            ORDER BY entry.rank""".trimIndent(),
        { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) },
        collectionCode, userId, userId
    )

    override fun findCollectionMembers(placeIds: Set<UUID>, collectionCodes: List<String>): Map<String, Set<UUID>> {
        if (placeIds.isEmpty() || collectionCodes.isEmpty()) return emptyMap()
        val result = linkedMapOf<String, MutableSet<UUID>>()
        jdbc.query(
            """SELECT collection.collection_code, entry.geo_entity_id
                 FROM sight_catalog_entry entry
                 JOIN sight_collection collection ON collection.id = entry.collection_id
                WHERE collection.collection_code = ANY(?::text[])
                  AND entry.active = TRUE
                  AND entry.geo_entity_id = ANY(?::uuid[])""".trimIndent(),
            { rs, _ ->
                result.getOrPut(rs.getString("collection_code")) { linkedSetOf() } += rs.getObject("geo_entity_id", UUID::class.java)
            },
            collectionCodes.toTypedArray(), placeIds.toTypedArray()
        )
        return result
    }

    override fun unescoEditionAvailable(): Boolean = resolveUnescoKinds(emptySet()) != null

    override fun findUnescoKinds(placeIds: Set<UUID>): Map<UUID, UnescoKind> =
        resolveUnescoKinds(placeIds).orEmpty()

    override fun resolveUnescoKinds(placeIds: Set<UUID>): Map<UUID, UnescoKind>? {
        val members = jdbc.query(
            """SELECT entry.geo_entity_id, pd.unesco_ref, ext.external_id,
                      (e.lifecycle_status = 'ACTIVE' AND e.entity_type = 'ATTRACTION') AS active_attraction
                 FROM sight_catalog_entry entry
                 JOIN sight_collection sc ON sc.id = entry.collection_id AND sc.collection_code = 'WORLD_UNESCO'
                 JOIN geo_entity e ON e.id = entry.geo_entity_id
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = entry.geo_entity_id
                 LEFT JOIN geo_entity_external_id ext ON ext.geo_entity_id = entry.geo_entity_id AND ext.source_code = 'UNESCO_WHC'
                WHERE entry.active""".trimIndent(),
            { rs, _ -> UnescoEditionMember(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getString(3), rs.getBoolean(4), false) }
        )
        val edition = validateUnescoEdition(members, unesco.kindsByRef) ?: return null
        val systemMembers = jdbc.query(
            """SELECT cm.geo_entity_id FROM collection_member cm
                 JOIN collection c ON c.id = cm.collection_id AND c.system_code = 'WORLD_UNESCO'
                WHERE cm.removed_at IS NULL""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }
        )
        if (systemMembers.size != edition.size || systemMembers.toSet() != edition.keys) return null
        val ownerByRef = members.associate { it.ref to it.id }
        val links = unesco.curatedLinks.associate { it.slug to it.unescoRef }
        val split = jdbc.query(
            """SELECT DISTINCT slug, geo_entity_id FROM sight_catalog_entry
                WHERE active AND slug = ANY(?::text[])""".trimIndent(),
            { rs, _ -> rs.getString(1) to rs.getObject(2, UUID::class.java) }, links.keys.toTypedArray()
        ).any { (slug, id) -> ownerByRef[links[slug]] != id }
        if (split) return null
        val duplicateRef = jdbc.queryForObject(
            """SELECT EXISTS(SELECT 1 FROM place_detail pd JOIN geo_entity e ON e.id = pd.geo_entity_id
                  WHERE e.lifecycle_status = 'ACTIVE' AND pd.unesco_ref = ANY(?::text[])
                  GROUP BY pd.unesco_ref HAVING COUNT(*) > 1)""".trimIndent(),
            Boolean::class.java, unesco.kindsByRef.keys.toTypedArray()
        ) == true
        return if (duplicateRef) null else edition.filterKeys { it in placeIds }
    }

    override fun findCatalogItems(
        userId: UUID,
        collectionCode: String,
        language: LanguagePreferences
    ): List<SightCatalogItemDto> = jdbc.query(
        """SELECT entry.id AS catalog_entry_id,
                  entry.geo_entity_id,
                  entry.rank,
                  entry.category_code,
                  ${placeArtKeySql("entry.geo_entity_id", "pd.unesco_ref")} AS illustration_asset_key,
                  ARRAY(SELECT DISTINCT sc.collection_code FROM sight_catalog_entry other
                        JOIN sight_collection sc ON sc.id = other.collection_id
                        WHERE other.geo_entity_id = entry.geo_entity_id AND other.active ORDER BY sc.collection_code) AS world_set_codes,
                  COALESCE(
                      (SELECT n.name FROM geo_entity_name n
                        WHERE n.geo_entity_id = entry.geo_entity_id
                          AND lower(n.language_tag) IN (?, ?, 'en')
                        ORDER BY CASE
                            WHEN lower(n.language_tag) = ? THEN 0
                            WHEN lower(n.language_tag) = ? THEN 1
                            ELSE 2
                        END, n.is_preferred_name DESC
                        LIMIT 1),
                      ge.canonical_name
                  ) AS localized_name,
                  (SELECT t.country_label FROM sight_catalog_entry_text t
                    WHERE t.catalog_entry_id = entry.id
                      AND lower(t.language_tag) IN (?, ?, 'en')
                    ORDER BY CASE
                        WHEN lower(t.language_tag) = ? THEN 0
                        WHEN lower(t.language_tag) = ? THEN 1
                        ELSE 2
                    END
                    LIMIT 1) AS localized_country,
                  (SELECT t.short_description FROM sight_catalog_entry_text t
                    WHERE t.catalog_entry_id = entry.id
                      AND lower(t.language_tag) IN (?, ?, 'en')
                    ORDER BY CASE
                        WHEN lower(t.language_tag) = ? THEN 0
                        WHEN lower(t.language_tag) = ? THEN 1
                        ELSE 2
                    END
                    LIMIT 1) AS localized_description,
                  ST_Y(ST_PointOnSurface(g.geom)) AS latitude,
                  ST_X(ST_PointOnSurface(g.geom)) AS longitude,
                  pd.unesco_ref,
                  pd.elevation_meters,
                  pd.annual_visitors,
                  pd.visitors_source,
                       ${attractionCountryRaritySql("entry.geo_entity_id")} AS country_rarity_keys,
                  pd.nearest_hub_km,
                  COALESCE(pd.is_roadless_island, FALSE) AS is_roadless_island,
                  (SELECT COUNT(DISTINCT rel.parent_geo_entity_id)::int FROM geo_entity_relationship rel
                     JOIN territorial_unit_detail tu ON tu.geo_entity_id = rel.parent_geo_entity_id
                    WHERE rel.child_geo_entity_id = entry.geo_entity_id AND rel.relationship_type = 'LOCATED_IN') AS country_count,
                  (SELECT COUNT(*)::int FROM geo_entity_geometry comp
                    WHERE comp.geo_entity_id = entry.geo_entity_id AND comp.geometry_role = 'COMPONENT_POINT') AS component_count,
                  $visited AS visited
             FROM sight_catalog_entry entry
             JOIN sight_collection collection ON collection.id = entry.collection_id
             JOIN geo_entity ge ON ge.id = entry.geo_entity_id
             LEFT JOIN place_detail pd ON pd.geo_entity_id = entry.geo_entity_id
             LEFT JOIN LATERAL (
                 SELECT geom FROM geo_entity_geometry
                  WHERE geo_entity_id = entry.geo_entity_id AND geometry_role = 'PRIMARY'
                  ORDER BY created_at LIMIT 1
             ) g ON TRUE
            WHERE collection.collection_code = ?
              AND entry.active = TRUE
            ORDER BY entry.rank""".trimIndent(),
        { rs, _ ->
            val elevation = rs.getObject("elevation_meters")?.let { (it as Number).toInt() }
            val rarity = PlaceRarity.of(
                PlaceRarityInputs(
                    annualVisitors = rs.getObject("annual_visitors")?.let { (it as Number).toLong() },
                    visitorsSource = rs.getString("visitors_source"),
                     countryRarity = rs.attractionCountryRarity(),
                    nearestHubKm = rs.getObject("nearest_hub_km")?.let { (it as Number).toDouble() },
                    elevationMeters = elevation,
                    isRoadlessIsland = rs.getBoolean("is_roadless_island")
                )
            ).takeIf { it.basis == PlaceRarityBasis.CITED_VISITORS || it.because != NO_DATA_BECAUSE }
            SightCatalogItemDto(
                catalogEntryId = rs.getObject("catalog_entry_id", UUID::class.java).toString(),
                geoEntityId = rs.getObject("geo_entity_id", UUID::class.java).toString(),
                rank = rs.getInt("rank"),
                categoryCode = rs.getString("category_code"),
                name = rs.getString("localized_name"),
                countryName = rs.getString("localized_country"),
                illustrationAssetKey = rs.getString("illustration_asset_key"),
                shortDescription = rs.getString("localized_description"),
                visited = rs.getBoolean("visited"),
                latitude = rs.getObject("latitude")?.let { (it as Number).toDouble() },
                longitude = rs.getObject("longitude")?.let { (it as Number).toDouble() },
                elevationMeters = elevation,
                rarityTier = rarity?.tier?.name,
                countryCount = rs.getInt("country_count"),
                componentCount = rs.getInt("component_count"),
                unescoKind = rs.getString("unesco_ref")?.let { unesco.kindsByRef[it]?.name },
                worldSetCodes = (rs.getArray("world_set_codes").array as Array<*>).map { it.toString() },
                unescoRef = rs.getString("unesco_ref")
            )
        },
        language.exactTag, language.baseTag, language.exactTag, language.baseTag,
        language.exactTag, language.baseTag, language.exactTag, language.baseTag,
        language.exactTag, language.baseTag, language.exactTag, language.baseTag,
        userId, userId, collectionCode
    )

    private val visited = """(
        EXISTS (
            SELECT 1
              FROM visit_episode visit
              LEFT JOIN activity a ON a.id = visit.activity_id AND a.user_id = visit.user_id
             WHERE visit.user_id = ? AND visit.geo_entity_id = entry.geo_entity_id
               AND (visit.activity_id IS NULL OR (a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'))
        ) OR EXISTS (
            SELECT 1 FROM attraction_achievement_confirmation confirmation
             WHERE confirmation.user_id = ? AND confirmation.parent_geo_entity_id = entry.geo_entity_id
               AND confirmation.revoked_at IS NULL
        )
    )""".trimIndent()

    override fun syncCatalog(catalog: CuratedSightCatalog) {
        val collectionId = catalog.collectionId
        val collectionCode = catalog.collectionCode
        val entries = catalog.entries
        jdbc.update(
            """INSERT INTO sight_collection(id, collection_code, name_key, description_key)
               VALUES (?, ?, ?, ?)
               ON CONFLICT (collection_code) DO UPDATE SET
                 name_key = EXCLUDED.name_key, description_key = EXCLUDED.description_key""".trimIndent(),
            collectionId, collectionCode, catalog.nameKey, catalog.descriptionKey
        )
        val storedSightCollectionId = jdbc.queryForObject(
            "SELECT id FROM sight_collection WHERE collection_code = ?",
            UUID::class.java,
            collectionCode
        )
        require(storedSightCollectionId == collectionId) {
            "World Set $collectionCode is already bound to unexpected sight_collection id $storedSightCollectionId"
        }

        val localizedTitle = catalog.localizedTitles["en"] ?: collectionCode
        jdbc.update(
            """INSERT INTO collection(id, owner_user_id, name, collection_kind, system_code, name_key, description_key)
               VALUES (?, NULL, ?, 'SYSTEM_SET', ?, ?, ?)
               ON CONFLICT (system_code) WHERE system_code IS NOT NULL DO UPDATE SET
                 name = EXCLUDED.name,
                 collection_kind = EXCLUDED.collection_kind,
                 name_key = EXCLUDED.name_key,
                 description_key = EXCLUDED.description_key""".trimIndent(),
            collectionId, localizedTitle, collectionCode, catalog.nameKey, catalog.descriptionKey
        )
        val storedCollectionId = jdbc.queryForObject(
            "SELECT id FROM collection WHERE system_code = ?",
            UUID::class.java,
            collectionCode
        )
        require(storedCollectionId == collectionId) {
            "World Set $collectionCode is already bound to unexpected collection id $storedCollectionId"
        }

        val activeEntityIds = entries.map { it.geoEntityId }
        // Counts real membership changes only; a set edition token moves once per sync that changes membership (TV-327).
        var membershipChanges = 0
        if (activeEntityIds.isEmpty()) {
            jdbc.update("DELETE FROM sight_catalog_entry WHERE collection_id = ?", collectionId)
            membershipChanges += jdbc.update(
                "UPDATE collection_member SET removed_at = now() WHERE collection_id = ? AND removed_at IS NULL",
                collectionId
            )
        } else {
            val placeholders = activeEntityIds.joinToString(",") { "?" }
            // Remove obsolete rows before upserting, freeing their unique slug/rank/entity keys.
            jdbc.update(
                "DELETE FROM sight_catalog_entry WHERE collection_id = ? AND geo_entity_id NOT IN ($placeholders)",
                collectionId, *activeEntityIds.toTypedArray()
            )
            membershipChanges += jdbc.update(
                "UPDATE collection_member SET removed_at = now() WHERE collection_id = ? AND removed_at IS NULL AND geo_entity_id NOT IN ($placeholders)",
                collectionId, *activeEntityIds.toTypedArray()
            )
            // Free the complete incoming rank range before any row is reordered/upserted.
            val highestIncomingRank = entries.maxOf { it.rank }
            jdbc.update(
                """UPDATE sight_catalog_entry
                      SET rank = rank + (
                          SELECT COALESCE(MAX(rank), 0) + ? + 1
                            FROM sight_catalog_entry
                           WHERE collection_id = ?
                      )
                    WHERE collection_id = ?""".trimIndent(),
                highestIncomingRank, collectionId, collectionId
            )
        }

        entries.forEach { entry ->
            val entityId = entry.geoEntityId
            val catalogEntryId = entry.catalogEntryId
            upsertPlace(entry)

            // RETURNING captures the ID retained by a natural-key conflict, including rows from older catalogue versions.
            val persistedCatalogEntryId = jdbc.queryForObject(
                """INSERT INTO sight_catalog_entry(
                       id, collection_id, geo_entity_id, slug, rank, category_code, illustration_asset_key, active
                   )
                   VALUES (?, ?, ?, ?, ?, ?, ?, TRUE)
                   ON CONFLICT (collection_id, geo_entity_id) DO UPDATE SET
                     slug = EXCLUDED.slug,
                     rank = EXCLUDED.rank,
                     category_code = EXCLUDED.category_code,
                     illustration_asset_key = EXCLUDED.illustration_asset_key,
                     active = TRUE
                   RETURNING id""".trimIndent(),
                UUID::class.java,
                catalogEntryId, collectionId, entityId, entry.slug, entry.rank, entry.categoryCode, entry.illustrationAssetKey
            ) ?: error("Missing sight_catalog_entry after upsert for $collectionCode/${entry.slug}")

            membershipChanges += jdbc.update(
                """INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)
                   ON CONFLICT (collection_id, geo_entity_id) DO UPDATE SET removed_at = NULL
                   WHERE collection_member.removed_at IS NOT NULL""".trimIndent(),
                CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SET_MEMBER:$collectionCode:${entry.slug}"), collectionId, entityId
            )

            // The catalogue owns the complete localized text set for each catalog entry.
            jdbc.update("DELETE FROM sight_catalog_entry_text WHERE catalog_entry_id = ?", persistedCatalogEntryId)
            entry.localizedDescriptions.forEach { (lang, description) ->
                val countryLabel = entry.localizedCountryLabels[lang] ?: entry.localizedCountryLabels["en"] ?: ""
                jdbc.update(
                    """INSERT INTO sight_catalog_entry_text(catalog_entry_id, language_tag, country_label, short_description)
                       VALUES (?, ?, ?, ?)
                       ON CONFLICT (catalog_entry_id, language_tag) DO UPDATE SET
                         country_label = EXCLUDED.country_label,
                         short_description = EXCLUDED.short_description""".trimIndent(),
                    persistedCatalogEntryId, lang, countryLabel, description
                )
            }
        }
        if (membershipChanges > 0) {
            jdbc.update("UPDATE collection SET row_version = row_version + 1 WHERE id = ?", collectionId)
        }

        // Country links are reconciled once for the complete multi-set catalogue by CuratedSightCatalogSyncService.
    }

    override fun syncStandaloneSights(entries: List<CuratedSightDefinition>) {
        val activeIds = entries.map { it.geoEntityId }.toTypedArray()
        jdbc.update(
            "UPDATE standalone_sight SET active = FALSE WHERE active AND NOT (geo_entity_id = ANY(?::uuid[]))",
            activeIds
        )
        // Withdrawal from this catalogue is not physical closure. Keep historical
        // places searchable and retain their last reviewed geography and copy.
        // Another active set or UNESCO identity still owns active publication.
        jdbc.update(
            """UPDATE geo_entity e SET lifecycle_status = 'HISTORICAL', updated_at = now()
                 WHERE e.lifecycle_status = 'ACTIVE'
                   AND EXISTS (SELECT 1 FROM standalone_sight s WHERE s.geo_entity_id = e.id AND NOT s.active)
                   AND NOT EXISTS (SELECT 1 FROM sight_catalog_entry c WHERE c.geo_entity_id = e.id AND c.active)
                   AND NOT EXISTS (SELECT 1 FROM place_detail p WHERE p.geo_entity_id = e.id AND p.unesco_ref IS NOT NULL)
                   AND NOT EXISTS (SELECT 1 FROM geo_entity_external_id x WHERE x.geo_entity_id = e.id AND x.source_code = 'UNESCO_WHC')""".trimIndent()
        )
        entries.forEach { entry ->
            // Reject a split external identity rather than transferring existing visit history.
            val holders = jdbc.query(
                "SELECT geo_entity_id FROM geo_entity_external_id WHERE source_code = 'TRIPVENTORY_CURATED_SIGHT' AND external_id = ?",
                { rs, _ -> rs.getObject(1, UUID::class.java) }, entry.slug
            )
            require(holders.all { it == entry.geoEntityId }) { "Unexpected canonical owner for ${entry.slug}" }
            upsertPlace(entry)
            jdbc.update(
                """INSERT INTO standalone_sight(geo_entity_id, active) VALUES (?, TRUE)
                   ON CONFLICT (geo_entity_id) DO UPDATE SET active = TRUE""".trimIndent(),
                entry.geoEntityId
            )
            entry.localizedDescriptions.forEach { (lang, description) ->
                jdbc.update(
                    """INSERT INTO standalone_sight_text(geo_entity_id, language_tag, short_description)
                       VALUES (?, ?, ?)
                       ON CONFLICT (geo_entity_id, language_tag) DO UPDATE SET short_description = EXCLUDED.short_description""".trimIndent(),
                    entry.geoEntityId, lang, description
                )
            }
        }
    }

    private fun upsertPlace(entry: CuratedSightDefinition) {
        val entityId = entry.geoEntityId
        val canonicalName = entry.localizedNames["en"] ?: entry.slug

        jdbc.update(
            """INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status)
               VALUES (?, 'ATTRACTION', ?, 'ACTIVE')
               ON CONFLICT (id) DO UPDATE SET
                 canonical_name = EXCLUDED.canonical_name,
                 lifecycle_status = 'ACTIVE',
                 updated_at = now()""".trimIndent(),
            entityId, canonicalName
        )

        // Shared-place facts are validated for cross-set consistency by CuratedSightCatalogLoader; unknown elevation stays NULL.
        jdbc.update(
            """INSERT INTO place_detail(geo_entity_id, entity_type, category_code, elevation_meters)
               VALUES (?, 'ATTRACTION', ?, ?)
               ON CONFLICT (geo_entity_id) DO UPDATE SET
                 entity_type = EXCLUDED.entity_type,
                 category_code = EXCLUDED.category_code,
                 elevation_meters = EXCLUDED.elevation_meters,
                 updated_at = now()""".trimIndent(),
            entityId, entry.categoryCode, entry.elevationMeters
        )

        jdbc.update(
            """INSERT INTO geo_entity_external_id(id, geo_entity_id, source_code, external_id)
               VALUES (?, ?, 'TRIPVENTORY_CURATED_SIGHT', ?)
               ON CONFLICT (source_code, external_id) DO UPDATE SET
                 geo_entity_id = EXCLUDED.geo_entity_id,
                 last_imported_at = now()""".trimIndent(),
            CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:${entry.slug}:EXTERNAL"),
            entityId,
            entry.slug
        )

        jdbc.update(
            """INSERT INTO geo_entity_geometry(id, geo_entity_id, geometry_role, geom, source_code)
               VALUES (?, ?, 'PRIMARY', ST_SetSRID(ST_Point(?, ?), 4326), 'TRIPVENTORY_CURATED_SIGHT')
               ON CONFLICT (id) DO UPDATE SET
                 geo_entity_id = EXCLUDED.geo_entity_id,
                 geometry_role = EXCLUDED.geometry_role,
                 geom = EXCLUDED.geom,
                 source_code = EXCLUDED.source_code""".trimIndent(),
            CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT_GEOMETRY:${entry.slug}"),
            entityId,
            entry.longitude,
            entry.latitude
        )

        // Remove stale locale aliases owned by this catalogue, without touching GeoNames or user aliases.
        val localizedLanguages = entry.localizedNames.keys.toList()
        if (localizedLanguages.isEmpty()) {
            jdbc.update(
                "DELETE FROM geo_entity_name WHERE geo_entity_id = ? AND source_code = 'TRIPVENTORY_CURATED_SIGHT'",
                entityId
            )
        } else {
            val languagePlaceholders = localizedLanguages.joinToString(",") { "?" }
            jdbc.update(
                "DELETE FROM geo_entity_name WHERE geo_entity_id = ? AND source_code = 'TRIPVENTORY_CURATED_SIGHT' " +
                    "AND language_tag NOT IN ($languagePlaceholders)",
                entityId, *localizedLanguages.toTypedArray()
            )
        }

        entry.localizedNames.forEach { (lang, localizedName) ->
            jdbc.update(
                """INSERT INTO geo_entity_name(
                       id, geo_entity_id, name, language_tag, name_type, source_code, source_external_id, is_preferred_name
                   )
                   VALUES (?, ?, ?, ?, 'LOCAL', 'TRIPVENTORY_CURATED_SIGHT', ?, TRUE)
                   ON CONFLICT (id) DO UPDATE SET
                     geo_entity_id = EXCLUDED.geo_entity_id,
                     name = EXCLUDED.name,
                     language_tag = EXCLUDED.language_tag,
                     name_type = EXCLUDED.name_type,
                     source_code = EXCLUDED.source_code,
                     source_external_id = EXCLUDED.source_external_id,
                     is_preferred_name = EXCLUDED.is_preferred_name""".trimIndent(),
                CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT_NAME:${entry.slug}:$lang"),
                entityId,
                localizedName,
                lang,
                "${entry.slug}:$lang"
            )
        }
    }

    override fun reconcileCountryRelationships(entries: List<CuratedSightDefinition>) {
        // Rebuild current catalogue links, but keep the last reviewed geography of
        // withdrawn standalone attractions. A promotion into a set reconciles normally.
        jdbc.update(
            """DELETE FROM geo_entity_relationship r
                 WHERE r.source_code = 'TRIPVENTORY_CURATED_SIGHT'
                   AND NOT EXISTS (
                       SELECT 1 FROM standalone_sight s
                        WHERE s.geo_entity_id = r.child_geo_entity_id AND NOT s.active
                          AND NOT (s.geo_entity_id = ANY(?::uuid[]))
                   )""".trimIndent(),
            entries.map { it.geoEntityId }.distinct().toTypedArray()
        )
        entries.distinctBy { it.slug }.forEach { entry ->
            entry.countryCodes.distinct().forEach { iso3 ->
                jdbc.update(
                    """INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code)
                       SELECT ?, country.geo_entity_id, ?, 'LOCATED_IN', 'TRIPVENTORY_CURATED_SIGHT'
                         FROM territorial_unit_detail country
                        WHERE country.iso_3166_1_alpha3 = ?
                       ON CONFLICT (parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) DO NOTHING""".trimIndent(),
                    CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT_COUNTRY:${entry.slug}:$iso3"),
                    entry.geoEntityId,
                    iso3
                )
            }
        }
    }

    private companion object {
        const val NO_DATA_BECAUSE = "no visitor figure or accessibility data"
    }
}
