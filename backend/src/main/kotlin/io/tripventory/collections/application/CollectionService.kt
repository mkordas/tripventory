package io.tripventory.collections.application

import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.footprint.application.CollectionVisitedProjection
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.domain.UnescoPinCategory
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.geography.infrastructure.jdbc.placeArtKeySql
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.sets.application.CountrySealWorldSetSync
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

data class CollectionSummary(
    val id: UUID,
    val name: String,
    val description: String?,
    val memberCount: Int,
    val visitedCount: Int,
    val createdAt: String,
    /** `USER_COLLECTION` (personal list) or `SYSTEM_SET` (curated, read-only for users). */
    val kind: String = "USER_COLLECTION",
    val systemCode: String? = null,
    /** i18n keys of a `SYSTEM_SET`; clients localize with these and fall back to [name]. */
    val nameKey: String? = null,
    val descriptionKey: String? = null
)

data class CollectionMemberSummary(
    val geoEntityId: UUID,
    val entityType: String,
    val name: String,
    val visited: Boolean,
    val addedAt: String,
    val categoryCode: String? = null,
    val artKey: String? = null,
    val unescoKind: String? = null,
    val countryName: String? = null,
    val thumbnailCategoryCode: String? = null,
    val relatedUnescoRefs: List<String> = emptyList(),
    val relatedUnescoKind: String? = null,
    val relatedUnescoLabels: Map<String, String> = emptyMap()
)

