package io.tripventory.aviation.infrastructure.jdbc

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
    @Value("\${tripventory.flight.opensky.permanent-archive-confirmed:false}") val permitted: Boolean,
    @Value("\${tripventory.flight.opensky.archive-attempts-per-day:0}") private val dailyLimit: Int
) {
    fun read(id: UUID, owner: UUID, leg: String): List<FlightTrackPointDto>? =
        jdbc.query(
            "SELECT observations FROM flight_personal_track WHERE flight_id=? AND owner_id=? AND leg=?",
            { rs, _ -> json.readValue(rs.getString(1), Array<FlightTrackPointDto>::class.java).toList() },
            id, owner, leg
        ).singleOrNull()

    // Commit admission before network I/O. A failed or interrupted request still consumes its slot.
    fun reserve(id: UUID, leg: String): Boolean {
        if (!permitted || dailyLimit <= 0) return false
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
                   AND NOT EXISTS (SELECT 1 FROM flight_personal_track WHERE flight_id=? AND leg=?)""",
                legKey, dailyLimit, legKey, id, leg
            ) == 1
        } == true
    }

    fun save(id: UUID, owner: UUID, leg: String, points: List<FlightTrackPointDto>) {
        require(permitted && points.size >= 2)
        jdbc.update(
            """INSERT INTO flight_personal_track(flight_id, owner_id, leg, source, observations)
               VALUES (?, ?, ?, 'OPENSKY', CAST(? AS jsonb))
               ON CONFLICT(flight_id) DO UPDATE SET leg=excluded.leg, observations=excluded.observations,
               acquired_at=now() WHERE flight_personal_track.owner_id=excluded.owner_id
               AND flight_personal_track.leg<>excluded.leg""",
            id, owner, leg, json.writeValueAsString(points)
        )
    }
}
