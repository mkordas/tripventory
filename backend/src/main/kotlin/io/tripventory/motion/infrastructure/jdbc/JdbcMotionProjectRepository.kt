package io.tripventory.motion.infrastructure.jdbc

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

data class MotionProjectRecord(
    val id: UUID,
    val currentRevision: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class MotionRevisionRecord(
    val projectId: UUID,
    val revision: Int,
    val schemaVersion: Int,
    val format: String,
    val locale: String,
    val year: Int?,
    val script: String,
    val scriptHash: String,
    val facts: String,
    val factsHash: String,
    val approvedFactsHash: String,
    val timeZonePolicy: String,
    val rulesVersion: String,
    val catalogueVersion: String,
    val createdAt: Instant,
) {
    val contentBytes: Int get() = script.encodeToByteArray().size + facts.encodeToByteArray().size
}

data class MotionProjectListing(
    val project: MotionProjectRecord,
    val schemaVersion: Int,
    val format: String,
    val locale: String,
    val year: Int?,
)

data class MotionStorageUse(val projects: Int, val bytes: Long)

/** Every statement names the owner and personal kind, so a foreign or editorial project looks exactly like a missing one. */
@Repository
class JdbcMotionProjectRepository(private val jdbc: JdbcTemplate) {
    fun project(ownerId: UUID, projectId: UUID): MotionProjectRecord? = jdbc.query(
        "SELECT id, current_revision, created_at, updated_at FROM motion_project WHERE id = ? AND user_id = ? AND project_kind = 'PERSONAL'",
        { rs, _ -> project(rs) }, projectId, ownerId,
    ).firstOrNull()

    fun projectForRequest(ownerId: UUID, requestId: UUID): MotionProjectRecord? = jdbc.query(
        "SELECT id, current_revision, created_at, updated_at FROM motion_project WHERE user_id = ? AND project_kind = 'PERSONAL' AND request_id = ?",
        { rs, _ -> project(rs) }, ownerId, requestId,
    ).firstOrNull()

    fun list(ownerId: UUID): List<MotionProjectListing> = jdbc.query(
        """SELECT p.id, p.current_revision, p.created_at, p.updated_at, r.schema_version, r.format, r.locale, r.context_year
             FROM motion_project p
             JOIN motion_project_revision r ON r.project_id = p.id AND r.revision = p.current_revision
            WHERE p.user_id = ? AND p.project_kind = 'PERSONAL'
            ORDER BY p.updated_at DESC, p.id""",
        { rs, _ ->
            MotionProjectListing(
                project(rs), rs.getInt("schema_version"), rs.getString("format"), rs.getString("locale"),
                rs.getInt("context_year").takeUnless { rs.wasNull() },
            )
        },
        ownerId,
    )

    /** One statement, so the revision and the project's current number always belong together. */
    fun revision(ownerId: UUID, projectId: UUID, revision: Int?): Pair<MotionProjectRecord, MotionRevisionRecord>? = jdbc.query(
        """SELECT p.id, p.current_revision, p.created_at, p.updated_at, r.*, r.created_at AS revision_created_at
             FROM motion_project p
             JOIN motion_project_revision r ON r.project_id = p.id AND r.revision = COALESCE(?, p.current_revision)
            WHERE p.id = ? AND p.user_id = ? AND p.project_kind = 'PERSONAL'""",
        { rs, _ -> project(rs) to revision(rs) },
        revision, projectId, ownerId,
    ).firstOrNull()

    fun storageUse(ownerId: UUID): MotionStorageUse = jdbc.queryForObject(
        """SELECT count(DISTINCT p.id) AS projects, COALESCE(sum(r.content_bytes), 0) AS bytes
             FROM motion_project p JOIN motion_project_revision r ON r.project_id = p.id
            WHERE p.user_id = ? AND p.project_kind = 'PERSONAL'""",
        { rs, _ -> MotionStorageUse(rs.getInt("projects"), rs.getLong("bytes")) },
        ownerId,
    )!!

    fun insertProject(ownerId: UUID, requestId: UUID, first: MotionRevisionRecord) {
        val at = Timestamp.from(first.createdAt)
        jdbc.update(
            "INSERT INTO motion_project (id, user_id, project_kind, request_id, current_revision, created_at, updated_at) VALUES (?, ?, 'PERSONAL', ?, 1, ?, ?)",
            first.projectId, ownerId, requestId, at, at,
        )
        insertRevision(first)
    }

    /** False when the project is gone or another revision came first; nothing is written then. */
    fun appendRevision(ownerId: UUID, expectedRevision: Int, next: MotionRevisionRecord): Boolean {
        val moved = jdbc.update(
            "UPDATE motion_project SET current_revision = ?, updated_at = ? WHERE id = ? AND user_id = ? AND project_kind = 'PERSONAL' AND current_revision = ?",
            next.revision, Timestamp.from(next.createdAt), next.projectId, ownerId, expectedRevision,
        ) == 1
        if (moved) insertRevision(next)
        return moved
    }

    fun delete(ownerId: UUID, projectId: UUID): Boolean =
        jdbc.update("DELETE FROM motion_project WHERE id = ? AND user_id = ? AND project_kind = 'PERSONAL'", projectId, ownerId) == 1

    private fun insertRevision(r: MotionRevisionRecord) {
        jdbc.update(
            """INSERT INTO motion_project_revision (project_id, revision, schema_version, format, locale, context_year,
                   script_json, script_hash, facts_json, facts_hash, approved_facts_hash, time_zone_policy, rules_version,
                   catalogue_version, content_bytes, created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            r.projectId, r.revision, r.schemaVersion, r.format, r.locale, r.year, r.script, r.scriptHash, r.facts, r.factsHash,
            r.approvedFactsHash, r.timeZonePolicy, r.rulesVersion, r.catalogueVersion, r.contentBytes, Timestamp.from(r.createdAt),
        )
    }

    private fun project(rs: ResultSet) = MotionProjectRecord(
        id = rs.getObject("id", UUID::class.java),
        currentRevision = rs.getInt("current_revision"),
        createdAt = rs.getTimestamp("created_at").toInstant(),
        updatedAt = rs.getTimestamp("updated_at").toInstant(),
    )

    private fun revision(rs: ResultSet) = MotionRevisionRecord(
        projectId = rs.getObject("project_id", UUID::class.java),
        revision = rs.getInt("revision"),
        schemaVersion = rs.getInt("schema_version"),
        format = rs.getString("format"),
        locale = rs.getString("locale"),
        year = rs.getInt("context_year").takeUnless { rs.wasNull() },
        script = rs.getString("script_json"),
        scriptHash = rs.getString("script_hash"),
        facts = rs.getString("facts_json"),
        factsHash = rs.getString("facts_hash"),
        approvedFactsHash = rs.getString("approved_facts_hash"),
        timeZonePolicy = rs.getString("time_zone_policy"),
        rulesVersion = rs.getString("rules_version"),
        catalogueVersion = rs.getString("catalogue_version"),
        createdAt = rs.getTimestamp("revision_created_at").toInstant(),
    )
}
