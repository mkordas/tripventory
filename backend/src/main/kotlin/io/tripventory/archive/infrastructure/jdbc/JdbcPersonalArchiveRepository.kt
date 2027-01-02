package io.tripventory.archive.infrastructure.jdbc

import io.tripventory.common.regionalFlagEmoji
import io.tripventory.shared.api.ArchiveActivityRelationDto
import io.tripventory.shared.api.ArchiveAttractionAchievementDto
import io.tripventory.shared.api.ArchiveCollectionDto
import io.tripventory.shared.api.ArchiveCollectionMemberDto
import io.tripventory.shared.api.ArchiveCountryCategoryPrefDto
import io.tripventory.shared.api.ArchiveCountryCountingOptionsDto
import io.tripventory.shared.api.ArchiveFlightAuditDto
import io.tripventory.shared.api.ArchiveFlightDto
import io.tripventory.shared.api.ArchiveFlightStayOverrideDto
import io.tripventory.shared.api.ArchiveImportBatchDto
import io.tripventory.shared.api.ArchiveMotionProjectDto
import io.tripventory.shared.api.ArchiveMotionRevisionDto
import io.tripventory.shared.api.ArchiveRejectedBaseInferenceDto
import io.tripventory.shared.api.ArchiveRoadTripDto
import io.tripventory.shared.api.ArchiveRoadTripStopDto
import io.tripventory.shared.api.ArchiveTrackPointDto
import io.tripventory.shared.api.ArchiveVisitDto
import io.tripventory.shared.api.PersonalArchiveTravelContextDto
import io.tripventory.shared.api.TravelBaseDto
import io.tripventory.shared.api.TravelPlanDto
import io.tripventory.shared.api.TravelPlanStopDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.util.UUID

/**
 * JDBC persistence layer for TV-272 personal archive export and synchronous cascading GDPR account erasure.
 *
 * Every query is strictly scoped to a single `user_id` (`O(U)` reads/deletes). Global reference tables
 * and system sets (`collection.owner_user_id IS NULL`) are never modified or deleted.
 */
@Repository
class JdbcPersonalArchiveRepository(private val jdbc: JdbcTemplate) {

    fun loadAccountCreatedAt(userId: UUID): Instant? =
        jdbc.query("SELECT created_at FROM app_user WHERE id = ?", { rs, _ -> rs.getTimestamp("created_at")?.toInstant() }, userId)
            .firstOrNull()

