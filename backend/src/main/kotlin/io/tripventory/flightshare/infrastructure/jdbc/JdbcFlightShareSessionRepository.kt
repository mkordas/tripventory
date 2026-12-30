package io.tripventory.flightshare.infrastructure.jdbc

import io.tripventory.flightshare.domain.FlightCanonicalMatcher
import io.tripventory.shared.api.AlertPreferencesDto
import io.tripventory.shared.api.FlightShareSessionMode
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.shared.api.ShareableFlightLegDto
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

data class OwnedFlightForShare(
    val flightId: UUID,
    val userId: UUID,
    val flightNumber: String,
    val marketingCarrierCode: String?,
    val operatingCarrierCode: String?,
    val originAirportId: UUID,
    val destinationAirportId: UUID,
    val originIata: String,
    val destinationIata: String,
    val originCity: String?,
    val destinationCity: String?,
    val originLat: Double?,
    val originLon: Double?,
    val destLat: Double?,
    val destLon: Double?,
    val scheduledDepLocal: String?,
    val scheduledArrLocal: String?,
    val departureZone: String?,
    val arrivalZone: String?,
    val scheduledDepAt: Instant?,
    val scheduledArrAt: Instant?,
    val dateOnly: Boolean,
    val status: String,
    val timePrecision: String,
) {
    fun signature() = FlightCanonicalMatcher.LegSignature(
        originIata = originIata,
        destinationIata = destinationIata,
        serviceDate = scheduledDepLocal?.take(10),
        flightNumber = flightNumber,
        operatingCarrierCode = operatingCarrierCode ?: marketingCarrierCode,
        scheduledDepartureAt = scheduledDepAt,
        dateOnly = dateOnly,
    )

    fun toDto(isReturn: Boolean = false, connectionWaitMinutes: Int? = null, selectedByDefault: Boolean = false) =
        ShareableFlightLegDto(
            flightId = flightId.toString(),
            flightNumber = flightNumber,
            airlineCode = operatingCarrierCode ?: marketingCarrierCode ?: flightNumber.take(2).takeIf { it.length == 2 && it.all(Char::isLetter) },
            originIata = originIata,
            destinationIata = destinationIata,
            originCity = originCity,
            destinationCity = destinationCity,
            scheduledDepartureLocal = scheduledDepLocal,
            scheduledArrivalLocal = scheduledArrLocal,
            departureZone = departureZone,
            arrivalZone = arrivalZone,
            scheduledDepartureUtc = scheduledDepAt?.toString(),
            scheduledArrivalUtc = scheduledArrAt?.toString(),
            dateOnly = dateOnly,
            status = status,
            originLat = originLat,
            originLon = originLon,
            destLat = destLat,
            destLon = destLon,
            isReturn = isReturn,
            connectionWaitMinutes = connectionWaitMinutes,
            selectedByDefault = selectedByDefault,
        )
}

data class ShareSessionRow(
    val id: UUID,
    val hostUserId: UUID,
    val mode: FlightShareSessionMode,
    val status: String,
    val tokenHash: String?,
    val tokenPrefix: String?,
    val shortCodeHash: String?,
    val shortCodeDisplay: String?,
    val shortCodeAttempts: Int,
    val admissionExpiresAt: Instant?,
    val accessExpiresAt: Instant?,
    val admissionsClosedAt: Instant?,
    val revokedAt: Instant?,
    val nearbyTokenHash: String?,
    val nearbySymbolKey: String?,
    val nearbyPhrase: String?,
    val nearbyMatchNumber: String?,
    val nearbyExpiresAt: Instant?,
    val createdAt: Instant,
)

