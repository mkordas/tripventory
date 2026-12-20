package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.LastMemberSetDto
import io.tripventory.shared.domain.PlaceRarity
import io.tripventory.shared.domain.PlaceRarityBasis
import io.tripventory.shared.domain.PlaceRarityInputs
import io.tripventory.shared.api.MemoryHuntItemDto
import io.tripventory.shared.api.MemoryHuntPageDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * Memory Hunt (TV-353): the uncollected attractions of one confirmed destination, read-only. Walks down only the edges a visit
 * propagates over (territorial units, `WITHIN_CITY_BOUNDARY`), `O(U)`-style: bounded depth, indexed relationship lookups, never
 * the whole `geo_entity` graph. Nothing is staged, ranked by likelihood or written; a place becomes a visit only when the user
 * confirms it through the normal check-in.
 */
@Repository
class JdbcMemoryHuntRepository(private val jdbc: JdbcTemplate, private val extras: JdbcEntityCardExtras, private val footprint: UserFootprintService) {
    /** Whether [id] may host a hunt: a country or an OD-11 city. [ancestorCountries] are its territorial parents. */
    fun offered(id: UUID, type: String, canonicalName: String, ancestorCountries: List<UUID>): Boolean = when (type) {
        "TERRITORIAL_UNIT" -> jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM territorial_unit_detail WHERE geo_entity_id = ? AND unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY'))",
            Boolean::class.java, id
        ) == true
        "CITY" -> extras.isCuratedCity(id, canonicalName, ancestorCountries)
        else -> false
    }

    /** Same authoritative presence as system-set progress, including qualifying flights and country scopes. */
    fun collectedIds(userId: UUID): Set<UUID> = footprint.visitedEntityIds(userId)

    /** Entity type and canonical name plus territorial parents, or null when the place does not exist. */
    fun describe(id: UUID): Triple<String, String, List<UUID>>? {
        val row = jdbc.query(
            "SELECT entity_type, canonical_name FROM geo_entity WHERE id = ? AND lifecycle_status = 'ACTIVE'",
            { rs, _ -> rs.getString(1) to rs.getString(2) }, id
        ).firstOrNull() ?: return null
        val parents = jdbc.query(
            """WITH RECURSIVE up(id, depth) AS (
                   SELECT ?::uuid, 0
                   UNION
                   SELECT r.parent_geo_entity_id, up.depth + 1 FROM up
                     JOIN geo_entity_relationship r ON r.child_geo_entity_id = up.id
                     JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                    WHERE up.depth < 3 AND (p.entity_type = 'TERRITORIAL_UNIT' OR r.relationship_type = 'WITHIN_CITY_BOUNDARY')
               )
               SELECT DISTINCT u.id FROM up u JOIN geo_entity e ON e.id = u.id WHERE e.entity_type = 'TERRITORIAL_UNIT'""".trimIndent(),
            { rs, _ -> UUID.fromString(rs.getString(1)) }, id
        )
        return Triple(row.first, row.second, parents)
    }

    /**
     * Best set rank first, then id; [cursor] is `<rank>:<id>`. Candidates are read in keyset chunks and each chunk is checked
     * with [UserFootprintService.presentAmong], so the user's wider footprint is never materialized for a page.
     */
    fun page(userId: UUID, rootId: UUID, cursor: String?, limit: Int, language: LanguagePreferences): MemoryHuntPageDto {
        var (rank, id) = parseCursor(cursor)
        val chunk = maxOf(limit + 1, MIN_CHUNK)
        val kept = ArrayList<Pair<MemoryHuntItemDto, Int>>(limit + 1)
        while (kept.size <= limit) {
            val rows = candidates(rootId, rank, id, chunk, language)
            if (rows.isEmpty()) break
            val seen = footprint.presentAmong(userId, rows.map { UUID.fromString(it.first.geoEntityId) })
            rows.filter { UUID.fromString(it.first.geoEntityId) !in seen }.forEach { if (kept.size <= limit) kept += it }
            if (rows.size < chunk) break
            rank = rows.last().second; id = UUID.fromString(rows.last().first.geoEntityId)
        }
        val pageRows = kept.take(limit)
        val next = if (kept.size > limit) pageRows.last().let { "${it.second}:${it.first.geoEntityId}" } else null
        return MemoryHuntPageDto(pageRows.map { it.first }, next)
    }

    private fun candidates(rootId: UUID, cursorRank: Int?, cursorId: UUID?, limit: Int, language: LanguagePreferences): List<Pair<MemoryHuntItemDto, Int>> {
        return jdbc.query(
            """WITH RECURSIVE down(id, depth) AS (
                   SELECT ?::uuid, 0
                   UNION
                   SELECT r.child_geo_entity_id, d.depth + 1
                     FROM down d JOIN geo_entity p ON p.id = d.id
                     JOIN geo_entity_relationship r ON r.parent_geo_entity_id = d.id
                    WHERE d.depth < $MAX_DEPTH AND p.entity_type <> 'ATTRACTION'
                      AND (p.entity_type = 'TERRITORIAL_UNIT' OR r.relationship_type = 'WITHIN_CITY_BOUNDARY')
               ), cand AS (
                   SELECT a.id, ${JdbcEntityDetailRepository.nameSql("a")} AS display_name, pd.category_code,
                          pd.annual_visitors,
                       ${attractionCountryRaritySql("a.id")} AS country_rarity_keys, pd.visitors_source, pd.nearest_hub_km, pd.elevation_meters, pd.is_roadless_island,
                          COALESCE((SELECT MIN(s.rank) FROM sight_catalog_entry s WHERE s.geo_entity_id = a.id AND s.active), 2147483647) AS best_rank,
                          COALESCE((SELECT NULLIF(s.illustration_asset_key, '') FROM sight_catalog_entry s
                                     WHERE s.geo_entity_id = a.id AND s.active AND NULLIF(s.illustration_asset_key, '') IS NOT NULL
                                     ORDER BY s.rank, s.id LIMIT 1),
                                   CASE WHEN pd.unesco_ref IS NOT NULL THEN 'unesco-' || pd.unesco_ref END) AS art_key
                     FROM (SELECT DISTINCT id FROM down) d JOIN geo_entity a ON a.id = d.id
                     LEFT JOIN place_detail pd ON pd.geo_entity_id = a.id
                    WHERE a.entity_type = 'ATTRACTION' AND a.lifecycle_status = 'ACTIVE'
                      AND EXISTS (SELECT 1 FROM collection_member cm JOIN collection c ON c.id = cm.collection_id
                                   WHERE cm.geo_entity_id = a.id AND cm.removed_at IS NULL AND c.collection_kind = 'SYSTEM_SET')
               )
               SELECT cand.*,
                      ARRAY(SELECT DISTINCT s.category_code FROM sight_catalog_entry s
                             WHERE s.geo_entity_id = cand.id AND s.active AND s.category_code IS NOT NULL ORDER BY s.category_code) AS categories,
                      ARRAY(SELECT c.id::text FROM collection_member cm JOIN collection c ON c.id = cm.collection_id
                             WHERE cm.geo_entity_id = cand.id AND cm.removed_at IS NULL AND c.collection_kind = 'SYSTEM_SET' ORDER BY c.system_code, c.id) AS set_ids,
                      ARRAY(SELECT c.name FROM collection_member cm JOIN collection c ON c.id = cm.collection_id
                             WHERE cm.geo_entity_id = cand.id AND cm.removed_at IS NULL AND c.collection_kind = 'SYSTEM_SET' ORDER BY c.system_code, c.id) AS set_names,
                      ARRAY(SELECT c.name_key FROM collection_member cm JOIN collection c ON c.id = cm.collection_id
                             WHERE cm.geo_entity_id = cand.id AND cm.removed_at IS NULL AND c.collection_kind = 'SYSTEM_SET' ORDER BY c.system_code, c.id) AS set_keys
                 FROM cand
                WHERE (?::int IS NULL OR (best_rank, id) > (?::int, ?::uuid))
                ORDER BY best_rank, id LIMIT ?""".trimIndent(),
            { rs, _ ->
                val ids = rs.getArray("set_ids").array as Array<*>
                val names = rs.getArray("set_names").array as Array<*>
                val keys = rs.getArray("set_keys").array as Array<*>
                val category = rs.getString("category_code")
                val categories = (listOfNotNull(category) + (rs.getArray("categories").array as Array<*>).map { it.toString() }).distinct()
                val rarity = PlaceRarity.of(PlaceRarityInputs(
                    (rs.getObject("annual_visitors") as? Number)?.toLong(), rs.getString("visitors_source"), rs.attractionCountryRarity(),
                    (rs.getObject("nearest_hub_km") as? Number)?.toDouble(), (rs.getObject("elevation_meters") as? Number)?.toInt(),
                    rs.getBoolean("is_roadless_island")
                )).takeIf { it.basis == PlaceRarityBasis.CITED_VISITORS || it.because != JdbcEntityDetailRepository.NO_DATA_BECAUSE }
                MemoryHuntItemDto(
                    rs.getString("id"), rs.getString("display_name"), category, categories,
                    ids.indices.map { LastMemberSetDto(ids[it].toString(), names[it].toString(), keys[it] as String?) },
                    rs.getString("art_key"), rarity?.tier?.name, rarity?.tier?.entityTp
                ) to rs.getInt("best_rank")
            },
            rootId, language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            cursorRank, cursorRank, cursorId, limit
        )
    }

    private fun parseCursor(cursor: String?): Pair<Int?, UUID?> {
        if (cursor.isNullOrBlank()) return null to null
        val parts = cursor.split(':')
        require(parts.size == 2) { "Invalid cursor" }
        return (parts[0].toIntOrNull() ?: throw IllegalArgumentException("Invalid cursor")) to
            (runCatching { UUID.fromString(parts[1]) }.getOrNull() ?: throw IllegalArgumentException("Invalid cursor"))
    }

    private companion object {
        const val MAX_DEPTH = 5
        const val MIN_CHUNK = 60
    }
}