    fun loadFlights(userId: UUID): List<ArchiveFlightDto> = jdbc.query(
        """
        SELECT a.id AS activity_id,
               a.status AS activity_status,
               a.deleted_at,
               f.flight_status,
               f.time_precision,
               f.provider_code,
               f.provider_candidate_id,
               f.flight_number,
               f.marketing_carrier_code,
               f.operating_carrier_code,
               f.origin_airport_id,
               orig.current_iata_code AS origin_iata,
               f.destination_airport_id,
               dest.current_iata_code AS dest_iata,
               f.actual_destination_airport_id,
               act_dest.current_iata_code AS actual_dest_iata,
               f.scheduled_departure_date,
               f.scheduled_arrival_date,
               f.departure_span_start,
               f.departure_span_end,
               f.scheduled_departure_local,
               f.scheduled_departure_zone,
               f.scheduled_departure_offset,
               f.scheduled_departure_at,
               f.scheduled_arrival_local,
               f.scheduled_arrival_zone,
               f.scheduled_arrival_offset,
               f.scheduled_arrival_at,
               f.actual_departure_local,
               f.actual_departure_zone,
               f.actual_departure_offset,
               f.actual_departure_at,
               f.actual_arrival_local,
               f.actual_arrival_zone,
               f.actual_arrival_offset,
               f.actual_arrival_at,
               f.aircraft_type_code,
               f.actual_aircraft_registration,
               b.booking_code,
               f.actual_departure_source,
               f.actual_arrival_source,
               f.aircraft_source,
               f.actual_destination_source,
               f.manual_correction_at,
               f.created_at
          FROM flight_activity f
          JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
          LEFT JOIN airport_detail orig ON orig.geo_entity_id = f.origin_airport_id
          LEFT JOIN airport_detail dest ON dest.geo_entity_id = f.destination_airport_id
          LEFT JOIN airport_detail act_dest ON act_dest.geo_entity_id = f.actual_destination_airport_id
          LEFT JOIN flight_booking_detail b ON b.activity_id = f.activity_id AND b.user_id = f.user_id
         WHERE f.user_id = ?
         ORDER BY COALESCE(f.scheduled_departure_at, f.created_at) ASC, f.activity_id ASC
        """.trimIndent(),
        { rs, _ ->
            ArchiveFlightDto(
                activityId = rs.getObject("activity_id", UUID::class.java).toString(),
                activityStatus = rs.getString("activity_status"),
                flightStatus = rs.getString("flight_status"),
                timePrecision = rs.getString("time_precision"),
                deletedAt = rs.instantIso("deleted_at"),
                providerCode = rs.getString("provider_code"),
                providerCandidateId = rs.getString("provider_candidate_id"),
                flightNumber = rs.getString("flight_number"),
                marketingCarrierCode = rs.getString("marketing_carrier_code"),
                operatingCarrierCode = rs.getString("operating_carrier_code"),
                originAirportId = rs.getObject("origin_airport_id", UUID::class.java).toString(),
                originAirportIata = rs.getString("origin_iata"),
                destinationAirportId = rs.getObject("destination_airport_id", UUID::class.java).toString(),
                destinationAirportIata = rs.getString("dest_iata"),
                actualDestinationAirportId = rs.getObject("actual_destination_airport_id", UUID::class.java)?.toString(),
                actualDestinationAirportIata = rs.getString("actual_dest_iata"),
                scheduledDepartureDate = rs.getDate("scheduled_departure_date")?.toLocalDate()?.toString(),
                scheduledArrivalDate = rs.getDate("scheduled_arrival_date")?.toLocalDate()?.toString(),
                departureSpanStart = rs.getDate("departure_span_start")?.toLocalDate()?.toString(),
                departureSpanEnd = rs.getDate("departure_span_end")?.toLocalDate()?.toString(),
                scheduledDepartureLocal = rs.getTimestamp("scheduled_departure_local")?.toLocalDateTime()?.toString(),
                scheduledDepartureZone = rs.getString("scheduled_departure_zone"),
                scheduledDepartureOffset = rs.getString("scheduled_departure_offset"),
                scheduledDepartureAt = rs.instantIso("scheduled_departure_at"),
                scheduledArrivalLocal = rs.getTimestamp("scheduled_arrival_local")?.toLocalDateTime()?.toString(),
                scheduledArrivalZone = rs.getString("scheduled_arrival_zone"),
                scheduledArrivalOffset = rs.getString("scheduled_arrival_offset"),
                scheduledArrivalAt = rs.instantIso("scheduled_arrival_at"),
                actualDepartureLocal = rs.getTimestamp("actual_departure_local")?.toLocalDateTime()?.toString(),
                actualDepartureZone = rs.getString("actual_departure_zone"),
                actualDepartureOffset = rs.getString("actual_departure_offset"),
                actualDepartureAt = rs.instantIso("actual_departure_at"),
                actualArrivalLocal = rs.getTimestamp("actual_arrival_local")?.toLocalDateTime()?.toString(),
                actualArrivalZone = rs.getString("actual_arrival_zone"),
                actualArrivalOffset = rs.getString("actual_arrival_offset"),
                actualArrivalAt = rs.instantIso("actual_arrival_at"),
                aircraftTypeCode = rs.getString("aircraft_type_code"),
                actualAircraftRegistration = rs.getString("actual_aircraft_registration"),
                bookingCode = rs.getString("booking_code"),
                actualDepartureSource = rs.getString("actual_departure_source"),
                actualArrivalSource = rs.getString("actual_arrival_source"),
                aircraftSource = rs.getString("aircraft_source"),
                actualDestinationSource = rs.getString("actual_destination_source"),
                manualCorrectionAt = rs.instantIso("manual_correction_at"),
                createdAt = rs.instantIso("created_at")!!
            )
        },
        userId
    )

