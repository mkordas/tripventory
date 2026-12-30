package io.tripventory.story.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.common.regionalFlagEmoji
import io.tripventory.geography.infrastructure.jdbc.placeArtKeySql
import io.tripventory.shared.api.SavedJourneyDto
import io.tripventory.shared.api.SavedJourneyMemberDto
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryOrderEdgeDto
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.api.UpdateJourneyRequestDto
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.domain.story.OrderEdge
import io.tripventory.shared.domain.story.OrderGraph
import io.tripventory.shared.domain.story.OrderValidationResult
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitDateRange
import io.tripventory.visits.domain.VisitDateSemantics
import io.tripventory.visits.domain.VisitSource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/**
 * First-class optional journey grouping (OD-63, §10):
 * - No mandatory parent for existing activities.
 * - Reuses canonical [placeArtKeySql] and `geo_entity_geometry` coordinates for map anchors.
 * - Supports full post-save editing: explicit field clearing, label-change re-resolution (zero stale IDs),
 *   persisted transport leg edits, `ORDERED` member `order_rank` updates, adding visits, removing members
 *   without deleting pre-existing activities, optimistic `rowVersion` locking, and soft-delete/restore.
 */
@Service
class JourneyService(
    private val jdbc: JdbcTemplate,
    private val timelineLock: UserTimelineLock,
    private val objectMapper: ObjectMapper,
    private val resolver: JdbcPlaceCandidateResolver,
    private val visits: VisitEpisodeService
) {
    @Transactional(readOnly = true)
    fun list(userId: UUID): List<SavedJourneyDto> {
        val headers = loadHeaders(userId, journeyIds = null)
        if (headers.isEmpty()) return emptyList()
        val ids = headers.map { UUID.fromString(it.id) }
        val membersByJourney = loadMembersByJourney(userId, ids)
        val legsByJourney = loadLegsByJourney(userId, ids)
        val edgesByJourney = loadEdgesByJourney(userId, ids)
        return headers.map { header ->
            val id = UUID.fromString(header.id)
            assembleJourney(
                header,
                membersByJourney[id].orEmpty(),
                legsByJourney[id].orEmpty(),
                edgesByJourney[id].orEmpty()
            )
        }
    }

    @Transactional(readOnly = true)
    fun get(userId: UUID, journeyId: UUID): SavedJourneyDto {
        val header = loadHeaders(userId, listOf(journeyId)).firstOrNull()
            ?: throw NotFoundException("Journey was not found")
        val ids = listOf(journeyId)
        val members = loadMembersByJourney(userId, ids)[journeyId].orEmpty()
        val legs = loadLegsByJourney(userId, ids)[journeyId].orEmpty()
        val edges = loadEdgesByJourney(userId, ids)[journeyId].orEmpty()
        return assembleJourney(header, members, legs, edges)
    }

    private fun loadHeaders(userId: UUID, journeyIds: List<UUID>?): List<SavedJourneyDto> {
        val filterClause = if (journeyIds != null) "AND j.id = ANY(?::uuid[])" else ""
        val sql = """SELECT j.id, j.activity_id, j.title, j.title_is_custom, j.date_precision, j.date_semantics,
                      j.starts_on, j.ends_on, j.time_meta::text AS time_meta, j.order_mode,
                      j.origin_geo_entity_id, j.origin_raw_label, j.origin_source, j.origin_reason,
                      (SELECT ST_Y(ST_PointOnSurface(gg.geom)) FROM geo_entity_geometry gg WHERE gg.geo_entity_id = j.origin_geo_entity_id AND gg.geometry_role = 'PRIMARY' LIMIT 1) AS origin_lat,
                      (SELECT ST_X(ST_PointOnSurface(gg.geom)) FROM geo_entity_geometry gg WHERE gg.geo_entity_id = j.origin_geo_entity_id AND gg.geometry_role = 'PRIMARY' LIMIT 1) AS origin_lon,
                      j.return_geo_entity_id, j.return_raw_label, j.return_source,
                      (SELECT ST_Y(ST_PointOnSurface(gg.geom)) FROM geo_entity_geometry gg WHERE gg.geo_entity_id = j.return_geo_entity_id AND gg.geometry_role = 'PRIMARY' LIMIT 1) AS return_lat,
                      (SELECT ST_X(ST_PointOnSurface(gg.geom)) FROM geo_entity_geometry gg WHERE gg.geo_entity_id = j.return_geo_entity_id AND gg.geometry_role = 'PRIMARY' LIMIT 1) AS return_lon,
                      j.notes, j.source, j.row_version
                 FROM travel_journey j
                 JOIN activity a ON a.id = j.activity_id AND a.user_id = j.user_id
                WHERE j.user_id = ? $filterClause AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                ORDER BY j.starts_on DESC NULLS LAST, j.created_at DESC""".trimIndent()
        val params = if (journeyIds != null) arrayOf<Any>(userId, journeyIds.toTypedArray()) else arrayOf<Any>(userId)
        return jdbc.query(sql, { rs, _ ->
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
                originLatitude = rs.getObject("origin_lat")?.let { (it as Number).toDouble() },
                originLongitude = rs.getObject("origin_lon")?.let { (it as Number).toDouble() },
                returnGeoEntityId = rs.getObject("return_geo_entity_id", UUID::class.java)?.toString(),
                returnLabel = rs.getString("return_raw_label"),
                returnSource = rs.getString("return_source"),
                returnLatitude = rs.getObject("return_lat")?.let { (it as Number).toDouble() },
                returnLongitude = rs.getObject("return_lon")?.let { (it as Number).toDouble() },
                notes = rs.getString("notes"),
                source = rs.getString("source"),
                rowVersion = rs.getLong("row_version")
            )
        }, *params)
    }

    private fun loadMembersByJourney(userId: UUID, journeyIds: List<UUID>): Map<UUID, List<SavedJourneyMemberDto>> {
        if (journeyIds.isEmpty()) return emptyMap()
        val artSql = placeArtKeySql("g.id", "pd.unesco_ref")
        val rows = jdbc.query(
            """SELECT m.journey_id, m.id AS member_id, m.activity_id, m.member_kind, m.group_label, m.order_rank, m.created_by_journey,
                      v.geo_entity_id, v.date_precision, v.date_semantics, v.starts_on, v.ends_on,
                      v.time_meta::text AS time_meta, v.notes, v.provenance_detail::text AS prov,
                      g.canonical_name, g.entity_type,
                      f.flight_number, f.time_precision AS flight_precision,
                      f.scheduled_departure_date AS flight_dep_date, f.scheduled_arrival_date AS flight_arr_date,
                      f.departure_span_start AS flight_span_start, f.departure_span_end AS flight_span_end,
                      f.scheduled_departure_at AS flight_dep_at,
                      orig_ap.current_iata_code AS flight_origin_iata, dest_ap.current_iata_code AS flight_dest_iata,
                      rt.title AS road_trip_title, rt.date_precision AS road_trip_precision,
                      rt.date_semantics AS road_trip_semantics, rt.starts_on AS road_trip_starts_on,
                      rt.ends_on AS road_trip_ends_on, rt.notes AS road_trip_notes,
                      (SELECT ST_Y(ST_PointOnSurface(gg.geom)) FROM geo_entity_geometry gg WHERE gg.geo_entity_id = g.id AND gg.geometry_role = 'PRIMARY' LIMIT 1) AS lat,
                      (SELECT ST_X(ST_PointOnSurface(gg.geom)) FROM geo_entity_geometry gg WHERE gg.geo_entity_id = g.id AND gg.geometry_role = 'PRIMARY' LIMIT 1) AS lon,
                      (SELECT t.iso_3166_1_alpha2 FROM geo_entity_relationship r
                         JOIN territorial_unit_detail t ON t.geo_entity_id = r.parent_geo_entity_id
                        WHERE r.child_geo_entity_id = g.id AND t.iso_3166_1_alpha2 IS NOT NULL
                        ORDER BY r.parent_geo_entity_id LIMIT 1) AS country_code,
                      (SELECT p.canonical_name FROM geo_entity_relationship r
                         JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                        WHERE r.child_geo_entity_id = g.id AND p.entity_type = 'TERRITORIAL_UNIT'
                        ORDER BY r.parent_geo_entity_id LIMIT 1) AS country_name,
                      ($artSql) AS art_slug
                 FROM travel_journey_member m
                 JOIN activity a ON a.id = m.activity_id AND a.user_id = m.user_id
                 LEFT JOIN visit_episode v ON v.activity_id = m.activity_id AND v.user_id = m.user_id
                 LEFT JOIN geo_entity g ON g.id = v.geo_entity_id
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = g.id
                 LEFT JOIN flight_activity f ON f.activity_id = m.activity_id AND f.user_id = m.user_id
                 LEFT JOIN airport_detail orig_ap ON orig_ap.geo_entity_id = f.origin_airport_id
                 LEFT JOIN airport_detail dest_ap ON dest_ap.geo_entity_id = f.destination_airport_id
                 LEFT JOIN road_trip_entry rt ON rt.activity_id = m.activity_id AND rt.user_id = m.user_id
                WHERE m.user_id = ? AND m.journey_id = ANY(?::uuid[]) AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                ORDER BY m.journey_id, m.order_rank NULLS LAST, m.created_at, m.id""".trimIndent(),
            { rs, _ ->
                val jId = rs.getObject("journey_id", UUID::class.java)
                val kind = rs.getString("member_kind")
                val code = rs.getString("country_code")
                val prov = rs.getString("prov")?.let { runCatching { objectMapper.readTree(it) }.getOrNull() }
                val meta = rs.getString("time_meta")?.let { runCatching { objectMapper.readTree(it) }.getOrNull() }
                val displayName = rs.getString("canonical_name") ?: when (kind) {
                    "FLIGHT" -> formatFlightTitle(
                        rs.getString("flight_number"),
                        rs.getString("flight_origin_iata"),
                        rs.getString("flight_dest_iata")
                    )
                    "ROAD_TRIP" -> rs.getString("road_trip_title")?.takeIf { it.isNotBlank() } ?: "Trip"
                    else -> "Place"
                }
                val memberTime = when {
                    rs.getString("date_precision") != null -> StoryTimeDto(
                        precision = rs.getString("date_precision") ?: "UNKNOWN",
                        semantics = rs.getString("date_semantics") ?: "UNSPECIFIED",
                        startsOn = rs.getDate("starts_on")?.toLocalDate()?.toString(),
                        endsOn = rs.getDate("ends_on")?.toLocalDate()?.toString(),
                        rawExpression = meta?.path("rawExpression")?.takeIf { it.isString }?.asString(),
                        resolutionNote = meta?.path("resolutionNote")?.takeIf { it.isString }?.asString(),
                        ageYears = meta?.path("ageYears")?.takeIf { it.isNumber }?.asInt(),
                        approximate = meta?.path("approximate")?.asBoolean(false) ?: false,
                        inheritedFromJourney = meta?.path("inheritedFromJourney")?.asBoolean(false) ?: false
                    )
                    kind == "FLIGHT" -> {
                        val fp = rs.getString("flight_precision")
                        val depDate = rs.getDate("flight_dep_date")?.toLocalDate()
                            ?: rs.getDate("flight_span_start")?.toLocalDate()
                            ?: rs.getTimestamp("flight_dep_at")?.toInstant()?.atZone(ZoneOffset.UTC)?.toLocalDate()
                        val arrDate = rs.getDate("flight_arr_date")?.toLocalDate()
                            ?: rs.getDate("flight_span_end")?.toLocalDate()
                            ?: depDate
                        val precision = when (fp) {
                            "MONTH" -> "MONTH"
                            "YEAR" -> "YEAR"
                            "DATE_ONLY", "EXACT_INSTANT" -> "EXACT_DAY"
                            else -> if (depDate != null) "EXACT_DAY" else "UNKNOWN"
                        }
                        val semantics = when (precision) {
                            "MONTH", "YEAR" -> "WINDOW"
                            "EXACT_DAY" -> "POINT"
                            else -> "UNSPECIFIED"
                        }
                        StoryTimeDto(
                            precision = precision,
                            semantics = semantics,
                            startsOn = depDate?.toString(),
                            endsOn = arrDate?.toString()
                        )
                    }
                    kind == "ROAD_TRIP" -> StoryTimeDto(
                        precision = rs.getString("road_trip_precision") ?: "UNKNOWN",
                        semantics = rs.getString("road_trip_semantics") ?: "UNSPECIFIED",
                        startsOn = rs.getDate("road_trip_starts_on")?.toLocalDate()?.toString(),
                        endsOn = rs.getDate("road_trip_ends_on")?.toLocalDate()?.toString()
                    )
                    else -> StoryTimeDto()
                }
                jId to SavedJourneyMemberDto(
                    memberId = rs.getObject("member_id", UUID::class.java).toString(),
                    activityId = rs.getObject("activity_id", UUID::class.java).toString(),
                    memberKind = kind,
                    geoEntityId = rs.getObject("geo_entity_id", UUID::class.java)?.toString(),
                    displayName = displayName,
                    entityType = rs.getString("entity_type"),
                    countryName = rs.getString("country_name"),
                    countryCode = code,
                    flagEmoji = regionalFlagEmoji(code),
                    time = memberTime,
                    orderRank = rs.getObject("order_rank")?.let { (it as Number).toInt() },
                    groupLabel = rs.getString("group_label"),
                    createdByJourney = rs.getBoolean("created_by_journey"),
                    rawMention = prov?.path("rawMention")?.takeIf { it.isString }?.asString(),
                    notes = rs.getString("notes") ?: rs.getString("road_trip_notes"),
                    latitude = rs.getObject("lat")?.let { (it as Number).toDouble() },
                    longitude = rs.getObject("lon")?.let { (it as Number).toDouble() },
                    artSlug = rs.getString("art_slug"),
                    mappedFromCityId = prov?.path("mappedFromCityId")?.takeIf { it.isString }?.asString()
                )
            }, userId, journeyIds.toTypedArray()
        )
        return rows.groupBy({ it.first }, { it.second })
    }

    private fun loadLegsByJourney(userId: UUID, journeyIds: List<UUID>): Map<UUID, List<StoryLegDraftDto>> {
        if (journeyIds.isEmpty()) return emptyMap()
        val rows = jdbc.query(
            """SELECT journey_id, id, travel_mode, direction, origin_geo_entity_id, origin_raw_label, origin_inferred,
                      origin_source, origin_reason, destination_geo_entity_id, destination_raw_label,
                      destination_inferred, destination_source, after_member_group, before_member_group,
                      order_rank, notes, time_meta, leg_dates
                 FROM travel_journey_leg WHERE user_id = ? AND journey_id = ANY(?::uuid[])
                ORDER BY journey_id, order_rank NULLS LAST, created_at, id""".trimIndent(),
            { rs, _ ->
                rs.getObject("journey_id", UUID::class.java) to StoryLegDraftDto(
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
                    notes = rs.getString("notes"),
                    time = rs.getString("time_meta")?.let { objectMapper.readValue(it, StoryTimeDto::class.java) }
                        ?: rs.getString("leg_dates")?.let {
                            objectMapper.readValue(it, io.tripventory.shared.api.StoryLegDatesDto::class.java).toCanonicalTime()
                        }
                )
            }, userId, journeyIds.toTypedArray()
        )
        return rows.groupBy({ it.first }, { it.second })
    }

    private fun loadEdgesByJourney(userId: UUID, journeyIds: List<UUID>): Map<UUID, List<StoryOrderEdgeDto>> {
        if (journeyIds.isEmpty()) return emptyMap()
        val rows = jdbc.query(
            "SELECT journey_id, before_node_id, after_node_id FROM travel_journey_order_edge WHERE user_id = ? AND journey_id = ANY(?::uuid[])",
            { rs, _ ->
                rs.getObject("journey_id", UUID::class.java) to StoryOrderEdgeDto(
                    beforeKey = rs.getObject("before_node_id", UUID::class.java).toString(),
                    afterKey = rs.getObject("after_node_id", UUID::class.java).toString()
                )
            }, userId, journeyIds.toTypedArray()
        )
        return rows.groupBy({ it.first }, { it.second })
    }

    private fun assembleJourney(
        header: SavedJourneyDto,
        members: List<SavedJourneyMemberDto>,
        legs: List<StoryLegDraftDto>,
        edges: List<StoryOrderEdgeDto>
    ): SavedJourneyDto {
        val sortedFlags = members
            .mapNotNull { m ->
                val flag = m.flagEmoji ?: return@mapNotNull null
                Triple(m.countryName ?: "", m.countryCode ?: "", flag)
            }
            .distinctBy { it.third }
            .sortedWith(compareBy({ it.first }, { it.second }, { it.third }))
            .map { it.third }
        return header.copy(
            members = members,
            legs = legs,
            orderEdges = edges,
            countryFlags = sortedFlags,
            countryNames = members.mapNotNull { it.countryName }.distinct().sorted()
        )
    }

    private fun formatFlightTitle(flightNumber: String?, originIata: String?, destIata: String?): String {
        val cleanNumber = flightNumber?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("UNSPECIFIED", ignoreCase = true) && !it.equals("UNKNOWN", ignoreCase = true)
        }
        val route = if (!originIata.isNullOrBlank() && !destIata.isNullOrBlank()) "$originIata → $destIata" else null
        return when {
            cleanNumber != null && route != null -> "$cleanNumber $route"
            route != null -> route
            cleanNumber != null -> cleanNumber
            else -> "Flight"
        }
    }

    @Transactional
    fun update(userId: UUID, journeyId: UUID, request: UpdateJourneyRequestDto): SavedJourneyDto {
        timelineLock.lockIfExists(userId)
        val current = get(userId, journeyId)
        if (current.rowVersion != request.rowVersion) {
            throw ConflictException("This journey was changed elsewhere. Reload it and try again.")
        }

        // Validate only newly supplied timing; editing another field must not rewrite older records.
        fun validateTime(time: StoryTimeDto) {
            VisitDateRange.normalize(VisitDatePrecision.valueOf(time.precision.uppercase()),
                time.startsOn?.let(LocalDate::parse), time.endsOn?.let(LocalDate::parse))
            VisitDateSemantics.valueOf(time.semantics.uppercase())
        }
        request.time?.let(::validateTime)
        request.legs?.forEach { leg -> leg.canonicalTime() }

        // Remove requested members first (soft-deleting only created_by_journey activities).
        if (request.removeMemberIds.isNotEmpty()) {
            val existingById = current.members.associateBy { it.memberId }
            request.removeMemberIds.distinct().forEach { midStr ->
                val member = existingById[midStr] ?: return@forEach
                val mid = UUID.fromString(midStr)
                jdbc.update("DELETE FROM travel_journey_order_edge WHERE user_id = ? AND journey_id = ? AND (before_node_id = ? OR after_node_id = ?)", userId, journeyId, mid, mid)
                jdbc.update("DELETE FROM travel_journey_member WHERE user_id = ? AND journey_id = ? AND id = ?", userId, journeyId, mid)
                if (member.createdByJourney) {
                    jdbc.update(
                        """UPDATE activity SET status_before_delete = status, status = 'SOFT_DELETED', deleted_at = now(),
                                  updated_at = now(), row_version = row_version + 1
                            WHERE id = ? AND user_id = ? AND deleted_at IS NULL""".trimIndent(),
                        UUID.fromString(member.activityId), userId
                    )
                }
            }
        }

        // Add any new visits as canonical VisitEpisodes linked to this journey.
        val nextTime = request.time ?: current.time
        val startsOn = if (nextTime.precision == "UNKNOWN") null else nextTime.startsOn?.let(LocalDate::parse)
        val endsOn = if (nextTime.precision == "UNKNOWN") null else nextTime.endsOn?.let(LocalDate::parse)
        require(startsOn == null || endsOn == null || !startsOn.isAfter(endsOn)) { "Journey start date must not be after end date" }
        val visitPrecision = runCatching { VisitDatePrecision.valueOf(nextTime.precision.uppercase()) }.getOrElse { VisitDatePrecision.UNKNOWN }
        val visitSemantics = if (visitPrecision == VisitDatePrecision.UNKNOWN) VisitDateSemantics.UNSPECIFIED else VisitDateSemantics.WINDOW
        request.addVisitGeoEntityIds.distinct().forEach { entityIdStr ->
            val entityId = UUID.fromString(entityIdStr)
            val created = visits.create(
                userId,
                CreateVisitCommand(
                    geoEntityId = entityId,
                    precision = visitPrecision,
                    startsOn = startsOn,
                    endsOn = endsOn,
                    source = VisitSource.TRAVEL_STORY,
                    allowRepeat = true,
                    dateSemantics = visitSemantics,
                    journeyId = journeyId
                )
            )
            jdbc.update(
                """INSERT INTO travel_journey_member(id, journey_id, user_id, activity_id, member_kind, created_by_journey)
                   VALUES (?, ?, ?, ?, 'VISIT', TRUE)""".trimIndent(),
                UUID.randomUUID(), journeyId, userId, created.activityId
            )
        }

        // Resolve origin/return explicitly: honor clear flags, and NEVER keep a stale geo ID after a textual label edit.
        val (originId, originLabel, originSource, originReason) = resolveEndpointUpdate(
            clear = request.clearOrigin,
            newGeoId = request.originGeoEntityId,
            newLabel = request.originLabel,
            newSource = request.originSource,
            currentGeoId = current.originGeoEntityId,
            currentLabel = current.originLabel,
            currentSource = current.originSource,
            currentReason = current.originReason
        )
        val (returnId, returnLabel, returnSource, _) = resolveEndpointUpdate(
            clear = request.clearReturn,
            newGeoId = request.returnGeoEntityId,
            newLabel = request.returnLabel,
            newSource = request.returnSource,
            currentGeoId = current.returnGeoEntityId,
            currentLabel = current.returnLabel,
            currentSource = current.returnSource,
            currentReason = null
        )

        val nextNotes = when {
            request.clearNotes -> null
            request.notes != null -> request.notes!!.trim().takeIf { it.isNotEmpty() }?.take(4000)
            else -> current.notes
        }
        val nextTitle = request.title?.trim()?.takeIf { it.isNotEmpty() }?.take(160) ?: current.title
        val nextCustom = if (request.title != null) !request.title.isNullOrBlank() else current.titleIsCustom
        val nextOrderMode = request.orderMode?.uppercase()?.also {
            require(it in setOf("ORDERED", "PARTIAL", "UNORDERED")) { "Invalid order mode" }
        } ?: current.orderMode

        // Update persisted transport legs when provided; never reuse arbitrary client-supplied UUIDs across users.
        val existingLegIds = current.legs.mapNotNull { runCatching { UUID.fromString(it.clientKey) }.getOrNull() }.toSet()
        val legKeyToId = mutableMapOf<String, UUID>()
        val usedLegIds = mutableSetOf<UUID>()
        val activeLegIds = if (request.legs != null) {
            jdbc.update("DELETE FROM travel_journey_leg WHERE user_id = ? AND journey_id = ?", userId, journeyId)
            request.legs!!.map { leg ->
                val candidateId = runCatching { UUID.fromString(leg.clientKey) }.getOrNull()
                val legId = if (candidateId != null && candidateId in existingLegIds && usedLegIds.add(candidateId)) {
                    candidateId
                } else {
                    UUID.randomUUID().also(usedLegIds::add)
                }
                legKeyToId[leg.clientKey] = legId
                val mode = TravelMode.fromStoryApi(leg.travelMode)
                val dir = leg.direction.uppercase().takeIf { it in VALID_DIRECTIONS } ?: "UNSPECIFIED"
                val clearLegOrigin = request.clearOrigin && dir == "OUTBOUND" &&
                    (leg.originInferred || leg.originSource in setOf("INFERRED_BASE", "SAVED_BASE"))
                jdbc.update(
                    """INSERT INTO travel_journey_leg(
                         id, journey_id, user_id, travel_mode, direction,
                         origin_geo_entity_id, origin_raw_label, origin_inferred, origin_source, origin_reason,
                         destination_geo_entity_id, destination_raw_label, destination_inferred, destination_source,
                         after_member_group, before_member_group, order_rank, notes, time_meta)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::jsonb)""".trimIndent(),
                    legId, journeyId, userId, mode.name, dir,
                    if (clearLegOrigin) null else leg.originGeoEntityId?.let(UUID::fromString),
                    if (clearLegOrigin) null else leg.originLabel?.take(200),
                    if (clearLegOrigin) false else leg.originInferred,
                    if (clearLegOrigin) "UNKNOWN" else leg.originSource.uppercase().takeIf { it in VALID_ORIGIN_SOURCES } ?: "UNKNOWN",
                    if (clearLegOrigin) null else leg.originReason?.take(240),
                    leg.destinationGeoEntityId?.let(UUID::fromString),
                    leg.destinationLabel?.take(200),
                    leg.destinationInferred,
                    leg.destinationSource.uppercase().takeIf { it in VALID_ORIGIN_SOURCES } ?: "UNKNOWN",
                    leg.afterMemberGroup?.take(80),
                    leg.beforeMemberGroup?.take(80),
                    leg.orderRank,
                    leg.notes?.take(1000), leg.canonicalTime()?.let { objectMapper.writeValueAsString(it) }
                )
                legId.toString()
            }
        } else current.legs.map { it.clientKey }

        // Persist explicit member order ranks for ORDERED journeys; clear ranks when switching back to UNORDERED.
        if (nextOrderMode == "UNORDERED") {
            jdbc.update("UPDATE travel_journey_member SET order_rank = NULL WHERE user_id = ? AND journey_id = ?", userId, journeyId)
        } else if (nextOrderMode == "ORDERED" && request.orderedMemberIds != null) {
            request.orderedMemberIds!!.forEachIndexed { idx, memberIdStr ->
                runCatching { UUID.fromString(memberIdStr) }.getOrNull()?.let { mid ->
                    jdbc.update(
                        "UPDATE travel_journey_member SET order_rank = ? WHERE user_id = ? AND journey_id = ? AND id = ?",
                        idx + 1, userId, journeyId, mid
                    )
                }
            }
        }

        val remainingMemberIds = jdbc.query(
            "SELECT id FROM travel_journey_member WHERE user_id = ? AND journey_id = ?",
            { rs, _ -> rs.getObject(1, UUID::class.java).toString() }, userId, journeyId
        )
        val allNodes = (remainingMemberIds + activeLegIds).toSet()
        val resolvedEdges = request.orderEdges.map { edge ->
            val before = legKeyToId[edge.beforeKey]?.toString() ?: edge.beforeKey
            val after = legKeyToId[edge.afterKey]?.toString() ?: edge.afterKey
            OrderEdge(before, after)
        }
        if (resolvedEdges.isNotEmpty()) {
            val validation = OrderGraph.validate(allNodes, resolvedEdges)
            if (validation is OrderValidationResult.CycleDetected) {
                throw IllegalArgumentException("The requested order contains a contradiction (cycle). Remove the conflicting link and try again.")
            }
        }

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
                      origin_geo_entity_id = ?, origin_raw_label = ?, origin_source = ?, origin_reason = ?,
                      return_geo_entity_id = ?, return_raw_label = ?, return_source = ?,
                      row_version = row_version + 1, updated_at = now()
                WHERE id = ? AND user_id = ?""".trimIndent(),
            nextTitle, nextCustom, nextTime.precision, nextTime.semantics,
            startsOn, endsOn, metaJson, nextOrderMode, nextNotes,
            originId?.let(UUID::fromString), originLabel?.take(200), originSource, originReason,
            returnId?.let(UUID::fromString), returnLabel?.take(200), returnSource,
            journeyId, userId
        )
        if (resolvedEdges.isNotEmpty() || nextOrderMode == "UNORDERED") {
            jdbc.update("DELETE FROM travel_journey_order_edge WHERE user_id = ? AND journey_id = ?", userId, journeyId)
            resolvedEdges.forEach { edge ->
                val b = UUID.fromString(edge.beforeId)
                val a = UUID.fromString(edge.afterId)
                if (edge.beforeId in allNodes && edge.afterId in allNodes && b != a) {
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

    private data class EndpointUpdate(
        val geoEntityId: String?,
        val label: String?,
        val source: String,
        val reason: String?
    )

    private fun resolveEndpointUpdate(
        clear: Boolean,
        newGeoId: String?,
        newLabel: String?,
        newSource: String?,
        currentGeoId: String?,
        currentLabel: String?,
        currentSource: String,
        currentReason: String?
    ): EndpointUpdate {
        if (clear) return EndpointUpdate(null, null, "UNKNOWN", null)
        if (newLabel == null && newGeoId == null) {
            return EndpointUpdate(currentGeoId, currentLabel, currentSource, currentReason)
        }
        val trimmedLabel = newLabel?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmedLabel == null && newGeoId == null) {
            return EndpointUpdate(null, null, "UNKNOWN", null)
        }
        if (newGeoId != null) {
            return EndpointUpdate(
                newGeoId,
                trimmedLabel ?: currentLabel,
                newSource?.uppercase()?.takeIf { it in VALID_ORIGIN_SOURCES } ?: "EXPLICIT",
                null
            )
        }
        val labelChanged = !trimmedLabel.equals(currentLabel?.trim(), ignoreCase = true)
        if (!labelChanged) {
            return EndpointUpdate(currentGeoId, trimmedLabel, newSource ?: currentSource, currentReason)
        }
        // Label changed without explicit geo ID: re-resolve canonically or clear the ID (never keep a stale ID!).
        val resolved = trimmedLabel?.let { resolver.resolveTerritoryOrCity(it) }
        return EndpointUpdate(
            geoEntityId = resolved?.geoEntityId,
            label = resolved?.displayName ?: trimmedLabel,
            source = "EXPLICIT",
            reason = null
        )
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

    companion object {
        private val VALID_ORIGIN_SOURCES = setOf("EXPLICIT", "NARRATIVE", "SAVED_BASE", "INFERRED_BASE", "UNKNOWN")
        private val VALID_DIRECTIONS = setOf("OUTBOUND", "RETURN", "INTERNAL", "UNSPECIFIED")
    }
}
