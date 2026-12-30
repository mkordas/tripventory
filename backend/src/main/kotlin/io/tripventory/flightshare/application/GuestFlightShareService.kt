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
            calendarPath = "/api/v1/public/flights/$rawToken/calendar.ics",
        )
    }

    @Transactional
    fun guestJoin(rawToken: String, request: GuestJoinRequestDto): GuestJoinResponseDto {
        val session = resolveSession(rawToken) ?: throw NotFoundException("Flight share link is unavailable.")
        val now = clock.instant()
        if (session.status == "REVOKED" || (session.accessExpiresAt != null && !session.accessExpiresAt.isAfter(now))) {
            throw NotFoundException("Flight share link has expired or been revoked.")
        }
        val admissionsClosed = session.status == "ADMISSIONS_CLOSED" ||
            (session.admissionExpiresAt != null && !session.admissionExpiresAt.isAfter(now))
        if (admissionsClosed) {
            throw ConflictException("Admissions for this flight session are closed.")
        }

        val role = when (request.role) {
            ShareParticipantRole.FOLLOWER -> ShareParticipantRole.FOLLOWER
            ShareParticipantRole.CO_TRAVELLER, ShareParticipantRole.GUEST_PARTICIPANT -> ShareParticipantRole.GUEST_PARTICIPANT
        }
        val legs = sessions.loadSessionLegs(session.id)
        val acceptedKeys = if (request.acceptedLegIds.isEmpty()) legs.map { it.canonicalKey } else {
            val wanted = request.acceptedLegIds.toSet()
            legs.filter { it.id.toString() in wanted || it.hostFlightId?.toString() in wanted }.map { it.canonicalKey }
                .ifEmpty { legs.map { it.canonicalKey } }
        }
        val nickname = request.nickname?.trim()?.takeIf { it.isNotBlank() }?.take(48)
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
            sessions.updateParticipantStatus(row.id, "LEFT", clock.instant())
        }
    }

    /** Authenticated claim of a public/QR token, upgrading any existing guest token without duplicates. */
    @Transactional
    fun claimPublicShare(userId: UUID, request: ClaimPublicFlightShareRequestDto): RespondFlightInvitationResponseDto {
        val session = resolveSession(request.token) ?: return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        val now = clock.instant()
        if (session.status == "REVOKED" || (session.accessExpiresAt != null && !session.accessExpiresAt.isAfter(now))) {
            return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        }
        val admissionsClosed = session.status == "ADMISSIONS_CLOSED" ||
            (session.admissionExpiresAt != null && !session.admissionExpiresAt.isAfter(now))
        if (admissionsClosed) {
            // Still allow already-active guest token to upgrade, block brand new admissions.
            val hasGuest = FlightShareCodes.isSyntacticallyValidGuestToken(request.guestToken) &&
                sessions.findParticipantByGuestTokenHash(FlightShareCodes.sha256Hex("guest:${request.guestToken!!}"))
                    ?.let { it.sessionId == session.id && it.status == "ACTIVE" } == true
            if (!hasGuest) return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        }
        if (audience.isBlockedEitherWay(session.hostUserId, userId)) {
            return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        }

        val guestHash = request.guestToken
            ?.takeIf(FlightShareCodes::isSyntacticallyValidGuestToken)
            ?.let { FlightShareCodes.sha256Hex("guest:$it") }

        return if (request.action.equals("FOLLOWER", ignoreCase = true)) {
            val legs = sessions.loadSessionLegs(session.id)
            val keys = legs.map { it.canonicalKey }
            if (guestHash != null) {
                sessions.upgradeGuestToUser(guestHash, session.id, userId, ShareParticipantRole.FOLLOWER, emptyList(), keys)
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
                    acceptedLegKeys = keys,
                    linkedFlightIds = emptyList(),
                    status = "ACTIVE",
                    alerts = AlertPreferencesDto(),
                    joinedAt = now,
                )
            )
            RespondFlightInvitationResponseDto("ACCEPTED_FOLLOWING", participantId = p.id.toString())
        } else {
            val res = flightShareService.acceptAsCoTraveller(userId, session, null, request.acceptedLegIds, now)
            if (guestHash != null) {
                val linked = (res.linkedFlightIds + res.createdFlightIds).mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }
                val legKeys = sessions.loadSessionLegs(session.id).map { it.canonicalKey }
                sessions.upgradeGuestToUser(guestHash, session.id, userId, ShareParticipantRole.CO_TRAVELLER, linked, legKeys)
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
