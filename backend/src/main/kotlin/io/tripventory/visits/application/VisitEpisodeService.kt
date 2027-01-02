package io.tripventory.visits.application

import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.privacy.application.LiveMomentRecorder
import io.tripventory.privacy.domain.LiveMomentRecordEvent
import io.tripventory.shared.livemoments.LiveConfidence
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.LiveOrigin
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitDateRange
import io.tripventory.visits.domain.VisitDateSemantics
import io.tripventory.visits.domain.GpsAutomaticReceipt
import io.tripventory.visits.domain.VisitEpisode
import io.tripventory.visits.domain.VisitSource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

data class CreateVisitCommand(
    val geoEntityId: UUID,
    val precision: VisitDatePrecision,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    val stayGroupId: UUID? = null,
    val parentEpisodeId: UUID? = null,
    val notes: String? = null,
    val source: VisitSource = VisitSource.MANUAL_USER,
    val countryGeoEntityIds: List<UUID>? = null,
    val firstVisitOnly: Boolean = false,
    val autoVisitReceipt: GpsAutomaticReceipt? = null,
    val allowRepeat: Boolean = false,
    val dateSemantics: VisitDateSemantics = VisitEpisode.defaultSemantics(precision),
    val timeMetaJson: String? = null,
    val provenanceKind: String = if (source == VisitSource.TRAVEL_STORY) "TRAVEL_STORY" else "MANUAL",
    val provenanceDetailJson: String? = null,
    val journeyId: UUID? = null,
    val orderRank: Int? = null,
)

data class UpdateVisitCommand(
    val rowVersion: Long,
    val precision: VisitDatePrecision,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    /** null = keep the current notes, blank = clear them. */
    val notes: String? = null,
    /** null = keep the current country-side selection, empty = clear it. */
    val countryGeoEntityIds: List<UUID>? = null,
    val dateSemantics: VisitDateSemantics? = null,
    val timeMetaJson: String? = null,
    val orderRank: Int? = null,
)

data class NamedVisitEpisode(val episode: VisitEpisode, val placeName: String)

data class ExactDayVisitResult(val episode: VisitEpisode, val reused: Boolean)

private val VISIBLE_VISIT_EPISODES = """SELECT id, activity_id, geo_entity_id, date_precision, starts_on, ends_on,
       stay_group_id, parent_episode_id, source, notes, row_version, date_semantics,
       time_meta::text AS time_meta, provenance_kind, provenance_detail::text AS provenance_detail,
       journey_id, order_rank, created_at
  FROM visit_episode WHERE user_id = ? AND EXISTS (
       SELECT 1 FROM activity a WHERE a.id = visit_episode.activity_id AND a.user_id = visit_episode.user_id
         AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED')""".trimIndent()

private val LOCALIZED_PLACE_NAME = """COALESCE(
    (SELECT n.name FROM geo_entity_name n
      WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
      ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
               n.is_preferred_name DESC, n.name_type, n.name
      LIMIT 1), e.canonical_name)""".trimIndent()