data class SessionLegRow(
    val id: UUID,
    val sessionId: UUID,
    val hostFlightId: UUID?,
    val legOrder: Int,
    val canonicalKey: String,
    val flightNumber: String,
    val airlineCode: String?,
    val operatingCarrierCode: String?,
    val originAirportId: UUID?,
    val destinationAirportId: UUID?,
    val originIata: String,
    val destinationIata: String,
    val originCity: String?,
    val destinationCity: String?,
    val scheduledDepLocal: String?,
    val scheduledArrLocal: String?,
    val departureZone: String?,
    val arrivalZone: String?,
    val scheduledDepAt: Instant?,
    val scheduledArrAt: Instant?,
    val dateOnly: Boolean,
    val flightStatus: String,
    val originLat: Double?,
    val originLon: Double?,
    val destLat: Double?,
    val destLon: Double?,
) {
    fun signature() = FlightCanonicalMatcher.LegSignature(
        originIata = originIata,
        destinationIata = destinationIata,
        serviceDate = scheduledDepLocal?.take(10),
        flightNumber = flightNumber,
        operatingCarrierCode = operatingCarrierCode ?: airlineCode,
        scheduledDepartureAt = scheduledDepAt,
        dateOnly = dateOnly,
    )

    fun toShareableDto(selectedByDefault: Boolean = true) = ShareableFlightLegDto(
        flightId = hostFlightId?.toString() ?: id.toString(),
        flightNumber = flightNumber,
        airlineCode = airlineCode,
        originIata = originIata,
        destinationIata = destinationIata,
        originCity = originCity,
        destinationCity = destinationCity,
        scheduledDepartureLocal = scheduledDepLocal,
        scheduledArrivalLocal = scheduledArrLocal,
        departureZone = departureZone,
        arrivalZone = arrivalZone,
        scheduledDepartureUtc = scheduledDepAt?.toString(),
        scheduledArrivalUtc = scheduledArrAt?.toString(),
        dateOnly = dateOnly,
        status = flightStatus,
        originLat = originLat,
        originLon = originLon,
        destLat = destLat,
        destLon = destLon,
        selectedByDefault = selectedByDefault,
    )
}

data class ParticipantRow(
    val id: UUID,
    val sessionId: UUID,
    val userId: UUID?,
    val guestTokenHash: String?,
    val guestNickname: String?,
    val role: ShareParticipantRole,
    val verified: Boolean,
    val acceptedLegKeys: List<String>,
    val linkedFlightIds: List<UUID>,
    val status: String,
    val alerts: AlertPreferencesDto,
    val joinedAt: Instant,
)

/**
 * JDBC repository for Fly Together sessions, legs, participants, and read-only flight projections.
 * STRICT PRIVACY INVARIANT: never selects from `flight_booking_detail` or reads seat/notes/email.
 */
@Repository
class JdbcFlightShareSessionRepository(private val jdbc: JdbcTemplate) {

    fun loadOwnedFlight(userId: UUID, flightId: UUID): OwnedFlightForShare? = jdbc.query(
        baseFlightSelect() + " WHERE f.activity_id = ? AND f.user_id = ? AND a.deleted_at IS NULL",
        { rs, _ -> mapOwnedFlight(rs) },
        flightId, userId,
    ).firstOrNull()

    fun loadOwnedFlights(userId: UUID, flightIds: List<UUID>): List<OwnedFlightForShare> {
        if (flightIds.isEmpty()) return emptyList()
        val placeholders = flightIds.joinToString(",") { "?" }
        val params = Array<Any>(flightIds.size + 1) { if (it < flightIds.size) flightIds[it] else userId }
        return jdbc.query(
            baseFlightSelect() + " WHERE f.activity_id IN ($placeholders) AND f.user_id = ? AND a.deleted_at IS NULL",
            { rs, _ -> mapOwnedFlight(rs) },
            *params,
        )
    }

    /** Loads all active timed flights for a user within a ±7 day window around [primary] for connection & return discovery. */
    fun loadNearbyFlightsForUser(userId: UUID, primary: OwnedFlightForShare): List<OwnedFlightForShare> {
        val anchor = primary.scheduledDepAt ?: return listOf(primary)
        val from = Timestamp.from(anchor.minusSeconds(2 * 86_400L))
        val to = Timestamp.from(anchor.plusSeconds(14 * 86_400L))
        return jdbc.query(
            baseFlightSelect() +
                " WHERE f.user_id = ? AND a.deleted_at IS NULL AND f.flight_status <> 'CANCELLED'" +
                " AND f.scheduled_departure_at BETWEEN ? AND ?" +
                " ORDER BY f.scheduled_departure_at ASC",
            { rs, _ -> mapOwnedFlight(rs) },
            userId, from, to,
        )
    }

