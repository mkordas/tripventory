package io.tripventory.collections.application

import io.tripventory.common.NotFoundException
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
    val createdAt: String
)

data class CollectionMemberSummary(
    val geoEntityId: UUID,
    val entityType: String,
    val name: String,
    val visited: Boolean,
    val addedAt: String
)

@Service
class CollectionService(private val jdbc: JdbcTemplate) {
    @Transactional
    fun create(userId: UUID, name: String, description: String?): CollectionSummary {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty() && cleanName.length <= 160) { "Collection name must contain 1 to 160 characters" }
        require(description == null || description.length <= 2000) { "Collection description is too long" }
        val id = UUID.randomUUID()
        jdbc.update("INSERT INTO collection(id, owner_user_id, name, description) VALUES (?, ?, ?, ?)", id, userId, cleanName, description)
        return getOne(userId, id)
    }

    @Transactional(readOnly = true)
    fun list(userId: UUID): List<CollectionSummary> = jdbc.query(
        collectionQuery() + " WHERE c.owner_user_id = ? GROUP BY c.id ORDER BY c.created_at DESC",
        { rs, _ -> map(rs) }, userId
    )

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
    fun getOne(userId: UUID, collectionId: UUID): CollectionSummary = jdbc.query(
        collectionQuery() + " WHERE c.owner_user_id = ? AND c.id = ? GROUP BY c.id",
        { rs, _ -> map(rs) }, userId, collectionId
    ).firstOrNull() ?: throw NotFoundException("Collection was not found")


    @Transactional(readOnly = true)
    fun members(userId: UUID, collectionId: UUID, languageTag: String = "en"): List<CollectionMemberSummary> {
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val owns = jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM collection WHERE id = ? AND owner_user_id = ?)",
            Boolean::class.java, collectionId, userId
        ) ?: false
        if (!owns) throw NotFoundException("Collection was not found")
        return jdbc.query(
            """SELECT e.id, e.entity_type,
                      COALESCE((SELECT n.name FROM geo_entity_name n
                                 WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                                 ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                          n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), e.canonical_name) AS display_name,
                      cm.added_at,
                      EXISTS(SELECT 1 FROM visit_episode v JOIN activity va ON va.id = v.activity_id AND va.deleted_at IS NULL AND va.status <> 'SOFT_DELETED' WHERE v.user_id = ? AND (
                          v.geo_entity_id = e.id OR EXISTS (
                              SELECT 1 FROM geo_entity_relationship r
                              JOIN visit_propagation_rule pr ON pr.enabled = TRUE
                                AND pr.relationship_type = r.relationship_type
                              JOIN geo_entity source_entity ON source_entity.id = v.geo_entity_id
                              JOIN geo_entity target_entity ON target_entity.id = e.id
                             WHERE r.parent_geo_entity_id = e.id
                               AND r.child_geo_entity_id = v.geo_entity_id
                               AND pr.source_entity_type = source_entity.entity_type
                               AND pr.target_entity_type = target_entity.entity_type
                          )
                      )) AS visited
                 FROM collection_member cm
                 JOIN geo_entity e ON e.id = cm.geo_entity_id
                WHERE cm.collection_id = ? AND cm.removed_at IS NULL
                ORDER BY e.canonical_name""".trimIndent(),
            { rs, _ -> CollectionMemberSummary(
                rs.getObject("id", UUID::class.java), rs.getString("entity_type"), rs.getString("display_name"),
                rs.getBoolean("visited"), rs.getTimestamp("added_at").toInstant().toString()
            ) }, language.exactTag, language.baseTag, language.exactTag, language.baseTag, userId, collectionId
        )
    }

    private fun collectionQuery() = """
        SELECT c.id, c.name, c.description, c.created_at,
               COUNT(cm.geo_entity_id) FILTER (WHERE cm.removed_at IS NULL) AS member_count,
               COUNT(cm.geo_entity_id) FILTER (WHERE cm.removed_at IS NULL AND EXISTS (
                   SELECT 1 FROM visit_episode v
                    JOIN activity va ON va.id = v.activity_id AND va.deleted_at IS NULL AND va.status <> 'SOFT_DELETED'
                    WHERE v.user_id = c.owner_user_id
                      AND (v.geo_entity_id = cm.geo_entity_id OR EXISTS (
                          SELECT 1
                            FROM geo_entity_relationship r
                            JOIN visit_propagation_rule pr ON pr.enabled = TRUE
                              AND pr.relationship_type = r.relationship_type
                            JOIN geo_entity source_entity ON source_entity.id = v.geo_entity_id
                            JOIN geo_entity target_entity ON target_entity.id = cm.geo_entity_id
                           WHERE r.parent_geo_entity_id = cm.geo_entity_id
                             AND r.child_geo_entity_id = v.geo_entity_id
                             AND pr.source_entity_type = source_entity.entity_type
                             AND pr.target_entity_type = target_entity.entity_type
                      ))
               )) AS visited_count
          FROM collection c
          LEFT JOIN collection_member cm ON cm.collection_id = c.id
    """.trimIndent()

    private fun map(rs: java.sql.ResultSet) = CollectionSummary(
        rs.getObject("id", UUID::class.java), rs.getString("name"), rs.getString("description"),
        rs.getInt("member_count"), rs.getInt("visited_count"), rs.getTimestamp("created_at").toInstant().toString()
    )
}