    fun loadRoadTrips(userId: UUID): List<ArchiveRoadTripDto> {
        val stopsByTrip = mutableMapOf<UUID, MutableList<ArchiveRoadTripStopDto>>()
        jdbc.query(
            """
            SELECT s.id, s.road_trip_id, s.ordinal, s.city_geo_entity_id, g.canonical_name AS city_name,
                   s.arrival_on, s.departure_on, s.is_transit, s.note, s.visit_geo_entity_id
              FROM road_trip_city_stop s
              LEFT JOIN geo_entity g ON g.id = s.city_geo_entity_id
             WHERE s.user_id = ?
             ORDER BY s.road_trip_id ASC, s.ordinal ASC
            """.trimIndent(),
            { rs ->
                val tripId = rs.getObject("road_trip_id", UUID::class.java)
                stopsByTrip.getOrPut(tripId) { mutableListOf() } += ArchiveRoadTripStopDto(
                    stopId = rs.getObject("id", UUID::class.java).toString(),
                    ordinal = rs.getInt("ordinal"),
                    cityGeoEntityId = rs.getObject("city_geo_entity_id", UUID::class.java).toString(),
                    cityName = rs.getString("city_name"),
                    arrivalOn = rs.getDate("arrival_on")?.toLocalDate()?.toString(),
                    departureOn = rs.getDate("departure_on")?.toLocalDate()?.toString(),
                    isTransit = rs.getBoolean("is_transit"),
                    note = rs.getString("note"),
                    visitTargetId = rs.getString("visit_geo_entity_id")
                )
            },
            userId
        )

        val pointsByTrip = mutableMapOf<UUID, MutableList<ArchiveTrackPointDto>>()
        jdbc.query(
            """
            SELECT road_trip_id, sequence_no, recorded_at, latitude, longitude, accuracy_meters,
                   altitude_meters, speed_mps, heading_degrees
              FROM road_trip_track_point
             WHERE user_id = ?
             ORDER BY road_trip_id ASC, sequence_no ASC
            """.trimIndent(),
            { rs ->
                val tripId = rs.getObject("road_trip_id", UUID::class.java)
                pointsByTrip.getOrPut(tripId) { mutableListOf() } += ArchiveTrackPointDto(
                    sequenceNo = rs.getLong("sequence_no"),
                    recordedAt = rs.instantIso("recorded_at")!!,
                    latitude = rs.getDouble("latitude"),
                    longitude = rs.getDouble("longitude"),
                    accuracyMeters = rs.getDouble("accuracy_meters"),
                    altitudeMeters = rs.nullableDouble("altitude_meters"),
                    speedMps = rs.nullableDouble("speed_mps"),
                    headingDegrees = rs.nullableDouble("heading_degrees")
                )
            },
            userId
        )

        return jdbc.query(
            """
            SELECT t.id, t.activity_id, a.status AS activity_status, a.deleted_at, t.status AS trip_status,
                   t.title, t.title_is_custom, t.capture_mode, t.travel_mode, t.starts_on, t.ends_on,
                   t.start_time, t.end_time, t.time_zone_id, t.started_at, t.ended_at, t.notes, t.created_at
              FROM road_trip_entry t
              JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
             WHERE t.user_id = ?
             ORDER BY t.created_at ASC, t.id ASC
            """.trimIndent(),
            { rs, _ ->
                val tripId = rs.getObject("id", UUID::class.java)
                ArchiveRoadTripDto(
                    tripId = tripId.toString(),
                    activityId = rs.getObject("activity_id", UUID::class.java).toString(),
                    activityStatus = rs.getString("activity_status"),
                    tripStatus = rs.getString("trip_status"),
                    deletedAt = rs.instantIso("deleted_at"),
                    title = rs.getString("title"),
                    customTitle = rs.getBoolean("title_is_custom"),
                    captureMode = rs.getString("capture_mode"),
                    travelMode = rs.getString("travel_mode"),
                    startsOn = rs.getDate("starts_on")?.toLocalDate()?.toString(),
                    endsOn = rs.getDate("ends_on")?.toLocalDate()?.toString(),
                    startTime = rs.getTime("start_time")?.toLocalTime()?.toString(),
                    endTime = rs.getTime("end_time")?.toLocalTime()?.toString(),
                    timeZoneId = rs.getString("time_zone_id"),
                    startedAt = rs.instantIso("started_at"),
                    endedAt = rs.instantIso("ended_at"),
                    notes = rs.getString("notes"),
                    createdAt = rs.instantIso("created_at")!!,
                    stops = stopsByTrip[tripId].orEmpty(),
                    trackPoints = pointsByTrip[tripId].orEmpty()
                )
            },
            userId
        )
    }

    fun loadVisits(userId: UUID): List<ArchiveVisitDto> {
        val scopesByVisit = mutableMapOf<UUID, MutableList<String>>()
        jdbc.query(
            """
            SELECT s.visit_episode_id, s.country_geo_entity_id
              FROM visit_episode_country_scope s
              JOIN visit_episode v ON v.id = s.visit_episode_id
             WHERE v.user_id = ?
             ORDER BY s.visit_episode_id ASC, s.country_geo_entity_id ASC
            """.trimIndent(),
            { rs ->
                val visitId = rs.getObject("visit_episode_id", UUID::class.java)
                scopesByVisit.getOrPut(visitId) { mutableListOf() } +=
                    rs.getObject("country_geo_entity_id", UUID::class.java).toString()
            },
            userId
        )

        return jdbc.query(
            """
            SELECT v.id, v.activity_id, a.status AS activity_status, a.deleted_at,
                   v.geo_entity_id, g.canonical_name AS entity_name, g.entity_type,
                   v.date_precision, v.starts_on, v.ends_on, v.stay_group_id, v.parent_episode_id,
                   v.source, v.notes, v.created_at, v.date_semantics, v.journey_id
              FROM visit_episode v
              JOIN activity a ON a.id = v.activity_id AND a.user_id = v.user_id
              LEFT JOIN geo_entity g ON g.id = v.geo_entity_id
             WHERE v.user_id = ?
             ORDER BY v.created_at ASC, v.id ASC
            """.trimIndent(),
            { rs, _ ->
                val visitId = rs.getObject("id", UUID::class.java)
                ArchiveVisitDto(
                    visitId = visitId.toString(),
                    activityId = rs.getObject("activity_id", UUID::class.java).toString(),
                    activityStatus = rs.getString("activity_status"),
                    deletedAt = rs.instantIso("deleted_at"),
                    geoEntityId = rs.getObject("geo_entity_id", UUID::class.java).toString(),
                    entityName = rs.getString("entity_name"),
                    entityType = rs.getString("entity_type"),
                    datePrecision = rs.getString("date_precision"),
                    startsOn = rs.getDate("starts_on")?.toLocalDate()?.toString(),
                    endsOn = rs.getDate("ends_on")?.toLocalDate()?.toString(),
                    stayGroupId = rs.getObject("stay_group_id", UUID::class.java)?.toString(),
                    parentEpisodeId = rs.getObject("parent_episode_id", UUID::class.java)?.toString(),
                    source = rs.getString("source"),
                    notes = rs.getString("notes"),
                    countryScopeIds = scopesByVisit[visitId].orEmpty(),
                    createdAt = rs.instantIso("created_at")!!,
                    dateSemantics = rs.getString("date_semantics"),
                    journeyId = rs.getObject("journey_id", UUID::class.java)?.toString()
                )
            },
            userId
        )
    }

