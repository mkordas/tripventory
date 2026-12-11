package io.tripventory.collections.application

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Availability of one requested system set (TV-327). */
enum class SetState { AVAILABLE, EMPTY, UNAVAILABLE }

/**
 * Per-set progress for one user. [editionToken] is `collection.row_version`, which moves only when the
 * set's active membership changes; `null` fields mean the set is [SetState.UNAVAILABLE].
 */
data class SetProgress(
    val collectionId: UUID,
    val systemCode: String?,
    val editionToken: Long?,
    val total: Int?,
    val collected: Int?,
    val state: SetState
)

/**
 * Reads progress for many system sets in one grouped SQL statement. The caller supplies the collected
 * entity IDs (one footprint load per request); this reader never loads the footprint itself.
 */
@Component
class CollectionProgressReader(private val jdbc: JdbcTemplate) {
    /**
     * `collectionIds == null` means every SYSTEM_SET that the collected IDs touch (has at least one active
     * member among them). Private `USER_COLLECTION` rows are never returned here.
     */
    @Transactional(readOnly = true)
    fun progress(collectedIds: Set<UUID>, collectionIds: Collection<UUID>?): List<SetProgress> {
        val collected = collectedIds.toTypedArray()
        val rows = if (collectionIds == null) {
            jdbc.query(
                PROGRESS_QUERY + """
                    WHERE c.collection_kind = 'SYSTEM_SET'
                      AND c.id IN (SELECT touched.collection_id FROM collection_member touched
                                    WHERE touched.removed_at IS NULL AND touched.geo_entity_id = ANY (?::uuid[]))
                    GROUP BY c.id, c.system_code, c.row_version""".trimIndent(),
                { rs, _ -> map(rs) }, collected, collected
            )
        } else {
            jdbc.query(
                PROGRESS_QUERY + """
                    WHERE c.collection_kind = 'SYSTEM_SET' AND c.id = ANY (?::uuid[])
                    GROUP BY c.id, c.system_code, c.row_version""".trimIndent(),
                { rs, _ -> map(rs) }, collected, collectionIds.toTypedArray()
            )
        }
        return rows
    }

    private fun map(rs: java.sql.ResultSet) = SetProgress(
        collectionId = rs.getObject("id", UUID::class.java),
        systemCode = rs.getString("system_code"),
        editionToken = rs.getLong("row_version"),
        total = rs.getInt("total"),
        collected = rs.getInt("collected"),
        state = if (rs.getInt("total") == 0) SetState.EMPTY else SetState.AVAILABLE
    )

    private companion object {
        val PROGRESS_QUERY = """
            SELECT c.id, c.system_code, c.row_version,
                   COUNT(cm.geo_entity_id) AS total,
                   COUNT(hits.geo_entity_id) AS collected
              FROM collection c
              LEFT JOIN collection_member cm ON cm.collection_id = c.id AND cm.removed_at IS NULL
              LEFT JOIN unnest(?::uuid[]) AS hits(geo_entity_id) ON hits.geo_entity_id = cm.geo_entity_id
        """
    }
}
