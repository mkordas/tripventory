package io.tripventory.aviation.infrastructure.jdbc

import io.tripventory.aviation.application.PersonalFlightArchivePort
import io.tripventory.shared.api.FlightTrackPointDto
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Profile
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID

@Repository
@Profile("!geonames-import")
class PersonalFlightArchive(
    private val jdbc: JdbcTemplate,
    private val transactions: TransactionTemplate,
    private val json: ObjectMapper,
    @Value("\${tripventory.flight.wingbits.permanent-archive-confirmed:false}") override val permitted: Boolean,
    @Value("\${tripventory.flight.wingbits.archive-attempts-per-day:0}") private val dailyLimit: Int
) : PersonalFlightArchivePort {
    override fun schedule(id: UUID, owner: UUID, leg: String, due: java.time.Instant) {
        jdbc.update(
            """INSERT INTO flight_wingbits_request(flight_id,owner_id,leg,due_at) VALUES (?,?,?,?)
               ON CONFLICT(flight_id) DO UPDATE SET leg=excluded.leg, due_at=excluded.due_at
               WHERE flight_wingbits_request.owner_id=excluded.owner_id""",
            id, owner, leg, java.sql.Timestamp.from(due)
        )
    }

    override fun scheduled(id: UUID, owner: UUID, leg: String): Boolean =
        jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM flight_wingbits_request WHERE flight_id=? AND owner_id=? AND leg=?)",
            Boolean::class.java, id, owner, leg
        ) == true

    // Consume before calling the vendor. A crash cannot trigger duplicate paid requests.
    override fun claimDue(): PersonalFlightArchivePort.Request? = jdbc.query(
        """DELETE FROM flight_wingbits_request WHERE flight_id = (
               SELECT flight_id FROM flight_wingbits_request WHERE due_at <= clock_timestamp()
               ORDER BY due_at LIMIT 1 FOR UPDATE SKIP LOCKED
           ) RETURNING flight_id, owner_id, leg""",
        { rs, _ -> PersonalFlightArchivePort.Request(rs.getObject(1, UUID::class.java), rs.getObject(2, UUID::class.java), rs.getString(3)) }
    ).singleOrNull()

    override fun boundAircraft(id: UUID, owner: UUID, leg: String): String? =
        jdbc.query(
            "SELECT aircraft_hex FROM flight_wingbits_binding WHERE flight_id=? AND owner_id=? AND leg=?",
            { rs, _ -> rs.getString(1) }, id, owner, leg
        ).singleOrNull()

    override fun bind(id: UUID, owner: UUID, leg: String, hex: String) {
        jdbc.update(
            """INSERT INTO flight_wingbits_binding(flight_id, owner_id, leg, aircraft_hex)
               VALUES (?, ?, ?, ?) ON CONFLICT(flight_id) DO UPDATE SET
               leg=excluded.leg, aircraft_hex=excluded.aircraft_hex
               WHERE flight_wingbits_binding.owner_id=excluded.owner_id""",
            id, owner, leg, hex
        )
    }

    override fun read(id: UUID, owner: UUID, leg: String): List<FlightTrackPointDto>? =
        jdbc.query(
            "SELECT observations FROM flight_personal_track WHERE source='WINGBITS' AND flight_id=? AND owner_id=? AND leg=?",
            { rs, _ -> json.readValue(rs.getString(1), Array<FlightTrackPointDto>::class.java).toList() },
            id, owner, leg
        ).singleOrNull()

    // Commit admission before network I/O. A failed or interrupted request still consumes its slot.
    override fun reserve(id: UUID, leg: String): Boolean {
        if (dailyLimit <= 0) return false
        // The global operational budget cannot be erased by deleting a private flight.
        // Store only a one-way leg key, with no account or flight-row identifier.
        val legKey = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(leg.toByteArray(Charsets.UTF_8)))
        return transactions.execute {
            jdbc.execute("SELECT pg_advisory_xact_lock(109305, 1)")
            jdbc.update("DELETE FROM flight_archive_attempt WHERE started_at < clock_timestamp() - interval '24 hours'")
            jdbc.update(
                """INSERT INTO flight_archive_attempt(leg_key)
                   SELECT ? WHERE (SELECT count(*) FROM flight_archive_attempt) < ?
                   AND NOT EXISTS (SELECT 1 FROM flight_archive_attempt
                       WHERE leg_key=? AND started_at > clock_timestamp() - interval '15 minutes')
                   AND NOT EXISTS (SELECT 1 FROM flight_personal_track WHERE source='WINGBITS' AND flight_id=? AND leg=?)""",
                legKey, dailyLimit, legKey, id, leg
            ) == 1
        } == true
    }

    override fun save(id: UUID, owner: UUID, leg: String, points: List<FlightTrackPointDto>) {
        require(permitted && points.size >= 2)
        val bounded = thinTrackPoints(points, MAX_ARCHIVE_POINTS)
        jdbc.update(
            """INSERT INTO flight_personal_track(flight_id, owner_id, leg, source, observations)
               VALUES (?, ?, ?, 'WINGBITS', CAST(? AS jsonb))
               ON CONFLICT(flight_id) DO UPDATE SET source=excluded.source, leg=excluded.leg, observations=excluded.observations,
               acquired_at=now() WHERE flight_personal_track.owner_id=excluded.owner_id
               AND (flight_personal_track.leg<>excluded.leg OR flight_personal_track.source<>excluded.source)""",
            id, owner, leg, json.writeValueAsString(bounded)
        )
    }

    companion object {
        const val MAX_ARCHIVE_POINTS = 2_000

        fun <T> thinTrackPoints(points: List<T>, maxPoints: Int): List<T> {
            if (points.size <= maxPoints || maxPoints < 2) return points
            val step = (points.size - 1).toDouble() / (maxPoints - 1).toDouble()
            return (0 until maxPoints).map { i ->
                if (i == maxPoints - 1) points.last() else points[(i * step).toInt().coerceIn(0, points.lastIndex)]
            }
        }
    }
}
