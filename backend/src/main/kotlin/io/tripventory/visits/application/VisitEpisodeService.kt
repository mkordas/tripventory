package io.tripventory.visits.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitDateRange
import io.tripventory.visits.domain.VisitEpisode
import io.tripventory.visits.domain.VisitSource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID

data class CreateVisitCommand(
    val geoEntityId: UUID,
    val precision: VisitDatePrecision,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    val stayGroupId: UUID? = null,
    val parentEpisodeId: UUID? = null,
    val notes: String? = null,
    val source: VisitSource = VisitSource.MANUAL_USER
)

@Service
class VisitEpisodeService(private val jdbc: JdbcTemplate, private val timelineLock: io.tripventory.common.UserTimelineLock) {
    @Transactional
    fun create(userId: UUID, command: CreateVisitCommand): VisitEpisode {
        val (start, end) = VisitDateRange.normalize(command.precision, command.startsOn, command.endsOn)
        require(command.notes == null || command.notes.length <= 2000) { "Visit notes are too long" }
        // Serialize visit creation per user so a stay-group/entity retry cannot race its unique index.
        timelineLock.lockIfExists(userId)
        val placeType = entityType(command.geoEntityId)
        if (command.source == VisitSource.MANUAL_USER && placeType == "TERRITORIAL_UNIT" && !manualCountryMarkingAllowed(userId)) {
            throw io.tripventory.common.ConflictException(
                "Countries are counted from your flights and trips. Turn on marking countries by hand in your profile settings to add one directly."
            )
        }
        val existing = command.stayGroupId?.let { stayGroup ->
            jdbc.query(
                """SELECT id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, stay_group_id,
                          parent_episode_id, source, notes, row_version
                     FROM visit_episode WHERE user_id = ? AND geo_entity_id = ? AND stay_group_id = ?""".trimIndent(),
                { rs, _ -> mapEpisode(rs) }, userId, command.geoEntityId, stayGroup
            ).firstOrNull()
        }
        val parentId = command.parentEpisodeId?.also { validateParent(userId, it, command.geoEntityId, command.stayGroupId) }
        if (existing != null) {
            // A retry or a second attraction in the same stay may extend the same city/country visit.
            // Merge the date interval rather than returning a stale, narrower episode.
            val mergedStart = listOfNotNull(existing.startsOn, start).minOrNull()
            val mergedEnd = listOfNotNull(existing.endsOn, end).maxOrNull()
            val mergedPrecision = mergedPrecision(existing.precision, mergedStart, mergedEnd)
            val nextParent = parentId ?: existing.parentEpisodeId
            jdbc.update(
                """UPDATE visit_episode SET starts_on = ?, ends_on = ?, date_precision = ?,
                          parent_episode_id = COALESCE(?, parent_episode_id),
                          notes = COALESCE(notes, ?), row_version = row_version + 1, updated_at = now()
                     WHERE id = ? AND user_id = ?""".trimIndent(),
                mergedStart, mergedEnd, mergedPrecision.name, nextParent, command.notes, existing.id, userId
            )
            // Recompute explicitly configured parent episodes using the widened child interval.
            // Rules are opt-in; no airport/city/country inference is made here.
            if (nextParent == null && command.stayGroupId != null) {
                val propagatedParent = ensurePropagatedParent(
                    userId, command.geoEntityId, command.stayGroupId, mergedStart, mergedEnd,
                    mutableSetOf(command.geoEntityId), 0
                )
                if (propagatedParent != null) {
                    jdbc.update(
                        "UPDATE visit_episode SET parent_episode_id = ?, row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ?",
                        propagatedParent, existing.id, userId
                    )
                }
            }
            return findOne(userId, existing.id)
        }

        val activityId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')",
            activityId, userId
        )
        val id = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on,
                   ends_on, stay_group_id, parent_episode_id, source, notes)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            id, userId, activityId, command.geoEntityId, command.precision.name, start, end,
            command.stayGroupId, parentId, command.source.name, command.notes
        )

        // Parent/country visit episodes are produced only by an explicitly enabled, typed rule.
        // Merely visiting an airport, city or attraction never implies another geographical visit.
        if (parentId == null && command.stayGroupId != null) {
            val propagatedParent = ensurePropagatedParent(
                userId, command.geoEntityId, command.stayGroupId, start, end, mutableSetOf(command.geoEntityId), 0
            )
            if (propagatedParent != null) {
                jdbc.update("UPDATE visit_episode SET parent_episode_id = ? WHERE id = ? AND user_id = ?", propagatedParent, id, userId)
            }
        }
        return findOne(userId, id)
    }

    @Transactional(readOnly = true)
    private fun manualCountryMarkingAllowed(userId: UUID): Boolean = jdbc.query(
        "SELECT allow_manual_country_marking FROM user_country_counting_options WHERE user_id = ?",
        { rs, _ -> rs.getBoolean(1) }, userId
    ).firstOrNull() ?: false

    fun list(userId: UUID): List<VisitEpisode> = jdbc.query(
        """SELECT id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, stay_group_id,
                  parent_episode_id, source, notes, row_version
             FROM visit_episode WHERE user_id = ? AND EXISTS (SELECT 1 FROM activity a WHERE a.id = visit_episode.activity_id AND a.user_id = visit_episode.user_id AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED') ORDER BY starts_on DESC NULLS LAST, created_at DESC""".trimIndent(),
        { rs, _ -> mapEpisode(rs) }, userId
    )

    @Transactional(readOnly = true)
    fun placeName(geoEntityId: UUID, languageTag: String = "en"): String {
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        return jdbc.query(
            """SELECT COALESCE(
                 (SELECT n.name FROM geo_entity_name n
                   WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                   ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                            n.is_preferred_name DESC, n.name_type, n.name
                   LIMIT 1), e.canonical_name)
                 FROM geo_entity e WHERE e.id = ?""".trimIndent(),
            { rs, _ -> rs.getString(1) }, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, geoEntityId
        ).firstOrNull() ?: "Unknown place"
    }

    @Transactional(readOnly = true)
    fun findOne(userId: UUID, id: UUID): VisitEpisode = jdbc.query(
        """SELECT id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, stay_group_id,
                  parent_episode_id, source, notes, row_version
             FROM visit_episode WHERE user_id = ? AND id = ? AND EXISTS (SELECT 1 FROM activity a WHERE a.id = visit_episode.activity_id AND a.user_id = visit_episode.user_id AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED')""".trimIndent(),
        { rs, _ -> mapEpisode(rs) }, userId, id
    ).firstOrNull() ?: throw NotFoundException("Visit episode was not found")

    private fun entityType(entityId: UUID): String = jdbc.query(
        "SELECT entity_type FROM geo_entity WHERE id = ? AND lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')",
        { rs, _ -> rs.getString(1) }, entityId
    ).firstOrNull() ?: throw NotFoundException("Place was not found in the canonical catalogue")

    private fun validateParent(userId: UUID, parentEpisodeId: UUID, childGeoEntityId: UUID, stayGroupId: UUID?) {
        val parent = jdbc.query(
            "SELECT geo_entity_id, stay_group_id FROM visit_episode WHERE id = ? AND user_id = ?",
            { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) to rs.getObject("stay_group_id", UUID::class.java) },
            parentEpisodeId, userId
        ).firstOrNull() ?: throw NotFoundException("Parent visit was not found for this user")
        val related = jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM geo_entity_relationship WHERE parent_geo_entity_id = ? AND child_geo_entity_id = ?)",
            Boolean::class.java, parent.first, childGeoEntityId
        ) ?: false
        if (!related) throw ConflictException("A parent episode can only be linked through an explicit canonical place relationship")
        if (parent.second != stayGroupId) {
            throw ConflictException("Parent and child visit episodes must belong to the same stay group")
        }
    }

    /** Returns the closest enabled parent episode, recursively creating/merging city and country stays. */
    private fun ensurePropagatedParent(
        userId: UUID,
        childGeoEntityId: UUID,
        stayGroupId: UUID,
        startsOn: LocalDate?,
        endsOn: LocalDate?,
        visitedEntityIds: MutableSet<UUID>,
        depth: Int
    ): UUID? {
        if (depth >= 4) return null
        val parent = jdbc.query(
            """SELECT parent.id, parent.entity_type
                 FROM geo_entity child
                 JOIN geo_entity_relationship relation ON relation.child_geo_entity_id = child.id
                 JOIN geo_entity parent ON parent.id = relation.parent_geo_entity_id
                 JOIN visit_propagation_rule rule
                   ON rule.enabled = TRUE
                  AND rule.source_entity_type = child.entity_type
                  AND rule.target_entity_type = parent.entity_type
                  AND rule.relationship_type = relation.relationship_type
                WHERE child.id = ?
                ORDER BY CASE parent.entity_type WHEN 'CITY' THEN 0 WHEN 'TERRITORIAL_UNIT' THEN 1 ELSE 2 END,
                         parent.canonical_name, parent.id
                LIMIT 1""".trimIndent(),
            { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("entity_type") }, childGeoEntityId
        ).firstOrNull() ?: return null
        if (!visitedEntityIds.add(parent.first)) return null

        val parentVisitId = createOrMergeDerivedParent(userId, parent.first, stayGroupId, startsOn, endsOn)
        val grandParent = ensurePropagatedParent(
            userId, parent.first, stayGroupId, startsOn, endsOn, visitedEntityIds, depth + 1
        )
        if (grandParent != null) {
            jdbc.update(
                "UPDATE visit_episode SET parent_episode_id = ?, row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ?",
                grandParent, parentVisitId, userId
            )
        }
        return parentVisitId
    }

    private fun createOrMergeDerivedParent(
        userId: UUID,
        geoEntityId: UUID,
        stayGroupId: UUID,
        startsOn: LocalDate?,
        endsOn: LocalDate?
    ): UUID {
        val existing = jdbc.query(
            """SELECT id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, stay_group_id,
                      parent_episode_id, source, notes, row_version
                 FROM visit_episode WHERE user_id = ? AND geo_entity_id = ? AND stay_group_id = ? FOR UPDATE""".trimIndent(),
            { rs, _ -> mapEpisode(rs) }, userId, geoEntityId, stayGroupId
        ).firstOrNull()
        if (existing != null) {
            val mergedStart = listOfNotNull(existing.startsOn, startsOn).minOrNull()
            val mergedEnd = listOfNotNull(existing.endsOn, endsOn).maxOrNull()
            val precision = mergedPrecision(existing.precision, mergedStart, mergedEnd)
            jdbc.update(
                "UPDATE visit_episode SET starts_on = ?, ends_on = ?, date_precision = ?, row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ?",
                mergedStart, mergedEnd, precision.name, existing.id, userId
            )
            return existing.id
        }

        val activityId = UUID.randomUUID()
        val episodeId = UUID.randomUUID()
        val precision = when {
            startsOn == null || endsOn == null -> VisitDatePrecision.UNKNOWN
            startsOn == endsOn -> VisitDatePrecision.EXACT_DAY
            else -> VisitDatePrecision.DATE_RANGE
        }
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, 'VISIT', 'COMPLETED')", activityId, userId)
        jdbc.update(
            """INSERT INTO visit_episode(id, user_id, activity_id, geo_entity_id, date_precision, starts_on, ends_on,
                   stay_group_id, source)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'DERIVED_PROPAGATION')""".trimIndent(),
            episodeId, userId, activityId, geoEntityId, precision.name, startsOn, endsOn, stayGroupId
        )
        return episodeId
    }

    private fun mergedPrecision(current: VisitDatePrecision, start: LocalDate?, end: LocalDate?): VisitDatePrecision = when {
        start == null || end == null -> VisitDatePrecision.UNKNOWN
        current == VisitDatePrecision.YEAR && start.monthValue == 1 && start.dayOfMonth == 1 &&
            end.year == start.year && end.monthValue == 12 && end.dayOfMonth == 31 -> VisitDatePrecision.YEAR
        current == VisitDatePrecision.MONTH && start.year == end.year && start.month == end.month &&
            start.dayOfMonth == 1 && end.dayOfMonth == start.lengthOfMonth() -> VisitDatePrecision.MONTH
        start == end -> VisitDatePrecision.EXACT_DAY
        else -> VisitDatePrecision.DATE_RANGE
    }

    private fun mapEpisode(rs: java.sql.ResultSet) = VisitEpisode(
        rs.getObject("id", UUID::class.java), rs.getObject("activity_id", UUID::class.java),
        rs.getObject("geo_entity_id", UUID::class.java), VisitDatePrecision.valueOf(rs.getString("date_precision")),
        rs.getDate("starts_on")?.toLocalDate(), rs.getDate("ends_on")?.toLocalDate(),
        rs.getObject("stay_group_id", UUID::class.java), rs.getObject("parent_episode_id", UUID::class.java),
        VisitSource.valueOf(rs.getString("source")), rs.getString("notes"), rs.getLong("row_version")
    )
}