    fun loadAttractionAchievements(userId: UUID): List<ArchiveAttractionAchievementDto> = jdbc.query(
        """SELECT id, parent_geo_entity_id, slug, confirmed_at, revoked_at,
                  observed_on, observed_territory_id, observed_elevation_meters
             FROM attraction_achievement_confirmation
            WHERE user_id = ?
            ORDER BY confirmed_at, id""".trimIndent(),
        { rs, _ ->
            ArchiveAttractionAchievementDto(
                confirmationId = rs.getString("id"),
                parentGeoEntityId = rs.getString("parent_geo_entity_id"),
                slug = rs.getString("slug"),
                confirmedAt = rs.instantIso("confirmed_at")!!,
                revokedAt = rs.instantIso("revoked_at"),
                observedOn = rs.getDate("observed_on")?.toLocalDate()?.toString(),
                observedTerritoryId = rs.getString("observed_territory_id"),
                observedElevationMeters = rs.getObject("observed_elevation_meters", Int::class.javaObjectType),
            )
        },
        userId
    )

    fun loadUserCollections(userId: UUID): List<ArchiveCollectionDto> {
        val membersByCollection = mutableMapOf<UUID, MutableList<ArchiveCollectionMemberDto>>()
        jdbc.query(
            """
            SELECT m.collection_id, m.geo_entity_id, g.canonical_name AS entity_name, g.entity_type,
                   m.added_at, m.removed_at
              FROM collection_member m
              JOIN collection c ON c.id = m.collection_id
              LEFT JOIN geo_entity g ON g.id = m.geo_entity_id
             WHERE c.owner_user_id = ?
             ORDER BY m.collection_id ASC, m.added_at ASC
            """.trimIndent(),
            { rs ->
                val colId = rs.getObject("collection_id", UUID::class.java)
                membersByCollection.getOrPut(colId) { mutableListOf() } += ArchiveCollectionMemberDto(
                    geoEntityId = rs.getObject("geo_entity_id", UUID::class.java).toString(),
                    entityName = rs.getString("entity_name"),
                    entityType = rs.getString("entity_type"),
                    addedAt = rs.instantIso("added_at")!!,
                    removedAt = rs.instantIso("removed_at")
                )
            },
            userId
        )

        return jdbc.query(
            """
            SELECT id, name, description, created_at
              FROM collection
             WHERE owner_user_id = ?
             ORDER BY created_at ASC, id ASC
            """.trimIndent(),
            { rs, _ ->
                val colId = rs.getObject("id", UUID::class.java)
                ArchiveCollectionDto(
                    collectionId = colId.toString(),
                    name = rs.getString("name"),
                    description = rs.getString("description"),
                    createdAt = rs.instantIso("created_at")!!,
                    members = membersByCollection[colId].orEmpty()
                )
            },
            userId
        )
    }

    fun loadFlightStayOverrides(userId: UUID): List<ArchiveFlightStayOverrideDto> = jdbc.query(
        """
        SELECT activity_id, mode, updated_at
          FROM flight_country_stay_override
         WHERE user_id = ?
         ORDER BY updated_at ASC, activity_id ASC
        """.trimIndent(),
        { rs, _ ->
            ArchiveFlightStayOverrideDto(
                activityId = rs.getObject("activity_id", UUID::class.java).toString(),
                mode = rs.getString("mode"),
                updatedAt = rs.instantIso("updated_at")!!
            )
        },
        userId
    )

    fun loadCountryCategoryPreferences(userId: UUID): List<ArchiveCountryCategoryPrefDto> = jdbc.query(
        """
        SELECT category_code, included, updated_at
          FROM user_country_category_preference
         WHERE user_id = ?
         ORDER BY category_code ASC
        """.trimIndent(),
        { rs, _ ->
            ArchiveCountryCategoryPrefDto(
                categoryCode = rs.getString("category_code"),
                included = rs.getBoolean("included"),
                updatedAt = rs.instantIso("updated_at")!!
            )
        },
        userId
    )