@Service
class CollectionService(
    private val jdbc: JdbcTemplate,
    private val footprint: UserFootprintService,
    private val progressReader: CollectionProgressReader,
    private val almostComplete: AlmostCompleteReader,
    private val unesco: UnescoCatalogLoader,
    private val countries: CountryCatalogService,
) {
    private val overseasEdges: Set<Pair<String, String>> by lazy {
        jdbc.query(
            """SELECT child_geo_entity_id::text, parent_geo_entity_id::text
                 FROM geo_entity_relationship
                WHERE source_code = 'TRIPVENTORY_INTEGRAL_OVERSEAS'""".trimIndent(),
            { rs, _ -> rs.getString(1) to rs.getString(2) }
        ).toSet()
    }

    private val westernSaharaIds: Set<String> by lazy {
        jdbc.query(
            "SELECT geo_entity_id::text FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'EH'",
            { rs, _ -> rs.getString(1) }
        ).toSet()
    }

    @Transactional
    fun create(userId: UUID, name: String, description: String?): CollectionSummary {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 160) { "Collection name must contain 1 to 160 characters" }
        require(description == null || description.length <= 2000) { "Collection description is too long" }
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO collection(id, owner_user_id, name, description) VALUES (?, ?, ?, ?)", id, userId, cleanName, description)
        return getOne(userId, id, emptySet(), emptySet()) // a new list has no members, so nothing to evaluate
    }

    @Transactional(readOnly = true)
    fun list(userId: UUID): List<CollectionSummary> {
        val projection = footprint.collectionVisitedProjection(userId)
        val sealVisited = canonicalSealCountryIds(userId, projection)
        return jdbc.query(
            COLLECTION_QUERY + " WHERE c.owner_user_id = ? OR c.collection_kind = 'SYSTEM_SET' GROUP BY c.id ORDER BY CASE c.collection_kind WHEN 'USER_COLLECTION' THEN 0 ELSE 1 END, c.created_at DESC",
            { rs, _ -> map(rs) }, sealVisited.toTypedArray(), projection.visited.toTypedArray(), userId
        )
    }

    @Transactional
    fun addMember(userId: UUID, collectionId: UUID, geoEntityId: UUID) {
        val outcome = jdbc.queryForObject(
            """
            WITH owned AS (
                SELECT id FROM collection WHERE id = ? AND owner_user_id = ?
            ), place AS (
                SELECT id FROM geo_entity WHERE id = ?
            ), changed AS (
                INSERT INTO collection_member(id, collection_id, geo_entity_id)
                SELECT ?, owned.id, place.id FROM owned CROSS JOIN place WHERE TRUE
                ON CONFLICT (collection_id, geo_entity_id) DO UPDATE SET removed_at = NULL
                WHERE collection_member.removed_at IS NOT NULL
                RETURNING collection_id
            ), bumped AS (
                UPDATE collection c SET row_version = c.row_version + 1
                FROM changed WHERE c.id = changed.collection_id
                RETURNING c.id
            )
            SELECT CASE
                WHEN NOT EXISTS (SELECT 1 FROM owned) THEN 'NO_COLLECTION'
                WHEN NOT EXISTS (SELECT 1 FROM place) THEN 'NO_PLACE'
                WHEN EXISTS (SELECT 1 FROM bumped) THEN 'CHANGED'
                ELSE 'UNCHANGED'
            END
            """.trimIndent(),
            String::class.java, collectionId, userId, geoEntityId, UUID.randomUUID()
        )
        when (outcome) {
            "NO_COLLECTION" -> throw NotFoundException("Collection was not found")
            "NO_PLACE" -> throw NotFoundException("Place was not found")
            "CHANGED", "UNCHANGED" -> Unit
            else -> error("Unexpected collection membership outcome")
        }
    }

    @Transactional
    fun removeMember(userId: UUID, collectionId: UUID, geoEntityId: UUID) {
        val updated = jdbc.update(
            """UPDATE collection_member cm SET removed_at = now()
                 FROM collection c WHERE cm.collection_id = c.id AND c.id = ? AND c.owner_user_id = ?
                   AND cm.geo_entity_id = ? AND cm.removed_at IS NULL""".trimIndent(),
            collectionId, userId, geoEntityId
        )
        if (updated == 0) throw NotFoundException("Active collection member was not found")
        jdbc.update("UPDATE collection SET row_version = row_version + 1 WHERE id = ?", collectionId)
    }

    @Transactional(readOnly = true)
    fun getOne(userId: UUID, collectionId: UUID): CollectionSummary {
        val projection = footprint.collectionVisitedProjection(userId)
        val sealVisited = canonicalSealCountryIds(userId, projection)
        return getOne(userId, collectionId, projection.visited, sealVisited)
    }

    private fun getOne(userId: UUID, collectionId: UUID, visited: Set<UUID>, sealVisited: Set<UUID>): CollectionSummary {
        return jdbc.query(
            COLLECTION_QUERY + " WHERE (c.owner_user_id = ? OR c.collection_kind = 'SYSTEM_SET') AND c.id = ? GROUP BY c.id",
            { rs, _ -> map(rs) }, sealVisited.toTypedArray(), visited.toTypedArray(), userId, collectionId
        ).firstOrNull() ?: throw NotFoundException("Collection was not found")
    }

    private fun canonicalSealCountryIds(userId: UUID, projection: CollectionVisitedProjection): Set<UUID> {
        val units = projection.result.territorialUnits
        if (units.isEmpty()) return emptySet()
        val allowManual = jdbc.query(
            "SELECT allow_manual_country_marking FROM user_country_counting_options WHERE user_id = ?",
            { rs, _ -> rs.getBoolean(1) }, userId
        ).firstOrNull() ?: false
        val manualOnlyVisits = if (allowManual) emptySet() else {
            projection.facts.visits
                .groupBy { it.entityId }
                .filterValues { list -> list.all { it.visitSource in MANUAL_VISIT_SOURCES } }
                .keys
        }
        val overseas = overseasEdges
        val wsIds = westernSaharaIds
        return buildSet {
            units.forEach { (unitId, reasons) ->
                val qualifies = reasons.any { because ->
                    val origin = because.path.firstOrNull() ?: return@any false
                    if (unitId in wsIds && origin in projection.result.cities) return@any false
                    val crossedOverseas = (0 until because.path.lastIndex).any { idx ->
                        (because.path[idx] to because.path[idx + 1]) in overseas
                    }
                    if (crossedOverseas) return@any false
                    if (!allowManual && because.sourceKind == EvidenceSourceKind.DIRECT_VISIT && origin in units && origin in manualOnlyVisits) {
                        return@any false
                    }
                    true
                }
                if (qualifies) add(UUID.fromString(unitId))
            }
        }
    }

    @Transactional(readOnly = true)
    fun members(userId: UUID, collectionId: UUID, languageTag: String = "en"): List<CollectionMemberSummary> {
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val systemCode = jdbc.query(
            "SELECT system_code FROM collection WHERE id = ? AND (owner_user_id = ? OR collection_kind = 'SYSTEM_SET')",
            { rs, _ -> rs.getString(1) ?: "" }, collectionId, userId
        ).firstOrNull() ?: throw NotFoundException("Collection was not found")
        val visited = if (systemCode.startsWith(CountrySealWorldSetSync.SYSTEM_CODE_PREFIX)) {
            countries.canonicalVisitedCountryIds(userId)
        } else {
            footprint.visitedEntityIds(userId)
        }
        return jdbc.query(
            MEMBER_SELECT + " WHERE cm.collection_id = ? AND cm.removed_at IS NULL ORDER BY e.canonical_name, e.id",
            { rs, _ -> mapMember(rs, visited, language) }, *(memberLanguageParams(language) + collectionId).toTypedArray()
        )
    }

    /** Progress for the requested system sets (`null` = every set the user touches). Requested IDs that are not readable system sets are UNAVAILABLE. */
    @Transactional(readOnly = true)
    fun progress(userId: UUID, collectionIds: List<UUID>?): List<SetProgress> {
        require(collectionIds == null || collectionIds.size <= MAX_PROGRESS_SETS) { "At most $MAX_PROGRESS_SETS collections can be requested" }
        val projection = footprint.collectionVisitedProjection(userId)
        val collected = projection.visited
        val sealCollected = canonicalSealCountryIds(userId, projection)
        if (collectionIds == null) {
            val regular = progressReader.progress(collected, null)
                .filterNot { it.systemCode?.startsWith(CountrySealWorldSetSync.SYSTEM_CODE_PREFIX) == true }
            val seals = progressReader.progress(sealCollected, null)
                .filter { it.systemCode?.startsWith(CountrySealWorldSetSync.SYSTEM_CODE_PREFIX) == true }
            return regular + seals
        }
        val requested = collectionIds.distinct()
        val regularById = progressReader.progress(collected, requested).associateBy { it.collectionId }
        val sealIds = regularById.values
            .filter { it.systemCode?.startsWith(CountrySealWorldSetSync.SYSTEM_CODE_PREFIX) == true }
            .map { it.collectionId }
        val sealsById = if (sealIds.isEmpty()) emptyMap() else {
            progressReader.progress(sealCollected, sealIds).associateBy { it.collectionId }
        }
        return requested.map { id ->
            sealsById[id] ?: regularById[id] ?: SetProgress(id, null, null, null, null, SetState.UNAVAILABLE)
        }
    }

    /** The last missing member shared by started, almost-complete system sets (TV-335); at most [MAX_LAST_MEMBERS] rows. */
    @Transactional(readOnly = true)
    fun lastMembers(userId: UUID, languageTag: String = "en"): List<LastMemberRow> {
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        return almostComplete.lastMembers(footprint.visitedEntityIds(userId), language.exactTag, language.baseTag, MAX_LAST_MEMBERS, userId)
    }

    /**
     * Keyset-paged members of a collection, used only when `filter` is supplied (TV-327). Order is
     * (canonical name, geo_entity_id). The cursor is bound to the filter and the set's edition token.
     * REPEATABLE READ keeps the edition token and the member rows in one snapshot.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun pagedMembers(userId: UUID, collectionId: UUID, filter: String?, cursor: String?, limit: Int?, languageTag: String = "en", query: String? = null): CollectionMemberPage {
        val memberFilter = MemberFilter.parse(filter)
        val pageSize = limit ?: DEFAULT_PAGE_SIZE
        require(pageSize in 1..MAX_PAGE_SIZE) { "limit must be between 1 and $MAX_PAGE_SIZE" }
        val (edition, systemCode) = jdbc.query(
            "SELECT row_version, system_code FROM collection WHERE id = ? AND (owner_user_id = ? OR collection_kind = 'SYSTEM_SET')",
            { rs, _ -> rs.getLong(1) to rs.getString(2).orEmpty() }, collectionId, userId
        ).firstOrNull() ?: throw NotFoundException("Collection was not found")
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val search = query.orEmpty().trim()
        require(search.length <= 160) { "query must contain at most 160 characters" }
        val searchScope = if (search.isEmpty()) "" else "${language.exactTag}\n$search"
        val after = cursor?.let { PageCursor.decode(it, memberFilter, edition, searchScope) }
        val collected = if (systemCode.startsWith(CountrySealWorldSetSync.SYSTEM_CODE_PREFIX)) {
            countries.canonicalVisitedCountryIds(userId)
        } else {
            footprint.visitedEntityIds(userId)
        }
        val collectedArray = collected.toTypedArray()

        val predicates = mutableListOf("cm.collection_id = ?", "cm.removed_at IS NULL")
        val args = mutableListOf<Any?>(collectionId)
        if (memberFilter == MemberFilter.COLLECTED) {
            predicates.add("e.id = ANY (?::uuid[])")
            args.add(collectedArray)
        } else if (memberFilter == MemberFilter.MISSING) {
            predicates.add("NOT (e.id = ANY (?::uuid[]))")
            args.add(collectedArray)
        }
        if (search.isNotEmpty()) {
            predicates.add("(strpos(lower(COALESCE(local_name.name, e.canonical_name)), lower(?)) > 0 OR strpos(lower(e.canonical_name), lower(?)) > 0)")
            args.add(search)
            args.add(search)
        }
        if (after != null) {
            predicates.add("(e.canonical_name, e.id) > (?, ?)")
            args.add(after.canonicalName)
            args.add(after.geoEntityId)
        }
        val sql = MEMBER_SELECT + " WHERE ${predicates.joinToString(" AND ")} ORDER BY e.canonical_name, e.id LIMIT ?"
        val params = memberLanguageParams(language) + args + (pageSize + 1)
        val rows = jdbc.query(sql, { rs, _ ->
            PageRow(rs.getString("canonical_name"), mapMember(rs, collected, language))
        }, *params.toTypedArray())
        val page = rows.take(pageSize)
        val nextCursor = if (rows.size > pageSize) {
            val last = page.last()
            PageCursor.encode(memberFilter, edition, last.canonicalName, last.member.geoEntityId, searchScope)
        } else null
        return CollectionMemberPage(page.map { it.member }, nextCursor, edition)
    }

    private fun mapMember(rs: java.sql.ResultSet, collected: Set<UUID>, language: LanguagePreferences): CollectionMemberSummary {
        val id = rs.getObject("id", UUID::class.java)
        return CollectionMemberSummary(
            id, rs.getString("entity_type"), rs.getString("display_name"),
            id in collected, rs.getTimestamp("added_at").toInstant().toString(),
            rs.getString("category_code"), rs.getString("art_key"),
            rs.getString("unesco_ref")?.let { unesco.kindsByRef[it]?.name }, rs.getString("country_name"),
            if (rs.getString("entity_type") == "ATTRACTION")
                UnescoPinCategory.collectionHint(rs.getString("category_code"), rs.getString("canonical_name"))
            else null,
            unesco.relatedRefs(rs.getString("curated_slug")),
            unesco.relatedKind(rs.getString("curated_slug"))?.name,
            unesco.relatedLabels(rs.getString("curated_slug"), language.baseTag)
        )
    }

    private fun map(rs: java.sql.ResultSet): CollectionSummary {
        return CollectionSummary(
            rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getString("description"),
            rs.getInt("member_count"), rs.getInt("visited_count"), rs.getTimestamp("created_at").toInstant().toString(),
            rs.getString("collection_kind"), rs.getString("system_code"), rs.getString("name_key"), rs.getString("description_key")
        )
    }
}

/** Shared member projection. Country labels come from the localized catalogue, not inferred names. */
private val MEMBER_SELECT = """
    SELECT e.id, e.entity_type, e.canonical_name,
           COALESCE(local_name.name, e.canonical_name) AS display_name,
           cm.added_at, pd.category_code, pd.unesco_ref,
           (SELECT ext.external_id FROM geo_entity_external_id ext
             WHERE ext.geo_entity_id = e.id AND ext.source_code = 'TRIPVENTORY_CURATED_SIGHT'
             ORDER BY ext.external_id LIMIT 1) AS curated_slug,
           ${placeArtKeySql("e.id", "pd.unesco_ref")} AS art_key,
           (SELECT NULLIF(txt.country_label, '') FROM sight_catalog_entry entry
                       JOIN sight_collection sc ON sc.id = entry.collection_id
                       JOIN sight_catalog_entry_text txt ON txt.catalog_entry_id = entry.id
                      WHERE entry.geo_entity_id = e.id AND entry.active
                        AND NULLIF(txt.country_label, '') IS NOT NULL AND lower(txt.language_tag) IN (?, ?, 'en')
                      ORDER BY CASE lower(txt.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                               CASE sc.collection_code WHEN 'WORLD_UNESCO' THEN 0 ELSE 1 END, sc.collection_code, entry.id
                      LIMIT 1) AS country_name
      FROM collection_member cm
      JOIN geo_entity e ON e.id = cm.geo_entity_id
      LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
      LEFT JOIN LATERAL (
          SELECT n.name FROM geo_entity_name n
           WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
           ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                    n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
      ) local_name ON TRUE
""".trimIndent()

private fun memberLanguageParams(language: LanguagePreferences): List<Any?> =
    List(2) { listOf(language.exactTag, language.baseTag, language.exactTag, language.baseTag) }.flatten()

private const val MAX_PROGRESS_SETS = 100
private const val MAX_LAST_MEMBERS = 20
private const val DEFAULT_PAGE_SIZE = 50
private const val MAX_PAGE_SIZE = 200

private val MANUAL_VISIT_SOURCES = setOf(null, "MANUAL_USER", "TRAVEL_STORY")

private const val COLLECTION_QUERY = """
    SELECT c.id, c.name, c.description, c.created_at, c.collection_kind, c.system_code, c.name_key, c.description_key,
           COUNT(cm.geo_entity_id) AS member_count,
           COUNT(cm.geo_entity_id) FILTER (
               WHERE CASE
                   WHEN c.collection_kind = 'SYSTEM_SET' AND c.system_code LIKE 'COUNTRY_SEAL_%' THEN cm.geo_entity_id = ANY (?::uuid[])
                   ELSE cm.geo_entity_id = ANY (?::uuid[])
               END
           ) AS visited_count
      FROM collection c
      LEFT JOIN collection_member cm ON cm.collection_id = c.id AND cm.removed_at IS NULL
"""
