package io.tripventory.roadtrips.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityRelation
import io.tripventory.shared.domain.ActivityRelationKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.domain.UserId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Restricts a `road_trip_entry` read to trips whose `activity` is not soft-deleted (TV-202); child rows are kept for restore. */
private const val TRIP_ACTIVITY_IS_ACTIVE = "EXISTS (SELECT 1 FROM activity a WHERE a.id = road_trip_entry.activity_id AND a.user_id = road_trip_entry.user_id AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED')"

private const val ROAD_TRIP_COLUMNS = "id, activity_id, title, capture_mode, travel_mode, status, starts_on, ends_on, start_time, end_time, time_zone_id, started_at, ended_at, notes, row_version, created_at, title_is_custom"

data class HistoricalCityStopInput(
    val geoEntityId: UUID,
    val arrivalOn: LocalDate? = null,
    val departureOn: LocalDate? = null,
    val note: String? = null,
    /** Just passing through: the stop is kept on the trip, but its country is not counted as visited. */
    val transit: Boolean = false
)

data class RoadTripCityStop(
    val id: UUID,
    val ordinal: Int,
    val geoEntityId: UUID,
    val cityName: String,
    val arrivalOn: LocalDate?,
    val departureOn: LocalDate?,
    val note: String?,
    val countryNames: List<String>,
    val transit: Boolean = false,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val countryCodes: List<String> = emptyList()
)

data class RoadTripTrackPoint(
    val id: UUID,
    val clientSampleId: UUID,
    val sequenceNo: Long,
    val recordedAt: Instant,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val altitudeMeters: Double?,
    val speedMetersPerSecond: Double?,
    val headingDegrees: Double?
)

data class RoadTripDetails(
    val id: UUID,
    val activityId: UUID,
    val title: String,
    val captureMode: String,
    val travelMode: String,
    val status: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val notes: String?,
    val rowVersion: Long,
    val createdAt: Instant,
    val cityStops: List<RoadTripCityStop>,
    val trackPointCount: Long,
    val lastSequenceNo: Long?,
    val trackPoints: List<RoadTripTrackPoint> = emptyList(),
    val countriesVisited: List<String> = emptyList(),
    val distanceKm: Double? = null,
    val distanceDescription: String = "Unavailable",
    val startTime: LocalTime? = null,
    val endTime: LocalTime? = null,
    val timeZoneId: String? = null,
    /** True only when the user typed the name; otherwise clients show a name calculated from the stops. */
    val customTitle: Boolean = false,
    /** Flags of the countries on the trip: an emoji, or "asset:KEY" for a territory that has none. */
    val countryFlags: List<String> = emptyList(),
    /** Names of the countries this trip reached for the first time in the user's whole history (visits, flights and other trips), in route order. */
    val firstTimeCountries: List<String> = emptyList()
)

/** Regional-indicator pair for an ISO alpha-2 code, e.g. "FR" -> the French flag emoji. Null for anything that is not two A-Z letters. */
internal fun flagEmoji(alpha2: String?): String? {
    val code = alpha2?.trim()?.uppercase() ?: return null
    if (code.length != 2 || code.any { it !in 'A'..'Z' }) return null
    return code.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
}

/** Flag emoji for an ISO alpha-2 code, or "asset:KEY" for a territory without one (Transnistria, Kosovo...) that clients draw themselves. */
internal fun flagToken(code: String?): String? = flagEmoji(code) ?: code?.trim()?.takeIf { it.length > 2 }?.let { "asset:$it" }

data class TrackAppendResult(val accepted: Int, val alreadyStored: Int, val lastSequenceNo: Long?)

