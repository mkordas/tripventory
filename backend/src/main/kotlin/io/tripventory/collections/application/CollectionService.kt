package io.tripventory.collections.application

import io.tripventory.common.NotFoundException
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.api.LanguagePreferences
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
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
    val addedAt: String
)

@Service
class CollectionService(private val jdbc: JdbcTemplate, private val footprint: UserFootprintService) {
    /** Entities visited per the read-time footprint (`RV-01`): flights, trip stops and visits, never synthetic rows. */
    private fun visitedIds(userId: UUID): Set<String> = footprint.footprint(userId).let { f ->
        f.cities.keys + f.territorialUnits.keys + f.places.keys + f.airports.filterValues { it.states.isNotEmpty() }.keys
    }

    @Transactional
    fun create(userId: UUID, name: String, description: String?): CollectionSummary {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 160) { "Collection name must contain 1 to 160 characters" }
        require(description == null || description.length <= 2000) { "Collection description is too long" }
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO collection(id, owner_user_id, name, description) VALUES (?, ?, ?, ?)", id, userId, cleanName, description)
        return getOne(userId, id, emptySet()) // a new list has no members, so nothing to evaluate
    }

    @Transactional(readOnly = true)
    fun list(userId: UUID): List<CollectionSummary> {
        val visited = visitedIds(userId)
        return jdbc.query(
            collectionQuery() + " WHERE c.owner_user_id = ? OR c.collection_kind = 'SYSTEM_SET' GROUP BY c.id ORDER BY CASE c.collection_kind WHEN 'USER_COLLECTION' THEN 0 ELSE 1 END, c.created_at DESC",
            { rs, _ -> map(rs, visited) }, userId
        )
    }

    @Transactional
    fun addMember(userId: UUID, collectionId: UUID, geoEntityId: UUID) {
        val owns = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM collection WHERE id = ? AND owner_user_id = ?)", Boolean::class.java, collectionId, userId) ?: false
        if (!owns) throw NotFoundException("Collection was not found")
        val exists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM geo_entity WHERE id = ?)", Boolean::class.java, geoEntityId) ?: false
        if (!exists) throw NotFoundException("Place was not found")
        jdbc.update(
            """INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)
               ON CONFLICT (collection_id, geo_entity_id) DO UPDATE SET removed_at = NULL""".trimIndent(),
            UUID.randomUUID(), collectionId, geoEntityId
        )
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
    }

    @Transactional(readOnly = true)
    fun getOne(userId: UUID, collectionId: UUID): CollectionSummary = getOne(userId, collectionId, visitedIds(userId))

    private fun getOne(userId: UUID, collectionId: UUID, visited: Set<String>): CollectionSummary {
        return jdbc.query(
            collectionQuery() + " WHERE (c.owner_user_id = ? OR c.collection_kind = 'SYSTEM_SET') AND c.id = ? GROUP BY c.id",
            { rs, _ -> map(rs, visited) }, userId, collectionId
        ).firstOrNull() ?: throw NotFoundException("Collection was not found")
    }


    @Transactional(readOnly = true)
    fun members(userId: UUID, collectionId: UUID, languageTag: String = "en"): List<CollectionMemberSummary> {
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val owns = jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM collection WHERE id = ? AND (owner_user_id = ? OR collection_kind = 'SYSTEM_SET'))",
            Boolean::class.java, collectionId, userId
        ) ?: false
        if (!owns) throw NotFoundException("Collection was not found")
        val visited = visitedIds(userId)
        return jdbc.query(
            """SELECT e.id, e.entity_type,
                      COALESCE((SELECT n.name FROM geo_entity_name n
                                 WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                                 ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                          n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), e.canonical_name) AS display_name,
                      cm.added_at
                 FROM collection_member cm
                 JOIN geo_entity e ON e.id = cm.geo_entity_id
                WHERE cm.collection_id = ? AND cm.removed_at IS NULL
                ORDER BY e.canonical_name""".trimIndent(),
            { rs, _ -> CollectionMemberSummary(
                rs.getObject("id", UUID::class.java), rs.getString("entity_type"), rs.getString("display_name"),
                rs.getObject("id", UUID::class.java).toString() in visited, rs.getTimestamp("added_at").toInstant().toString()
            ) }, language.exactTag, language.baseTag, language.exactTag, language.baseTag, collectionId
        )
    }

    private fun collectionQuery() = """
        SELECT c.id, c.name, c.description, c.created_at, c.collection_kind, c.system_code, c.name_key, c.description_key,
               COUNT(cm.geo_entity_id) FILTER (WHERE cm.removed_at IS NULL) AS member_count,
               COALESCE(array_agg(cm.geo_entity_id) FILTER (WHERE cm.removed_at IS NULL), '{}') AS member_ids
          FROM collection c
          LEFT JOIN collection_member cm ON cm.collection_id = c.id
    """.trimIndent()

    private fun map(rs: java.sql.ResultSet, visited: Set<String>): CollectionSummary {
        val members = (rs.getArray("member_ids").array as Array<*>).map { it.toString() }
        return CollectionSummary(
            rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getString("description"),
            rs.getInt("member_count"), members.count { it in visited }, rs.getTimestamp("created_at").toInstant().toString(),
            rs.getString("collection_kind"), rs.getString("system_code"), rs.getString("name_key"), rs.getString("description_key")
        )
    }
}