    /** Finds a recipient's own saved flights within ±2 days of [reference] for canonical codeshare deduplication. */
    fun loadUserFlightsNearDate(userId: UUID, reference: SessionLegRow): List<OwnedFlightForShare> {
        val anchor = reference.scheduledDepAt
        return if (anchor != null) {
            jdbc.query(
                baseFlightSelect() +
                    " WHERE f.user_id = ? AND a.deleted_at IS NULL AND f.flight_status <> 'CANCELLED'" +
                    " AND ((f.scheduled_departure_at BETWEEN ? AND ?) OR f.scheduled_departure_date = ?)",
                { rs, _ -> mapOwnedFlight(rs) },
                userId,
                Timestamp.from(anchor.minusSeconds(2 * 86_400L)),
                Timestamp.from(anchor.plusSeconds(2 * 86_400L)),
                reference.scheduledDepLocal?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() },
            )
        } else {
            val localDate = reference.scheduledDepLocal?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
                ?: return emptyList()
            jdbc.query(
                baseFlightSelect() +
                    " WHERE f.user_id = ? AND a.deleted_at IS NULL AND f.flight_status <> 'CANCELLED'" +
                    " AND (f.scheduled_departure_date = ? OR f.scheduled_departure_local::date = ?)",
                { rs, _ -> mapOwnedFlight(rs) },
                userId, localDate, localDate,
            )
        }
    }

    fun insertSession(row: ShareSessionRow) {
        jdbc.update(
            """INSERT INTO flight_share_session(
                   id, host_user_id, mode, status, token_hash, token_prefix,
                   short_code_hash, short_code_display, short_code_attempts,
                   admission_expires_at, access_expires_at, admissions_closed_at, revoked_at,
                   nearby_token_hash, nearby_symbol_key, nearby_phrase, nearby_match_number, nearby_expires_at,
                   created_at, updated_at
               ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,now())""",
            row.id, row.hostUserId, row.mode.name, row.status, row.tokenHash, row.tokenPrefix,
            row.shortCodeHash, row.shortCodeDisplay, row.shortCodeAttempts,
            row.admissionExpiresAt?.let(Timestamp::from),
            row.accessExpiresAt?.let(Timestamp::from),
            row.admissionsClosedAt?.let(Timestamp::from),
            row.revokedAt?.let(Timestamp::from),
            row.nearbyTokenHash, row.nearbySymbolKey, row.nearbyPhrase, row.nearbyMatchNumber,
            row.nearbyExpiresAt?.let(Timestamp::from),
            Timestamp.from(row.createdAt),
        )
    }

    fun insertSessionLeg(leg: SessionLegRow) {
        jdbc.update(
            """INSERT INTO flight_share_session_leg(
                   id, session_id, host_flight_id, leg_order, canonical_key, flight_number,
                   airline_code, operating_carrier_code, origin_airport_id, destination_airport_id,
                   origin_iata, destination_iata, origin_city, destination_city,
                   scheduled_dep_local, scheduled_arr_local, departure_zone, arrival_zone,
                   scheduled_dep_at, scheduled_arr_at, date_only, flight_status,
                   origin_lat, origin_lon, dest_lat, dest_lon
               ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
               ON CONFLICT (session_id, canonical_key) DO NOTHING""",
            leg.id, leg.sessionId, leg.hostFlightId, leg.legOrder, leg.canonicalKey, leg.flightNumber,
            leg.airlineCode, leg.operatingCarrierCode, leg.originAirportId, leg.destinationAirportId,
            leg.originIata, leg.destinationIata, leg.originCity, leg.destinationCity,
            leg.scheduledDepLocal, leg.scheduledArrLocal, leg.departureZone, leg.arrivalZone,
            leg.scheduledDepAt?.let(Timestamp::from), leg.scheduledArrAt?.let(Timestamp::from),
            leg.dateOnly, leg.flightStatus, leg.originLat, leg.originLon, leg.destLat, leg.destLon,
        )
    }

    fun findSessionById(sessionId: UUID): ShareSessionRow? =
        jdbc.query("SELECT * FROM flight_share_session WHERE id = ?", { rs, _ -> mapSession(rs) }, sessionId).firstOrNull()

    fun findSessionByTokenHash(tokenHash: String): ShareSessionRow? =
        jdbc.query("SELECT * FROM flight_share_session WHERE token_hash = ?", { rs, _ -> mapSession(rs) }, tokenHash).firstOrNull()

    fun findSessionByPreviousTokenHash(tokenHash: String): ShareSessionRow? = jdbc.query(
        """SELECT s.*
             FROM flight_share_session s
             JOIN flight_share_session_previous_token pt ON pt.session_id = s.id
            WHERE pt.token_hash = ?""",
        { rs, _ -> mapSession(rs) },
        tokenHash,
    ).firstOrNull()

    fun findSessionByShortCodeHash(shortCodeHash: String): ShareSessionRow? =
        jdbc.query("SELECT * FROM flight_share_session WHERE short_code_hash = ?", { rs, _ -> mapSession(rs) }, shortCodeHash).firstOrNull()

    fun findSessionByNearbyTokenHash(tokenHash: String): ShareSessionRow? =
        jdbc.query("SELECT * FROM flight_share_session WHERE nearby_token_hash = ?", { rs, _ -> mapSession(rs) }, tokenHash).firstOrNull()

    fun findSessionsForHostFlight(hostUserId: UUID, flightId: UUID): List<ShareSessionRow> = jdbc.query(
        """SELECT DISTINCT s.*
             FROM flight_share_session s
             JOIN flight_share_session_leg l ON l.session_id = s.id
            WHERE s.host_user_id = ? AND l.host_flight_id = ?
            ORDER BY s.created_at DESC""",
        { rs, _ -> mapSession(rs) },
        hostUserId, flightId,
    )

    fun loadSessionLegs(sessionId: UUID): List<SessionLegRow> = jdbc.query(
        "SELECT * FROM flight_share_session_leg WHERE session_id = ? ORDER BY leg_order ASC",
        { rs, _ -> mapSessionLeg(rs) },
        sessionId,
    )

    fun lockSessionForUpdate(sessionId: UUID): ShareSessionRow? =
        jdbc.query("SELECT * FROM flight_share_session WHERE id = ? FOR UPDATE", { rs, _ -> mapSession(rs) }, sessionId).firstOrNull()

    fun renewSessionAtomic(
        sessionId: UUID,
        newTokenHash: String,
        newTokenPrefix: String,
        newShortCodeHash: String,
        newShortCodeDisplay: String,
        admissionExpiresAt: Instant,
        nearbyTokenHash: String?,
        nearbySymbolKey: String?,
        nearbyPhrase: String?,
        nearbyMatchNumber: String?,
        nearbyExpiresAt: Instant?,
    ) {
        jdbc.update(
            """INSERT INTO flight_share_session_previous_token(token_hash, session_id, retired_at)
               SELECT token_hash, id, now()
                 FROM flight_share_session
                WHERE id = ? AND token_hash IS NOT NULL AND status <> 'REVOKED'
               ON CONFLICT (token_hash) DO NOTHING""",
            sessionId,
        )
        jdbc.update(
            """UPDATE flight_share_session
                  SET status = 'ACTIVE',
                      token_hash = ?,
                      token_prefix = ?,
                      short_code_hash = ?,
                      short_code_display = ?,
                      short_code_attempts = 0,
                      admission_expires_at = ?,
                      admissions_closed_at = NULL,
                      nearby_token_hash = ?,
                      nearby_symbol_key = ?,
                      nearby_phrase = ?,
                      nearby_match_number = ?,
                      nearby_expires_at = ?,
                      updated_at = now()
                WHERE id = ? AND status <> 'REVOKED'""",
            newTokenHash,
            newTokenPrefix,
            newShortCodeHash,
            newShortCodeDisplay,
            Timestamp.from(admissionExpiresAt),
            nearbyTokenHash,
            nearbySymbolKey,
            nearbyPhrase,
            nearbyMatchNumber,
            nearbyExpiresAt?.let(Timestamp::from),
            sessionId,
        )
    }

    fun updateSessionAdmissions(sessionId: UUID, status: String, admissionExpiresAt: Instant?, closedAt: Instant?) {
        jdbc.update(
            """UPDATE flight_share_session
                  SET status = ?, admission_expires_at = ?, admissions_closed_at = ?, updated_at = now()
                WHERE id = ?""",
            status, admissionExpiresAt?.let(Timestamp::from), closedAt?.let(Timestamp::from), sessionId,
        )
    }

    fun revokeSession(sessionId: UUID, now: Instant) {
        jdbc.update(
            """UPDATE flight_share_session
                  SET status = 'REVOKED', revoked_at = ?, admissions_closed_at = COALESCE(admissions_closed_at, ?),
                      nearby_token_hash = NULL, nearby_expires_at = NULL, updated_at = now()
                WHERE id = ?""",
            Timestamp.from(now), Timestamp.from(now), sessionId,
        )
    }

    fun updateNearby(sessionId: UUID, tokenHash: String?, symbolKey: String?, phrase: String?, matchNumber: String?, expiresAt: Instant?) {
        jdbc.update(
            """UPDATE flight_share_session
                  SET nearby_token_hash = ?, nearby_symbol_key = ?, nearby_phrase = ?, nearby_match_number = ?,
                      nearby_expires_at = ?, updated_at = now()
                WHERE id = ?""",
            tokenHash, symbolKey, phrase, matchNumber, expiresAt?.let(Timestamp::from), sessionId,
        )
    }

    fun incrementShortCodeAttempts(sessionId: UUID): Int =
        jdbc.queryForObject(
            "UPDATE flight_share_session SET short_code_attempts = short_code_attempts + 1, updated_at = now() WHERE id = ? RETURNING short_code_attempts",
            Int::class.java,
            sessionId,
        ) ?: 0

    fun upsertParticipant(row: ParticipantRow): ParticipantRow {
        if (row.userId != null) {
            jdbc.update { con ->
                val ps = con.prepareStatement(
                    """INSERT INTO flight_share_participant(
                           id, session_id, user_id, guest_token_hash, guest_nickname, role, verified,
                           accepted_leg_keys, linked_flight_ids, status,
                           alert_delays_cancellations, alert_departure_landing, alert_personal_confirmation,
                           alert_approaching_arrival, alert_gate_terminal, joined_at
                       ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                       ON CONFLICT (session_id, user_id) WHERE user_id IS NOT NULL DO UPDATE
                       SET role = EXCLUDED.role,
                           verified = EXCLUDED.verified,
                           accepted_leg_keys = EXCLUDED.accepted_leg_keys,
                           linked_flight_ids = EXCLUDED.linked_flight_ids,
                           status = EXCLUDED.status,
                           left_at = NULL""",
                )
                bindParticipant(ps, con, row)
                ps
            }
            return findParticipantBySessionAndUser(row.sessionId, row.userId) ?: row
        }
        jdbc.update { con ->
            val ps = con.prepareStatement(
                """INSERT INTO flight_share_participant(
                       id, session_id, user_id, guest_token_hash, guest_nickname, role, verified,
                       accepted_leg_keys, linked_flight_ids, status,
                       alert_delays_cancellations, alert_departure_landing, alert_personal_confirmation,
                       alert_approaching_arrival, alert_gate_terminal, joined_at
                   ) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
            )
            bindParticipant(ps, con, row)
            ps
        }
        return row
    }

    private fun bindParticipant(ps: java.sql.PreparedStatement, con: java.sql.Connection, row: ParticipantRow) {
        ps.setObject(1, row.id)
        ps.setObject(2, row.sessionId)
        ps.setObject(3, row.userId)
        ps.setString(4, row.guestTokenHash)
        ps.setString(5, row.guestNickname)
        ps.setString(6, row.role.name)
        ps.setBoolean(7, row.verified)
        ps.setArray(8, con.createArrayOf("text", row.acceptedLegKeys.toTypedArray()))
        ps.setArray(9, con.createArrayOf("uuid", row.linkedFlightIds.toTypedArray()))
        ps.setString(10, row.status)
        ps.setBoolean(11, row.alerts.delaysAndCancellations)
        ps.setBoolean(12, row.alerts.departureAndLanding)
        ps.setBoolean(13, row.alerts.personalConfirmation)
        ps.setBoolean(14, row.alerts.approachingArrival)
        ps.setBoolean(15, row.alerts.gateAndTerminalChanges)
        ps.setTimestamp(16, Timestamp.from(row.joinedAt))
    }

    fun findParticipantById(id: UUID): ParticipantRow? =
        jdbc.query("SELECT * FROM flight_share_participant WHERE id = ?", { rs, _ -> mapParticipant(rs) }, id).firstOrNull()

    fun findParticipantBySessionAndUser(sessionId: UUID, userId: UUID): ParticipantRow? =
        jdbc.query(
            "SELECT * FROM flight_share_participant WHERE session_id = ? AND user_id = ?",
            { rs, _ -> mapParticipant(rs) },
            sessionId, userId,
        ).firstOrNull()

    fun findParticipantByGuestTokenHash(guestTokenHash: String): ParticipantRow? =
        jdbc.query(
            "SELECT * FROM flight_share_participant WHERE guest_token_hash = ? AND status = 'ACTIVE'",
            { rs, _ -> mapParticipant(rs) },
            guestTokenHash,
        ).firstOrNull()

    fun updateGuestParticipantInPlace(
        participantId: UUID,
        role: ShareParticipantRole,
        nickname: String?,
        acceptedLegKeys: List<String>,
    ) {
        jdbc.update { con ->
            val ps = con.prepareStatement(
                """UPDATE flight_share_participant
                      SET role = ?, guest_nickname = ?, accepted_leg_keys = ?, status = 'ACTIVE', left_at = NULL
                    WHERE id = ? AND user_id IS NULL""",
            )
            ps.setString(1, role.name)
            ps.setString(2, nickname)
            ps.setArray(3, con.createArrayOf("text", acceptedLegKeys.toTypedArray()))
            ps.setObject(4, participantId)
            ps
        }
    }

    fun leaveGuestParticipant(participantId: UUID, now: Instant) {
        jdbc.update(
            "UPDATE flight_share_participant SET status = 'LEFT', guest_token_hash = NULL, left_at = ? WHERE id = ? AND user_id IS NULL",
            Timestamp.from(now), participantId,
        )
    }

    fun upgradeGuestToUser(guestTokenHash: String, sessionId: UUID, userId: UUID, role: ShareParticipantRole, linkedFlightIds: List<UUID>, legKeys: List<String>): Boolean {
        // Delete existing guest row if user already has a participant row; otherwise promote in place.
        val existing = findParticipantBySessionAndUser(sessionId, userId)
        if (existing != null) {
            return jdbc.update(
                "DELETE FROM flight_share_participant WHERE guest_token_hash = ? AND session_id = ?",
                guestTokenHash, sessionId,
            ) > 0
        }
        return jdbc.update { con ->
            val ps = con.prepareStatement(
                """UPDATE flight_share_participant
                      SET user_id = ?, guest_token_hash = NULL, verified = TRUE, role = ?,
                          accepted_leg_keys = ?, linked_flight_ids = ?, status = 'ACTIVE', left_at = NULL
                    WHERE guest_token_hash = ? AND session_id = ? AND status = 'ACTIVE'""",
            )
            ps.setObject(1, userId)
            ps.setString(2, role.name)
            ps.setArray(3, con.createArrayOf("text", legKeys.toTypedArray()))
            ps.setArray(4, con.createArrayOf("uuid", linkedFlightIds.toTypedArray()))
            ps.setString(5, guestTokenHash)
            ps.setObject(6, sessionId)
            ps
        } > 0
    }

    fun listParticipantsForSession(sessionId: UUID): List<ParticipantRow> = jdbc.query(
        "SELECT * FROM flight_share_participant WHERE session_id = ? AND status = 'ACTIVE' ORDER BY joined_at ASC",
        { rs, _ -> mapParticipant(rs) },
        sessionId,
    )

    fun listParticipantsForUser(userId: UUID): List<ParticipantRow> = jdbc.query(
        "SELECT * FROM flight_share_participant WHERE user_id = ? AND status IN ('ACTIVE', 'REVOKED') ORDER BY joined_at DESC",
        { rs, _ -> mapParticipant(rs) },
        userId,
    )

    fun updateParticipantStatus(participantId: UUID, status: String, now: Instant) {
        jdbc.update(
            "UPDATE flight_share_participant SET status = ?, left_at = ? WHERE id = ?",
            status, Timestamp.from(now), participantId,
        )
    }

    fun revokeParticipantsForSession(sessionId: UUID, now: Instant) {
        jdbc.update(
            "UPDATE flight_share_participant SET status = 'REVOKED', left_at = ? WHERE session_id = ? AND status = 'ACTIVE' AND role IN ('FOLLOWER', 'GUEST_PARTICIPANT')",
            Timestamp.from(now), sessionId,
        )
    }

    /** Revokes active participations in both directions between two blocked accounts. Private flight copies stay intact. */
    fun revokeParticipantsBetweenUsers(userA: UUID, userB: UUID, now: Instant): Int = jdbc.update(
        """UPDATE flight_share_participant p
              SET status = 'REVOKED', left_at = ?
             FROM flight_share_session s
            WHERE p.session_id = s.id
              AND p.status = 'ACTIVE'
              AND ((s.host_user_id = ? AND p.user_id = ?) OR (s.host_user_id = ? AND p.user_id = ?))""",
        Timestamp.from(now), userA, userB, userB, userA,
    )

    /** Revokes observer access delivered via recurring sharing when the sender excludes that flight. */
    fun revokeRecurringParticipantsForFlight(senderUserId: UUID, recipientUserId: UUID, flightId: UUID, now: Instant): Int = jdbc.update(
        """UPDATE flight_share_participant p
              SET status = 'REVOKED', left_at = ?
             FROM flight_share_session s
             JOIN flight_share_session_leg l ON l.session_id = s.id
            WHERE p.session_id = s.id
              AND s.host_user_id = ?
              AND s.mode = 'DIRECT_ONLY'
              AND p.user_id = ?
              AND p.role = 'FOLLOWER'
              AND p.status = 'ACTIVE'
              AND l.host_flight_id = ?""",
        Timestamp.from(now), senderUserId, recipientUserId, flightId,
    )

    fun updateParticipantAlerts(participantId: UUID, userId: UUID, alerts: AlertPreferencesDto): Boolean =
        jdbc.update(
            """UPDATE flight_share_participant
                  SET alert_delays_cancellations = ?, alert_departure_landing = ?,
                      alert_personal_confirmation = ?, alert_approaching_arrival = ?, alert_gate_terminal = ?
                WHERE id = ? AND user_id = ?""",
            alerts.delaysAndCancellations, alerts.departureAndLanding,
            alerts.personalConfirmation, alerts.approachingArrival, alerts.gateAndTerminalChanges,
            participantId, userId,
        ) > 0

    fun recordPersonalArrival(flightId: UUID, userId: UUID, note: String?, idempotencyKey: String, now: Instant) {
        jdbc.update(
            """INSERT INTO flight_personal_arrival(id, flight_id, user_id, note, idempotency_key, confirmed_at)
               VALUES (?,?,?,?,?,?)
               ON CONFLICT (flight_id, user_id) DO NOTHING""",
            UUID.randomUUID(), flightId, userId, note?.take(240), idempotencyKey, Timestamp.from(now),
        )
    }

    fun findPersonalArrival(flightId: UUID, userId: UUID): Instant? = jdbc.query(
        "SELECT confirmed_at FROM flight_personal_arrival WHERE flight_id = ? AND user_id = ?",
        { rs, _ -> rs.getTimestamp("confirmed_at")?.toInstant() },
        flightId, userId,
    ).firstOrNull()

    fun insertAlertEvent(sessionId: UUID, eventKind: String, dedupKey: String, summary: String?, now: Instant): Boolean =
        jdbc.update(
            """INSERT INTO flight_share_alert_event(id, session_id, event_kind, dedup_key, payload_summary, occurred_at)
               VALUES (?,?,?,?,?,?)
               ON CONFLICT (session_id, dedup_key) DO NOTHING""",
            UUID.randomUUID(), sessionId, eventKind, dedupKey, summary?.take(240), Timestamp.from(now),
        ) > 0

    private fun baseFlightSelect(): String = """
        SELECT f.activity_id, f.user_id, f.flight_number, f.marketing_carrier_code, f.operating_carrier_code,
               f.origin_airport_id, f.destination_airport_id,
               orig.current_iata_code AS origin_iata, dest.current_iata_code AS destination_iata,
               orig_city.canonical_name AS origin_city, dest_city.canonical_name AS destination_city,
               orig.latitude AS origin_lat, orig.longitude AS origin_lon,
               dest.latitude AS dest_lat, dest.longitude AS dest_lon,
               f.scheduled_departure_local, f.scheduled_arrival_local,
               f.scheduled_departure_date, f.scheduled_arrival_date,
               f.scheduled_departure_zone, f.scheduled_arrival_zone,
               f.scheduled_departure_at, f.scheduled_arrival_at,
               f.flight_status, f.time_precision
          FROM flight_activity f
          JOIN activity a ON a.id = f.activity_id
          JOIN airport_detail orig ON orig.geo_entity_id = f.origin_airport_id
          JOIN airport_detail dest ON dest.geo_entity_id = f.destination_airport_id
          LEFT JOIN geo_entity orig_city ON orig_city.id = orig.city_geo_entity_id
          LEFT JOIN geo_entity dest_city ON dest_city.id = dest.city_geo_entity_id
    """.trimIndent()

    private fun mapOwnedFlight(rs: ResultSet): OwnedFlightForShare {
        val precision = rs.getString("time_precision") ?: "EXACT_INSTANT"
        val dateOnly = precision != "EXACT_INSTANT"
        val depLocal = if (dateOnly) {
            rs.getObject("scheduled_departure_date", java.time.LocalDate::class.java)?.toString()
        } else {
            rs.getTimestamp("scheduled_departure_local")?.toLocalDateTime()?.toString()
        }
        val arrLocal = if (dateOnly) {
            rs.getObject("scheduled_arrival_date", java.time.LocalDate::class.java)?.toString()
        } else {
            rs.getTimestamp("scheduled_arrival_local")?.toLocalDateTime()?.toString()
        }
        return OwnedFlightForShare(
            flightId = rs.getObject("activity_id", UUID::class.java),
            userId = rs.getObject("user_id", UUID::class.java),
            flightNumber = rs.getString("flight_number").orEmpty(),
            marketingCarrierCode = rs.getString("marketing_carrier_code"),
            operatingCarrierCode = rs.getString("operating_carrier_code"),
            originAirportId = rs.getObject("origin_airport_id", UUID::class.java),
            destinationAirportId = rs.getObject("destination_airport_id", UUID::class.java),
            originIata = rs.getString("origin_iata").orEmpty(),
            destinationIata = rs.getString("destination_iata").orEmpty(),
            originCity = rs.getString("origin_city"),
            destinationCity = rs.getString("destination_city"),
            originLat = rs.getObject("origin_lat") as? Double,
            originLon = rs.getObject("origin_lon") as? Double,
            destLat = rs.getObject("dest_lat") as? Double,
            destLon = rs.getObject("dest_lon") as? Double,
            scheduledDepLocal = depLocal,
            scheduledArrLocal = arrLocal,
            departureZone = rs.getString("scheduled_departure_zone"),
            arrivalZone = rs.getString("scheduled_arrival_zone"),
            scheduledDepAt = rs.getTimestamp("scheduled_departure_at")?.toInstant(),
            scheduledArrAt = rs.getTimestamp("scheduled_arrival_at")?.toInstant(),
            dateOnly = dateOnly,
            status = rs.getString("flight_status") ?: "PLANNED",
            timePrecision = precision,
        )
    }

    private fun mapSession(rs: ResultSet) = ShareSessionRow(
        id = rs.getObject("id", UUID::class.java),
        hostUserId = rs.getObject("host_user_id", UUID::class.java),
        mode = FlightShareSessionMode.valueOf(rs.getString("mode")),
        status = rs.getString("status"),
        tokenHash = rs.getString("token_hash"),
        tokenPrefix = rs.getString("token_prefix"),
        shortCodeHash = rs.getString("short_code_hash"),
        shortCodeDisplay = rs.getString("short_code_display"),
        shortCodeAttempts = rs.getInt("short_code_attempts"),
        admissionExpiresAt = rs.getTimestamp("admission_expires_at")?.toInstant(),
        accessExpiresAt = rs.getTimestamp("access_expires_at")?.toInstant(),
        admissionsClosedAt = rs.getTimestamp("admissions_closed_at")?.toInstant(),
        revokedAt = rs.getTimestamp("revoked_at")?.toInstant(),
        nearbyTokenHash = rs.getString("nearby_token_hash"),
        nearbySymbolKey = rs.getString("nearby_symbol_key"),
        nearbyPhrase = rs.getString("nearby_phrase"),
        nearbyMatchNumber = rs.getString("nearby_match_number"),
        nearbyExpiresAt = rs.getTimestamp("nearby_expires_at")?.toInstant(),
        createdAt = rs.getTimestamp("created_at").toInstant(),
    )

    private fun mapSessionLeg(rs: ResultSet) = SessionLegRow(
        id = rs.getObject("id", UUID::class.java),
        sessionId = rs.getObject("session_id", UUID::class.java),
        hostFlightId = rs.getObject("host_flight_id", UUID::class.java),
        legOrder = rs.getInt("leg_order"),
        canonicalKey = rs.getString("canonical_key"),
        flightNumber = rs.getString("flight_number").orEmpty(),
        airlineCode = rs.getString("airline_code"),
        operatingCarrierCode = rs.getString("operating_carrier_code"),
        originAirportId = rs.getObject("origin_airport_id", UUID::class.java),
        destinationAirportId = rs.getObject("destination_airport_id", UUID::class.java),
        originIata = rs.getString("origin_iata"),
        destinationIata = rs.getString("destination_iata"),
        originCity = rs.getString("origin_city"),
        destinationCity = rs.getString("destination_city"),
        scheduledDepLocal = rs.getString("scheduled_dep_local"),
        scheduledArrLocal = rs.getString("scheduled_arr_local"),
        departureZone = rs.getString("departure_zone"),
        arrivalZone = rs.getString("arrival_zone"),
        scheduledDepAt = rs.getTimestamp("scheduled_dep_at")?.toInstant(),
        scheduledArrAt = rs.getTimestamp("scheduled_arr_at")?.toInstant(),
        dateOnly = rs.getBoolean("date_only"),
        flightStatus = rs.getString("flight_status"),
        originLat = rs.getObject("origin_lat") as? Double,
        originLon = rs.getObject("origin_lon") as? Double,
        destLat = rs.getObject("dest_lat") as? Double,
        destLon = rs.getObject("dest_lon") as? Double,
    )

    private fun mapParticipant(rs: ResultSet): ParticipantRow {
        val legKeys = (rs.getArray("accepted_leg_keys")?.array as? Array<*>)?.mapNotNull { it as? String } ?: emptyList()
        val linkedIds = (rs.getArray("linked_flight_ids")?.array as? Array<*>)?.mapNotNull { it as? UUID } ?: emptyList()
        return ParticipantRow(
            id = rs.getObject("id", UUID::class.java),
            sessionId = rs.getObject("session_id", UUID::class.java),
            userId = rs.getObject("user_id", UUID::class.java),
            guestTokenHash = rs.getString("guest_token_hash"),
            guestNickname = rs.getString("guest_nickname"),
            role = ShareParticipantRole.valueOf(rs.getString("role")),
            verified = rs.getBoolean("verified"),
            acceptedLegKeys = legKeys,
            linkedFlightIds = linkedIds,
            status = rs.getString("status"),
            alerts = AlertPreferencesDto(
                delaysAndCancellations = rs.getBoolean("alert_delays_cancellations"),
                departureAndLanding = rs.getBoolean("alert_departure_landing"),
                personalConfirmation = rs.getBoolean("alert_personal_confirmation"),
                approachingArrival = rs.getBoolean("alert_approaching_arrival"),
                gateAndTerminalChanges = rs.getBoolean("alert_gate_terminal"),
            ),
            joinedAt = rs.getTimestamp("joined_at").toInstant(),
        )
    }
}