@Service
class RoadTripService(
    private val jdbc: JdbcTemplate,
    private val timelineLock: io.tripventory.common.UserTimelineLock,
    private val countries: io.tripventory.countries.application.CountryCatalogService
) {
    @Transactional
    fun createHistorical(
        userId: UUID,
        title: String?,
        startsOn: LocalDate?,
        endsOn: LocalDate?,
        cityStops: List<HistoricalCityStopInput>,
        notes: String?,
        travelMode: TravelMode,
        languageTag: String = "en",
        startTime: LocalTime? = null,
        endTime: LocalTime? = null,
        timeZoneId: String? = null
    ): RoadTripDetails {
        RoadTripRules.validateHistorical(title, startsOn, endsOn, cityStops.map { it.geoEntityId }, notes)
        validateCityStopDates(cityStops, startsOn, endsOn)
        val cityRows = loadAndRequireCities(cityStops)
        val resolvedTitle = resolveHistoricalTitle(title, cityStops, cityRows)
        val schedule = RoadTripClock.resolve(startsOn, endsOn, startTime, endTime, timeZoneId)

        val id = UUID.randomUUID()
        val activityId = UUID.randomUUID()
        if (schedule?.range != null) {
            timelineLock.lock(userId)
            requireNoTimelineOverlap(userId, activityId, travelMode, schedule.range!!)
        }
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, ?, 'COMPLETED', ?, ?)",
            activityId, userId, travelMode.activityKind.name, schedule?.range?.let { Timestamp(it.startEpochMillis) }, schedule?.range?.let { Timestamp(it.endEpochMillis) }
        )
        jdbc.update(
            """INSERT INTO road_trip_entry(id, user_id, activity_id, title, title_is_custom, capture_mode, travel_mode, status, starts_on, ends_on, start_time, end_time, time_zone_id, notes)
               VALUES (?, ?, ?, ?, ?, 'HISTORICAL_CITIES', ?, 'COMPLETED', ?, ?, ?, ?, ?, ?)""".trimIndent(),
            id, userId, activityId, resolvedTitle, isCustomTitle(title), travelMode.name, startsOn, endsOn, schedule?.startTime, schedule?.endTime, schedule?.zone?.id, notes
        )
        insertCityStops(id, userId, cityStops)
        return get(userId, id, languageTag = languageTag)
    }

    @Transactional
    fun updateHistorical(
        userId: UUID,
        tripId: UUID,
        title: String?,
        startsOn: LocalDate?,
        endsOn: LocalDate?,
        cityStops: List<HistoricalCityStopInput>,
        notes: String?,
        travelMode: TravelMode,
        languageTag: String = "en",
        startTime: LocalTime? = null,
        endTime: LocalTime? = null,
        timeZoneId: String? = null
    ): RoadTripDetails {
        RoadTripRules.validateHistorical(title, startsOn, endsOn, cityStops.map { it.geoEntityId }, notes)
        validateCityStopDates(cityStops, startsOn, endsOn)
        val cityRows = loadAndRequireCities(cityStops)
        val resolvedTitle = resolveHistoricalTitle(title, cityStops, cityRows)
        val schedule = RoadTripClock.resolve(startsOn, endsOn, startTime, endTime, timeZoneId)
        timelineLock.lock(userId)

        val (activityId, captureMode) = jdbc.query(
            "SELECT activity_id, capture_mode FROM road_trip_entry WHERE id = ? AND user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE FOR UPDATE",
            { rs, _ -> rs.getObject("activity_id", UUID::class.java) to rs.getString("capture_mode") },
            tripId, userId
        ).firstOrNull() ?: throw NotFoundException("Road trip was not found")
        require(captureMode == "HISTORICAL_CITIES") { "Only historical city trips can be updated via this endpoint" }

        if (schedule?.range != null) requireNoTimelineOverlap(userId, activityId, travelMode, schedule.range!!)
        jdbc.update(
            "UPDATE activity SET activity_type = ?, occupied_start_at = ?, occupied_end_at = ?, updated_at = now() WHERE id = ? AND user_id = ?",
            travelMode.activityKind.name, schedule?.range?.let { Timestamp(it.startEpochMillis) }, schedule?.range?.let { Timestamp(it.endEpochMillis) }, activityId, userId
        )
        jdbc.update(
            """UPDATE road_trip_entry
               SET title = ?, title_is_custom = ?, travel_mode = ?, starts_on = ?, ends_on = ?, start_time = ?, end_time = ?, time_zone_id = ?, notes = ?, updated_at = now()
               WHERE id = ? AND user_id = ?""".trimIndent(),
            resolvedTitle, isCustomTitle(title), travelMode.name, startsOn, endsOn, schedule?.startTime, schedule?.endTime, schedule?.zone?.id, notes, tripId, userId
        )
        jdbc.update("DELETE FROM road_trip_city_stop WHERE road_trip_id = ? AND user_id = ?", tripId, userId)
        insertCityStops(tripId, userId, cityStops)
        return get(userId, tripId, languageTag = languageTag)
    }

    /** A trip with a time range may not overlap any other dated activity; a layover between flights is free time, so it is allowed. */
    private fun requireNoTimelineOverlap(
        userId: UUID, activityId: UUID, mode: TravelMode, range: TemporalRange,
        message: String = "This road trip overlaps another activity in your timeline. Review the dates and times before saving it."
    ) {
        val candidate = ActivityInterval(ActivityId(activityId.toString()), UserId(userId.toString()), mode.activityKind, ActivityStatus.COMPLETED, range)
        val existing = jdbc.query(
            """SELECT id, activity_type, status, occupied_start_at, occupied_end_at
                 FROM activity WHERE user_id = ? AND id <> ? AND deleted_at IS NULL
                   AND status NOT IN ('CANCELLED','SOFT_DELETED')
                   AND occupied_start_at IS NOT NULL AND occupied_end_at IS NOT NULL""".trimIndent(),
            { rs, _ -> ActivityInterval(
                ActivityId(rs.getObject("id", UUID::class.java).toString()), UserId(userId.toString()),
                ActivityKind.valueOf(rs.getString("activity_type")), ActivityStatus.valueOf(rs.getString("status")),
                TemporalRange(rs.getTimestamp("occupied_start_at").toInstant().toEpochMilli(), rs.getTimestamp("occupied_end_at").toInstant().toEpochMilli())
            ) }, userId, activityId
        )
        val relations = jdbc.query(
            "SELECT activity_id, related_activity_id, relation_type FROM activity_relation WHERE user_id = ?",
            { rs, _ -> ActivityRelation(
                ActivityId(rs.getObject("activity_id", UUID::class.java).toString()),
                ActivityId(rs.getObject("related_activity_id", UUID::class.java).toString()),
                ActivityRelationKind.valueOf(rs.getString("relation_type"))
            ) }, userId
        )
        if (TimelineValidator.findUnexplainedOverlaps(candidate, existing, relations).isNotEmpty()) throw ConflictException(message)
    }

    private fun validateCityStopDates(cityStops: List<HistoricalCityStopInput>, startsOn: LocalDate?, endsOn: LocalDate?) {
        cityStops.forEach { stop ->
            require(stop.note == null || stop.note.length <= 1000) { "A city stop note is too long" }
            require((stop.arrivalOn == null && stop.departureOn == null) || startsOn != null || endsOn != null) { "City stop dates require a trip date" }
            listOf(stop.arrivalOn to "arrival", stop.departureOn to "departure").forEach { (date, label) ->
                require(date == null || startsOn == null || !date.isBefore(startsOn)) { "City $label date must be inside the trip date range" }
                require(date == null || endsOn == null || !date.isAfter(endsOn)) { "City $label date must be inside the trip date range" }
            }
            require(stop.arrivalOn == null || stop.departureOn == null || !stop.departureOn.isBefore(stop.arrivalOn)) {
                "City departure must not be before arrival"
            }
        }
    }

    private fun loadAndRequireCities(cityStops: List<HistoricalCityStopInput>): Map<UUID, String> {
        val placeholders = cityStops.joinToString(",") { "?" }
        val rows = jdbc.query(
            "SELECT id, entity_type, canonical_name FROM geo_entity WHERE id IN ($placeholders)",
            { rs, _ -> rs.getObject("id", UUID::class.java) to (rs.getString("entity_type") to rs.getString("canonical_name")) },
            *cityStops.map { it.geoEntityId }.toTypedArray()
        ).toMap()
        require(cityStops.all { rows[it.geoEntityId]?.first == "CITY" }) { "Every road trip stop must reference a canonical city" }
        return rows.mapValues { it.value.second }
    }

    private fun isCustomTitle(title: String?): Boolean = !title.isNullOrBlank()

    private fun resolveHistoricalTitle(
        title: String?,
        cityStops: List<HistoricalCityStopInput>,
        cityNames: Map<UUID, String>
    ): String {
        val explicit = title?.trim()?.takeIf { it.isNotEmpty() }
        if (explicit != null) return explicit.take(160)
        return cityStops.mapNotNull { cityNames[it.geoEntityId] }.joinToString(" → ").ifBlank { "Trip" }.take(160)
    }

    private fun insertCityStops(tripId: UUID, userId: UUID, cityStops: List<HistoricalCityStopInput>) {
        cityStops.forEachIndexed { index, stop ->
            jdbc.update(
                """INSERT INTO road_trip_city_stop(id, road_trip_id, user_id, ordinal, city_geo_entity_id, arrival_on, departure_on, note, is_transit)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
                UUID.randomUUID(), tripId, userId, index, stop.geoEntityId, stop.arrivalOn, stop.departureOn, stop.note, stop.transit
            )
        }
    }

    @Transactional
    fun startRecording(userId: UUID, title: String?, notes: String?, travelMode: TravelMode, languageTag: String = "en"): RoadTripDetails {
        require(title == null || title.trim().length <= 160) { "Trip title must contain at most 160 characters" }
        require(notes == null || notes.length <= 2000) { "Trip notes are too long" }
        // Serialize start requests per user. The partial unique index is a second line of defence.
        timelineLock.lockIfExists(userId)
        val existing = jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM road_trip_entry WHERE user_id = ? AND capture_mode = 'GPS_RECORDING' AND status = 'RECORDING' AND $TRIP_ACTIVITY_IS_ACTIVE)",
            Boolean::class.java, userId
        ) ?: false
        if (existing) throw ConflictException("You already have an active GPS recording. Stop it before starting another one.")
        val now = Instant.now()
        val id = UUID.randomUUID()
        val activityId = UUID.randomUUID()
        // Without a typed name the stored title is only a fallback; clients show "<mode> · <date>" for an unnamed recording.
        val typedTitle = title?.trim()?.takeIf { it.isNotEmpty() }
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, ?, 'CONFIRMED')",
            activityId, userId, travelMode.activityKind.name
        )
        jdbc.update(
            """INSERT INTO road_trip_entry(id, user_id, activity_id, title, title_is_custom, capture_mode, travel_mode, status, started_at, notes)
               VALUES (?, ?, ?, ?, ?, 'GPS_RECORDING', ?, 'RECORDING', ?, ?)""".trimIndent(),
            id, userId, activityId, typedTitle ?: "GPS recording", typedTitle != null, travelMode.name, Timestamp.from(now), notes
        )
        return get(userId, id, languageTag = languageTag)
    }

    @Transactional
    fun appendTrackPoints(userId: UUID, tripId: UUID, points: List<TrackPointInput>): TrackAppendResult {
        RoadTripRules.validateTrackBatch(points)
        val tripStatus = jdbc.query(
            "SELECT status, capture_mode, started_at FROM road_trip_entry WHERE id = ? AND user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE FOR UPDATE",
            { rs, _ -> Triple(rs.getString("status"), rs.getString("capture_mode"), rs.getTimestamp("started_at").toInstant()) }, tripId, userId
        ).firstOrNull() ?: throw NotFoundException("Road trip was not found")
        if (tripStatus.second != "GPS_RECORDING" || tripStatus.first != "RECORDING") {
            throw ConflictException("GPS samples can only be added to an active recording")
        }

        val now = Instant.now()
        // Device clocks can differ slightly from the server. Reject cached/stale samples, while
        // tolerating a small clock skew at the beginning of a recording.
        require(points.all { !it.recordedAt.isBefore(tripStatus.third.minusSeconds(120)) }) { "GPS sample time is earlier than this recording" }
        require(points.all { !it.recordedAt.isAfter(now.plusSeconds(60)) }) { "GPS sample time is too far in the future" }

        var last = jdbc.query(
            "SELECT sequence_no, recorded_at FROM road_trip_track_point WHERE road_trip_id = ? ORDER BY sequence_no DESC LIMIT 1",
            { rs, _ -> rs.getLong("sequence_no") to rs.getTimestamp("recorded_at").toInstant() }, tripId
        ).firstOrNull()
        var accepted = 0
        var alreadyStored = 0
        points.forEach { point ->
            val existing = jdbc.query(
                """SELECT sequence_no, recorded_at, latitude, longitude, accuracy_meters
                     FROM road_trip_track_point WHERE road_trip_id = ? AND client_sample_id = ?""".trimIndent(),
                { rs, _ -> listOf(
                    rs.getLong("sequence_no"), rs.getTimestamp("recorded_at").toInstant(),
                    rs.getDouble("latitude"), rs.getDouble("longitude"), rs.getDouble("accuracy_meters")
                ) }, tripId, point.clientSampleId
            ).firstOrNull()
            if (existing != null) {
                // PostgreSQL TIMESTAMPTZ stores microsecond precision. Compare against the same
                // normalized value that was persisted, otherwise a retry with nanoseconds differs.
                val persistedRecordedAt = point.recordedAt.truncatedTo(ChronoUnit.MICROS)
                val same = existing[0] == point.sequenceNo && existing[1] == persistedRecordedAt &&
                    existing[2] == point.latitude && existing[3] == point.longitude && existing[4] == point.accuracyMeters
                if (!same) throw ConflictException("A GPS sample ID was retried with different coordinates or metadata")
                alreadyStored++
            } else {
                try {
                    RoadTripRules.requireMonotonicAppend(last?.first, last?.second, point)
                } catch (error: IllegalArgumentException) {
                    throw ConflictException(error.message ?: "GPS samples are out of order")
                }
                jdbc.update(
                    """INSERT INTO road_trip_track_point(
                         id, road_trip_id, user_id, client_sample_id, sequence_no, recorded_at,
                         latitude, longitude, accuracy_meters, altitude_meters, speed_mps, heading_degrees,
                         location
                       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ST_SetSRID(ST_MakePoint(?, ?), 4326))""".trimIndent(),
                    UUID.randomUUID(), tripId, userId, point.clientSampleId, point.sequenceNo, Timestamp.from(point.recordedAt.truncatedTo(ChronoUnit.MICROS)),
                    point.latitude, point.longitude, point.accuracyMeters, point.altitudeMeters, point.speedMetersPerSecond, point.headingDegrees,
                    point.longitude, point.latitude
                )
                last = point.sequenceNo to point.recordedAt.truncatedTo(ChronoUnit.MICROS)
                accepted++
            }
        }
        jdbc.update("UPDATE road_trip_entry SET updated_at = now(), row_version = row_version + 1 WHERE id = ?", tripId)
        return TrackAppendResult(accepted, alreadyStored, last?.first)
    }

    @Transactional
    fun stopRecording(userId: UUID, tripId: UUID, languageTag: String = "en"): RoadTripDetails {
        // Match the same per-user lock used by flight writes before checking the shared timeline.
        timelineLock.lockIfExists(userId)
        val active = jdbc.query(
            "SELECT status, capture_mode, travel_mode, started_at, activity_id FROM road_trip_entry WHERE id = ? AND user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE FOR UPDATE",
            { rs, _ -> ActiveRecording(
                rs.getString("status"), rs.getString("capture_mode"), TravelMode.valueOf(rs.getString("travel_mode")),
                rs.getTimestamp("started_at").toInstant(), rs.getObject("activity_id", UUID::class.java)
            ) }, tripId, userId
        ).firstOrNull() ?: throw NotFoundException("Active GPS recording was not found")
        if (active.status != "RECORDING" || active.captureMode != "GPS_RECORDING") {
            throw NotFoundException("Active GPS recording was not found")
        }
        val pointCount = jdbc.queryForObject(
            "SELECT COUNT(*) FROM road_trip_track_point WHERE road_trip_id = ? AND user_id = ?",
            Long::class.java, tripId, userId
        ) ?: 0L
        if (pointCount == 0L) throw ConflictException("The recording has no GPS samples. Keep recording or delete this empty session.")
        val endedAt = Instant.now()
        val startedAt = active.startedAt
        val finalEnd = if (endedAt.isBefore(startedAt)) startedAt.plusMillis(1) else endedAt
        requireNoTimelineOverlap(
            userId, active.activityId, active.travelMode, TemporalRange(startedAt.toEpochMilli(), finalEnd.toEpochMilli()),
            "This recorded road trip overlaps another activity in your timeline. Review the conflicting activity before saving it."
        )
        val updated = jdbc.update(
            """UPDATE road_trip_entry SET status = 'COMPLETED', ended_at = ?,
                      updated_at = now(), row_version = row_version + 1
                 WHERE id = ? AND user_id = ? AND capture_mode = 'GPS_RECORDING' AND status = 'RECORDING'""".trimIndent(),
            Timestamp.from(finalEnd), tripId, userId
        )
        if (updated != 1) throw ConflictException("The recording is already stopped or was not found")
        jdbc.update(
            """UPDATE activity SET status = 'COMPLETED', occupied_start_at = ?, occupied_end_at = ?,
                      row_version = row_version + 1, updated_at = now()
                 WHERE id = (SELECT activity_id FROM road_trip_entry WHERE id = ?) AND user_id = ?""".trimIndent(),
            Timestamp.from(startedAt), Timestamp.from(finalEnd), tripId, userId
        )
        return get(userId, tripId, languageTag = languageTag)
    }

    @Transactional(readOnly = true)
    fun list(userId: UUID, languageTag: String = "en"): List<RoadTripDetails> {
        val ids = jdbc.query(
            "SELECT id FROM road_trip_entry WHERE user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE ORDER BY created_at DESC",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, userId
        )
        val firstTime = countries.firstTimeCountriesByTrip(userId, languageTag)
        return ids.map { withFirstTime(load(userId, it, includePoints = false, languageTag = languageTag), firstTime) }
    }

    @Transactional(readOnly = true)
    fun get(userId: UUID, tripId: UUID, includePoints: Boolean = true, languageTag: String = "en", withFirstTime: Boolean = false): RoadTripDetails {
        val details = load(userId, tripId, includePoints, languageTag)
        // The first-time lookup scans the whole history, so mutations (autosave) skip it; read endpoints ask for it.
        return if (withFirstTime) withFirstTime(details, countries.firstTimeCountriesByTrip(userId, languageTag)) else details
    }

    /** Orders the first-time countries the way the route visits them; a country the stops do not name (a parent unit) follows by name. */
    private fun withFirstTime(
        details: RoadTripDetails,
        firstTime: Map<UUID, List<io.tripventory.countries.application.FirstTimeCountry>>
    ): RoadTripDetails {
        val fresh = firstTime[details.id] ?: return details
        val routeOrder = details.cityStops.filter { !it.transit }.flatMap { it.countryCodes }.distinct()
        val ordered = fresh.sortedWith(compareBy({ routeOrder.indexOf(it.isoAlpha2).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.name }))
        return details.copy(firstTimeCountries = ordered.map { it.name })
    }

    private fun load(userId: UUID, tripId: UUID, includePoints: Boolean, languageTag: String): RoadTripDetails {
        val trip = jdbc.query(
            """SELECT $ROAD_TRIP_COLUMNS FROM road_trip_entry WHERE id = ? AND user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE""".trimIndent(),
            { rs, _ -> RoadTripRow(
                rs.getObject("id", UUID::class.java), rs.getObject("activity_id", UUID::class.java), rs.getString("title"), rs.getString("capture_mode"), rs.getString("travel_mode"), rs.getString("status"),
                rs.getDate("starts_on")?.toLocalDate(), rs.getDate("ends_on")?.toLocalDate(),
                rs.getTime("start_time")?.toLocalTime(), rs.getTime("end_time")?.toLocalTime(), rs.getString("time_zone_id"),
                rs.getTimestamp("started_at")?.toInstant(), rs.getTimestamp("ended_at")?.toInstant(), rs.getString("notes"),
                rs.getLong("row_version"), rs.getTimestamp("created_at").toInstant(), rs.getBoolean("title_is_custom")
            ) }, tripId, userId
        ).firstOrNull() ?: throw NotFoundException("Road trip was not found")

        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val stops = jdbc.query(
            """SELECT s.id, s.ordinal, s.city_geo_entity_id,
                      COALESCE(city_label.name, e.canonical_name) AS city_name,
                      s.arrival_on, s.departure_on, s.note, s.is_transit,
                      COALESCE((SELECT array_agg(DISTINCT country_labels.name ORDER BY country_labels.name)
                                  FROM (
                                    SELECT COALESCE(country_label.name, country.canonical_name) AS name
                                      FROM geo_entity_relationship rel
                                      JOIN geo_entity country ON country.id = rel.parent_geo_entity_id
                                      JOIN territorial_unit_detail unit_detail ON unit_detail.geo_entity_id = country.id
                                      LEFT JOIN LATERAL (
                                        SELECT n.name FROM geo_entity_name n
                                         WHERE n.geo_entity_id = country.id AND lower(n.language_tag) IN (?, ?, 'en')
                                         ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                                  n.is_preferred_name DESC, n.name_type, n.name
                                         LIMIT 1
                                      ) country_label ON TRUE
                                     WHERE rel.child_geo_entity_id = e.id
                                       AND rel.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                                       AND country.entity_type = 'TERRITORIAL_UNIT'
                                       AND unit_detail.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')
                                  ) country_labels), ARRAY[]::text[]) AS country_names,
                      COALESCE((SELECT array_agg(DISTINCT COALESCE(unit_detail.iso_3166_1_alpha2, NULLIF(unit_detail.flag_asset_key, ''))::text ORDER BY COALESCE(unit_detail.iso_3166_1_alpha2, NULLIF(unit_detail.flag_asset_key, ''))::text)
                                  FROM geo_entity_relationship rel
                                  JOIN geo_entity country ON country.id = rel.parent_geo_entity_id
                                  JOIN territorial_unit_detail unit_detail ON unit_detail.geo_entity_id = country.id
                                 WHERE rel.child_geo_entity_id = e.id
                                   AND rel.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                                   AND country.entity_type = 'TERRITORIAL_UNIT'
                                   AND unit_detail.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')
                                   AND COALESCE(unit_detail.iso_3166_1_alpha2, NULLIF(unit_detail.flag_asset_key, '')) IS NOT NULL), ARRAY[]::text[]) AS country_codes,
                      (SELECT ST_Y(ST_PointOnSurface(g.geom)) FROM geo_entity_geometry g WHERE g.geo_entity_id = e.id AND g.geometry_role = 'PRIMARY' LIMIT 1) AS latitude,
                      (SELECT ST_X(ST_PointOnSurface(g.geom)) FROM geo_entity_geometry g WHERE g.geo_entity_id = e.id AND g.geometry_role = 'PRIMARY' LIMIT 1) AS longitude
                 FROM road_trip_city_stop s JOIN geo_entity e ON e.id = s.city_geo_entity_id
                 LEFT JOIN LATERAL (
                    SELECT n.name FROM geo_entity_name n
                     WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                     ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                              n.is_preferred_name DESC, n.name_type, n.name
                     LIMIT 1
                 ) city_label ON TRUE
                WHERE s.road_trip_id = ? AND s.user_id = ? ORDER BY s.ordinal""".trimIndent(),
            { rs, _ -> RoadTripCityStop(
                rs.getObject("id", UUID::class.java), rs.getInt("ordinal"), rs.getObject("city_geo_entity_id", UUID::class.java),
                rs.getString("city_name"), rs.getDate("arrival_on")?.toLocalDate(), rs.getDate("departure_on")?.toLocalDate(), rs.getString("note"),
                (rs.getArray("country_names")?.array as? Array<*>)?.filterIsInstance<String>().orEmpty(),
                rs.getBoolean("is_transit"),
                rs.getObject("latitude")?.let { (it as Number).toDouble() }, rs.getObject("longitude")?.let { (it as Number).toDouble() },
                (rs.getArray("country_codes")?.array as? Array<*>)?.filterIsInstance<String>().orEmpty()
            ) },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            tripId, userId
        )
        val trackStats = jdbc.query(
            "SELECT COUNT(*) AS point_count, MAX(sequence_no) AS last_sequence FROM road_trip_track_point WHERE road_trip_id = ? AND user_id = ?",
            { rs, _ -> rs.getLong("point_count") to (rs.getObject("last_sequence") as? Number)?.toLong() }, tripId, userId
        ).single()
        val count = trackStats.first
        val countries = stops.flatMap { it.countryNames }.distinct().sorted()
        val gpsDistanceKm = jdbc.queryForObject(
            """SELECT COALESCE(SUM(ST_Distance(previous.location::geography, cur.location::geography)), 0) / 1000.0
                 FROM road_trip_track_point cur
                 JOIN road_trip_track_point previous ON previous.road_trip_id = cur.road_trip_id
                  AND previous.sequence_no = (SELECT MAX(p.sequence_no) FROM road_trip_track_point p
                                               WHERE p.road_trip_id = cur.road_trip_id AND p.sequence_no < cur.sequence_no)
                WHERE cur.road_trip_id = ? AND cur.user_id = ?""".trimIndent(),
            Double::class.java, tripId, userId
        ) ?: 0.0
        val cityDistance = if (trip.captureMode == "HISTORICAL_CITIES") calculateHistoricalDistance(userId, tripId, stops, language.baseTag) else null
        val points = if (!includePoints) emptyList() else jdbc.query(
            """SELECT id, client_sample_id, sequence_no, recorded_at, latitude, longitude, accuracy_meters,
                      altitude_meters, speed_mps, heading_degrees
                 FROM road_trip_track_point WHERE road_trip_id = ? AND user_id = ? ORDER BY sequence_no LIMIT 20000""".trimIndent(),
            { rs, _ -> RoadTripTrackPoint(
                rs.getObject("id", UUID::class.java), rs.getObject("client_sample_id", UUID::class.java), rs.getLong("sequence_no"),
                rs.getTimestamp("recorded_at").toInstant(), rs.getDouble("latitude"), rs.getDouble("longitude"), rs.getDouble("accuracy_meters"),
                rs.getObject("altitude_meters")?.let { (it as Number).toDouble() }, rs.getObject("speed_mps")?.let { (it as Number).toDouble() },
                rs.getObject("heading_degrees")?.let { (it as Number).toDouble() }
            ) }, tripId, userId
        )
        return RoadTripDetails(
            trip.id, trip.activityId, trip.title, trip.captureMode, trip.travelMode, trip.status, trip.startsOn, trip.endsOn,
            trip.startedAt, trip.endedAt, trip.notes, trip.rowVersion, trip.createdAt, stops, count, trackStats.second, points,
            countries,
            if (trip.captureMode == "GPS_RECORDING") gpsDistanceKm.takeIf { count >= 2 } else cityDistance?.first,
            when {
                trip.captureMode == "GPS_RECORDING" -> if (language.baseTag == "pl") "Dystans śladu GPS" else "GPS track distance"
                cityDistance != null -> cityDistance.second
                language.baseTag == "pl" -> "Brak danych: współrzędne miasta są niedostępne"
                else -> "Distance unavailable: city coordinates are missing"
            },
            trip.startTime, trip.endTime, trip.timeZoneId, trip.titleIsCustom,
            stops.flatMap { it.countryCodes }.distinct().sorted().mapNotNull { flagToken(it) }
        )
    }

    private fun calculateHistoricalDistance(userId: UUID, tripId: UUID, stops: List<RoadTripCityStop>, languageTag: String): Pair<Double, String>? {
        if (stops.size < 2) return null
        var totalKm = 0.0
        var estimatedLegs = 0
        var missingLegs = 0
        stops.drop(1).forEach { stop ->
            val straightLineKm = jdbc.query(
                """SELECT 2.0 * 6371.0088 * asin(sqrt(least(1.0,
                           power(sin(radians(ST_Y(ST_PointOnSurface(b.geom)) - ST_Y(ST_PointOnSurface(a.geom))) / 2.0), 2) +
                           cos(radians(ST_Y(ST_PointOnSurface(a.geom)))) * cos(radians(ST_Y(ST_PointOnSurface(b.geom)))) *
                           power(sin(radians(ST_X(ST_PointOnSurface(b.geom)) - ST_X(ST_PointOnSurface(a.geom))) / 2.0), 2))))
                     FROM road_trip_city_stop current
                     JOIN geo_entity_geometry b ON b.geo_entity_id = current.city_geo_entity_id AND b.geometry_role = 'PRIMARY'
                     JOIN road_trip_city_stop previous ON previous.road_trip_id = current.road_trip_id AND previous.ordinal = current.ordinal - 1
                     JOIN geo_entity_geometry a ON a.geo_entity_id = previous.city_geo_entity_id AND a.geometry_role = 'PRIMARY'
                    WHERE current.road_trip_id = ? AND current.user_id = ? AND current.ordinal = ?
                    LIMIT 1""".trimIndent(),
                { rs, _ -> rs.getDouble(1) }, tripId, userId, stop.ordinal
            ).firstOrNull()
            if (straightLineKm != null) { totalKm += straightLineKm; estimatedLegs++ } else missingLegs++
        }
        if (estimatedLegs == 0) return null
        val description = if (missingLegs > 0) {
            if (languageTag == "pl") "Szacunkowo w linii prostej: zmierzone odcinki $estimatedLegs, brak współrzędnych dla $missingLegs"
            else "Partial straight-line estimate: $estimatedLegs legs measured, $missingLegs unavailable"
        } else {
            if (languageTag == "pl") "Szacunkowa odległość w linii prostej (Haversine) między punktami miejscowości GeoNames, nie dystans drogowy"
            else "Haversine straight-line estimate between GeoNames place points, not road distance"
        }
        return totalKm to description
    }

    /** Soft-deletes only the `activity` row; trip, stop and track-point rows are preserved until full account erasure. */
    @Transactional
    fun delete(userId: UUID, tripId: UUID) {
        val activityId = jdbc.query(
            "SELECT activity_id FROM road_trip_entry WHERE id = ? AND user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE FOR UPDATE",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, tripId, userId
        ).firstOrNull() ?: throw NotFoundException("Road trip was not found")
        // Reversible soft-delete (OD-08): the trip, its stops and GPS points stay so a restore needs no reconstruction.
        // An unfinished recording would keep holding the one-active-recording-per-user unique index, so end it first.
        jdbc.update(
            """UPDATE road_trip_entry SET status = 'COMPLETED', ended_at = now(), updated_at = now(), row_version = row_version + 1
                WHERE id = ? AND user_id = ? AND capture_mode = 'GPS_RECORDING' AND status = 'RECORDING'""".trimIndent(),
            tripId, userId
        )
        jdbc.update("UPDATE activity SET deleted_at = now(), status = 'SOFT_DELETED', row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ?", activityId, userId)
    }
}

private data class ActiveRecording(
    val status: String,
    val captureMode: String,
    val travelMode: TravelMode,
    val startedAt: Instant,
    val activityId: UUID
)

private data class RoadTripRow(
    val id: UUID,
    val activityId: UUID,
    val title: String,
    val captureMode: String,
    val travelMode: String,
    val status: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    val startTime: LocalTime?,
    val endTime: LocalTime?,
    val timeZoneId: String?,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val notes: String?,
    val rowVersion: Long,
    val createdAt: Instant,
    val titleIsCustom: Boolean
)
