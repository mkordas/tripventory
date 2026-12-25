package io.tripventory.motion.infrastructure.jdbc

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

data class EditorialMotionProjectRecord(
    val id: UUID,
    val topicRef: String,
    val currentRevision: Int,
    val createdAt: Instant,
    val updatedAt: Instant,
)

data class EditorialMotionRevisionRecord(
    val projectId: UUID,
    val revision: Int,
    val schemaVersion: Int,
    val format: String,
    val locale: String,
    val script: String,
    val scriptHash: String,
    val facts: String,
    val factsHash: String,
    val approvedFactsHash: String,
    val factSubjects: Set<String>,
    val timeZonePolicy: String,
    val rulesVersion: String,
    val catalogueVersion: String,
    val createdAt: Instant,
) {
    val contentBytes: Int get() = script.encodeToByteArray().size + facts.encodeToByteArray().size
}

data class EditorialMotionApprovalRecord(
    val projectId: UUID,
    val revision: Int,
    val approvedByUserId: UUID,
    val scriptHash: String,
    val factsHash: String,
    val approvedFactsHash: String,
    val manifestHash: String,
    val approvedAt: Instant,
)

data class EditorialMotionProjectListing(
    val project: EditorialMotionProjectRecord,
    val schemaVersion: Int,
    val format: String,
    val locale: String,
    val approved: Boolean,
)

/**
 * Editorial Motion projects reusing TV-513's `motion_project` and immutable `motion_project_revision`
 * tables, plus immutable per-revision approval records in `motion_editorial_revision_approval` (TV-1267).
 *
 * Every query is strictly scoped to `project_kind = 'EDITORIAL'` and the verified product-owner user id.
 */
@Repository
class JdbcMotionEditorialProjectRepository(private val jdbc: JdbcTemplate) {
    fun project(ownerId: UUID, projectId: UUID): EditorialMotionProjectRecord? = jdbc.query(
        """SELECT id, topic_ref, current_revision, created_at, updated_at
             FROM motion_project
            WHERE id = ? AND user_id = ? AND project_kind = 'EDITORIAL'""",
        { rs, _ -> project(rs) },
        projectId, ownerId,
    ).firstOrNull()

    fun projectForRequest(ownerId: UUID, requestId: UUID): EditorialMotionProjectRecord? = jdbc.query(
        """SELECT id, topic_ref, current_revision, created_at, updated_at
             FROM motion_project
            WHERE user_id = ? AND project_kind = 'EDITORIAL' AND request_id = ?""",
        { rs, _ -> project(rs) },
        ownerId, requestId,
    ).firstOrNull()

    fun list(ownerId: UUID): List<EditorialMotionProjectListing> = jdbc.query(
        """SELECT p.id, p.topic_ref, p.current_revision, p.created_at, p.updated_at,
                  r.schema_version, r.format, r.locale,
                  (a.project_id IS NOT NULL) AS approved
             FROM motion_project p
             JOIN motion_project_revision r
               ON r.project_id = p.id AND r.revision = p.current_revision
             LEFT JOIN motion_editorial_revision_approval a
               ON a.project_id = p.id AND a.revision = p.current_revision
            WHERE p.user_id = ? AND p.project_kind = 'EDITORIAL'
            ORDER BY p.updated_at DESC, p.id""",
        { rs, _ ->
            EditorialMotionProjectListing(
                project = project(rs),
                schemaVersion = rs.getInt("schema_version"),
                format = rs.getString("format"),
                locale = rs.getString("locale"),
                approved = rs.getBoolean("approved"),
            )
        },
        ownerId,
    )

    /** One statement so project metadata, immutable revision, and its approval record stay consistent. */
    fun revision(
        ownerId: UUID,
        projectId: UUID,
        revision: Int?,
    ): Triple<EditorialMotionProjectRecord, EditorialMotionRevisionRecord, EditorialMotionApprovalRecord?>? = jdbc.query(
        """SELECT p.id, p.topic_ref, p.current_revision, p.created_at, p.updated_at,
                  r.project_id, r.revision, r.schema_version, r.format, r.locale,
                  r.script_json, r.script_hash, r.facts_json, r.facts_hash, r.approved_facts_hash,
                  r.fact_subjects, r.time_zone_policy, r.rules_version, r.catalogue_version,
                  r.created_at AS revision_created_at,
                  a.approved_by_user_id, a.script_hash AS approval_script_hash,
                  a.facts_hash AS approval_facts_hash, a.approved_facts_hash AS approval_facts_approval_hash,
                  a.manifest_hash AS approval_manifest_hash, a.approved_at
             FROM motion_project p
             JOIN motion_project_revision r
               ON r.project_id = p.id AND r.revision = COALESCE(?, p.current_revision)
             LEFT JOIN motion_editorial_revision_approval a
               ON a.project_id = r.project_id AND a.revision = r.revision
            WHERE p.id = ? AND p.user_id = ? AND p.project_kind = 'EDITORIAL'""",
        { rs, _ -> Triple(project(rs), revision(rs), approval(rs)) },
        revision, projectId, ownerId,
    ).firstOrNull()

    fun storageUse(ownerId: UUID): MotionStorageUse = jdbc.queryForObject(
        """SELECT count(DISTINCT p.id) AS projects, COALESCE(sum(r.content_bytes), 0) AS bytes
             FROM motion_project p
             JOIN motion_project_revision r ON r.project_id = p.id
            WHERE p.user_id = ? AND p.project_kind = 'EDITORIAL'""",
        { rs, _ -> MotionStorageUse(rs.getInt("projects"), rs.getLong("bytes")) },
        ownerId,
    )!!