    fun loadCountryCountingOptions(userId: UUID): ArchiveCountryCountingOptionsDto? = jdbc.query(
        """
        SELECT count_western_sahara_city_visits, transit_threshold_minutes, allow_manual_country_marking, updated_at
          FROM user_country_counting_options
         WHERE user_id = ?
        """.trimIndent(),
        { rs, _ ->
            ArchiveCountryCountingOptionsDto(
                countWesternSaharaCityVisits = rs.getBoolean("count_western_sahara_city_visits"),
                transitThresholdMinutes = rs.getInt("transit_threshold_minutes"),
                allowManualCountryMarking = rs.getBoolean("allow_manual_country_marking"),
                updatedAt = rs.instantIso("updated_at")
            )
        },
        userId
    ).firstOrNull()

    fun loadFlightAuditEntries(userId: UUID): List<ArchiveFlightAuditDto> = jdbc.query(
        """
        SELECT id, activity_id, change_source, changed_fields::text, previous_values::text, new_values::text, created_at
          FROM flight_change_audit
         WHERE user_id = ?
         ORDER BY created_at ASC, id ASC
        """.trimIndent(),
        { rs, _ ->
            ArchiveFlightAuditDto(
                auditId = rs.getObject("id", UUID::class.java).toString(),
                activityId = rs.getObject("activity_id", UUID::class.java).toString(),
                changeSource = rs.getString("change_source"),
                changedFieldsJson = rs.getString("changed_fields"),
                previousValuesJson = rs.getString("previous_values"),
                newValuesJson = rs.getString("new_values"),
                createdAt = rs.instantIso("created_at")!!
            )
        },
        userId
    )

    fun loadActivityRelations(userId: UUID): List<ArchiveActivityRelationDto> = jdbc.query(
        """
        SELECT id, activity_id, related_activity_id, relation_type, created_at
          FROM activity_relation
         WHERE user_id = ?
         ORDER BY created_at ASC, id ASC
        """.trimIndent(),
        { rs, _ ->
            ArchiveActivityRelationDto(
                relationId = rs.getObject("id", UUID::class.java).toString(),
                activityId = rs.getObject("activity_id", UUID::class.java).toString(),
                relatedActivityId = rs.getObject("related_activity_id", UUID::class.java).toString(),
                relationType = rs.getString("relation_type"),
                createdAt = rs.instantIso("created_at")!!
            )
        },
        userId
    )

    fun loadImportBatches(userId: UUID): List<ArchiveImportBatchDto> = jdbc.query(
        """
        SELECT b.id, b.source_schema, b.status, b.content_sha256,
               (SELECT COUNT(*) FROM csv_import_row r WHERE r.batch_id = b.id) AS row_count,
               b.requires_passenger_confirmation, b.passenger_confirmed, b.passenger_confirmed_name,
               b.created_at, b.committed_at
          FROM csv_import_batch b
         WHERE b.user_id = ?
         ORDER BY b.created_at ASC, b.id ASC
        """.trimIndent(),
        { rs, _ ->
            ArchiveImportBatchDto(
                batchId = rs.getObject("id", UUID::class.java).toString(),
                sourceSchema = rs.getString("source_schema"),
                status = rs.getString("status"),
                contentSha256 = rs.getString("content_sha256"),
                rowCount = rs.getInt("row_count"),
                requiresPassengerConfirmation = rs.getBoolean("requires_passenger_confirmation"),
                passengerConfirmed = rs.getBoolean("passenger_confirmed"),
                passengerConfirmedName = rs.getString("passenger_confirmed_name"),
                createdAt = rs.instantIso("created_at")!!,
                committedAt = rs.instantIso("committed_at")
            )
        },
        userId
    )

