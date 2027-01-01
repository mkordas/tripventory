package io.tripventory.roadtrips.infrastructure.jdbc

import io.tripventory.common.tripStopCountryOrigin
import io.tripventory.roadtrips.application.ActiveRecording
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.roadtrips.application.RoadTripCityStop
import io.tripventory.roadtrips.application.RoadTripRepository
import io.tripventory.roadtrips.application.RoadTripRow
import io.tripventory.roadtrips.application.RoadTripTrackPoint
import io.tripventory.roadtrips.application.StoredTrackPoint
import io.tripventory.roadtrips.application.TrackPointInput
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityRelation
import io.tripventory.shared.domain.ActivityRelationKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TravelMode
import io.tripventory.shared.domain.UserId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit
import java.util.UUID

// Use the same point for route maps and distance estimates. Airports can lack a PRIMARY geometry.
private fun stopPointSql(stopAlias: String) = """
    SELECT COALESCE(
        (SELECT ST_PointOnSurface(g.geom) FROM geo_entity_geometry g
          WHERE g.geo_entity_id = $stopAlias.city_geo_entity_id AND g.geometry_role = 'PRIMARY' LIMIT 1),
        (SELECT ST_SetSRID(ST_MakePoint(d.longitude, d.latitude), 4326) FROM airport_detail d
          WHERE d.geo_entity_id = $stopAlias.city_geo_entity_id)
    ) AS geom
""".trimIndent()

/** Restricts a `road_trip_entry` read to trips whose `activity` is not soft-deleted (TV-202); child rows are kept for restore. */
private const val TRIP_ACTIVITY_IS_ACTIVE = "EXISTS (SELECT 1 FROM activity a WHERE a.id = road_trip_entry.activity_id AND a.user_id = road_trip_entry.user_id AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED')"

private const val ROAD_TRIP_COLUMNS = "id, activity_id, title, capture_mode, travel_mode, status, starts_on, ends_on, start_time, end_time, time_zone_id, started_at, ended_at, notes, row_version, created_at, title_is_custom, date_precision, date_semantics, time_meta::text AS time_meta, order_mode, journey_id"

@Repository
class JdbcRoadTripRepository(private val jdbc: JdbcTemplate) : RoadTripRepository {
    override fun findEntityTypesAndNames(ids: List<UUID>): Map<UUID, Pair<String, String>> {
        if (ids.isEmpty()) return emptyMap()
        val placeholders = ids.joinToString(",") { "?" }
        return jdbc.query(
            "SELECT id, entity_type, canonical_name FROM geo_entity WHERE id IN ($placeholders)",
            { rs, _ -> rs.getObject("id", UUID::class.java) to (rs.getString("entity_type") to rs.getString("canonical_name")) },
            *ids.toTypedArray()
        ).toMap()
    }

    override fun findOccupiedIntervals(userId: UUID, excludeActivityId: UUID): List<ActivityInterval> = jdbc.query(
        """SELECT id, activity_type, status, occupied_start_at, occupied_end_at
             FROM activity WHERE user_id = ? AND id <> ? AND deleted_at IS NULL
               AND status NOT IN ('CANCELLED','SOFT_DELETED')
               AND occupied_start_at IS NOT NULL AND occupied_end_at IS NOT NULL""".trimIndent(),
        { rs, _ -> ActivityInterval(
            ActivityId(rs.getObject("id", UUID::class.java).toString()), UserId(userId.toString()),
            ActivityKind.valueOf(rs.getString("activity_type")), ActivityStatus.valueOf(rs.getString("status")),
            TemporalRange(rs.getTimestamp("occupied_start_at").toInstant().toEpochMilli(), rs.getTimestamp("occupied_end_at").toInstant().toEpochMilli())
        ) }, userId, excludeActivityId
    )

    override fun findActivityRelations(userId: UUID): List<ActivityRelation> = jdbc.query(
        "SELECT activity_id, related_activity_id, relation_type FROM activity_relation WHERE user_id = ?",
        { rs, _ -> ActivityRelation(
            ActivityId(rs.getObject("activity_id", UUID::class.java).toString()),
            ActivityId(rs.getObject("related_activity_id", UUID::class.java).toString()),
            ActivityRelationKind.valueOf(rs.getString("relation_type"))
        ) }, userId
    )