@Service
class VisitEpisodeService(
    private val jdbc: JdbcTemplate,
    private val timelineLock: io.tripventory.common.UserTimelineLock,
    private val autoVisits: AutoVisitCommitService,
    private val liveMoments: LiveMomentRecorder,
) {
    @Transactional
    fun create(userId: UUID, command: CreateVisitCommand): VisitEpisode {
        val current = command.copy(geoEntityId = CuratedSightCatalogLoader.currentId(command.geoEntityId))
        if (current.source == VisitSource.GPS_AUTOMATIC) {
            return createGpsAutomatic(userId, current)
        }
        return createDirect(userId, current)
    }

    /**
     * Creates or reuses an active `EXACT_DAY` visit for `(userId, geoEntityId, day)` under the per-user timeline lock
     * (TV-1060 "I'm here now"). Never duplicates an existing visit on the same local day and never touches ordinary visits.
     */
    @Transactional
    fun createOrReuseExactDay(
        userId: UUID,
        geoEntityId: UUID,
        day: LocalDate,
        provenanceKind: String = "LIVE_HERE_NOW",
    ): ExactDayVisitResult {
        timelineLock.lockIfExists(userId)
        val existing = jdbc.query(
            """SELECT id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, stay_group_id,
                      parent_episode_id, source, notes, row_version, date_semantics,
                      time_meta::text AS time_meta, provenance_kind, provenance_detail::text AS provenance_detail,
                      journey_id, order_rank
                 FROM visit_episode v
                WHERE v.user_id = ? AND v.geo_entity_id = ? AND v.source <> 'DERIVED_PROPAGATION'
                  AND v.date_precision = 'EXACT_DAY' AND v.starts_on = ? AND v.ends_on = ?
                  AND EXISTS (
                      SELECT 1 FROM activity a
                       WHERE a.id = v.activity_id AND a.user_id = v.user_id
                         AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                  )
                ORDER BY v.created_at, v.id
                LIMIT 1""".trimIndent(),
            { rs, _ -> mapEpisode(rs) },
            userId,
            geoEntityId,
            day,
            day,
        ).firstOrNull()
        if (existing != null) {
            return ExactDayVisitResult(existing, reused = true)
        }
        val created = createDirect(
            userId,
            CreateVisitCommand(
                geoEntityId = geoEntityId,
                precision = VisitDatePrecision.EXACT_DAY,
                startsOn = day,
                endsOn = day,
                source = VisitSource.MANUAL_USER,
                allowRepeat = true,
                provenanceKind = provenanceKind,
            ),
        )
        return ExactDayVisitResult(created, reused = false)
    }

    private fun createDirect(userId: UUID, command: CreateVisitCommand): VisitEpisode {
        val (start, end) = VisitDateRange.normalize(command.precision, command.startsOn, command.endsOn)
        require(command.notes == null || command.notes.length <= 2000) { "Visit notes are too long" }
        // Serialize visit creation per user so a stay-group/entity retry cannot race its unique index.
        timelineLock.lockIfExists(userId)
        val placeType = entityType(command.geoEntityId)
        if (command.source in setOf(VisitSource.MANUAL_USER, VisitSource.TRAVEL_STORY) && placeType == "TERRITORIAL_UNIT" && !manualCountryMarkingAllowed(userId)) {
            throw io.tripventory.common.ConflictException(
                "Countries are counted from your flights and trips. Turn on marking countries by hand in your profile settings to add one directly."
            )
        }
        val repeatsAllowed = command.allowRepeat || command.journeyId != null || command.source == VisitSource.TRAVEL_STORY
        if (command.source == VisitSource.MANUAL_USER && command.stayGroupId == null && !command.firstVisitOnly && !repeatsAllowed &&
            liveVisitSource(userId, command.geoEntityId) != null
        ) {
            throw ConflictException("This place is already in your history. Nothing was changed.")
        }
        // A Memory Hunt confirmation only adds a first visit, serialized with ordinary visits by the lock above. An existing
        // live direct episode is returned for an identical retry and rejected (409) for a different one; it is never overwritten.
        if (command.firstVisitOnly) {
            require(placeType == "ATTRACTION") { "First-visit confirmation requires an attraction" }
            val first = jdbc.query(
                """SELECT id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, stay_group_id,
                          parent_episode_id, source, notes, row_version, date_semantics,
                          time_meta::text AS time_meta, provenance_kind, provenance_detail::text AS provenance_detail,
                          journey_id, order_rank
                     FROM visit_episode v WHERE v.user_id = ? AND v.geo_entity_id = ? AND v.source <> 'DERIVED_PROPAGATION'
                      AND EXISTS (SELECT 1 FROM activity a WHERE a.id = v.activity_id AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED')
                     ORDER BY v.created_at, v.id LIMIT 1""".trimIndent(),
                { rs, _ -> mapEpisode(rs) }, userId, command.geoEntityId
            ).firstOrNull()
            if (first != null) {
                // The same intent again (a retry, a second device) is a no-op. A different date or country side is never
                // applied silently: the caller is told nothing was changed, so the UI cannot claim a save that did not happen.
                val sameIntent = first.precision == command.precision && first.startsOn == start && first.endsOn == end &&
                    (command.countryGeoEntityIds == null || countryScope(first.id) == command.countryGeoEntityIds.toSet())
                if (sameIntent) return first
                throw ConflictException("This place is already in your history with different details. Nothing was changed; edit the existing visit instead.")
            }
        }
        val existing = command.stayGroupId?.let { stayGroup ->
            jdbc.query(
                """SELECT id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, stay_group_id,
                          parent_episode_id, source, notes, row_version, date_semantics,
                          time_meta::text AS time_meta, provenance_kind, provenance_detail::text AS provenance_detail,
                          journey_id, order_rank
                     FROM visit_episode WHERE user_id = ? AND geo_entity_id = ? AND stay_group_id = ?
                      AND EXISTS (SELECT 1 FROM activity a WHERE a.id = visit_episode.activity_id AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED')""".trimIndent(),
                { rs, _ -> mapEpisode(rs) }, userId, command.geoEntityId, stayGroup
            ).firstOrNull()
        }
        if (existing == null) command.stayGroupId?.let { stayGroup ->
            val inTrash = jdbc.queryForObject(
                """SELECT EXISTS(SELECT 1 FROM visit_episode v JOIN activity a ON a.id = v.activity_id
                                  WHERE v.user_id = ? AND v.geo_entity_id = ? AND v.stay_group_id = ?
                                    AND (a.deleted_at IS NOT NULL OR a.status = 'SOFT_DELETED'))""".trimIndent(),
                Boolean::class.java, userId, command.geoEntityId, stayGroup
            ) ?: false
            if (inTrash) throw ConflictException("A deleted visit already uses this stay. Restore it from Trash instead of adding it again.")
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
            val scopeChanged = command.countryGeoEntityIds?.let {
                val changed = countryScope(existing.id) != it.toSet()
                replaceCountryScope(existing.id, command.geoEntityId, it.distinct())
                changed
            } ?: false
            if (scopeChanged || existing.precision != mergedPrecision || existing.startsOn != mergedStart || existing.endsOn != mergedEnd) {
                liveMoments.retractAll(userId, listOf(existing.id.toString(), existing.activityId.toString()))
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
                   ends_on, stay_group_id, parent_episode_id, source, notes, date_semantics,
                   time_meta, provenance_kind, provenance_detail, journey_id, order_rank)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?::jsonb, ?, ?)""".trimIndent(),
            id, userId, activityId, command.geoEntityId, command.precision.name, start, end,
            command.stayGroupId, parentId, command.source.name, command.notes,
            command.dateSemantics.name, command.timeMetaJson, command.provenanceKind, command.provenanceDetailJson,
            command.journeyId, command.orderRank
        )

        command.countryGeoEntityIds?.let { replaceCountryScope(id, command.geoEntityId, it.distinct()) }

        // Parent city/country visits are read-time projections (RV-01); no synthetic episode is written here.
        return findOne(userId, id)
    }

    @Transactional
    fun update(userId: UUID, id: UUID, command: UpdateVisitCommand): VisitEpisode {
        val (start, end) = VisitDateRange.normalize(command.precision, command.startsOn, command.endsOn)
        require(command.notes == null || command.notes.length <= 2000) { "Visit notes are too long" }
        timelineLock.lockIfExists(userId)
        val current = findOne(userId, id)
        if (current.rowVersion != command.rowVersion) {
            throw ConflictException("This visit was changed elsewhere. Reload it and try again.")
        }
        val nextNotes = when {
            command.notes == null -> current.notes
            command.notes.isBlank() -> null
            else -> command.notes
        }
        val nextSemantics = command.dateSemantics ?: current.dateSemantics
        val nextTimeMeta = command.timeMetaJson ?: current.timeMetaJson
        val nextOrderRank = command.orderRank ?: current.orderRank
        jdbc.update(
            """UPDATE visit_episode SET date_precision = ?, starts_on = ?, ends_on = ?, notes = ?,
                      date_semantics = ?, time_meta = ?::jsonb, order_rank = ?,
                      row_version = row_version + 1, updated_at = now()
                 WHERE id = ? AND user_id = ?""".trimIndent(),
            command.precision.name, start, end, nextNotes, nextSemantics.name, nextTimeMeta, nextOrderRank, id, userId
        )
        val scopeChanged = command.countryGeoEntityIds?.let {
            val changed = countryScope(id) != it.toSet()
            replaceCountryScope(id, current.geoEntityId, it.distinct())
            changed
        } ?: false
        val dateChanged = current.precision != command.precision ||
            current.startsOn != start ||
            current.endsOn != end
        if (dateChanged || scopeChanged) {
            liveMoments.retractAll(userId, listOf(current.id.toString(), current.activityId.toString()))
        }
        return findOne(userId, id)
    }

    /** Soft-deletes the visit (OD-08): the episode, its country scope and children stay in place for Trash/Restore. */
    @Transactional
    fun softDelete(userId: UUID, id: UUID) {
        timelineLock.lockIfExists(userId)
        val visit = findOne(userId, id)
        if (visit.source == VisitSource.GPS_AUTOMATIC) {
            autoVisits.recordSuppression(userId, visit.geoEntityId, "AUTOMATIC_UNDO", visit.id)
        }
        jdbc.update(
            """UPDATE activity SET status_before_delete = status, status = 'SOFT_DELETED', deleted_at = now(),
                      updated_at = now(), row_version = row_version + 1
                 WHERE id = ? AND user_id = ?""".trimIndent(),
            visit.activityId, userId
        )
        liveMoments.retractAll(userId, listOf(visit.id.toString(), visit.activityId.toString()))
    }

    /** Explicit country sides of one visit (a transboundary sight can be a multi-country visit); each must be a real canonical ancestor country of the visited place. */
    private fun countryScope(visitId: UUID): Set<UUID> = jdbc.query(
        "SELECT country_geo_entity_id FROM visit_episode_country_scope WHERE visit_episode_id = ?",
        { rs, _ -> rs.getObject(1, UUID::class.java) }, visitId
    ).toSet()

    private fun replaceCountryScope(visitId: UUID, visitedEntityId: UUID, countryIds: List<UUID>) {
        require(countryIds.size <= MAX_COUNTRY_SIDES) { "Select at most $MAX_COUNTRY_SIDES country sides for a visit" }
        for (countryId in countryIds) {
            val isCountrySide = jdbc.queryForObject(
                """WITH RECURSIVE ancestors(id, depth) AS (
                       SELECT parent_geo_entity_id, 1 FROM geo_entity_relationship WHERE child_geo_entity_id = ?
                       UNION
                       SELECT r.parent_geo_entity_id, a.depth + 1 FROM geo_entity_relationship r
                         JOIN ancestors a ON r.child_geo_entity_id = a.id WHERE a.depth < 4)
                   SELECT EXISTS(SELECT 1 FROM ancestors a JOIN geo_entity e ON e.id = a.id
                                  WHERE a.id = ? AND e.entity_type = 'TERRITORIAL_UNIT')""".trimIndent(),
                Boolean::class.java, visitedEntityId, countryId
            ) ?: false
            if (!isCountrySide) throw IllegalArgumentException("That country is not a country side of the visited place")
        }
        jdbc.update("DELETE FROM visit_episode_country_scope WHERE visit_episode_id = ?", visitId)
        for (countryId in countryIds) {
            jdbc.update("INSERT INTO visit_episode_country_scope(visit_episode_id, country_geo_entity_id) VALUES (?, ?)", visitId, countryId)
        }
    }

    @Transactional(readOnly = true)
    private fun manualCountryMarkingAllowed(userId: UUID): Boolean = jdbc.query(
        "SELECT allow_manual_country_marking FROM user_country_counting_options WHERE user_id = ?",
        { rs, _ -> rs.getBoolean(1) }, userId
    ).firstOrNull() ?: false

    fun list(userId: UUID): List<VisitEpisode> = jdbc.query(
        "$VISIBLE_VISIT_EPISODES ORDER BY starts_on DESC NULLS LAST, created_at DESC",
        { rs, _ -> mapEpisode(rs) }, userId
    )

    @Transactional(readOnly = true)
    fun listWithNames(userId: UUID, languageTag: String): List<NamedVisitEpisode> {
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        return jdbc.query(
            """WITH owned_episodes AS MATERIALIZED ($VISIBLE_VISIT_EPISODES),
                    place_names AS MATERIALIZED (
                        SELECT e.id, $LOCALIZED_PLACE_NAME AS place_name
                          FROM (SELECT DISTINCT geo_entity_id FROM owned_episodes) owned_places
                          JOIN geo_entity e ON e.id = owned_places.geo_entity_id
                    )
                SELECT owned_episodes.*, COALESCE(place_names.place_name, 'Unknown place') AS place_name
                  FROM owned_episodes
                  LEFT JOIN place_names ON place_names.id = owned_episodes.geo_entity_id
                 ORDER BY owned_episodes.starts_on DESC NULLS LAST, owned_episodes.created_at DESC""".trimIndent(),
            { rs, _ -> NamedVisitEpisode(mapEpisode(rs), rs.getString("place_name")) },
            userId, language.exactTag, language.baseTag, language.exactTag, language.baseTag
        )
    }

    @Transactional(readOnly = true)
    fun placeName(geoEntityId: UUID, languageTag: String = "en"): String {
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        return jdbc.query(
            "SELECT $LOCALIZED_PLACE_NAME FROM geo_entity e WHERE e.id = ?",
            { rs, _ -> rs.getString(1) }, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, geoEntityId
        ).firstOrNull() ?: "Unknown place"
    }

    @Transactional(readOnly = true)
    fun findOne(userId: UUID, id: UUID): VisitEpisode = jdbc.query(
        """SELECT id, activity_id, geo_entity_id, date_precision, starts_on, ends_on, stay_group_id,
                  parent_episode_id, source, notes, row_version, date_semantics,
                  time_meta::text AS time_meta, provenance_kind, provenance_detail::text AS provenance_detail,
                  journey_id, order_rank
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

    private fun mergedPrecision(current: VisitDatePrecision, start: LocalDate?, end: LocalDate?): VisitDatePrecision = when {
        start == null || end == null -> VisitDatePrecision.UNKNOWN
        current == VisitDatePrecision.YEAR && start.monthValue == 1 && start.dayOfMonth == 1 &&
            end.year == start.year && end.monthValue == 12 && end.dayOfMonth == 31 -> VisitDatePrecision.YEAR
        current == VisitDatePrecision.MONTH && start.year == end.year && start.month == end.month &&
            start.dayOfMonth == 1 && end.dayOfMonth == start.lengthOfMonth() -> VisitDatePrecision.MONTH
        start == end -> VisitDatePrecision.EXACT_DAY
        else -> VisitDatePrecision.DATE_RANGE
    }

    private fun createGpsAutomatic(userId: UUID, command: CreateVisitCommand): VisitEpisode {
        val receipt = requireNotNull(command.autoVisitReceipt) { "GPS_AUTOMATIC visits require a coordinate-free receipt" }
        require(command.precision == VisitDatePrecision.EXACT_DAY) { "GPS_AUTOMATIC visits use EXACT_DAY precision" }
        timelineLock.lockIfExists(userId)
        autoVisits.findVisitIdByDetection(userId, receipt.detectionId)?.let { return findOne(userId, it) }
        if (autoVisits.suppressionBlocks(userId, command.geoEntityId)) {
            throw ConflictException("Automatic visits to this place are suppressed until you reset them in settings.")
        }
        autoVisits.validateReceipt(userId, command.geoEntityId, receipt)
        val day = receipt.localDate
        when (val existingSource = liveVisitSource(userId, command.geoEntityId)) {
            VisitSource.MANUAL_USER ->
                throw ConflictException("A manual visit to this place already exists. Automatic detection cannot replace it.")
            null -> Unit
            else -> throw ConflictException("This place is already in your history. Nothing was changed.")
        }
        val created = createDirect(
            userId,
            command.copy(
                source = VisitSource.GPS_AUTOMATIC,
                precision = VisitDatePrecision.EXACT_DAY,
                startsOn = day,
                endsOn = day,
                autoVisitReceipt = null,
            )
        )
        autoVisits.persistReceipt(userId, created.id, command.geoEntityId, receipt)
        // Receipt validation admits only AUTO attractions. The recorder supplies server processing time.
        liveMoments.record(
            LiveMomentRecordEvent(
                userId = userId,
                kind = LiveMomentKind.AT_ATTRACTION,
                origin = LiveOrigin.AUTO_VISIT_CONFIRMED,
                placeEntityId = created.geoEntityId,
                sourceRef = created.id.toString(),
                occurredAt = receipt.lastFixAt,
                observedAt = receipt.deviceCreatedAt,
                confidence = LiveConfidence.AUTO,
                // The visit belongs to its first inside fix; announcement deduplication
                // belongs to the actual qualifying occurrence, even across midnight.
                localDate = receipt.lastFixAt.atZone(ZoneId.of(receipt.zoneId)).toLocalDate(),
                zoneId = ZoneId.of(receipt.zoneId),
            ),
        )
        return findOne(userId, created.id)
    }

    private fun liveVisitSource(userId: UUID, geoEntityId: UUID): VisitSource? = jdbc.query(
        """SELECT v.source FROM visit_episode v
             WHERE v.user_id = ? AND v.geo_entity_id = ? AND v.source <> 'DERIVED_PROPAGATION'
               AND EXISTS (SELECT 1 FROM activity a WHERE a.id = v.activity_id AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED')
             ORDER BY v.created_at, v.id LIMIT 1""".trimIndent(),
        { rs, _ -> VisitSource.valueOf(rs.getString(1)) },
        userId, geoEntityId,
    ).firstOrNull()

    private fun mapEpisode(rs: java.sql.ResultSet): VisitEpisode {
        val precision = VisitDatePrecision.valueOf(rs.getString("date_precision"))
        return VisitEpisode(
            id = rs.getObject("id", UUID::class.java),
            activityId = rs.getObject("activity_id", UUID::class.java),
            geoEntityId = rs.getObject("geo_entity_id", UUID::class.java),
            precision = precision,
            startsOn = rs.getDate("starts_on")?.toLocalDate(),
            endsOn = rs.getDate("ends_on")?.toLocalDate(),
            stayGroupId = rs.getObject("stay_group_id", UUID::class.java),
            parentEpisodeId = rs.getObject("parent_episode_id", UUID::class.java),
            source = VisitSource.valueOf(rs.getString("source")),
            notes = rs.getString("notes"),
            rowVersion = rs.getLong("row_version"),
            dateSemantics = rs.getString("date_semantics")?.let { VisitDateSemantics.valueOf(it) } ?: VisitEpisode.defaultSemantics(precision),
            timeMetaJson = rs.getString("time_meta"),
            provenanceKind = rs.getString("provenance_kind") ?: "MANUAL",
            provenanceDetailJson = rs.getString("provenance_detail"),
            journeyId = rs.getObject("journey_id", UUID::class.java),
            orderRank = rs.getObject("order_rank")?.let { (it as Number).toInt() }
        )
    }

    private companion object {
        const val MAX_COUNTRY_SIDES = 8
    }
}