    /**
     * Synchronous cascading hard-erasure of every user-owned record, OIDC link, and auth session (OD-08).
     * Leaves zero PII, zero sessions, and never touches global reference tables or system sets.
     */
    fun eraseAllUserData(userId: UUID): Map<String, Int> {
        val counts = linkedMapOf<String, Int>()
        counts["founder_subject"] = jdbc.update("DELETE FROM founder_subject WHERE owner_user_id = ?", userId)
        counts["founder_mark"] = jdbc.update("DELETE FROM founder_mark WHERE owner_user_id = ?", userId)
        counts["founder_fact_check"] = jdbc.update("DELETE FROM founder_fact_check WHERE owner_user_id = ?", userId)
        counts["founder_public_metric"] = jdbc.update("DELETE FROM founder_public_metric WHERE owner_user_id = ?", userId)
        counts["founder_audit"] = jdbc.update("DELETE FROM founder_audit WHERE owner_user_id = ?", userId)
        counts["founder_pack_acceptance"] = jdbc.update("DELETE FROM founder_pack_acceptance WHERE owner_user_id = ?", userId)
        counts["founder_viewer_preference"] = jdbc.update("DELETE FROM founder_viewer_preference WHERE user_id = ?", userId)
        counts["travel_plan"] = jdbc.update("DELETE FROM travel_plan WHERE user_id = ?", userId)
        counts["discovery_prompt_dismissal"] = jdbc.update("DELETE FROM discovery_prompt_dismissal WHERE user_id = ?", userId)
        counts["flight_quality_issue"] = jdbc.update("DELETE FROM flight_quality_issue WHERE user_id = ?", userId)
        counts["flight_country_stay_override"] = jdbc.update("DELETE FROM flight_country_stay_override WHERE user_id = ?", userId)
        counts["flight_booking_detail"] = jdbc.update("DELETE FROM flight_booking_detail WHERE user_id = ?", userId)
        counts["flight_change_audit"] = jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", userId)
        counts["flight_personal_track"] = jdbc.update("DELETE FROM flight_personal_track WHERE owner_id = ?", userId)
        counts["flight_wingbits_binding"] = jdbc.update("DELETE FROM flight_wingbits_binding WHERE owner_id = ?", userId)
        counts["flight_wingbits_request"] = jdbc.update("DELETE FROM flight_wingbits_request WHERE owner_id = ?", userId)
        counts["flight_activity"] = jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", userId)

        counts["road_trip_track_point"] = jdbc.update("DELETE FROM road_trip_track_point WHERE user_id = ?", userId)
        counts["road_trip_city_stop"] = jdbc.update("DELETE FROM road_trip_city_stop WHERE user_id = ?", userId)
        counts["road_trip_entry"] = jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", userId)

        counts["attraction_achievement_confirmation"] = jdbc.update(
            "DELETE FROM attraction_achievement_confirmation WHERE user_id = ?", userId
        )
        counts["auto_visit_receipt"] = jdbc.update(
            "DELETE FROM auto_visit_receipt WHERE user_id = ?", userId
        )
        counts["auto_visit_suppression"] = jdbc.update("DELETE FROM auto_visit_suppression WHERE user_id = ?", userId)
        counts["auto_visit_detection_tombstone"] = jdbc.update(
            "DELETE FROM auto_visit_detection_tombstone WHERE user_id = ?", userId
        )
        counts["auto_visit_consent_epoch"] = jdbc.update("DELETE FROM auto_visit_consent_epoch WHERE user_id = ?", userId)
        counts["place_want_operation"] = jdbc.update("DELETE FROM place_want_operation WHERE user_id = ?", userId)
        counts["place_want_revision"] = jdbc.update("DELETE FROM place_want_revision WHERE user_id = ?", userId)
        counts["place_want_episode"] = jdbc.update("DELETE FROM place_want_episode WHERE user_id = ?", userId)
        counts["visit_episode_country_scope"] = jdbc.update(
            "DELETE FROM visit_episode_country_scope WHERE visit_episode_id IN (SELECT id FROM visit_episode WHERE user_id = ?)",
            userId
        )
        jdbc.update("UPDATE visit_episode SET parent_episode_id = NULL WHERE user_id = ?", userId)
        counts["visit_episode"] = jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", userId)

        counts["collection_member"] = jdbc.update(
            "DELETE FROM collection_member WHERE collection_id IN (SELECT id FROM collection WHERE owner_user_id = ?)",
            userId
        )
        counts["collection"] = jdbc.update("DELETE FROM collection WHERE owner_user_id = ?", userId)

        counts["csv_import_row"] = jdbc.update(
            "DELETE FROM csv_import_row WHERE batch_id IN (SELECT id FROM csv_import_batch WHERE user_id = ?)",
            userId
        )
        counts["csv_import_batch"] = jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", userId)
        counts["story_draft_chunk"] = jdbc.update("DELETE FROM story_draft_chunk WHERE user_id = ?", userId)
        counts["story_draft"] = jdbc.update("DELETE FROM story_draft WHERE user_id = ?", userId)
        counts["story_audio_quota_user_daily"] = jdbc.update("DELETE FROM story_audio_quota_user_daily WHERE user_id = ?", userId)
        counts["story_commit_operation"] = jdbc.update("DELETE FROM story_commit_operation WHERE user_id = ?", userId)
        counts["user_rejected_base_inference"] = jdbc.update("DELETE FROM user_rejected_base_inference WHERE user_id = ?", userId)
        counts["user_travel_base"] = jdbc.update("DELETE FROM user_travel_base WHERE user_id = ?", userId)
        counts["user_travel_context"] = jdbc.update("DELETE FROM user_travel_context WHERE user_id = ?", userId)
        counts["travel_journey_order_edge"] = jdbc.update("DELETE FROM travel_journey_order_edge WHERE user_id = ?", userId)
        counts["travel_journey_leg"] = jdbc.update("DELETE FROM travel_journey_leg WHERE user_id = ?", userId)
        counts["travel_journey_member"] = jdbc.update("DELETE FROM travel_journey_member WHERE user_id = ?", userId)
        jdbc.update("UPDATE visit_episode SET journey_id = NULL WHERE user_id = ?", userId)
        jdbc.update("UPDATE road_trip_entry SET journey_id = NULL WHERE user_id = ?", userId)
        counts["travel_journey"] = jdbc.update("DELETE FROM travel_journey WHERE user_id = ?", userId)
        counts["sync_mutation"] = jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", userId)
        counts["activity_relation"] = jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", userId)
        counts["activity"] = jdbc.update("DELETE FROM activity WHERE user_id = ?", userId)

        counts["user_country_category_preference"] = jdbc.update(
            "DELETE FROM user_country_category_preference WHERE user_id = ?",
            userId
        )
        counts["user_country_counting_options"] = jdbc.update(
            "DELETE FROM user_country_counting_options WHERE user_id = ?",
            userId
        )
        counts["redacted_share_snapshot"] = jdbc.update(
            "DELETE FROM redacted_share_snapshot WHERE user_id = ?",
            userId
        )
        counts["user_privacy_scope"] = jdbc.update(
            "DELETE FROM user_privacy_scope WHERE user_id = ?",
            userId
        )
        counts["flight_recurring_exclusion"] = jdbc.update(
            "DELETE FROM flight_recurring_exclusion WHERE share_id IN (SELECT id FROM flight_recurring_share WHERE sender_user_id = ? OR recipient_user_id = ?)",
            userId, userId
        )
        counts["flight_recurring_share"] = jdbc.update(
            "DELETE FROM flight_recurring_share WHERE sender_user_id = ? OR recipient_user_id = ?",
            userId, userId
        )
        counts["flight_personal_arrival"] = jdbc.update(
            "DELETE FROM flight_personal_arrival WHERE user_id = ?",
            userId
        )
        counts["flight_share_participant"] = jdbc.update(
            "DELETE FROM flight_share_participant WHERE user_id = ? OR session_id IN (SELECT id FROM flight_share_session WHERE host_user_id = ?)",
            userId, userId
        )
        counts["flight_share_invitation"] = jdbc.update(
            "DELETE FROM flight_share_invitation WHERE sender_user_id = ? OR recipient_user_id = ?",
            userId, userId
        )
        counts["flight_share_session"] = jdbc.update(
            "DELETE FROM flight_share_session WHERE host_user_id = ?",
            userId
        )
        counts["flight_share_connection"] = jdbc.update(
            "DELETE FROM flight_share_connection WHERE user_id = ? OR peer_user_id = ?",
            userId, userId
        )
        counts["user_pairing_code"] = jdbc.update(
            "DELETE FROM user_pairing_code WHERE user_id = ?",
            userId
        )
        counts["circle_consent"] = jdbc.update(
            "DELETE FROM circle_consent WHERE circle_id IN (SELECT id FROM sharing_circle WHERE user_id = ?)",
            userId
        )
        counts["sharing_circle"] = jdbc.update("DELETE FROM sharing_circle WHERE user_id = ?", userId)
        counts["live_moment_outbox"] = jdbc.update(
            "DELETE FROM live_moment_outbox WHERE moment_id IN (SELECT id FROM live_moment WHERE user_id = ?)",
            userId
        )
        counts["live_moment"] = jdbc.update("DELETE FROM live_moment WHERE user_id = ?", userId)
        counts["live_moment_suppression"] = jdbc.update("DELETE FROM live_moment_suppression WHERE user_id = ?", userId)

        counts["motion_project_revision"] = jdbc.update(
            "DELETE FROM motion_project_revision WHERE project_id IN (SELECT id FROM motion_project WHERE user_id = ?)",
            userId
        )
        counts["private_memory"] = jdbc.update("DELETE FROM private_memory WHERE user_id = ?", userId)
        counts["motion_project"] = jdbc.update("DELETE FROM motion_project WHERE user_id = ?", userId)

        counts["auth_access_token"] = jdbc.update("DELETE FROM auth_access_token WHERE user_id = ?", userId)
        counts["auth_refresh_token"] = jdbc.update(
            "DELETE FROM auth_refresh_token WHERE session_id IN (SELECT id FROM auth_session WHERE user_id = ?)",
            userId
        )
        counts["auth_session"] = jdbc.update("DELETE FROM auth_session WHERE user_id = ?", userId)
        counts["oidc_identity"] = jdbc.update("DELETE FROM oidc_identity WHERE user_id = ?", userId)
        counts["app_user"] = jdbc.update("DELETE FROM app_user WHERE id = ?", userId)
        return counts
    }