    override fun insertHistoricalActivity(activityId: UUID, userId: UUID, travelMode: TravelMode, startAtMillis: Long?, endAtMillis: Long?) {
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, ?, 'COMPLETED', ?, ?)",
            activityId, userId, travelMode.activityKind.name, startAtMillis?.let(::Timestamp), endAtMillis?.let(::Timestamp)
        )
    }

    override fun insertHistoricalTrip(
        id: UUID, userId: UUID, activityId: UUID, title: String, titleIsCustom: Boolean, travelMode: TravelMode,
        startsOn: LocalDate?, endsOn: LocalDate?, startTime: LocalTime?, endTime: LocalTime?, timeZoneId: String?, notes: String?
    ) {
        jdbc.update(
            """INSERT INTO road_trip_entry(id, user_id, activity_id, title, title_is_custom, capture_mode, travel_mode, status, starts_on, ends_on, start_time, end_time, time_zone_id, notes)
               VALUES (?, ?, ?, ?, ?, 'HISTORICAL_CITIES', ?, 'COMPLETED', ?, ?, ?, ?, ?, ?)""".trimIndent(),
            id, userId, activityId, title, titleIsCustom, travelMode.name, startsOn, endsOn, startTime, endTime, timeZoneId, notes
        )
    }

    override fun insertCityStops(tripId: UUID, userId: UUID, cityStops: List<HistoricalCityStopInput>) {
        cityStops.forEachIndexed { index, stop ->
            jdbc.update(
                """INSERT INTO road_trip_city_stop(id, road_trip_id, user_id, ordinal, city_geo_entity_id, arrival_on, departure_on, note, is_transit, visit_geo_entity_id)
                   VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
                stop.stopId ?: UUID.randomUUID(), tripId, userId, index, stop.geoEntityId, stop.arrivalOn, stop.departureOn, stop.note, stop.transit, stop.visitTargetId
            )
        }
    }

    override fun deleteCityStops(tripId: UUID, userId: UUID) {
        jdbc.update("DELETE FROM road_trip_city_stop WHERE road_trip_id = ? AND user_id = ?", tripId, userId)
    }

    override fun lockHistoricalTrip(tripId: UUID, userId: UUID): Triple<UUID, String, Long>? = jdbc.query(
        "SELECT activity_id, capture_mode, row_version FROM road_trip_entry WHERE id = ? AND user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE FOR UPDATE",
        { rs, _ -> Triple(rs.getObject("activity_id", UUID::class.java), rs.getString("capture_mode"), rs.getLong("row_version")) },
        tripId, userId
    ).firstOrNull()

    override fun updateHistoricalActivity(activityId: UUID, userId: UUID, travelMode: TravelMode, startAtMillis: Long?, endAtMillis: Long?) {
        jdbc.update(
            "UPDATE activity SET activity_type = ?, occupied_start_at = ?, occupied_end_at = ?, updated_at = now() WHERE id = ? AND user_id = ?",
            travelMode.activityKind.name, startAtMillis?.let(::Timestamp), endAtMillis?.let(::Timestamp), activityId, userId
        )
    }

    override fun updateHistoricalTrip(
        tripId: UUID, userId: UUID, title: String, titleIsCustom: Boolean, travelMode: TravelMode,
        startsOn: LocalDate?, endsOn: LocalDate?, startTime: LocalTime?, endTime: LocalTime?, timeZoneId: String?, notes: String?
    ) {
        jdbc.update(
            """UPDATE road_trip_entry
               SET title = ?, title_is_custom = ?, travel_mode = ?, starts_on = ?, ends_on = ?, start_time = ?, end_time = ?, time_zone_id = ?, notes = ?, row_version = row_version + 1, updated_at = now()
               WHERE id = ? AND user_id = ?""".trimIndent(),
            title, titleIsCustom, travelMode.name, startsOn, endsOn, startTime, endTime, timeZoneId, notes, tripId, userId
        )
    }

    override fun hasActiveRecording(userId: UUID): Boolean = jdbc.queryForObject(
        "SELECT EXISTS(SELECT 1 FROM road_trip_entry WHERE user_id = ? AND capture_mode = 'GPS_RECORDING' AND status = 'RECORDING' AND $TRIP_ACTIVITY_IS_ACTIVE)",
        Boolean::class.java, userId
    ) ?: false

    override fun insertRecordingActivity(activityId: UUID, userId: UUID, travelMode: TravelMode) {
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status) VALUES (?, ?, ?, 'CONFIRMED')",
            activityId, userId, travelMode.activityKind.name
        )
    }

    override fun insertRecordingTrip(id: UUID, userId: UUID, activityId: UUID, title: String, titleIsCustom: Boolean, travelMode: TravelMode, startedAt: Instant, notes: String?) {
        jdbc.update(
            """INSERT INTO road_trip_entry(id, user_id, activity_id, title, title_is_custom, capture_mode, travel_mode, status, started_at, notes)
               VALUES (?, ?, ?, ?, ?, 'GPS_RECORDING', ?, 'RECORDING', ?, ?)""".trimIndent(),
            id, userId, activityId, title, titleIsCustom, travelMode.name, Timestamp.from(startedAt), notes
        )
    }

    override fun lockTripForAppend(tripId: UUID, userId: UUID): Triple<String, String, Instant>? = jdbc.query(
        "SELECT status, capture_mode, started_at FROM road_trip_entry WHERE id = ? AND user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE FOR UPDATE",
        { rs, _ -> Triple(rs.getString("status"), rs.getString("capture_mode"), rs.getTimestamp("started_at").toInstant()) }, tripId, userId
    ).firstOrNull()

    override fun findLastTrackPoint(tripId: UUID): Pair<Long, Instant>? = jdbc.query(
        "SELECT sequence_no, recorded_at FROM road_trip_track_point WHERE road_trip_id = ? ORDER BY sequence_no DESC LIMIT 1",
        { rs, _ -> rs.getLong("sequence_no") to rs.getTimestamp("recorded_at").toInstant() }, tripId
    ).firstOrNull()

    override fun findTrackPointByClientSample(tripId: UUID, clientSampleId: UUID): StoredTrackPoint? = jdbc.query(
        """SELECT sequence_no, recorded_at, latitude, longitude, accuracy_meters
             FROM road_trip_track_point WHERE road_trip_id = ? AND client_sample_id = ?""".trimIndent(),
        { rs, _ -> StoredTrackPoint(
            rs.getLong("sequence_no"), rs.getTimestamp("recorded_at").toInstant(),
            rs.getDouble("latitude"), rs.getDouble("longitude"), rs.getDouble("accuracy_meters")
        ) }, tripId, clientSampleId
    ).firstOrNull()

    override fun insertTrackPoint(tripId: UUID, userId: UUID, point: TrackPointInput) {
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
    }

    override fun touchTrip(tripId: UUID) {
        jdbc.update("UPDATE road_trip_entry SET updated_at = now(), row_version = row_version + 1 WHERE id = ?", tripId)
    }

    override fun lockActiveRecording(tripId: UUID, userId: UUID): ActiveRecording? = jdbc.query(
        "SELECT status, capture_mode, travel_mode, started_at, activity_id FROM road_trip_entry WHERE id = ? AND user_id = ? AND capture_mode = 'GPS_RECORDING' AND $TRIP_ACTIVITY_IS_ACTIVE FOR UPDATE",
        { rs, _ -> ActiveRecording(
            rs.getString("status"), rs.getString("capture_mode"), TravelMode.valueOf(rs.getString("travel_mode")),
            rs.getTimestamp("started_at").toInstant(), rs.getObject("activity_id", UUID::class.java)
        ) }, tripId, userId
    ).firstOrNull()

    override fun countTrackPoints(tripId: UUID, userId: UUID): Long = jdbc.queryForObject(
        "SELECT COUNT(*) FROM road_trip_track_point WHERE road_trip_id = ? AND user_id = ?",
        Long::class.java, tripId, userId
    ) ?: 0L

    override fun completeRecording(tripId: UUID, userId: UUID, endedAt: Instant): Int = jdbc.update(
        """UPDATE road_trip_entry SET status = 'COMPLETED', ended_at = ?,
                  updated_at = now(), row_version = row_version + 1
             WHERE id = ? AND user_id = ? AND capture_mode = 'GPS_RECORDING' AND status = 'RECORDING'""".trimIndent(),
        Timestamp.from(endedAt), tripId, userId
    )

    override fun completeRecordingActivity(tripId: UUID, userId: UUID, startedAt: Instant, endedAt: Instant) {
        jdbc.update(
            """UPDATE activity SET status = 'COMPLETED', occupied_start_at = ?, occupied_end_at = ?,
                      row_version = row_version + 1, updated_at = now()
                 WHERE id = (SELECT activity_id FROM road_trip_entry WHERE id = ?) AND user_id = ?""".trimIndent(),
            Timestamp.from(startedAt), Timestamp.from(endedAt), tripId, userId
        )
    }

    override fun listTripIds(userId: UUID): List<UUID> = jdbc.query(
        "SELECT id FROM road_trip_entry WHERE user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE ORDER BY created_at DESC",
        { rs, _ -> rs.getObject(1, UUID::class.java) }, userId
    )

    override fun hasTripEntry(userId: UUID, tripId: UUID): Boolean = jdbc.queryForObject(
        "SELECT EXISTS(SELECT 1 FROM road_trip_entry WHERE id = ? AND user_id = ?)",
        Boolean::class.java, tripId, userId
    ) ?: false

    override fun findTrip(userId: UUID, tripId: UUID): RoadTripRow? = jdbc.query(
        """SELECT $ROAD_TRIP_COLUMNS FROM road_trip_entry WHERE id = ? AND user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE""".trimIndent(),
        { rs, _ -> RoadTripRow(
            rs.getObject("id", UUID::class.java), rs.getObject("activity_id", UUID::class.java), rs.getString("title"), rs.getString("capture_mode"), rs.getString("travel_mode"), rs.getString("status"),
            rs.getDate("starts_on")?.toLocalDate(), rs.getDate("ends_on")?.toLocalDate(),
            rs.getTime("start_time")?.toLocalTime(), rs.getTime("end_time")?.toLocalTime(), rs.getString("time_zone_id"),
            rs.getTimestamp("started_at")?.toInstant(), rs.getTimestamp("ended_at")?.toInstant(), rs.getString("notes"),
            rs.getLong("row_version"), rs.getTimestamp("created_at").toInstant(), rs.getBoolean("title_is_custom"),
            rs.getString("date_precision") ?: "EXACT_DAY",
            rs.getString("date_semantics") ?: "DURATION",
            rs.getString("time_meta"),
            rs.getString("order_mode") ?: "ORDERED",
            rs.getObject("journey_id", UUID::class.java)
        ) }, tripId, userId
    ).firstOrNull()

    override fun findCityStops(userId: UUID, tripId: UUID, languageExactTag: String, languageBaseTag: String): List<RoadTripCityStop> = jdbc.query(
        """SELECT s.id, s.ordinal, s.city_geo_entity_id, e.entity_type,
                      COALESCE(city_label.name, e.canonical_name) AS city_name,
                      s.arrival_on, s.departure_on, s.note, s.is_transit, s.visit_geo_entity_id,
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
                                     WHERE rel.child_geo_entity_id = origin.place_id
                                       AND e.entity_type IN ('CITY','ATTRACTION')  -- airport stops carry no country (TV-289)
                                       AND rel.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                                       AND country.entity_type = 'TERRITORIAL_UNIT'
                                       AND unit_detail.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')
                                  ) country_labels), ARRAY[]::text[]) AS country_names,
                      COALESCE((SELECT array_agg(DISTINCT COALESCE(unit_detail.iso_3166_1_alpha2, NULLIF(unit_detail.flag_asset_key, ''))::text ORDER BY COALESCE(unit_detail.iso_3166_1_alpha2, NULLIF(unit_detail.flag_asset_key, ''))::text)
                                  FROM geo_entity_relationship rel
                                  JOIN geo_entity country ON country.id = rel.parent_geo_entity_id
                                  JOIN territorial_unit_detail unit_detail ON unit_detail.geo_entity_id = country.id
                                 WHERE rel.child_geo_entity_id = origin.place_id
                                   AND e.entity_type IN ('CITY','ATTRACTION')  -- airport stops carry no country (TV-289)
                                   AND rel.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                                   AND country.entity_type = 'TERRITORIAL_UNIT'
                                   AND unit_detail.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')
                                   AND COALESCE(unit_detail.iso_3166_1_alpha2, NULLIF(unit_detail.flag_asset_key, '')) IS NOT NULL), ARRAY[]::text[]) AS country_codes,
                      ST_Y(point.geom) AS latitude, ST_X(point.geom) AS longitude
                 FROM road_trip_city_stop s JOIN geo_entity e ON e.id = s.city_geo_entity_id
                 CROSS JOIN LATERAL (${stopPointSql("s")}) point
                 CROSS JOIN LATERAL (SELECT ${tripStopCountryOrigin("e")} AS place_id) origin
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
            (rs.getArray("country_codes")?.array as? Array<*>)?.filterIsInstance<String>().orEmpty(),
            rs.getObject("visit_geo_entity_id", UUID::class.java), rs.getString("entity_type")
        ) },
        languageExactTag, languageBaseTag, languageExactTag, languageBaseTag,
        languageExactTag, languageBaseTag, languageExactTag, languageBaseTag,
        tripId, userId
    )

    override fun findTrackStats(userId: UUID, tripId: UUID): Pair<Long, Long?> = jdbc.query(
        "SELECT COUNT(*) AS point_count, MAX(sequence_no) AS last_sequence FROM road_trip_track_point WHERE road_trip_id = ? AND user_id = ?",
        { rs, _ -> rs.getLong("point_count") to (rs.getObject("last_sequence") as? Number)?.toLong() }, tripId, userId
    ).single()

    override fun findGpsDistanceKm(userId: UUID, tripId: UUID): Double = jdbc.queryForObject(
        """SELECT COALESCE(SUM(ST_Distance(previous.location::geography, cur.location::geography)), 0) / 1000.0
             FROM road_trip_track_point cur
             JOIN road_trip_track_point previous ON previous.road_trip_id = cur.road_trip_id
              AND previous.sequence_no = (SELECT MAX(p.sequence_no) FROM road_trip_track_point p
                                           WHERE p.road_trip_id = cur.road_trip_id AND p.sequence_no < cur.sequence_no)
            WHERE cur.road_trip_id = ? AND cur.user_id = ?""".trimIndent(),
        Double::class.java, tripId, userId
    ) ?: 0.0

    override fun findTrackPoints(userId: UUID, tripId: UUID): List<RoadTripTrackPoint> = jdbc.query(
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

    override fun findStraightLineKm(userId: UUID, tripId: UUID, ordinal: Int): Double? = jdbc.query(
        """SELECT 2.0 * 6371.0088 * asin(sqrt(least(1.0,
                   power(sin(radians(ST_Y(b.geom) - ST_Y(a.geom)) / 2.0), 2) +
                   cos(radians(ST_Y(a.geom))) * cos(radians(ST_Y(b.geom))) *
                   power(sin(radians(ST_X(b.geom) - ST_X(a.geom)) / 2.0), 2))))
             FROM road_trip_city_stop current
             CROSS JOIN LATERAL (${stopPointSql("current")}) b
             JOIN road_trip_city_stop previous ON previous.road_trip_id = current.road_trip_id AND previous.ordinal = current.ordinal - 1
             CROSS JOIN LATERAL (${stopPointSql("previous")}) a
            WHERE current.road_trip_id = ? AND current.user_id = ? AND current.ordinal = ? AND a.geom IS NOT NULL AND b.geom IS NOT NULL
            LIMIT 1""".trimIndent(),
        { rs, _ -> rs.getDouble(1) }, tripId, userId, ordinal
    ).firstOrNull()

    override fun lockTripActivityId(tripId: UUID, userId: UUID): UUID? = jdbc.query(
        "SELECT activity_id FROM road_trip_entry WHERE id = ? AND user_id = ? AND $TRIP_ACTIVITY_IS_ACTIVE FOR UPDATE",
        { rs, _ -> rs.getObject(1, UUID::class.java) }, tripId, userId
    ).firstOrNull()

    override fun endActiveRecording(tripId: UUID, userId: UUID) {
        jdbc.update(
            """UPDATE road_trip_entry SET status = 'COMPLETED', ended_at = now(), updated_at = now(), row_version = row_version + 1
                WHERE id = ? AND user_id = ? AND capture_mode = 'GPS_RECORDING' AND status = 'RECORDING'""".trimIndent(),
            tripId, userId
        )
    }

    override fun softDeleteActivity(activityId: UUID, userId: UUID) {
        jdbc.update("UPDATE activity SET deleted_at = now(), status = 'SOFT_DELETED', row_version = row_version + 1, updated_at = now() WHERE id = ? AND user_id = ?", activityId, userId)
    }
}
