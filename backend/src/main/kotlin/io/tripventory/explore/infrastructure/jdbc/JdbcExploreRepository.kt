package io.tripventory.explore.infrastructure.jdbc

import io.tripventory.shared.api.ExploreEvidenceKind
import io.tripventory.shared.api.WantEpisodeDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

data class ExploreOccurrence(
    val evidenceId: String,
    val kind: ExploreEvidenceKind,
    val precision: String,
    val startsOn: String?,
    val endsOn: String?,
)

data class ExploreCanonicalPlace(val id: String, val active: Boolean)

data class WantReceipt(
    val commandDigest: String,
    val resultRevision: String,
    val undoPlaceId: String? = null,
    val previousEpisodeId: String? = null,
    val createdEpisodeId: String? = null,
)

@Repository
class JdbcExploreRepository(private val jdbc: JdbcTemplate) {
    fun episodes(userId: UUID): List<WantEpisodeDto> = jdbc.query(
        """SELECT id, geo_entity_id, wanted_at, closed_at, row_version, linked_evidence_id,
                  wanted_time_uncertain, closed_time_uncertain
             FROM place_want_episode WHERE user_id = ? ORDER BY wanted_at, id""",
        { rs, _ -> rs.wantEpisode() }, userId,
    )

    fun episode(userId: UUID, episodeId: String): WantEpisodeDto? = jdbc.query(
        """SELECT id, geo_entity_id, wanted_at, closed_at, row_version, linked_evidence_id,
                  wanted_time_uncertain, closed_time_uncertain
             FROM place_want_episode WHERE user_id = ? AND id = ?""",
        { rs, _ -> rs.wantEpisode() }, userId, UUID.fromString(episodeId),
    ).singleOrNull()

    fun revisions(userId: UUID): Map<String, Long> = jdbc.query(
        "SELECT geo_entity_id, revision FROM place_want_revision WHERE user_id = ? ORDER BY geo_entity_id",
        { rs, _ -> rs.getString(1) to rs.getLong(2) }, userId,
    ).toMap()

    fun canonicalPlaces(entityIds: Set<String>): Map<String, ExploreCanonicalPlace> {
        if (entityIds.isEmpty()) return emptyMap()
        // Only approved merge pointers are followed. A cycle or incomplete chain keeps the source historical.
        return jdbc.query(
            """WITH RECURSIVE resolved AS (
                   SELECT id AS source_id, id, entity_type, lifecycle_status, canonical_entity_id, ARRAY[id] AS path
                     FROM geo_entity WHERE id = ANY(?)
                    UNION ALL
                   SELECT r.source_id, e.id, e.entity_type, e.lifecycle_status, e.canonical_entity_id, r.path || e.id
                     FROM resolved r
                     JOIN geo_entity e ON e.id = r.canonical_entity_id AND e.entity_type = r.entity_type
                    WHERE r.lifecycle_status = 'MERGED' AND NOT e.id = ANY(r.path)
               )
               SELECT source_id, id, lifecycle_status FROM resolved
                WHERE lifecycle_status IN ('ACTIVE', 'HISTORICAL', 'CLOSED')""",
            { rs, _ -> rs.getString(1) to ExploreCanonicalPlace(rs.getString(2), rs.getString(3) == "ACTIVE") },
            entityIds.map(UUID::fromString).toTypedArray(),
        ).toMap()
    }

    fun visitOccurrences(userId: UUID, ids: Set<String>): Map<String, ExploreOccurrence> =
        occurrences(userId, ids, ExploreEvidenceKind.VISIT,
            """SELECT id, date_precision AS precision, starts_on, ends_on FROM visit_episode
                WHERE user_id = ? AND id = ANY(?)""")

    fun stopOccurrences(userId: UUID, ids: Set<String>): Map<String, ExploreOccurrence> =
        occurrences(userId, ids, ExploreEvidenceKind.TRIP_STOP,
            """SELECT id, CASE
                         WHEN arrival_on IS NULL AND departure_on IS NULL THEN 'UNKNOWN'
                         WHEN arrival_on IS NULL OR departure_on IS NULL OR arrival_on = departure_on THEN 'EXACT_DAY'
                         ELSE 'DATE_RANGE'
                       END AS precision,
                       COALESCE(arrival_on, departure_on) AS starts_on,
                       COALESCE(departure_on, arrival_on) AS ends_on
                  FROM road_trip_city_stop WHERE user_id = ? AND id = ANY(?)""")