    fun insertProject(
        ownerId: UUID,
        requestId: UUID,
        topicRef: String,
        first: EditorialMotionRevisionRecord,
    ) {
        val at = Timestamp.from(first.createdAt)
        jdbc.update(
            """INSERT INTO motion_project (id, user_id, project_kind, topic_ref, request_id, current_revision, created_at, updated_at)
               VALUES (?, ?, 'EDITORIAL', ?, ?, 1, ?, ?)""",
            first.projectId, ownerId, topicRef, requestId, at, at,
        )
        insertRevision(first)
    }

    /** False when the project is gone or another revision came first; nothing is written then. */
    fun appendRevision(ownerId: UUID, expectedRevision: Int, next: EditorialMotionRevisionRecord): Boolean {
        val moved = jdbc.update(
            """UPDATE motion_project
                  SET current_revision = ?, updated_at = ?
                WHERE id = ? AND user_id = ? AND project_kind = 'EDITORIAL' AND current_revision = ?""",
            next.revision, Timestamp.from(next.createdAt), next.projectId, ownerId, expectedRevision,
        ) == 1
        if (moved) insertRevision(next)
        return moved
    }

    /** Inserts an immutable approval record for one exact revision; idempotent on exact replay. */
    fun insertApproval(approval: EditorialMotionApprovalRecord): Boolean = jdbc.update(
        """INSERT INTO motion_editorial_revision_approval (
               project_id, revision, approved_by_user_id, script_hash, facts_hash,
               approved_facts_hash, manifest_hash, approved_at
           )
           VALUES (?, ?, ?, ?, ?, ?, ?, ?)
           ON CONFLICT (project_id, revision) DO NOTHING""",
        approval.projectId,
        approval.revision,
        approval.approvedByUserId,
        approval.scriptHash,
        approval.factsHash,
        approval.approvedFactsHash,
        approval.manifestHash,
        Timestamp.from(approval.approvedAt),
    ) == 1

    fun delete(ownerId: UUID, projectId: UUID): Boolean = jdbc.update(
        "DELETE FROM motion_project WHERE id = ? AND user_id = ? AND project_kind = 'EDITORIAL'",
        projectId, ownerId,
    ) == 1

    private fun insertRevision(r: EditorialMotionRevisionRecord) {
        jdbc.update(
            """INSERT INTO motion_project_revision (
                   project_id, revision, schema_version, format, locale, context_year,
                   script_json, script_hash, facts_json, facts_hash, approved_facts_hash, fact_subjects,
                   time_zone_policy, rules_version, catalogue_version, content_bytes, created_at
               )
               VALUES (?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
            r.projectId,
            r.revision,
            r.schemaVersion,
            r.format,
            r.locale,
            r.script,
            r.scriptHash,
            r.facts,
            r.factsHash,
            r.approvedFactsHash,
            encodeSubjects(r.factSubjects),
            r.timeZonePolicy,
            r.rulesVersion,
            r.catalogueVersion,
            r.contentBytes,
            Timestamp.from(r.createdAt),
        )
    }

    private fun project(rs: ResultSet) = EditorialMotionProjectRecord(
        id = rs.getObject("id", UUID::class.java),
        topicRef = rs.getString("topic_ref"),
        currentRevision = rs.getInt("current_revision"),
        createdAt = rs.getTimestamp("created_at").toInstant(),
        updatedAt = rs.getTimestamp("updated_at").toInstant(),
    )

    private fun revision(rs: ResultSet) = EditorialMotionRevisionRecord(
        projectId = rs.getObject("project_id", UUID::class.java),
        revision = rs.getInt("revision"),
        schemaVersion = rs.getInt("schema_version"),
        format = rs.getString("format"),
        locale = rs.getString("locale"),
        script = rs.getString("script_json"),
        scriptHash = rs.getString("script_hash"),
        facts = rs.getString("facts_json"),
        factsHash = rs.getString("facts_hash"),
        approvedFactsHash = rs.getString("approved_facts_hash"),
        factSubjects = decodeSubjects(rs.getString("fact_subjects")),
        timeZonePolicy = rs.getString("time_zone_policy"),
        rulesVersion = rs.getString("rules_version"),
        catalogueVersion = rs.getString("catalogue_version"),
        createdAt = rs.getTimestamp("revision_created_at").toInstant(),
    )

    private fun approval(rs: ResultSet): EditorialMotionApprovalRecord? {
        val approvedAt = rs.getTimestamp("approved_at")?.toInstant() ?: return null
        return EditorialMotionApprovalRecord(
            projectId = rs.getObject("project_id", UUID::class.java),
            revision = rs.getInt("revision"),
            approvedByUserId = rs.getObject("approved_by_user_id", UUID::class.java),
            scriptHash = rs.getString("approval_script_hash"),
            factsHash = rs.getString("approval_facts_hash"),
            approvedFactsHash = rs.getString("approval_facts_approval_hash"),
            manifestHash = rs.getString("approval_manifest_hash"),
            approvedAt = approvedAt,
        )
    }

    private fun encodeSubjects(subjects: Set<String>): String =
        subjects.sorted().joinToString(",")

    private fun decodeSubjects(raw: String?): Set<String> =
        raw?.takeIf { it.isNotBlank() }?.split(',')?.toSortedSet() ?: emptySet()
}
