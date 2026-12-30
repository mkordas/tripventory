package io.tripventory.flightshare.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.flightshare.domain.FlightShareCodes
import io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareAudienceRepository
import io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareSessionRepository
import io.tripventory.flightshare.infrastructure.jdbc.ParticipantRow
import io.tripventory.flightshare.infrastructure.jdbc.ShareSessionRow
import io.tripventory.shared.api.AlertPreferencesDto
import io.tripventory.shared.api.ClaimPublicFlightShareRequestDto
import io.tripventory.shared.api.GuestJoinRequestDto
import io.tripventory.shared.api.GuestJoinResponseDto
import io.tripventory.shared.api.PublicFlightLegDto
import io.tripventory.shared.api.PublicFlightShareDto
import io.tripventory.shared.api.RespondFlightInvitationResponseDto
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.shared.domain.FlightCalendarFile
import io.tripventory.shared.domain.FlightShareFacts
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.annotation.Isolation
import java.time.Clock
import java.util.UUID

/**
 * Unauthenticated Guest & Public Link flight share service.
 * - GET/HEAD reads NEVER mutate state, register followers, consume invitations, or increment counts.
 * - Explicit POST /guest-join creates a revocable opaque guest token (`verified = false`).
 * - Account upgrade (`claimPublicShare`) promotes an existing guest row without duplicate records.
 * - Guest/public calendar exports ALWAYS pass `bookingCode = null`.
 */
