package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.application.LiveFlightKey
import io.tripventory.aviation.application.TrackPointSnapshot
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.TreeMap
import java.util.UUID

/** Stored shared tracking state for a physical flight leg. Zero PII. */
data class StoredLiveFlightTrack(
    val id: UUID,
    val key: LiveFlightKey,
    val providerCode: String,
    val operationalStatus: String?,
    val phase: String,
    val latitude: Double?,
    val longitude: Double?,
    val altitudeMeters: Int?,
    val groundSpeedKmh: Int?,
    val headingDegrees: Double?,
    val verticalSpeedMps: Double?,
    val observedAt: Instant?,
    val revisedDepartureAt: Instant?,
    val revisedArrivalAt: Instant?,
    val runwayDepartureAt: Instant?,
    val runwayArrivalAt: Instant?,
    val actualDestinationIata: String?,
    val aircraftRegistration: String?,
    val lastPolledAt: Instant,
    val nextPollAfter: Instant?,
    val trackingStopped: Boolean,
    val points: List<TrackPointSnapshot> = emptyList(),
    val providerRetainedFrom: Instant? = null
)

class ExpiredLiveFlightTrackException : RuntimeException("Cached tracking origin has expired")

@Repository
class JdbcLiveFlightTrackRepository(private val jdbc: JdbcTemplate) :
    io.tripventory.aviation.application.LiveFlightTrackStore {
    companion object {
        const val MAX_POINTS_PER_FLIGHT = 720
        const val MIN_POINT_DISTANCE_KM = 2.0
        val MIN_POINT_INTERVAL: Duration = Duration.ofSeconds(30)
    }

    override fun findByKey(key: LiveFlightKey, includePoints: Boolean): StoredLiveFlightTrack? =
        readTrack(key, null, includePoints)

    override fun findProviderByKey(key: LiveFlightKey, providerCode: String, includePoints: Boolean): StoredLiveFlightTrack? =
        readTrack(key, providerCode, includePoints)

    private fun readTrack(key: LiveFlightKey, providerCode: String?, includePoints: Boolean): StoredLiveFlightTrack? {
        val header = jdbc.query(
            """SELECT id, flight_number, departure_date_utc, origin_iata, destination_iata, scheduled_departure_at,
                      provider_code, operational_status, phase,
                      latitude, longitude, altitude_meters, ground_speed_kmh, heading_degrees, vertical_speed_mps,
                      observed_at, revised_departure_at, revised_arrival_at, runway_departure_at, runway_arrival_at,
                      actual_destination_iata, aircraft_registration,
                      last_polled_at, next_poll_after, tracking_stopped, provider_retained_from
                 FROM flight_live_track
                WHERE flight_number = ? AND departure_date_utc = ? AND origin_iata = ? AND destination_iata = ?
                  AND scheduled_departure_at = ?
                  AND provider_code <> 'DEMO_SYNTHETIC'
                  AND provider_code = COALESCE(CAST(? AS text), provider_code)
                  AND (provider_code <> 'AERODATABOX' OR provider_retained_from > statement_timestamp() - interval '167 hours')
                ORDER BY last_polled_at DESC, provider_code ASC
                LIMIT 1""",
            { rs, _ -> mapTrack(rs) },
            key.flightNumber, key.departureDateUtc, key.originIata, key.destinationIata,
            Timestamp.from(key.scheduledDepartureAt), providerCode
        ).firstOrNull() ?: return null
        if (!includePoints) return header
        val points = jdbc.query(
            """SELECT recorded_at, latitude, longitude, altitude_meters, ground_speed_kmh, heading_degrees, vertical_speed_mps
                 FROM flight_track_point
                WHERE track_id = ?
                ORDER BY recorded_at ASC
                LIMIT ?""",
            { rs, _ -> mapPoint(rs) },
            header.id, MAX_POINTS_PER_FLIGHT
        )
        return header.copy(points = points)
    }

    @Transactional
    override fun deferPoll(
        track: StoredLiveFlightTrack,
        nextPollAfter: Instant?,
        trackingStopped: Boolean,
        attemptedAt: Instant,
    ): StoredLiveFlightTrack? {
        // A delayed failed request must not overwrite a newer poll's backoff or reopen a terminal leg.
        jdbc.update(
            """UPDATE flight_live_track SET next_poll_after = ?, tracking_stopped = ?, last_polled_at = ?
                WHERE id = ? AND provider_code = ?
                  AND last_polled_at = ? AND last_polled_at <= ? AND next_poll_after IS NOT DISTINCT FROM ?
                  AND tracking_stopped = false
                  AND (provider_code <> 'AERODATABOX' OR provider_retained_from > statement_timestamp() - interval '167 hours')""",
            nextPollAfter?.let(Timestamp::from), trackingStopped, Timestamp.from(attemptedAt), track.id, track.providerCode,
            Timestamp.from(track.lastPolledAt), Timestamp.from(attemptedAt), track.nextPollAfter?.let(Timestamp::from)
        )
        // A CAS loss returns the still-eligible current row, never the older snapshot.
        return findProviderByKey(track.key, track.providerCode, includePoints = true)
    }

    @Transactional
    override fun upsert(
        track: StoredLiveFlightTrack,
        newPoints: List<TrackPointSnapshot>,
    ): StoredLiveFlightTrack {
        require(track.providerCode != "DEMO_SYNTHETIC") { "Demo tracking must not be persisted in the shared store" }
        if (track.providerCode == "AERODATABOX") {
            if (track.providerRetainedFrom != null) {
                // A response carrying old cached fields may only amend the still-current, unexpired row.
                val current = jdbc.query(
                    """SELECT id FROM flight_live_track
                        WHERE id = ? AND provider_code = 'AERODATABOX' AND provider_retained_from = ?
                          AND provider_retained_from > statement_timestamp() - interval '167 hours'
                        FOR UPDATE""",
                    { rs, _ -> rs.getObject(1, UUID::class.java) }, track.id, Timestamp.from(track.providerRetainedFrom)
                )
                if (current.isEmpty()) throw ExpiredLiveFlightTrackException()
            } else {
                // Clean observations can replace only an expired row from this same provider.
                jdbc.update(
                    """DELETE FROM flight_live_track
                        WHERE flight_number = ? AND departure_date_utc = ? AND origin_iata = ? AND destination_iata = ?
                          AND scheduled_departure_at = ? AND provider_code = 'AERODATABOX'
                          AND provider_retained_from <= statement_timestamp() - interval '167 hours'""",
                    track.key.flightNumber, track.key.departureDateUtc, track.key.originIata, track.key.destinationIata,
                    Timestamp.from(track.key.scheduledDepartureAt)
                )
            }
        }
        val id = jdbc.queryForObject(
            """INSERT INTO flight_live_track(
                   id, flight_number, departure_date_utc, origin_iata, destination_iata, scheduled_departure_at,
                   provider_code, operational_status, phase,
                   latitude, longitude, altitude_meters, ground_speed_kmh, heading_degrees, vertical_speed_mps,
                   observed_at, revised_departure_at, revised_arrival_at, runway_departure_at, runway_arrival_at,
                   actual_destination_iata, aircraft_registration,
                   last_polled_at, next_poll_after, tracking_stopped, updated_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, now())
               ON CONFLICT (flight_number, departure_date_utc, origin_iata, destination_iata, scheduled_departure_at, provider_code) DO UPDATE SET
                   operational_status = CASE WHEN EXCLUDED.last_polled_at >= flight_live_track.last_polled_at THEN COALESCE(EXCLUDED.operational_status, flight_live_track.operational_status) ELSE flight_live_track.operational_status END,
                   phase = CASE WHEN (EXCLUDED.observed_at IS NOT NULL AND (flight_live_track.observed_at IS NULL OR EXCLUDED.observed_at > flight_live_track.observed_at)) OR (EXCLUDED.observed_at IS NOT DISTINCT FROM flight_live_track.observed_at AND EXCLUDED.last_polled_at >= flight_live_track.last_polled_at) THEN EXCLUDED.phase ELSE flight_live_track.phase END,
                   latitude = CASE WHEN EXCLUDED.observed_at IS NOT NULL AND (flight_live_track.observed_at IS NULL OR EXCLUDED.observed_at > flight_live_track.observed_at OR (EXCLUDED.observed_at = flight_live_track.observed_at AND EXCLUDED.last_polled_at >= flight_live_track.last_polled_at)) THEN EXCLUDED.latitude ELSE flight_live_track.latitude END,
                   longitude = CASE WHEN EXCLUDED.observed_at IS NOT NULL AND (flight_live_track.observed_at IS NULL OR EXCLUDED.observed_at > flight_live_track.observed_at OR (EXCLUDED.observed_at = flight_live_track.observed_at AND EXCLUDED.last_polled_at >= flight_live_track.last_polled_at)) THEN EXCLUDED.longitude ELSE flight_live_track.longitude END,
                   altitude_meters = CASE WHEN EXCLUDED.observed_at IS NOT NULL AND (flight_live_track.observed_at IS NULL OR EXCLUDED.observed_at > flight_live_track.observed_at OR (EXCLUDED.observed_at = flight_live_track.observed_at AND EXCLUDED.last_polled_at >= flight_live_track.last_polled_at)) THEN EXCLUDED.altitude_meters ELSE flight_live_track.altitude_meters END,
                   ground_speed_kmh = CASE WHEN EXCLUDED.observed_at IS NOT NULL AND (flight_live_track.observed_at IS NULL OR EXCLUDED.observed_at > flight_live_track.observed_at OR (EXCLUDED.observed_at = flight_live_track.observed_at AND EXCLUDED.last_polled_at >= flight_live_track.last_polled_at)) THEN EXCLUDED.ground_speed_kmh ELSE flight_live_track.ground_speed_kmh END,
                   heading_degrees = CASE WHEN EXCLUDED.observed_at IS NOT NULL AND (flight_live_track.observed_at IS NULL OR EXCLUDED.observed_at > flight_live_track.observed_at OR (EXCLUDED.observed_at = flight_live_track.observed_at AND EXCLUDED.last_polled_at >= flight_live_track.last_polled_at)) THEN EXCLUDED.heading_degrees ELSE flight_live_track.heading_degrees END,
                   vertical_speed_mps = CASE WHEN EXCLUDED.observed_at IS NOT NULL AND (flight_live_track.observed_at IS NULL OR EXCLUDED.observed_at > flight_live_track.observed_at OR (EXCLUDED.observed_at = flight_live_track.observed_at AND EXCLUDED.last_polled_at >= flight_live_track.last_polled_at)) THEN EXCLUDED.vertical_speed_mps ELSE flight_live_track.vertical_speed_mps END,
                   observed_at = CASE WHEN EXCLUDED.observed_at IS NOT NULL AND (flight_live_track.observed_at IS NULL OR EXCLUDED.observed_at > flight_live_track.observed_at OR (EXCLUDED.observed_at = flight_live_track.observed_at AND EXCLUDED.last_polled_at >= flight_live_track.last_polled_at)) THEN EXCLUDED.observed_at ELSE flight_live_track.observed_at END,
                   revised_departure_at = CASE WHEN EXCLUDED.last_polled_at >= flight_live_track.last_polled_at THEN COALESCE(EXCLUDED.revised_departure_at, flight_live_track.revised_departure_at) ELSE flight_live_track.revised_departure_at END,
                   revised_arrival_at = CASE WHEN EXCLUDED.last_polled_at >= flight_live_track.last_polled_at THEN COALESCE(EXCLUDED.revised_arrival_at, flight_live_track.revised_arrival_at) ELSE flight_live_track.revised_arrival_at END,
                   runway_departure_at = CASE WHEN EXCLUDED.last_polled_at >= flight_live_track.last_polled_at THEN COALESCE(EXCLUDED.runway_departure_at, flight_live_track.runway_departure_at) ELSE flight_live_track.runway_departure_at END,
                   runway_arrival_at = CASE WHEN EXCLUDED.last_polled_at >= flight_live_track.last_polled_at THEN COALESCE(EXCLUDED.runway_arrival_at, flight_live_track.runway_arrival_at) ELSE flight_live_track.runway_arrival_at END,
                   actual_destination_iata = CASE WHEN EXCLUDED.last_polled_at >= flight_live_track.last_polled_at THEN COALESCE(EXCLUDED.actual_destination_iata, flight_live_track.actual_destination_iata) ELSE flight_live_track.actual_destination_iata END,
                   aircraft_registration = CASE WHEN EXCLUDED.last_polled_at >= flight_live_track.last_polled_at THEN COALESCE(EXCLUDED.aircraft_registration, flight_live_track.aircraft_registration) ELSE flight_live_track.aircraft_registration END,
                   last_polled_at = GREATEST(EXCLUDED.last_polled_at, flight_live_track.last_polled_at),
                   next_poll_after = CASE WHEN flight_live_track.tracking_stopped OR (EXCLUDED.last_polled_at >= flight_live_track.last_polled_at AND EXCLUDED.tracking_stopped) THEN NULL WHEN EXCLUDED.last_polled_at >= flight_live_track.last_polled_at THEN EXCLUDED.next_poll_after ELSE flight_live_track.next_poll_after END,
                   tracking_stopped = flight_live_track.tracking_stopped OR (EXCLUDED.last_polled_at >= flight_live_track.last_polled_at AND EXCLUDED.tracking_stopped),
                   updated_at = now()
               RETURNING id""",
            UUID::class.java,
            track.id, track.key.flightNumber, track.key.departureDateUtc, track.key.originIata, track.key.destinationIata,
            Timestamp.from(track.key.scheduledDepartureAt),
            track.providerCode, track.operationalStatus, track.phase,
            track.latitude, track.longitude, track.altitudeMeters, track.groundSpeedKmh, track.headingDegrees, track.verticalSpeedMps,
            track.observedAt?.let(Timestamp::from),
            track.revisedDepartureAt?.let(Timestamp::from),
            track.revisedArrivalAt?.let(Timestamp::from),
            track.runwayDepartureAt?.let(Timestamp::from),
            track.runwayArrivalAt?.let(Timestamp::from),
            track.actualDestinationIata,
            track.aircraftRegistration,
            Timestamp.from(track.lastPolledAt),
            track.nextPollAfter?.let(Timestamp::from),
            track.trackingStopped
        ) ?: track.id

        if (newPoints.isNotEmpty()) {
            // An upstream response is additive evidence, never authority to replace
            // an existing recorded trajectory. Retention and point-cap policies are separate.
            var existingCount = jdbc.queryForObject("SELECT count(*) FROM flight_track_point WHERE track_id = ?", Int::class.java, id) ?: 0
            var lastPoint = jdbc.query(
                """SELECT recorded_at, latitude, longitude, altitude_meters, ground_speed_kmh, heading_degrees, vertical_speed_mps
                     FROM flight_track_point WHERE track_id = ? ORDER BY recorded_at DESC LIMIT 1""",
                { rs, _ -> mapPoint(rs) }, id
            ).firstOrNull()
            // The common live append only reads the newest point. A historical
            // batch can fill a hole between two observations, not just prepend
            // before the oldest one. Compare to its actual chronological predecessor.
            fun pointIndex(): TreeMap<Instant, TrackPointSnapshot> = TreeMap<Instant, TrackPointSnapshot>().apply {
                jdbc.query(
                    """SELECT recorded_at, latitude, longitude, altitude_meters, ground_speed_kmh, heading_degrees, vertical_speed_mps
                         FROM flight_track_point WHERE track_id = ? ORDER BY recorded_at ASC""",
                    { rs, _ -> mapPoint(rs) }, id
                ).forEach { put(it.recordedAt, it) }
            }
            val latestExisting = lastPoint?.recordedAt
            var historicalIndex = if (latestExisting != null && newPoints.any { it.recordedAt.isBefore(latestExisting) }) pointIndex() else null
            for (pt in newPoints.sortedBy { it.recordedAt }) {
                val index = historicalIndex
                if (index?.containsKey(pt.recordedAt) == true) continue
                val prev = if (index != null) index.lowerEntry(pt.recordedAt)?.value else lastPoint
                if (prev != null && !shouldKeepPoint(prev, pt)) continue
                if (existingCount >= MAX_POINTS_PER_FLIGHT) {
                    // Thin out every other older cruise point so takeoff, recent cruise, and landing are always preserved.
                    val deleted = jdbc.update(
                        """DELETE FROM flight_track_point
                            WHERE id IN (
                                SELECT id FROM (
                                    SELECT id, row_number() OVER (ORDER BY recorded_at ASC) AS rn,
                                           count(*) OVER () AS total
                                      FROM flight_track_point WHERE track_id = ?
                                ) ranked
                                WHERE rn > 10 AND rn < total - 20 AND rn % 2 = 0
                            )""",
                        id
                    )
                    existingCount = (existingCount - deleted).coerceAtLeast(0)
                    if (historicalIndex != null && deleted > 0) historicalIndex = pointIndex()
                    if (existingCount >= MAX_POINTS_PER_FLIGHT) continue
                }
                val inserted = jdbc.update(
                    """INSERT INTO flight_track_point(
                           track_id, recorded_at, latitude, longitude, altitude_meters, ground_speed_kmh, heading_degrees, vertical_speed_mps)
                       VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                       ON CONFLICT (track_id, recorded_at) DO NOTHING""",
                    id, Timestamp.from(pt.recordedAt), pt.latitude, pt.longitude,
                    pt.altitudeMeters, pt.groundSpeedKmh, pt.headingDegrees, pt.verticalSpeedMps
                )
                if (inserted > 0) {
                    historicalIndex?.put(pt.recordedAt, pt)
                    if (lastPoint?.recordedAt?.let { pt.recordedAt.isAfter(it) } != false) lastPoint = pt
                    existingCount++
                }
            }
        }
        return findProviderByKey(track.key, track.providerCode, includePoints = true)
            ?: if (track.providerCode == "AERODATABOX") throw ExpiredLiveFlightTrackException() else track.copy(id = id)
    }

    private fun shouldKeepPoint(prev: TrackPointSnapshot, next: TrackPointSnapshot): Boolean {
        val elapsed = Duration.between(prev.recordedAt, next.recordedAt)
        if (elapsed.isNegative || elapsed.isZero) return false
        if (elapsed >= MIN_POINT_INTERVAL) return true
        val prevCoord = GeoCoordinate.fromNullable(prev.latitude, prev.longitude) ?: return true
        val nextCoord = GeoCoordinate.fromNullable(next.latitude, next.longitude) ?: return false
        return FlightDistanceCalculator.greatCircleKm(prevCoord, nextCoord) >= MIN_POINT_DISTANCE_KM
    }

    private fun mapTrack(rs: ResultSet): StoredLiveFlightTrack = StoredLiveFlightTrack(
        id = rs.getObject("id", UUID::class.java),
        key = LiveFlightKey(
            flightNumber = rs.getString("flight_number"),
            departureDateUtc = rs.getDate("departure_date_utc").toLocalDate(),
            originIata = rs.getString("origin_iata"),
            destinationIata = rs.getString("destination_iata"),
            scheduledDepartureAt = rs.getTimestamp("scheduled_departure_at").toInstant()
        ),
        providerCode = rs.getString("provider_code"),
        operationalStatus = rs.getString("operational_status"),
        phase = rs.getString("phase"),
        latitude = rs.getObject("latitude") as Double?,
        longitude = rs.getObject("longitude") as Double?,
        altitudeMeters = rs.getObject("altitude_meters") as Int?,
        groundSpeedKmh = rs.getObject("ground_speed_kmh") as Int?,
        headingDegrees = rs.getObject("heading_degrees") as Double?,
        verticalSpeedMps = rs.getObject("vertical_speed_mps") as Double?,
        observedAt = rs.getTimestamp("observed_at")?.toInstant(),
        revisedDepartureAt = rs.getTimestamp("revised_departure_at")?.toInstant(),
        revisedArrivalAt = rs.getTimestamp("revised_arrival_at")?.toInstant(),
        runwayDepartureAt = rs.getTimestamp("runway_departure_at")?.toInstant(),
        runwayArrivalAt = rs.getTimestamp("runway_arrival_at")?.toInstant(),
        actualDestinationIata = rs.getString("actual_destination_iata"),
        aircraftRegistration = rs.getString("aircraft_registration"),
        lastPolledAt = rs.getTimestamp("last_polled_at").toInstant(),
        nextPollAfter = rs.getTimestamp("next_poll_after")?.toInstant(),
        trackingStopped = rs.getBoolean("tracking_stopped"),
        providerRetainedFrom = rs.getTimestamp("provider_retained_from")?.toInstant()
    )

    private fun mapPoint(rs: ResultSet): TrackPointSnapshot = TrackPointSnapshot(
        recordedAt = rs.getTimestamp("recorded_at").toInstant(),
        latitude = rs.getDouble("latitude"),
        longitude = rs.getDouble("longitude"),
        altitudeMeters = rs.getObject("altitude_meters") as Int?,
        groundSpeedKmh = rs.getObject("ground_speed_kmh") as Int?,
        headingDegrees = rs.getObject("heading_degrees") as Double?,
        verticalSpeedMps = rs.getObject("vertical_speed_mps") as Double?
    )
}
