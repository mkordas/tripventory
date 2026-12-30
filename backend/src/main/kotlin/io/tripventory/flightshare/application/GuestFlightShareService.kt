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
    @Transactional(readOnly = true)
    fun getPublicShare(rawToken: String, rawGuestToken: String? = null): PublicFlightShareDto {
        val session = resolveSession(rawToken) ?: return unavailable("UNAVAILABLE")
        val now = clock.instant()
        if (session.status == "REVOKED") return unavailable("REVOKED")
        if (session.accessExpiresAt != null && !session.accessExpiresAt.isAfter(now)) return unavailable("EXPIRED")

        val legs = sessions.loadSessionLegs(session.id)
        if (legs.isEmpty()) return unavailable("UNAVAILABLE")

        val senderName = audience.userDisplayName(session.hostUserId)
        val status = statusService.statusForLegs(legs, session.hostUserId, senderName)

        val guestRow = rawGuestToken
            ?.takeIf(FlightShareCodes::isSyntacticallyValidGuestToken)
            ?.let { sessions.findParticipantByGuestTokenHash(FlightShareCodes.sha256Hex("guest:$it")) }
            ?.takeIf { it.sessionId == session.id && it.status == "ACTIVE" }

        val admissionsClosed = session.status == "ADMISSIONS_CLOSED" ||
            (session.admissionExpiresAt != null && !session.admissionExpiresAt.isAfter(now))

        val acceptedLegIds = if (guestRow != null && guestRow.acceptedLegKeys.isNotEmpty()) {
            val allowed = guestRow.acceptedLegKeys.toSet()
            legs.filter { it.canonicalKey in allowed }.map { it.id.toString() }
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
        val baseSession = resolveSession(rawToken) ?: throw NotFoundException("Flight share link is unavailable.")
        val session = sessions.lockSessionForUpdate(baseSession.id) ?: throw NotFoundException("Flight share link is unavailable.")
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

        // Existing active guest may switch role/nickname/legs in place even after admissions close (zero duplicates).
        val existingGuest = existingGuestToken
            ?.takeIf(FlightShareCodes::isSyntacticallyValidGuestToken)
            ?.let { raw ->
                sessions.findParticipantByGuestTokenHash(FlightShareCodes.sha256Hex("guest:$raw"))
                    ?.takeIf { it.sessionId == session.id && it.status == "ACTIVE" }
                    ?.let { row -> raw to row }
            }
        if (existingGuest != null) {
            val (raw, row) = existingGuest
            sessions.updateGuestParticipantInPlace(
                participantId = row.id,
                role = role,
                nickname = nickname ?: row.guestNickname,
                acceptedLegKeys = acceptedKeys,
            )
            return GuestJoinResponseDto(
                guestToken = raw,
                role = role,
                nickname = nickname ?: row.guestNickname,
                verified = false,
                status = if (role == ShareParticipantRole.FOLLOWER) "FOLLOWING" else "JOINED",
            )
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
        val session = resolveSession(rawToken) ?: return
        if (!FlightShareCodes.isSyntacticallyValidGuestToken(rawGuestToken)) return
        val hash = FlightShareCodes.sha256Hex("guest:${rawGuestToken!!}")
        val row = sessions.findParticipantByGuestTokenHash(hash) ?: return
        if (row.sessionId == session.id) {
            sessions.leaveGuestParticipant(row.id, clock.instant())
        }
    }

    /** Authenticated claim of a public/QR token, atomically promoting any existing guest token without duplicates. */
    @Transactional
    fun claimPublicShare(userId: UUID, request: ClaimPublicFlightShareRequestDto): RespondFlightInvitationResponseDto {
        val baseSession = resolveSession(request.token) ?: return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        // Serialize concurrent claims / double-clicks on this session row.
        val session = sessions.lockSessionForUpdate(baseSession.id) ?: return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        val now = clock.instant()
        if (session.status == "REVOKED" || (session.accessExpiresAt != null && !session.accessExpiresAt.isAfter(now))) {
            return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        }
        val guestHash = request.guestToken
            ?.takeIf(FlightShareCodes::isSyntacticallyValidGuestToken)
            ?.let { FlightShareCodes.sha256Hex("guest:$it") }
        val activeGuest = guestHash?.let { sessions.findParticipantByGuestTokenHash(it) }
            ?.takeIf { it.sessionId == session.id && it.status == "ACTIVE" }

        val existingUserRow = sessions.findParticipantBySessionAndUser(session.id, userId)
        val admissionsClosed = session.status == "ADMISSIONS_CLOSED" ||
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

        return if (request.action.equals("FOLLOWER", ignoreCase = true)) {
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

    /** Generates RFC 5545 `.ics` strictly without booking codes or private metadata. */
    @Transactional(readOnly = true)
    fun buildPublicCalendarIcs(rawToken: String): String? {
        val share = getPublicShare(rawToken)
        if (!share.available || share.legs.isEmpty()) return null
        val leg = share.legs.first()
        val facts = FlightShareFacts(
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
        )
        return if (leg.dateOnly) {
            FlightCalendarFile.buildDateOnly(facts, kotlin.time.Instant.fromEpochSeconds(clock.instant().epochSecond))
        } else {
            FlightCalendarFile.build(facts)
        }
    }

    private fun resolveSession(rawToken: String): ShareSessionRow? {
        if (!FlightShareCodes.isSyntacticallyValidShareToken(rawToken)) return null
        return sessions.findSessionByTokenHash(FlightShareCodes.sha256Hex("flight_share:$rawToken"))
    }

    private fun unavailable(state: String) = PublicFlightShareDto(available = false, state = state)
}