    fun loadTravelPlans(userId: UUID): List<TravelPlanDto> {
        val stops = jdbc.query(
            """SELECT s.plan_id, s.planned_on, e.id, e.entity_type, e.canonical_name
                 FROM travel_plan_stop s JOIN travel_plan p ON p.id = s.plan_id JOIN geo_entity e ON e.id = s.geo_entity_id
                WHERE p.user_id = ? ORDER BY s.plan_id, s.position""",
            { rs, _ -> rs.getString("plan_id") to TravelPlanStopDto(
                rs.getString("id"), rs.getString("entity_type"), rs.getString("canonical_name"), rs.getString("planned_on")) },
            userId,
        ).groupBy({ it.first }, { it.second })
        return jdbc.query(
            "SELECT id, title, starts_on FROM travel_plan WHERE user_id = ? ORDER BY starts_on, id",
            { rs, _ -> TravelPlanDto(rs.getString("id"), rs.getString("title"), rs.getString("starts_on"), stops[rs.getString("id")].orEmpty()) },
            userId,
        )
    }

    fun loadMotionProjects(userId: UUID): List<ArchiveMotionProjectDto> {
        val revisions = jdbc.query(
            """
            SELECT r.*
              FROM motion_project_revision r
              JOIN motion_project p ON p.id = r.project_id
             WHERE p.user_id = ? AND p.project_kind = 'PERSONAL'
             ORDER BY r.project_id, r.revision
            """.trimIndent(),
            { rs, _ ->
                rs.getObject("project_id", UUID::class.java) to ArchiveMotionRevisionDto(
                    revision = rs.getInt("revision"),
                    createdAt = rs.getTimestamp("created_at").toInstant().toString(),
                    script = rs.getString("script_json"),
                    scriptHash = rs.getString("script_hash"),
                    facts = rs.getString("facts_json"),
                    factsHash = rs.getString("facts_hash"),
                    approvedFactsHash = rs.getString("approved_facts_hash"),
                    timeZonePolicy = rs.getString("time_zone_policy"),
                    rulesVersion = rs.getString("rules_version"),
                    catalogueVersion = rs.getString("catalogue_version")
                )
            },
            userId
        ).groupBy({ it.first }, { it.second })
        // A project created between the two reads has no revisions here yet; it belongs to the next export.
        return jdbc.query(
            "SELECT id, created_at, updated_at FROM motion_project WHERE user_id = ? AND project_kind = 'PERSONAL' ORDER BY created_at, id",
            { rs, _ ->
                val id = rs.getObject("id", UUID::class.java)
                ArchiveMotionProjectDto(
                    projectId = id.toString(),
                    createdAt = rs.getTimestamp("created_at").toInstant().toString(),
                    updatedAt = rs.getTimestamp("updated_at").toInstant().toString(),
                    revisions = revisions[id].orEmpty()
                )
            },
            userId
        ).filter { it.revisions.isNotEmpty() }
    }