@Service
class GuestFlightShareService(
    private val sessions: JdbcFlightShareSessionRepository,
    private val audience: JdbcFlightShareAudienceRepository,
    private val statusService: FlightShareStatusService,
    private val flightShareService: FlightShareService,
    private val clock: Clock = Clock.systemUTC(),
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun getPublicShare(rawToken: String, rawGuestToken: String? = null): PublicFlightShareDto {
        val resolved = resolveSessionWithRotation(rawToken) ?: return unavailable("UNAVAILABLE")
        val session = resolved.session
        val now = clock.instant()
        if (session.status == "REVOKED") return unavailable("REVOKED")
        if (session.accessExpiresAt != null && !session.accessExpiresAt.isAfter(now)) return unavailable("EXPIRED")

        // Only accept a guest token bound to THIS exact session (never mix sessions).
        val guestRow = resolveActiveGuestForSession(rawGuestToken, session.id)

        // Rotated/retired QR URLs never admit or leak details to anonymous visitors;
        // returning active guests can still resume seamlessly on their original URL.
        if (resolved.isPreviousToken && guestRow == null) {
            return unavailable("EXPIRED")
        }

        val admissionsClosed = resolved.isPreviousToken ||
            session.status == "ADMISSIONS_CLOSED" ||
            (session.admissionExpiresAt != null && !session.admissionExpiresAt.isAfter(now))

        // Closed QR sessions return a neutral unavailable state to new anonymous visitors.
        if (admissionsClosed && guestRow == null) {
            return unavailable("ADMISSIONS_CLOSED")
        }

        val legs = sessions.loadSessionLegs(session.id)
        if (legs.isEmpty()) return unavailable("UNAVAILABLE")

        val senderName = audience.userDisplayName(session.hostUserId)
        val scopedLegs = if (guestRow != null && guestRow.acceptedLegKeys.isNotEmpty()) {
            val allowed = guestRow.acceptedLegKeys.toSet()
            legs.filter { it.canonicalKey in allowed }
        } else legs
        if (scopedLegs.isEmpty()) return unavailable("UNAVAILABLE")

        val status = statusService.statusForLegs(if (guestRow != null) scopedLegs else legs, session.hostUserId, senderName)
        val acceptedLegIds = if (guestRow != null && guestRow.acceptedLegKeys.isNotEmpty()) {
            scopedLegs.map { it.id.toString() }
        } else emptyList()

        return PublicFlightShareDto(
            available = true,
            state = if (admissionsClosed) "ADMISSIONS_CLOSED" else "ACTIVE",
            senderDisplayName = senderName,
            legs = legs.map { leg ->
                PublicFlightLegDto(
                    legId = leg.id.toString(),
                    flightNumber = leg.flightNumber,
                    airlineCode = leg.airlineCode,
                    originIata = leg.originIata,
                    destinationIata = leg.destinationIata,
                    originCity = leg.originCity,
                    destinationCity = leg.destinationCity,
                    scheduledDepartureLocal = leg.scheduledDepLocal,
                    scheduledArrivalLocal = leg.scheduledArrLocal,
                    scheduledDepartureUtc = leg.scheduledDepAt?.toString(),
                    scheduledArrivalUtc = leg.scheduledArrAt?.toString(),
                    originLat = leg.originLat,
                    originLon = leg.originLon,
                    destLat = leg.destLat,
                    destLon = leg.destLon,
                    dateOnly = leg.dateOnly,
                )
            },
            status = status,
            accessExpiresAt = session.accessExpiresAt?.toString(),
            admissionExpiresAt = session.admissionExpiresAt?.toString(),
            guestRole = guestRow?.role,
            guestNickname = guestRow?.guestNickname,
            guestVerified = false,
            acceptedLegIds = acceptedLegIds,
            calendarPath = "/api/v1/public/flights/$rawToken/calendar.ics",
        )
    }

    @Transactional
    fun guestJoin(rawToken: String, request: GuestJoinRequestDto, existingGuestToken: String? = null): GuestJoinResponseDto {
        val resolved = resolveSessionWithRotation(rawToken) ?: throw NotFoundException("Flight share link is unavailable.")
        val session = sessions.lockSessionForUpdate(resolved.session.id) ?: throw NotFoundException("Flight share link is unavailable.")
        val now = clock.instant()
        if (session.status == "REVOKED" || (session.accessExpiresAt != null && !session.accessExpiresAt.isAfter(now))) {
            throw NotFoundException("Flight share link has expired or been revoked.")
        }

        val role = when (request.role) {
            ShareParticipantRole.FOLLOWER -> ShareParticipantRole.FOLLOWER
            ShareParticipantRole.CO_TRAVELLER, ShareParticipantRole.GUEST_PARTICIPANT -> ShareParticipantRole.GUEST_PARTICIPANT
        }
        val legs = sessions.loadSessionLegs(session.id)
        val chosenLegs = flightShareService.selectValidatedLegs(legs, request.acceptedLegIds)
        val acceptedKeys = chosenLegs.map { it.canonicalKey }
        val nickname = request.nickname?.trim()?.takeIf { it.isNotBlank() }?.take(48)

        // Existing active guest may switch role/nickname/legs in place even after rotation or close (zero duplicates).
        val existingRow = resolveActiveGuestForSession(existingGuestToken, session.id)
        if (existingRow != null) {
            sessions.updateGuestParticipantInPlace(
                participantId = existingRow.id,
                role = role,
                nickname = nickname ?: existingRow.guestNickname,
                acceptedLegKeys = acceptedKeys,
            )
            return GuestJoinResponseDto(
                guestToken = existingGuestToken!!,
                role = role,
                nickname = nickname ?: existingRow.guestNickname,
                verified = false,
                status = if (role == ShareParticipantRole.FOLLOWER) "FOLLOWING" else "JOINED",
            )
        }

        if (session.tokenHash != FlightShareCodes.sha256Hex("flight_share:$rawToken")) {
            throw ConflictException("This QR code has been renewed. Scan the current code to join.")
        }
        val admissionsClosed = session.status == "ADMISSIONS_CLOSED" ||
            (session.admissionExpiresAt != null && !session.admissionExpiresAt.isAfter(now))
        if (admissionsClosed) {
            throw ConflictException("Admissions for this flight session are closed.")
        }

        val rawGuestToken = FlightShareCodes.generateGuestToken()
        val guestHash = FlightShareCodes.sha256Hex("guest:$rawGuestToken")

        sessions.upsertParticipant(
            ParticipantRow(
                id = UUID.randomUUID(),
                sessionId = session.id,
                userId = null,
                guestTokenHash = guestHash,
                guestNickname = nickname,
                role = role,
                verified = false, // Unknown guest identities remain explicitly unverified.
                acceptedLegKeys = acceptedKeys,
                linkedFlightIds = emptyList(),
                status = "ACTIVE",
                alerts = AlertPreferencesDto(),
                joinedAt = now,
            )
        )
        return GuestJoinResponseDto(
            guestToken = rawGuestToken,
            role = role,
            nickname = nickname,
            verified = false,
            status = if (role == ShareParticipantRole.FOLLOWER) "FOLLOWING" else "JOINED",
        )
    }

    @Transactional
    fun guestLeave(rawToken: String, rawGuestToken: String?) {
        val resolved = resolveSessionWithRotation(rawToken) ?: return
        // Keep leave serialized with role changes, claims and host revocation.
        val session = sessions.lockSessionForUpdate(resolved.session.id) ?: return
        if (session.status == "REVOKED") return
        val row = resolveActiveGuestForSession(rawGuestToken, session.id) ?: return
        sessions.leaveGuestParticipant(row.id, clock.instant())
    }

    /** Authenticated claim of a public/QR token, atomically promoting any existing guest token without duplicates. */
    @Transactional
    fun claimPublicShare(userId: UUID, request: ClaimPublicFlightShareRequestDto): RespondFlightInvitationResponseDto {
        val action = request.action.uppercase()
        require(action == "FOLLOWER" || action == "CO_TRAVELLER") { "Unknown public share action." }
        val resolved = resolveSessionWithRotation(request.token) ?: return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        // Serialize concurrent claims / double-clicks on this session row.
        val session = sessions.lockSessionForUpdate(resolved.session.id) ?: return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        val now = clock.instant()
        if (session.status == "REVOKED" || (session.accessExpiresAt != null && !session.accessExpiresAt.isAfter(now))) {
            return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        }
        val activeGuest = resolveActiveGuestForSession(request.guestToken, session.id)
        val guestHash = activeGuest?.guestTokenHash

        val existingUserRow = sessions.findParticipantBySessionAndUser(session.id, userId)
        val admissionsClosed = session.tokenHash != FlightShareCodes.sha256Hex("flight_share:${request.token}") ||
            session.status == "ADMISSIONS_CLOSED" ||
            (session.admissionExpiresAt != null && !session.admissionExpiresAt.isAfter(now))
        if (admissionsClosed && activeGuest == null && existingUserRow?.status != "ACTIVE") {
            return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        }
        if (audience.isBlockedEitherWay(session.hostUserId, userId)) {
            return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        }

        val legs = sessions.loadSessionLegs(session.id)
        val chosenLegs = flightShareService.selectValidatedLegs(legs, request.acceptedLegIds)
        val chosenKeys = chosenLegs.map { it.canonicalKey }

        return if (action == "FOLLOWER") {
            if (guestHash != null) {
                sessions.upgradeGuestToUser(guestHash, session.id, userId, ShareParticipantRole.FOLLOWER, emptyList(), chosenKeys)
            }
            val p = sessions.upsertParticipant(
                ParticipantRow(
                    id = UUID.randomUUID(),
                    sessionId = session.id,
                    userId = userId,
                    guestTokenHash = null,
                    guestNickname = null,
                    role = ShareParticipantRole.FOLLOWER,
                    verified = true,
                    acceptedLegKeys = chosenKeys,
                    linkedFlightIds = emptyList(),
                    status = "ACTIVE",
                    alerts = AlertPreferencesDto(),
                    joinedAt = now,
                )
            )
            RespondFlightInvitationResponseDto("ACCEPTED_FOLLOWING", participantId = p.id.toString())
        } else {
            val res = flightShareService.acceptAsCoTraveller(userId, session, null, chosenKeys, now)
            if (guestHash != null) {
                val linked = (res.linkedFlightIds + res.createdFlightIds).mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
                sessions.upgradeGuestToUser(guestHash, session.id, userId, ShareParticipantRole.CO_TRAVELLER, linked, chosenKeys)
            }
            res
        }
    }

    /** Generates multi-leg RFC 5545 `.ics` strictly without booking codes or private metadata. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun buildPublicCalendarIcs(
        rawToken: String,
        rawGuestToken: String? = null,
        requestedLegIds: List<String> = emptyList(),
    ): String? {
        val share = getPublicShare(rawToken, rawGuestToken)
        if (!share.available || share.legs.isEmpty()) return null
        val selectedLegs = when {
            requestedLegIds.isNotEmpty() -> {
                val wanted = requestedLegIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
                val matched = share.legs.filter { it.legId in wanted }
                if (matched.size != wanted.size || matched.isEmpty()) return null
                matched
            }
            share.acceptedLegIds.isNotEmpty() -> {
                val allowed = share.acceptedLegIds.toSet()
                share.legs.filter { it.legId in allowed }.ifEmpty { return null }
            }
            else -> share.legs
        }
        val items = selectedLegs.map { leg ->
            FlightShareFacts(
                flightId = leg.legId,
                flightNumber = leg.flightNumber,
                originIata = leg.originIata,
                destinationIata = leg.destinationIata,
                originName = leg.originCity,
                destinationName = leg.destinationCity,
                departureLocal = leg.scheduledDepartureLocal.orEmpty(),
                arrivalLocal = leg.scheduledArrivalLocal.orEmpty(),
                departureInstantUtc = leg.scheduledDepartureUtc.orEmpty(),
                arrivalInstantUtc = leg.scheduledArrivalUtc.orEmpty(),
                bookingCode = null, // NEVER expose booking codes in shared calendars
            ) to leg.dateOnly
        }
        return FlightCalendarFile.buildMulti(items, kotlin.time.Instant.fromEpochSeconds(clock.instant().epochSecond))
    }

    private data class ResolvedSession(val session: ShareSessionRow, val isPreviousToken: Boolean)

    private fun resolveSessionWithRotation(rawToken: String): ResolvedSession? {
        if (!FlightShareCodes.isSyntacticallyValidShareToken(rawToken)) return null
        val hash = FlightShareCodes.sha256Hex("flight_share:$rawToken")
        sessions.findSessionByTokenHash(hash)?.let { return ResolvedSession(it, isPreviousToken = false) }
        sessions.findSessionByPreviousTokenHash(hash)?.let { return ResolvedSession(it, isPreviousToken = true) }
        return null
    }

    private fun resolveActiveGuestForSession(rawGuestToken: String?, sessionId: UUID): ParticipantRow? =
        rawGuestToken
            ?.takeIf(FlightShareCodes::isSyntacticallyValidGuestToken)
            ?.let { sessions.findParticipantByGuestTokenHash(FlightShareCodes.sha256Hex("guest:$it")) }
            ?.takeIf { it.sessionId == sessionId && it.status == "ACTIVE" }

    private fun unavailable(state: String) = PublicFlightShareDto(available = false, state = state)
}