    private fun occurrences(userId: UUID, ids: Set<String>, kind: ExploreEvidenceKind, sql: String):
        Map<String, ExploreOccurrence> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc.query(sql, { rs, _ ->
            ExploreOccurrence(
                rs.getString("id"), kind, rs.getString("precision"),
                rs.getObject("starts_on", LocalDate::class.java)?.toString(),
                rs.getObject("ends_on", LocalDate::class.java)?.toString(),
            )
        }, userId, ids.map(UUID::fromString).toTypedArray()).associateBy { it.evidenceId }
    }

    fun create(userId: UUID, placeId: UUID, at: Instant, uncertain: Boolean, episodeId: UUID) {
        jdbc.update(
            """INSERT INTO place_want_episode (id, user_id, geo_entity_id, wanted_at, wanted_time_uncertain)
               VALUES (?, ?, ?, ?, ?)""",
            episodeId, userId, placeId, at.atOffset(ZoneOffset.UTC), uncertain,
        )
    }

    fun close(userId: UUID, episodeId: String, at: Instant, uncertain: Boolean) {
        jdbc.update(
            """UPDATE place_want_episode
                  SET closed_at = ?, closed_time_uncertain = ?, row_version = row_version + 1
                WHERE user_id = ? AND id = ?""",
            at.atOffset(ZoneOffset.UTC), uncertain, userId, UUID.fromString(episodeId),
        )
    }

    fun reopen(userId: UUID, episodeId: String) {
        jdbc.update(
            """UPDATE place_want_episode
                  SET closed_at = NULL, closed_time_uncertain = FALSE, row_version = row_version + 1
                WHERE user_id = ? AND id = ?""",
            userId, UUID.fromString(episodeId),
        )
    }

    fun link(userId: UUID, episodeId: String, evidenceId: String?) {
        jdbc.update(
            """UPDATE place_want_episode SET linked_evidence_id = ?, row_version = row_version + 1
                WHERE user_id = ? AND id = ?""",
            evidenceId?.let(UUID::fromString), userId, UUID.fromString(episodeId),
        )
    }

    fun delete(userId: UUID, episodeId: String) {
        jdbc.update("DELETE FROM place_want_episode WHERE user_id = ? AND id = ?", userId, UUID.fromString(episodeId))
    }

    fun advanceRevision(userId: UUID, placeId: UUID) {
        jdbc.update(
            """INSERT INTO place_want_revision (user_id, geo_entity_id, revision) VALUES (?, ?, 1)
               ON CONFLICT (user_id, geo_entity_id) DO UPDATE SET revision = place_want_revision.revision + 1""",
            userId, placeId,
        )
    }

    fun receipt(userId: UUID, operationId: UUID): WantReceipt? = jdbc.query(
        """SELECT command_digest, result_revision, undo_place_id, previous_episode_id, created_episode_id
             FROM place_want_operation WHERE user_id = ? AND operation_id = ?""",
        { rs, _ -> WantReceipt(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)) },
        userId, operationId,
    ).singleOrNull()

    fun remember(userId: UUID, operationId: UUID, receipt: WantReceipt) {
        jdbc.update(
            """INSERT INTO place_want_operation
                   (user_id, operation_id, command_digest, result_revision, undo_place_id, previous_episode_id, created_episode_id)
               VALUES (?, ?, ?, ?, ?, ?, ?)""",
            userId, operationId, receipt.commandDigest, receipt.resultRevision,
            receipt.undoPlaceId?.let(UUID::fromString), receipt.previousEpisodeId?.let(UUID::fromString),
            receipt.createdEpisodeId?.let(UUID::fromString),
        )
    }

    private fun ResultSet.instant(column: String): String? =
        getObject(column, OffsetDateTime::class.java)?.toInstant()?.toString()

    private fun ResultSet.wantEpisode() = WantEpisodeDto(
        episodeId = getString("id"),
        geoEntityId = getString("geo_entity_id"),
        wantedAt = checkNotNull(instant("wanted_at")),
        closedAt = instant("closed_at"),
        rowVersion = getLong("row_version"),
        linkedEvidenceId = getString("linked_evidence_id"),
        wantedTimeUncertain = getBoolean("wanted_time_uncertain"),
        closedTimeUncertain = getBoolean("closed_time_uncertain"),
    )
}
