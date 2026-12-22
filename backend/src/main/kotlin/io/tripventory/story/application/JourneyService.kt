package io.tripventory.story.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.common.regionalFlagEmoji
import io.tripventory.shared.api.SavedJourneyDto
import io.tripventory.shared.api.SavedJourneyMemberDto
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryOrderEdgeDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.UpdateJourneyRequestDto
import io.tripventory.shared.domain.story.OrderEdge
import io.tripventory.shared.domain.story.OrderGraph
import io.tripventory.shared.domain.story.OrderValidationResult
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.util.UUID

/**
 * First-class optional journey grouping (OD-63):
 * - No mandatory parent for existing activities.
 * - Soft-delete distinguishes removing only the journey grouping vs. also deleting activities created by the journey;
 *   pre-existing linked activities (`created_by_journey = false`) are NEVER deleted with the journey.
 * - Supports partial ordering validation via [OrderGraph] (cycles rejected gracefully).
 */
@Service
class JourneyService(
    private val jdbc: JdbcTemplate,
    private val timelineLock: UserTimelineLock,
    private val objectMapper: ObjectMapper
) {
    @Transactional(readOnly = true)
    fun list(userId: UUID): List<SavedJourneyDto> {
        val ids = jdbc.query(
            """SELECT j.id FROM travel_journey j
                 JOIN activity a ON a.id = j.activity_id AND a.user_id = j.user_id
                WHERE j.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                ORDER BY j.starts_on DESC NULLS LAST, j.created_at DESC""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, userId
        )
        return ids.map { get(userId, it) }
    }

    @Transactional(readOnly = true)
    fun get(userId: UUID, journeyId: UUID): SavedJourneyDto {
        val header = jdbc.query(
            """SELECT j.id, j.activity_id, j.title, j.title_is_custom, j.date_precision, j.date_semantics,
                      j.starts_on, j.ends_on, j.time_meta::text AS time_meta, j.order_mode,
                      j.origin_geo_entity_id, j.origin_raw_label, j.origin_source, j.origin_reason,
                      j.return_geo_entity_id, j.return_raw_label, j.return_source,
                      j.notes, j.source, j.row_version
                 FROM travel_journey j
                 JOIN activity a ON a.id = j.activity_id AND a.user_id = j.user_id
                WHERE j.user_id = ? AND j.id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
            { rs, _ ->
                val meta = rs.getString("time_meta")?.let { runCatching { objectMapper.readTree(it) }.getOrNull() }
                SavedJourneyDto(
                    id = rs.getObject("id", UUID::class.java).toString(),
                    activityId = rs.getObject("activity_id", UUID::class.java).toString(),
                    title = rs.getString("title"),
                    titleIsCustom = rs.getBoolean("title_is_custom"),
                    time = StoryTimeDto(
                        precision = rs.getString("date_precision"),
                        semantics = rs.getString("date_semantics"),
                        startsOn = rs.getDate("starts_on")?.toLocalDate()?.toString(),
                        endsOn = rs.getDate("ends_on")?.toLocalDate()?.toString(),
                        season = meta?.path("season")?.takeIf { it.isString }?.asString(),
                        hemisphere = meta?.path("hemisphere")?.takeIf { it.isString }?.asString(),
                        decade = meta?.path("decade")?.takeIf { it.isNumber }?.asInt(),
                        ageYears = meta?.path("ageYears")?.takeIf { it.isNumber }?.asInt(),
                        openEndDirection = meta?.path("openEndDirection")?.takeIf { it.isString }?.asString(),
                        rawExpression = meta?.path("rawExpression")?.takeIf { it.isString }?.asString(),
                        resolutionNote = meta?.path("resolutionNote")?.takeIf { it.isString }?.asString(),
                        approximate = meta?.path("approximate")?.asBoolean(false) ?: false
                    ),
                    orderMode = rs.getString("order_mode"),
                    originGeoEntityId = rs.getObject("origin_geo_entity_id", UUID::class.java)?.toString(),
                    originLabel = rs.getString("origin_raw_label"),
                    originSource = rs.getString("origin_source"),
                    originReason = rs.getString("origin_reason"),
                    returnGeoEntityId = rs.getObject("return_geo_entity_id", UUID::class.java)?.toString(),
                    returnLabel = rs.getString("return_raw_label"),
                    returnSource = rs.getString("return_source"),
                    notes = rs.getString("notes"),
                    source = rs.getString("source"),
                    rowVersion = rs.getLong("row_version")
                )
            }, userId, journeyId
        ).firstOrNull() ?: throw NotFoundException("Journey was not found")

        val members = jdbc.query(
            """SELECT m.id AS member_id, m.activity_id, m.member_kind, m.group_label, m.order_rank, m.created_by_journey,
                      v.geo_entity_id, v.date_precision, v.date_semantics, v.starts_on, v.ends_on,
                      v.time_meta::text AS time_meta, v.notes, v.provenance_detail::text AS prov,
                      g.canonical_name, g.entity_type,
                      (SELECT ST_Y(ST_PointOnSurface(gg.geom)) FROM geo_entity_geometry gg WHERE gg.geo_entity_id = g.id AND gg.geometry_role = 'PRIMARY' LIMIT 1) AS lat,
                      (SELECT ST_X(ST_PointOnSurface(gg.geom)) FROM geo_entity_geometry gg WHERE gg.geo_entity_id = g.id AND gg.geometry_role = 'PRIMARY' LIMIT 1) AS lon,
                      (SELECT t.iso_3166_1_alpha2 FROM geo_entity_relationship r
                         JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                        WHERE r.child_geo_entity_id = g.id AND t.iso_3166_1_alpha2 IS NOT NULL LIMIT 1) AS country_code,
                      (SELECT p.canonical_name FROM geo_entity_relationship r
                         JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                        WHERE r.child_geo_entity_id = g.id AND p.entity_type = 'TERRITORIAL_UNIT' LIMIT 1) AS country_name,
                      (SELECT e.external_id FROM geo_entity_external_id e
                        WHERE e.geo_entity_id = g.id AND e.source_code = 'TRIPVENTORY_CURATED_SIGHT' LIMIT 1) AS art_slug
                 FROM travel_journey_member m
                 JOIN activity a ON a.id = m.activity_id AND a.user_id = m.user_id
                 LEFT JOIN visit_episode v ON v.activity_id = m.activity_id AND v.user_id = m.user_id
                 LEFT JOIN geo_entity g ON g.id = v.geo_entity_id
                WHERE m.user_id = ? AND m.journey_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                ORDER BY m.order_rank NULLS LAST, m.created_at, m.id""".trimIndent(),
            { rs, _ ->
                val kind = rs.getString("member_kind")
                val code = rs.getString("country_code")
                val prov = rs.getString("prov")?.let { runCatching { objectMapper.readTree(it) }.getOrNull() }
                val meta = rs.getString("time_meta")?.let { runCatching { objectMapper.readTree(it) }.getOrNull() }
                val displayName = rs.getString("canonical_name") ?: when (kind) {
                    "FLIGHT" -> "Flight"
                    "ROAD_TRIP" -> "Trip"
                    else -> "Place"
                }
                SavedJourneyMemberDto(
                    memberId = rs.getObject("member_id", UUID::class.java).toString(),
                    activityId = rs.getObject("activity_id", UUID::class.java).toString(),
                    memberKind = kind,
                    geoEntityId = rs.getObject("geo_entity_id", UUID::class.java)?.toString(),
                    displayName = displayName,
                    entityType = rs.getString("entity_type"),
                    countryName = rs.getString("country_name"),
                    countryCode = code,
                    flagEmoji = regionalFlagEmoji(code),
                    time = StoryTimeDto(
                        precision = rs.getString("date_precision") ?: "UNKNOWN",
                        semantics = rs.getString("date_semantics") ?: "UNSPECIFIED",
                        startsOn = rs.getDate("starts_on")?.toLocalDate()?.toString(),
                        endsOn = rs.getDate("ends_on")?.toLocalDate()?.toString(),
                        rawExpression = meta?.path("rawExpression")?.takeIf { it.isString }?.asString(),
                        resolutionNote = meta?.path("resolutionNote")?.takeIf { it.isString }?.asString(),
                        ageYears = meta?.path("ageYears")?.takeIf { it.isNumber }?.asInt(),
                        approximate = meta?.path("approximate")?.asBoolean(false) ?: false,
                        inheritedFromJourney = meta?.path("inheritedFromJourney")?.asBoolean(false) ?: false
                    ),
                    orderRank = rs.getObject("order_rank")?.let { (it as Number).toInt() },
                    groupLabel = rs.getString("group_label"),
                    createdByJourney = rs.getBoolean("created_by_journey"),
                    rawMention = prov?.path("rawMention")?.takeIf { it.isString }?.asString(),
                    notes = rs.getString("notes"),
                    latitude = rs.getObject("lat")?.let { (it as Number).toDouble() },
                    longitude = rs.getObject("lon")?.let { (it as Number).toDouble() },
                    artSlug = rs.getString("art_slug")
                )
            }, userId, journeyId
        )

        val legs = jdbc.query(
            """SELECT id, travel_mode, direction, origin_geo_entity_id, origin_raw_label, origin_inferred,
                      origin_source, origin_reason, destination_geo_entity_id, destination_raw_label,
                      destination_inferred, destination_source, after_member_group, before_member_group,
                      order_rank, notes
                 FROM travel_journey_leg WHERE user_id = ? AND journey_id = ?
                ORDER BY order_rank NULLS LAST, created_at, id""".trimIndent(),
            { rs, _ ->
                StoryLegDraftDto(
                    clientKey = rs.getObject("id", UUID::class.java).toString(),
                    travelMode = rs.getString("travel_mode"),
                    direction = rs.getString("direction"),
                    originGeoEntityId = rs.getObject("origin_geo_entity_id", UUID::class.java)?.toString(),
                    originLabel = rs.getString("origin_raw_label"),
                    originInferred = rs.getBoolean("origin_inferred"),
                    originSource = rs.getString("origin_source"),
                    originReason = rs.getString("origin_reason"),
                    destinationGeoEntityId = rs.getObject("destination_geo_entity_id", UUID::class.java)?.toString(),
                    destinationLabel = rs.getString("destination_raw_label"),
                    destinationInferred = rs.getBoolean("destination_inferred"),
                    destinationSource = rs.getString("destination_source"),
                    afterMemberGroup = rs.getString("after_member_group"),
                    beforeMemberGroup = rs.getString("before_member_group"),
                    orderRank = rs.getObject("order_rank")?.let { (it as Number).toInt() },
                    notes = rs.getString("notes")
                )
            }, userId, journeyId
        )

        val edges = jdbc.query(
            "SELECT before_node_id, after_node_id FROM travel_journey_order_edge WHERE user_id = ? AND journey_id = ?",
            { rs, _ ->
                StoryOrderEdgeDto(
                    beforeKey = rs.getObject("before_node_id", UUID::class.java).toString(),
                    afterKey = rs.getObject("after_node_id", UUID::class.java).toString()
                )
            }, userId, journeyId
        )

        val flags = members.mapNotNull { it.flagEmoji }.distinct()
        val countries = members.mapNotNull { it.countryName }.distinct().sorted()
        return header.copy(
            members = members,
            legs = legs,
            orderEdges = edges,
            countryFlags = flags,
            countryNames = countries
        )
    }

    @Transactional
    fun update(userId: UUID, journeyId: UUID, request: UpdateJourneyRequestDto): SavedJourneyDto {
        timelineLock.lockIfExists(userId)
        val current = get(userId, journeyId)
        if (current.rowVersion != request.rowVersion) {
            throw ConflictException("This journey was changed elsewhere. Reload it and try again.")
        }
        val memberIds = current.members.map { it.memberId }
        val legIds = current.legs.map { it.clientKey }
        val allNodes = (memberIds + legIds).toSet()
        if (request.orderEdges.isNotEmpty()) {
            val validation = OrderGraph.validate(
                allNodes,
                request.orderEdges.map { OrderEdge(it.beforeKey, it.afterKey) }
            )
            if (validation is OrderValidationResult.CycleDetected) {
                throw IllegalArgumentException("The requested order contains a contradiction (cycle). Remove the conflicting link and try again.")
            }
        }
        val nextTitle = request.title?.trim()?.takeIf { it.isNotEmpty() }?.take(160) ?: current.title
        val nextCustom = if (request.title != null) !request.title.isNullOrBlank() else current.titleIsCustom
        val nextTime = request.time ?: current.time
        val nextOrderMode = request.orderMode?.uppercase()?.also {
            require(it in setOf("ORDERED", "PARTIAL", "UNORDERED")) { "Invalid order mode" }
        } ?: current.orderMode
        val nextNotes = request.notes?.take(4000) ?: current.notes
        val startsOn = nextTime.startsOn?.let(LocalDate::parse)
        val endsOn = nextTime.endsOn?.let(LocalDate::parse)
        require(startsOn == null || endsOn == null || !startsOn.isAfter(endsOn)) { "Journey start date must not be after end date" }
        val metaJson = objectMapper.writeValueAsString(
            mapOf(
                "season" to nextTime.season,
                "hemisphere" to nextTime.hemisphere,
                "decade" to nextTime.decade,
                "ageYears" to nextTime.ageYears,
                "openEndDirection" to nextTime.openEndDirection,
                "rawExpression" to nextTime.rawExpression,
                "resolutionNote" to nextTime.resolutionNote,
                "approximate" to nextTime.approximate
            ).filterValues { it != null }
        )
        jdbc.update(
            """UPDATE travel_journey SET title = ?, title_is_custom = ?, date_precision = ?, date_semantics = ?,
                      starts_on = ?, ends_on = ?, time_meta = ?::jsonb, order_mode = ?, notes = ?,
                      origin_geo_entity_id = ?, origin_raw_label = ?, origin_source = ?,
                      return_geo_entity_id = ?, return_raw_label = ?, return_source = ?,
                      row_version = row_version + 1, updated_at = now()
                WHERE id = ? AND user_id = ?""".trimIndent(),
            nextTitle, nextCustom, nextTime.precision, nextTime.semantics,
            startsOn, endsOn, metaJson, nextOrderMode, nextNotes,
            (request.originGeoEntityId ?: current.originGeoEntityId)?.let(UUID::fromString),
            request.originLabel ?: current.originLabel,
            request.originSource ?: current.originSource,
            (request.returnGeoEntityId ?: current.returnGeoEntityId)?.let(UUID::fromString),
            request.returnLabel ?: current.returnLabel,
            request.returnSource ?: current.returnSource,
            journeyId, userId
        )
        if (request.orderEdges.isNotEmpty() || request.orderMode == "UNORDERED") {
            jdbc.update("DELETE FROM travel_journey_order_edge WHERE user_id = ? AND journey_id = ?", userId, journeyId)
            request.orderEdges.forEach { edge ->
                val b = UUID.fromString(edge.beforeKey)
                val a = UUID.fromString(edge.afterKey)
                if (edge.beforeKey in allNodes && edge.afterKey in allNodes && b != a) {
                    jdbc.update(
                        """INSERT INTO travel_journey_order_edge(id, journey_id, user_id, before_node_id, after_node_id)
                           VALUES (?, ?, ?, ?, ?) ON CONFLICT DO NOTHING""".trimIndent(),
                        UUID.randomUUID(), journeyId, userId, b, a
                    )
                }
            }
        }
        return get(userId, journeyId)
    }

    /**
     * Soft-deletes the journey group. When [deleteCreatedActivities] is true, also soft-deletes activities
     * where `created_by_journey = TRUE`; pre-existing referenced activities (`created_by_journey = FALSE`)
     * are NEVER deleted with the journey.
     */
    @Transactional
    fun softDelete(userId: UUID, journeyId: UUID, deleteCreatedActivities: Boolean) {
        timelineLock.lockIfExists(userId)
        val activityId = jdbc.query(
            """SELECT j.activity_id FROM travel_journey j
                 JOIN activity a ON a.id = j.activity_id AND a.user_id = j.user_id
                WHERE j.id = ? AND j.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, journeyId, userId
        ).firstOrNull() ?: throw NotFoundException("Journey was not found")

        jdbc.update(
            """UPDATE activity SET status_before_delete = status, status = 'SOFT_DELETED', deleted_at = now(),
                      updated_at = now(), row_version = row_version + 1
                WHERE id = ? AND user_id = ?""".trimIndent(),
            activityId, userId
        )
        if (deleteCreatedActivities) {
            jdbc.update(
                """UPDATE activity a SET status_before_delete = a.status, status = 'SOFT_DELETED', deleted_at = now(),
                          updated_at = now(), row_version = a.row_version + 1
                    WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                      AND EXISTS (SELECT 1 FROM travel_journey_member m
                                   WHERE m.journey_id = ? AND m.user_id = ?
                                     AND m.activity_id = a.id AND m.created_by_journey = TRUE)""".trimIndent(),
                userId, journeyId, userId
            )
        }
    }

    /** Restores a soft-deleted journey and optionally the activities originally created with it. */
    @Transactional
    fun restore(userId: UUID, journeyId: UUID, restoreCreatedActivities: Boolean = true): SavedJourneyDto {
        timelineLock.lockIfExists(userId)
        val activityId = jdbc.query(
            """SELECT j.activity_id FROM travel_journey j
                 JOIN activity a ON a.id = j.activity_id AND a.user_id = j.user_id
                WHERE j.id = ? AND j.user_id = ? AND (a.deleted_at IS NOT NULL OR a.status = 'SOFT_DELETED')""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, journeyId, userId
        ).firstOrNull() ?: throw NotFoundException("Deleted journey was not found")

        jdbc.update(
            """UPDATE activity SET status = COALESCE(status_before_delete, 'COMPLETED'), status_before_delete = NULL,
                      deleted_at = NULL, updated_at = now(), row_version = row_version + 1
                WHERE id = ? AND user_id = ?""".trimIndent(),
            activityId, userId
        )
        if (restoreCreatedActivities) {
            jdbc.update(
                """UPDATE activity a SET status = COALESCE(a.status_before_delete, 'COMPLETED'),
                          status_before_delete = NULL, deleted_at = NULL, updated_at = now(), row_version = a.row_version + 1
                    WHERE a.user_id = ? AND (a.deleted_at IS NOT NULL OR a.status = 'SOFT_DELETED')
                      AND EXISTS (SELECT 1 FROM travel_journey_member m
                                   WHERE m.journey_id = ? AND m.user_id = ?
                                     AND m.activity_id = a.id AND m.created_by_journey = TRUE)""".trimIndent(),
                userId, journeyId, userId
            )
        }
        return get(userId, journeyId)
    }
}