    fun loadTravelContext(userId: UUID): PersonalArchiveTravelContextDto? {
        val birth = jdbc.query(
            "SELECT birth_year, birth_date FROM user_travel_context WHERE user_id = ?",
            { rs, _ ->
                val yr = rs.getObject("birth_year")?.let { (it as Number).toInt() }
                val dt = rs.getDate("birth_date")?.toLocalDate()?.toString()
                yr to dt
            },
            userId
        ).firstOrNull()
        val bases = jdbc.query(
            """SELECT id, geo_entity_id, label, entity_type, country_code, is_current, starts_on, ends_on, start_precision, end_precision
                 FROM user_travel_base WHERE user_id = ?
                ORDER BY is_current DESC, starts_on DESC NULLS LAST, created_at DESC, id ASC""".trimIndent(),
            { rs, _ ->
                val code = rs.getString("country_code")
                TravelBaseDto(
                    id = rs.getObject("id", UUID::class.java).toString(),
                    geoEntityId = rs.getObject("geo_entity_id", UUID::class.java).toString(),
                    label = rs.getString("label"),
                    entityType = rs.getString("entity_type"),
                    countryCode = code,
                    flagEmoji = regionalFlagEmoji(code),
                    isCurrent = rs.getBoolean("is_current"),
                    startsOn = rs.getDate("starts_on")?.toLocalDate()?.toString(),
                    endsOn = rs.getDate("ends_on")?.toLocalDate()?.toString(),
                    startPrecision = rs.getString("start_precision"),
                    endPrecision = rs.getString("end_precision")
                )
            },
            userId
        )
        val rejected = jdbc.query(
            """SELECT geo_entity_id, period_start_year, period_end_year, trip_count_at_rejection, dismissed_at
                 FROM user_rejected_base_inference WHERE user_id = ?
                ORDER BY dismissed_at ASC, geo_entity_id ASC""".trimIndent(),
            { rs, _ ->
                ArchiveRejectedBaseInferenceDto(
                    geoEntityId = rs.getObject("geo_entity_id", UUID::class.java).toString(),
                    periodStartYear = rs.getObject("period_start_year")?.let { (it as Number).toInt() },
                    periodEndYear = rs.getObject("period_end_year")?.let { (it as Number).toInt() },
                    tripCountAtRejection = rs.getInt("trip_count_at_rejection"),
                    dismissedAt = rs.instantIso("dismissed_at")
                )
            },
            userId
        )
        if (birth == null && bases.isEmpty() && rejected.isEmpty()) return null
        return PersonalArchiveTravelContextDto(
            birthYear = birth?.first,
            birthDate = birth?.second,
            bases = bases,
            rejectedInferences = rejected
        )
    }

    private fun ResultSet.instantIso(column: String): String? = getTimestamp(column)?.toInstant()?.toString()

    private fun ResultSet.nullableDouble(column: String): Double? {
        val value = getDouble(column)
        return if (wasNull()) null else value
    }
}
