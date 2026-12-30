package io.tripventory.flightshare.application

import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.common.ConflictException
import io.tripventory.common.ForbiddenException
import io.tripventory.common.NotFoundException
import io.tripventory.flightshare.domain.FlightCanonicalMatcher
import io.tripventory.flightshare.domain.FlightShareCodes
import io.tripventory.flightshare.infrastructure.jdbc.InvitationRow
import io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareAudienceRepository
import io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareSessionRepository
import io.tripventory.flightshare.infrastructure.jdbc.OwnedFlightForShare
import io.tripventory.flightshare.infrastructure.jdbc.ParticipantRow
import io.tripventory.flightshare.infrastructure.jdbc.SessionLegRow
import io.tripventory.flightshare.infrastructure.jdbc.ShareSessionRow
import io.tripventory.shared.api.ActiveFlightShareSummaryDto
import io.tripventory.shared.api.AlertPreferencesDto
import io.tripventory.shared.api.ConfirmedCompanionAvatarDto
import io.tripventory.shared.api.CreateFlightShareSessionRequestDto
import io.tripventory.shared.api.FlightInvitationCardDto
import io.tripventory.shared.api.FlightShareContextDto
import io.tripventory.shared.api.FlightShareInboxResponseDto
import io.tripventory.shared.api.FlightShareSessionDto
import io.tripventory.shared.api.FlightShareSessionLiveDto
import io.tripventory.shared.api.FlightShareSessionMode
import io.tripventory.shared.api.FollowedFlightCardDto
import io.tripventory.shared.api.HostJoinRequestDto
import io.tripventory.shared.api.JoinByCodeRequestDto
import io.tripventory.shared.api.JoinByCodeResponseDto
import io.tripventory.shared.api.MyPairingCodeDto
import io.tripventory.shared.api.NearbySessionStateDto
import io.tripventory.shared.api.PendingSentInvitationDto
import io.tripventory.shared.api.PersonalArrivalConfirmationDto
import io.tripventory.shared.api.PersonalArrivalRequestDto
import io.tripventory.shared.api.RecipientSendOutcomeDto
import io.tripventory.shared.api.RecurringFlightShareDto
import io.tripventory.shared.api.RepeatAudienceSuggestionDto
import io.tripventory.shared.api.ResolvedPairingPeerDto
import io.tripventory.shared.api.RespondFlightInvitationRequestDto
import io.tripventory.shared.api.RespondFlightInvitationResponseDto
import io.tripventory.shared.api.SendFlightInvitationsRequestDto
import io.tripventory.shared.api.SendFlightInvitationsResponseDto
import io.tripventory.shared.api.ShareParticipantRole
import io.tripventory.shared.api.ShareRecipientOptionDto
import io.tripventory.shared.api.SharedParticipantRowDto
import io.tripventory.shared.api.WithdrawInvitationResponseDto
import io.tripventory.shared.flight.share.FlightShareCardModel
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.nio.charset.StandardCharsets
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * Orchestrates Fly Together private invitations, repeat travel suggestions, QR/short-code/Nearby sessions,
 * durable recipient inbox, canonical codeshare linking, observer access, personal arrivals, and recurring sharing.
 *
 * PRIVACY INVARIANTS:
 * - Opening the share sheet creates zero links, sends zero invites, and starts zero radios.
 * - Direct invitations create zero bearer links (`DIRECT_ONLY`, null token_hash & short_code_hash).
 * - Sender never sees whether a recipient already imported the flight before acceptance.
 * - Never touches `flight_booking_detail` or leaks booking codes, seats, notes, email, or phone.
 */
@Service
class FlightShareService(
    private val sessions: JdbcFlightShareSessionRepository,
    private val audience: JdbcFlightShareAudienceRepository,
    private val statusService: FlightShareStatusService,
    private val manualFlights: ManualFlightService,
    @Value("\${tripventory.web-base-url:}") private val configuredWebBaseUrl: String = "",
    private val clock: Clock = Clock.systemUTC(),
) {
    /** Read-only context for opening the Share sheet. Zero side effects. */
    @Transactional(readOnly = true)
    fun getShareContext(userId: UUID, flightId: UUID): FlightShareContextDto {
        val primary = sessions.loadOwnedFlight(userId, flightId)
            ?: throw NotFoundException("Flight was not found.")
        val nearby = sessions.loadNearbyFlightsForUser(userId, primary)
        val journeyLegs = discoverJourneyLegs(primary, nearby)

        val blockedOrRemoved = audience.listBlockedOrRemovedPeerIds(userId)
        val alreadyInvited = audience.alreadyInvitedOrJoinedPeerIdsForFlight(userId, flightId)
        val activeConnections = audience.listActiveConnections(userId)
            .filter { it.peerUserId !in blockedOrRemoved }

        val priorAudience = audience.findMostRecentCoTravelAudience(userId, flightId)
        val priorIds = priorAudience?.peerIds.orEmpty()
            .filter { it != userId && it !in blockedOrRemoved && it !in alreadyInvited }
            .distinct()

        val allIds = (activeConnections.map { it.peerUserId } + priorIds).toSet()
        val names = audience.userDisplayNames(allIds)

        val recentPeople = activeConnections.map { conn ->
            val name = names[conn.peerUserId] ?: "Traveller"
            ShareRecipientOptionDto(
                userId = conn.peerUserId.toString(),
                displayName = name,
                initials = FlightShareCodes.initialsOf(name),
                avatarColorKey = FlightShareCodes.avatarColorKeyFor(conn.peerUserId.toString()),
                reasonKind = if (conn.source == "PAIRING_CODE") "PAIRING_CODE" else "RECENT_COMPANION",
                alreadyInvited = conn.peerUserId in alreadyInvited,
            )
        }

        val repeatSuggestion = if (priorAudience != null && priorIds.isNotEmpty()) {
            val recipients = priorIds.map { pid ->
                val name = names[pid] ?: "Traveller"
                ShareRecipientOptionDto(
                    userId = pid.toString(),
                    displayName = name,
                    initials = FlightShareCodes.initialsOf(name),
                    avatarColorKey = FlightShareCodes.avatarColorKeyFor(pid.toString()),
                    reasonKind = "SAME_TRIP",
                    alreadyInvited = false,
                )
            }
            RepeatAudienceSuggestionDto(
                sourceFlightId = priorAudience.sourceFlightId?.toString(),
                contextLabel = priorAudience.destinationIata,
                destinationCity = priorAudience.destinationCity,
                recipients = recipients,
                ambiguous = recipients.size > 8,
                recommendedLegIds = listOf(primary.flightId.toString()),
            )
        } else null

        val hostSessions = sessions.findSessionsForHostFlight(userId, flightId)
        val now = clock.instant()
        val allParticipants = mutableListOf<ParticipantRow>()
        val pendingRequests = mutableListOf<HostJoinRequestDto>()
        val pendingSent = mutableListOf<PendingSentInvitationDto>()
        val summaries = hostSessions.map { s ->
            val parts = sessions.listParticipantsForSession(s.id)
            allParticipants += parts
            val invites = audience.listInvitationsForSession(s.id)
            val approvals = invites.filter { it.status == "PENDING_APPROVAL" }
            val sentPending = invites.filter { it.status == "PENDING" && it.senderUserId == userId }
            val inviteUserNames = audience.userDisplayNames((approvals + sentPending).map { it.recipientUserId }.toSet())
            approvals.forEach { inv ->
                val rn = inviteUserNames[inv.recipientUserId] ?: "Traveller"
                pendingRequests += HostJoinRequestDto(
                    requestId = inv.id.toString(),
                    sessionId = s.id.toString(),
                    requesterName = rn,
                    requesterInitials = FlightShareCodes.initialsOf(rn),
                    source = inv.source,
                    requestedAt = inv.createdAt.toString(),
                    matchLabel = inv.matchLabel,
                )
            }
            sentPending.forEach { inv ->
                val rn = inviteUserNames[inv.recipientUserId] ?: "Traveller"
                pendingSent += PendingSentInvitationDto(
                    invitationId = inv.id.toString(),
                    sessionId = s.id.toString(),
                    recipientDisplayName = rn,
                    recipientInitials = FlightShareCodes.initialsOf(rn),
                    recipientAvatarColorKey = FlightShareCodes.avatarColorKeyFor(inv.recipientUserId.toString()),
                    role = inv.suggestedRole,
                    createdAt = inv.createdAt.toString(),
                    undoUntilUtc = inv.undoUntilAt?.toString(),
                )
            }
            val effectiveStatus = effectiveSessionStatus(s, now)
            ActiveFlightShareSummaryDto(
                sessionId = s.id.toString(),
                mode = s.mode,
                status = effectiveStatus,
                legCount = sessions.loadSessionLegs(s.id).size,
                shortCode = s.shortCodeDisplay,
                shareUrl = null, // Never reconstruct bearer token after creation
                admissionExpiresAt = s.admissionExpiresAt?.toString(),
                accessExpiresAt = s.accessExpiresAt?.toString(),
                acceptedTravellerCount = parts.count { it.role == ShareParticipantRole.CO_TRAVELLER || it.role == ShareParticipantRole.GUEST_PARTICIPANT },
                followerCount = parts.count { it.role == ShareParticipantRole.FOLLOWER },
                pendingRequestCount = approvals.size,
                pendingInvitationCount = sentPending.size,
                nearbyActive = s.nearbyExpiresAt != null && s.nearbyExpiresAt.isAfter(now),
            )
        }

        val partNames = audience.userDisplayNames(allParticipants.mapNotNull { it.userId }.toSet())
        val dedupedParticipants = allParticipants.distinctBy { it.userId ?: it.id }
        val confirmedCompanions = dedupedParticipants
            .filter { it.role == ShareParticipantRole.CO_TRAVELLER || it.role == ShareParticipantRole.GUEST_PARTICIPANT }
            .map { p ->
                val name = p.userId?.let { partNames[it] } ?: p.guestNickname?.takeIf { it.isNotBlank() } ?: "Guest"
                ConfirmedCompanionAvatarDto(
                    displayName = name,
                    initials = FlightShareCodes.initialsOf(name),
                    avatarColorKey = FlightShareCodes.avatarColorKeyFor((p.userId ?: p.id).toString()),
                    isGuest = p.userId == null,
                )
            }
        val participantRows = dedupedParticipants.map { p ->
            val name = p.userId?.let { partNames[it] } ?: p.guestNickname?.takeIf { it.isNotBlank() } ?: "Guest"
            SharedParticipantRowDto(
                participantId = p.id.toString(),
                displayName = name,
                initials = FlightShareCodes.initialsOf(name),
                avatarColorKey = FlightShareCodes.avatarColorKeyFor((p.userId ?: p.id).toString()),
                role = p.role,
                isGuest = p.userId == null,
                verified = p.verified,
                joinedAt = p.joinedAt.toString(),
            )
        }

        val pairing = audience.findPairingCodeForUser(userId)?.takeIf { it.active }?.let {
            MyPairingCodeDto(it.codeDisplay, it.active, it.updatedAt.toString())
        }

        return FlightShareContextDto(
            primaryLeg = primary.toDto(selectedByDefault = true),
            journeyLegs = journeyLegs,
            repeatSuggestion = repeatSuggestion,
            recentPeople = recentPeople,
            confirmedCompanions = confirmedCompanions,
            activeShares = summaries,
            pendingJoinRequests = pendingRequests,
            pendingSentInvitations = pendingSent,
            participants = participantRows,
            personalArrivalConfirmedAt = sessions.findPersonalArrival(flightId, userId)?.toString(),
            senderDisplayName = audience.userDisplayName(userId),
            myPairingCode = pairing,
            webBaseConfigured = normalizedWebBase().isNotBlank(),
        )
    }

    /** Creates account-bound direct invitations with zero bearer links or short codes. */
    @Transactional
    fun sendDirectInvitations(
        userId: UUID,
        flightId: UUID,
        request: SendFlightInvitationsRequestDto,
    ): SendFlightInvitationsResponseDto {
        val requestedFlightIds = (request.flightIds.mapNotNull(::parseUuid) + flightId).distinct()
        val ownedFlights = sessions.loadOwnedFlights(userId, requestedFlightIds)
        if (ownedFlights.isEmpty()) throw NotFoundException("Flight was not found.")
        val now = clock.instant()
        val latestArrival = ownedFlights.mapNotNull { it.scheduledArrAt }.maxOrNull()

        // Reuse existing DIRECT_ONLY session for exact same flight set or create a fresh one.
        val sessionId = UUID.randomUUID()
        val session = ShareSessionRow(
            id = sessionId,
            hostUserId = userId,
            mode = FlightShareSessionMode.DIRECT_ONLY,
            status = "ACTIVE",
            tokenHash = null,
            tokenPrefix = null,
            shortCodeHash = null,
            shortCodeDisplay = null,
            shortCodeAttempts = 0,
            admissionExpiresAt = null,
            accessExpiresAt = FlightShareCodes.defaultAccessExpiry(now, latestArrival),
            admissionsClosedAt = null,
            revokedAt = null,
            nearbyTokenHash = null,
            nearbySymbolKey = null,
            nearbyPhrase = null,
            nearbyMatchNumber = null,
            nearbyExpiresAt = null,
            createdAt = now,
        )
        sessions.insertSession(session)
        persistLegs(sessionId, ownedFlights.sortedBy { it.scheduledDepAt ?: it.scheduledDepLocal?.let { _ -> null } ?: Instant.EPOCH })

        val alreadyInvited = audience.alreadyInvitedOrJoinedPeerIdsForFlight(userId, flightId)
        val undoUntil = request.delayedUndoSeconds.coerceIn(0, 30).takeIf { it > 0 }?.let { now.plusSeconds(it.toLong()) }
        val suggestedRole = if (request.role == ShareParticipantRole.FOLLOWER) ShareParticipantRole.FOLLOWER else ShareParticipantRole.CO_TRAVELLER

        val outcomes = request.recipientUserIds.distinct().map { rawRecipient ->
            val recipientId = parseUuid(rawRecipient)
                ?: return@map RecipientSendOutcomeDto(rawRecipient, "FAILED", errorCode = "INVALID_RECIPIENT")
            if (recipientId == userId) {
                return@map RecipientSendOutcomeDto(rawRecipient, "FAILED", errorCode = "SELF_INVITE")
            }
            if (!audience.userExists(recipientId)) {
                return@map RecipientSendOutcomeDto(rawRecipient, "FAILED", errorCode = "NOT_FOUND")
            }
            if (audience.isBlockedEitherWay(userId, recipientId)) {
                return@map RecipientSendOutcomeDto(rawRecipient, "BLOCKED")
            }
            if (recipientId in alreadyInvited) {
                return@map RecipientSendOutcomeDto(rawRecipient, "ALREADY_INVITED")
            }
            val inv = InvitationRow(
                id = UUID.randomUUID(),
                sessionId = sessionId,
                senderUserId = userId,
                recipientUserId = recipientId,
                suggestedRole = suggestedRole,
                source = "DIRECT",
                status = "PENDING",
                idempotencyKey = "${request.idempotencyKey}:$recipientId",
                matchLabel = null,
                undoUntilAt = undoUntil,
                createdAt = now,
                respondedAt = null,
                expiresAt = session.accessExpiresAt,
            )
            val stored = audience.insertInvitation(inv)
            RecipientSendOutcomeDto(rawRecipient, "SENT", invitationId = stored.id.toString())
        }

        return SendFlightInvitationsResponseDto(
            sessionId = sessionId.toString(),
            outcomes = outcomes,
            createdPublicLink = false,
            undoUntilUtc = undoUntil?.toString(),
        )
    }

    @Transactional
    fun withdrawInvitation(userId: UUID, invitationId: UUID): WithdrawInvitationResponseDto {
        val inv = audience.findInvitationById(invitationId) ?: throw NotFoundException("Invitation not found.")
        if (inv.senderUserId != userId) throw ForbiddenException("Only the sender can withdraw this invitation.")
        val updated = audience.updateInvitationStatus(invitationId, "WITHDRAWN", setOf("PENDING", "PENDING_APPROVAL"), clock.instant())
        if (updated) return WithdrawInvitationResponseDto("WITHDRAWN")
        val current = audience.findInvitationById(invitationId)?.status
        return if (current in setOf("ACCEPTED_JOINED", "ACCEPTED_LINKED", "ACCEPTED_FOLLOWING")) {
            WithdrawInvitationResponseDto("ALREADY_ACCEPTED")
        } else {
            WithdrawInvitationResponseDto("ALREADY_CLOSED")
        }
    }

    /** Personal revocable pairing code (`TV-XXXX-XXXX`) for first-time remote sharing. Grants zero flight access. */
    @Transactional
    fun getOrCreateMyPairingCode(userId: UUID): MyPairingCodeDto {
        val existing = audience.findPairingCodeForUser(userId)
        if (existing != null && existing.active) {
            return MyPairingCodeDto(existing.codeDisplay, true, existing.updatedAt.toString())
        }
        return rotateMyPairingCode(userId)
    }

    @Transactional
    fun rotateMyPairingCode(userId: UUID): MyPairingCodeDto {
        val now = clock.instant()
        repeat(8) {
            val code = FlightShareCodes.generatePairingCode()
            val hash = FlightShareCodes.sha256Hex("pair:$code")
            val collision = audience.findPairingCodeByHash(hash)
            if (collision == null || collision.userId == userId) {
                audience.upsertPairingCode(userId, hash, code, true, now)
                return MyPairingCodeDto(code, true, now.toString())
            }
        }
        throw ConflictException("Could not generate a unique pairing code; try again.")
    }

    @Transactional
    fun revokeMyPairingCode(userId: UUID) {
        audience.deactivatePairingCode(userId, clock.instant())
    }

    @Transactional(readOnly = true)
    fun resolvePairingCode(userId: UUID, rawCode: String): ResolvedPairingPeerDto {
        val normalized = FlightShareCodes.normalizePairingCode(rawCode)
            ?: throw NotFoundException("Pairing code not found.")
        val row = audience.findPairingCodeByHash(FlightShareCodes.sha256Hex("pair:$normalized"))
            ?: throw NotFoundException("Pairing code not found.")
        if (row.userId == userId) throw ConflictException("This is your own pairing code.")
        if (audience.isBlockedEitherWay(userId, row.userId)) throw NotFoundException("Pairing code not found.")
        val name = audience.userDisplayName(row.userId)
        return ResolvedPairingPeerDto(
            userId = row.userId.toString(),
            displayName = name,
            initials = FlightShareCodes.initialsOf(name),
            avatarColorKey = FlightShareCodes.avatarColorKeyFor(row.userId.toString()),
        )
    }

    /** Creates an explicit QR_SESSION (with 10-min admission countdown + short code) or PUBLIC_LINK session. */
    @Transactional
    fun createShareSession(
        userId: UUID,
        flightId: UUID,
        request: CreateFlightShareSessionRequestDto,
    ): FlightShareSessionDto {
        if (request.mode == FlightShareSessionMode.DIRECT_ONLY) {
            throw IllegalArgumentException("Use the direct invitation endpoint for account-bound invitations.")
        }
        val requestedIds = (request.flightIds.mapNotNull(::parseUuid) + flightId).distinct()
        val ownedFlights = sessions.loadOwnedFlights(userId, requestedIds)
        if (ownedFlights.isEmpty()) throw NotFoundException("Flight was not found.")
        val now = clock.instant()
        val rawToken = FlightShareCodes.generateShareToken()
        val shortCode = generateUniqueShortCode()
        val admissionMinutes = request.admissionMinutes.coerceIn(2, 60)
        val latestArrival = ownedFlights.mapNotNull { it.scheduledArrAt }.maxOrNull()
        val admissionExpiry = if (request.mode == FlightShareSessionMode.QR_SESSION) {
            now.plus(Duration.ofMinutes(admissionMinutes.toLong()))
        } else {
            FlightShareCodes.defaultAccessExpiry(now, latestArrival)
        }
        val accessExpiry = FlightShareCodes.defaultAccessExpiry(now, latestArrival)
        val sessionId = UUID.randomUUID()
        val row = ShareSessionRow(
            id = sessionId,
            hostUserId = userId,
            mode = request.mode,
            status = "ACTIVE",
            tokenHash = FlightShareCodes.sha256Hex("flight_share:$rawToken"),
            tokenPrefix = rawToken.take(10),
            shortCodeHash = FlightShareCodes.sha256Hex("short_code:$shortCode"),
            shortCodeDisplay = shortCode,
            shortCodeAttempts = 0,
            admissionExpiresAt = admissionExpiry,
            accessExpiresAt = accessExpiry,
            admissionsClosedAt = null,
            revokedAt = null,
            nearbyTokenHash = null,
            nearbySymbolKey = null,
            nearbyPhrase = null,
            nearbyMatchNumber = null,
            nearbyExpiresAt = null,
            createdAt = now,
        )
        sessions.insertSession(row)
        val legs = persistLegs(sessionId, ownedFlights)
        val shareUrl = buildShareUrl(rawToken)
        return FlightShareSessionDto(
            sessionId = sessionId.toString(),
            mode = request.mode,
            status = "ACTIVE",
            shareUrl = shareUrl,
            qrPayload = shareUrl,
            shortCode = shortCode,
            admissionExpiresAt = admissionExpiry.toString(),
            accessExpiresAt = accessExpiry.toString(),
            acceptedCount = 0,
            followerCount = 0,
            pendingRequestCount = 0,
            senderDisplayName = audience.userDisplayName(userId),
            legs = legs.map { it.toShareableDto() },
        )
    }

    @Transactional
    fun renewSessionAdmissions(userId: UUID, sessionId: UUID, minutes: Int = FlightShareCodes.DEFAULT_ADMISSION_MINUTES): FlightShareSessionDto {
        val s = requireHostSession(userId, sessionId)
        if (s.status == "REVOKED") throw ConflictException("This share session was revoked.")
        val now = clock.instant()
        val expiry = now.plus(Duration.ofMinutes(minutes.coerceIn(2, 60).toLong()))
        val newRawToken = FlightShareCodes.generateShareToken()
        val newShortCode = generateUniqueShortCode()
        val hadNearby = s.nearbyExpiresAt != null && s.nearbyExpiresAt.isAfter(now)
        val newNearbyToken = if (hadNearby) FlightShareCodes.generateNearbyDiscoveryTokenHex() else null
        val newBadge = if (hadNearby) FlightShareCodes.generateNearbyBadge() else null
        val newNearbyExpiry = if (hadNearby) now.plusSeconds(FlightShareCodes.NEARBY_WINDOW_SECONDS) else null
        sessions.renewSessionAtomic(
            sessionId = sessionId,
            newTokenHash = FlightShareCodes.sha256Hex("flight_share:$newRawToken"),
            newTokenPrefix = newRawToken.take(10),
            newShortCodeHash = FlightShareCodes.sha256Hex("short_code:$newShortCode"),
            newShortCodeDisplay = newShortCode,
            admissionExpiresAt = expiry,
            nearbyTokenHash = newNearbyToken?.let { FlightShareCodes.sha256Hex("nearby:${it.lowercase()}") },
            nearbySymbolKey = newBadge?.symbolKey,
            nearbyPhrase = newBadge?.phrase,
            nearbyMatchNumber = newBadge?.number,
            nearbyExpiresAt = newNearbyExpiry,
        )
        val shareUrl = buildShareUrl(newRawToken)
        val updated = sessions.findSessionById(sessionId)!!
        val parts = sessions.listParticipantsForSession(sessionId)
        val pending = audience.listPendingApprovalsForSession(sessionId).size
        return FlightShareSessionDto(
            sessionId = sessionId.toString(),
            mode = updated.mode,
            status = effectiveSessionStatus(updated, now),
            shareUrl = shareUrl,
            qrPayload = shareUrl,
            shortCode = newShortCode,
            admissionExpiresAt = expiry.toString(),
            accessExpiresAt = updated.accessExpiresAt?.toString(),
            acceptedCount = parts.count { it.role == ShareParticipantRole.CO_TRAVELLER || it.role == ShareParticipantRole.GUEST_PARTICIPANT },
            followerCount = parts.count { it.role == ShareParticipantRole.FOLLOWER },
            pendingRequestCount = pending,
            senderDisplayName = audience.userDisplayName(userId),
            legs = sessions.loadSessionLegs(sessionId).map { it.toShareableDto() },
            nearby = if (hadNearby && newBadge != null && newNearbyToken != null) {
                NearbySessionStateDto(true, newNearbyToken, newBadge.symbolKey, newBadge.phrase, newBadge.number, newNearbyExpiry.toString())
            } else null,
        )
    }

    @Transactional(readOnly = true)
    fun getSessionLive(userId: UUID, sessionId: UUID): FlightShareSessionLiveDto {
        val s = requireHostSession(userId, sessionId)
        val now = clock.instant()
        val parts = sessions.listParticipantsForSession(sessionId)
        val approvals = audience.listPendingApprovalsForSession(sessionId)
        val names = audience.userDisplayNames(approvals.map { it.recipientUserId }.toSet())
        val reqs = approvals.map { inv ->
            val rn = names[inv.recipientUserId] ?: "Traveller"
            HostJoinRequestDto(inv.id.toString(), sessionId.toString(), rn, FlightShareCodes.initialsOf(rn), inv.source, inv.createdAt.toString(), inv.matchLabel)
        }
        return FlightShareSessionLiveDto(
            sessionId = sessionId.toString(),
            status = effectiveSessionStatus(s, now),
            admissionExpiresAt = s.admissionExpiresAt?.toString(),
            acceptedCount = parts.count { it.role == ShareParticipantRole.CO_TRAVELLER || it.role == ShareParticipantRole.GUEST_PARTICIPANT },
            followerCount = parts.count { it.role == ShareParticipantRole.FOLLOWER },
            pendingRequestCount = reqs.size,
            pendingJoinRequests = reqs,
            nearbyActive = s.nearbyExpiresAt != null && s.nearbyExpiresAt.isAfter(now),
        )
    }

    /** Stops NEW admissions immediately while preserving existing authorized participants and followers. */
    @Transactional
    fun closeSessionAdmissions(userId: UUID, sessionId: UUID) {
        val s = requireHostSession(userId, sessionId)
        if (s.status == "REVOKED") return
        val now = clock.instant()
        sessions.updateSessionAdmissions(sessionId, "ADMISSIONS_CLOSED", now, now)
        sessions.updateNearby(sessionId, null, null, null, null, null)
    }

    /** Revokes a share link/session immediately for observers/guests; independent personal flights remain intact. */
    @Transactional
    fun revokeSession(userId: UUID, sessionId: UUID) {
        requireHostSession(userId, sessionId)
        val now = clock.instant()
        sessions.revokeSession(sessionId, now)
        sessions.revokeParticipantsForSession(sessionId, now)
        audience.listInvitationsForSession(sessionId)
            .filter { it.status in setOf("PENDING", "PENDING_APPROVAL") }
            .forEach { audience.updateInvitationStatus(it.id, "EXPIRED", setOf("PENDING", "PENDING_APPROVAL"), now) }
    }

    @Transactional
    fun startNearby(userId: UUID, sessionId: UUID): NearbySessionStateDto {
        val s = requireHostSession(userId, sessionId)
        if (s.status != "ACTIVE") throw ConflictException("Admissions are closed for this session.")
        val now = clock.instant()
        val tokenHex = FlightShareCodes.generateNearbyDiscoveryTokenHex()
        val badge = FlightShareCodes.generateNearbyBadge()
        val expiresAt = now.plusSeconds(FlightShareCodes.NEARBY_WINDOW_SECONDS)
        sessions.updateNearby(
            sessionId = sessionId,
            tokenHash = FlightShareCodes.sha256Hex("nearby:${tokenHex.lowercase()}"),
            symbolKey = badge.symbolKey,
            phrase = badge.phrase,
            matchNumber = badge.number,
            expiresAt = expiresAt,
        )
        return NearbySessionStateDto(
            active = true,
            discoveryTokenHex = tokenHex,
            symbolKey = badge.symbolKey,
            phrase = badge.phrase,
            matchNumber = badge.number,
            expiresAt = expiresAt.toString(),
        )
    }

    @Transactional
    fun stopNearby(userId: UUID, sessionId: UUID) {
        requireHostSession(userId, sessionId)
        sessions.updateNearby(sessionId, null, null, null, null, null)
    }

    /**
     * Typed short-code or Nearby token join request.
     * Unknown requesters ALWAYS require host approval before releasing private flight context.
     */
    @Transactional
    fun requestJoinByCodeOrNearby(userId: UUID, request: JoinByCodeRequestDto): JoinByCodeResponseDto {
        val now = clock.instant()
        val isNearby = !request.nearbyTokenHex.isNullOrBlank()
        val session = if (isNearby) {
            val hex = request.nearbyTokenHex!!.trim().lowercase()
            if (!FlightShareCodes.isValidNearbyTokenHex(hex)) return JoinByCodeResponseDto("INVALID_OR_EXPIRED")
            val found = sessions.findSessionByNearbyTokenHash(FlightShareCodes.sha256Hex("nearby:$hex"))
                ?: return JoinByCodeResponseDto("INVALID_OR_EXPIRED")
            if (found.nearbyExpiresAt == null || !found.nearbyExpiresAt.isAfter(now)) {
                return JoinByCodeResponseDto("INVALID_OR_EXPIRED")
            }
            found
        } else {
            val normalized = FlightShareCodes.normalizeShortCode(request.shortCode)
                ?: return JoinByCodeResponseDto("INVALID_OR_EXPIRED")
            sessions.findSessionByShortCodeHash(FlightShareCodes.sha256Hex("short_code:$normalized"))
                ?: return JoinByCodeResponseDto("INVALID_OR_EXPIRED")
        }

        if (session.hostUserId == userId) return JoinByCodeResponseDto("INVALID_OR_EXPIRED")
        if (session.status != "ACTIVE" || (session.admissionExpiresAt != null && !session.admissionExpiresAt.isAfter(now))) {
            return JoinByCodeResponseDto("INVALID_OR_EXPIRED")
        }
        if (audience.isBlockedEitherWay(session.hostUserId, userId)) {
            return JoinByCodeResponseDto("INVALID_OR_EXPIRED")
        }
        if (!isNearby) {
            val attempts = sessions.incrementShortCodeAttempts(session.id)
            if (attempts > FlightShareCodes.MAX_SHORT_CODE_ATTEMPTS) {
                return JoinByCodeResponseDto("RATE_LIMITED")
            }
        }

        val knownContact = audience.listActiveConnections(session.hostUserId).any { it.peerUserId == userId }
        val status = if (knownContact) "PENDING" else "PENDING_APPROVAL"
        val matchLabel = if (isNearby && session.nearbyPhrase != null && session.nearbyMatchNumber != null) {
            "${session.nearbyPhrase} · ${session.nearbyMatchNumber}"
        } else null

        val inv = audience.insertInvitation(
            InvitationRow(
                id = UUID.randomUUID(),
                sessionId = session.id,
                senderUserId = session.hostUserId,
                recipientUserId = userId,
                suggestedRole = ShareParticipantRole.CO_TRAVELLER,
                source = if (isNearby) "NEARBY" else "SHORT_CODE",
                status = status,
                idempotencyKey = "${if (isNearby) "nearby" else "code"}:${session.id}:$userId",
                matchLabel = matchLabel,
                undoUntilAt = null,
                createdAt = now,
                respondedAt = null,
                expiresAt = session.accessExpiresAt,
            )
        )

        val legs = if (knownContact) sessions.loadSessionLegs(session.id).map { it.toShareableDto() } else emptyList()
        return JoinByCodeResponseDto(
            status = if (inv.status == "PENDING_APPROVAL") "PENDING_APPROVAL" else "INVITATION_READY",
            invitationId = inv.id.toString(),
            hostLabel = if (knownContact) audience.userDisplayName(session.hostUserId) else null,
            symbolKey = if (isNearby) session.nearbySymbolKey else null,
            phrase = if (isNearby) session.nearbyPhrase else null,
            matchNumber = if (isNearby) session.nearbyMatchNumber else null,
            legs = legs,
        )
    }

    @Transactional
    fun decideJoinRequest(hostUserId: UUID, requestId: UUID, approve: Boolean) {
        val inv = audience.findInvitationById(requestId) ?: throw NotFoundException("Join request not found.")
        requireHostSession(hostUserId, inv.sessionId)
        audience.updateInvitationStatus(
            requestId,
            if (approve) "PENDING" else "REJECTED",
            setOf("PENDING_APPROVAL"),
            clock.instant(),
        )
    }

    @Transactional(readOnly = true)
    fun getInbox(userId: UUID): FlightShareInboxResponseDto {
        val now = clock.instant()
        val rawInvites = audience.listPendingInvitationsForRecipient(userId)
            .filter { it.expiresAt == null || it.expiresAt.isAfter(now) }
        val senderNames = audience.userDisplayNames(rawInvites.map { it.senderUserId }.toSet())

        val cards = rawInvites.mapNotNull { inv ->
            val session = sessions.findSessionById(inv.sessionId) ?: return@mapNotNull null
            if (session.status == "REVOKED") return@mapNotNull null
            if (audience.isBlockedEitherWay(userId, inv.senderUserId)) return@mapNotNull null
            val legs = sessions.loadSessionLegs(inv.sessionId)
            if (legs.isEmpty()) return@mapNotNull null
            val matches = findExistingMatchesForRecipient(userId, legs)
            val senderName = senderNames[inv.senderUserId] ?: "Traveller"
            val snapshot = statusService.statusForLegs(legs, inv.senderUserId, senderName)
            FlightInvitationCardDto(
                invitationId = inv.id.toString(),
                sessionId = inv.sessionId.toString(),
                senderUserId = inv.senderUserId.toString(),
                senderDisplayName = senderName,
                senderInitials = FlightShareCodes.initialsOf(senderName),
                senderAvatarColorKey = FlightShareCodes.avatarColorKeyFor(inv.senderUserId.toString()),
                suggestedRole = inv.suggestedRole,
                legs = legs.map { it.toShareableDto(selectedByDefault = true) },
                statusKind = snapshot.kind,
                evidenceSource = snapshot.evidenceSource,
                existingMatchingFlightId = matches.values.firstOrNull()?.toString(),
                existingMatchingFlightIds = matches.mapValues { it.value.toString() },
                createdAt = inv.createdAt.toString(),
                expiresAt = inv.expiresAt?.toString(),
            )
        }

        val participants = sessions.listParticipantsForUser(userId)
        val followedCards = participants.mapNotNull { p ->
            val session = sessions.findSessionById(p.sessionId) ?: return@mapNotNull null
            val allLegs = sessions.loadSessionLegs(p.sessionId)
            val scopedLegs = if (p.acceptedLegKeys.isEmpty()) allLegs else {
                val allowed = p.acceptedLegKeys.toSet()
                allLegs.filter { it.canonicalKey in allowed }
            }
            val legs = scopedLegs.ifEmpty { allLegs }
            val hostName = audience.userDisplayName(session.hostUserId)
            val revokedOrExpired = p.status == "REVOKED" || session.status == "REVOKED" ||
                (session.accessExpiresAt != null && !session.accessExpiresAt.isAfter(now))
            val status = statusService.statusForLegs(legs, session.hostUserId, hostName, revokedOrExpired)
            FollowedFlightCardDto(
                participantId = p.id.toString(),
                sessionId = p.sessionId.toString(),
                travellerDisplayName = hostName,
                travellerInitials = FlightShareCodes.initialsOf(hostName),
                travellerAvatarColorKey = FlightShareCodes.avatarColorKeyFor(session.hostUserId.toString()),
                role = p.role,
                legs = if (revokedOrExpired) emptyList() else legs.map { it.toShareableDto() },
                status = status,
                alerts = p.alerts,
                alertsDeliveryActive = false,
                accessExpiresAt = session.accessExpiresAt?.toString(),
                revoked = revokedOrExpired,
            )
        }

        val pendingApprovals = audience.listHostPendingApprovals(userId)
        val reqNames = audience.userDisplayNames(pendingApprovals.map { it.recipientUserId }.toSet())
        val hostRequests = pendingApprovals.map { inv ->
            val rn = reqNames[inv.recipientUserId] ?: "Traveller"
            HostJoinRequestDto(
                requestId = inv.id.toString(),
                sessionId = inv.sessionId.toString(),
                requesterName = rn,
                requesterInitials = FlightShareCodes.initialsOf(rn),
                source = inv.source,
                requestedAt = inv.createdAt.toString(),
                matchLabel = inv.matchLabel,
            )
        }

        val recurringRows = audience.listRecurringSharesForUser(userId)
        val peerNames = audience.userDisplayNames(
            recurringRows.map { if (it.senderUserId == userId) it.recipientUserId else it.senderUserId }.toSet()
        )
        val recurring = recurringRows.map { r ->
            val outgoing = r.senderUserId == userId
            val peerId = if (outgoing) r.recipientUserId else r.senderUserId
            val peerName = peerNames[peerId] ?: "Traveller"
            RecurringFlightShareDto(
                shareId = r.id.toString(),
                peerUserId = peerId.toString(),
                peerDisplayName = peerName,
                peerInitials = FlightShareCodes.initialsOf(peerName),
                direction = if (outgoing) "OUTGOING" else "INCOMING",
                status = r.status,
                excludedFlightIds = audience.listRecurringExclusions(r.id).map { it.toString() },
                createdAt = r.createdAt.toString(),
            )
        }

        return FlightShareInboxResponseDto(
            pendingInvitations = FlightShareCardModel.collapseDuplicates(cards),
            followingFlights = followedCards,
            hostJoinRequests = hostRequests,
            recurringShares = recurring,
        )
    }

    @Transactional
    fun respondToInvitation(
        userId: UUID,
        invitationId: UUID,
        request: RespondFlightInvitationRequestDto,
    ): RespondFlightInvitationResponseDto {
        val inv = audience.findInvitationById(invitationId) ?: throw NotFoundException("Invitation not found.")
        if (inv.recipientUserId != userId) throw ForbiddenException("Only the addressed recipient can answer this invitation.")
        val session = sessions.findSessionById(inv.sessionId) ?: throw NotFoundException("Share session not found.")
        val now = clock.instant()
        if (session.status == "REVOKED" || (inv.expiresAt != null && !inv.expiresAt.isAfter(now))) {
            return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        }
        // Idempotent replay when already answered.
        if (inv.status in setOf("ACCEPTED_JOINED", "ACCEPTED_LINKED", "ACCEPTED_FOLLOWING", "DECLINED")) {
            return RespondFlightInvitationResponseDto(inv.status)
        }
        if (inv.status != "PENDING") {
            return RespondFlightInvitationResponseDto("EXPIRED_OR_REVOKED")
        }

        return when (request.action.uppercase()) {
            "DECLINE" -> {
                audience.updateInvitationStatus(invitationId, "DECLINED", setOf("PENDING"), now)
                RespondFlightInvitationResponseDto("DECLINED")
            }
            "FOLLOWER" -> {
                audience.updateInvitationStatus(invitationId, "ACCEPTED_FOLLOWING", setOf("PENDING"), now)
                val legs = sessions.loadSessionLegs(session.id)
                val selectedKeys = filterLegKeys(legs, request.acceptedLegIds)
                val participant = sessions.upsertParticipant(
                    ParticipantRow(
                        id = UUID.randomUUID(),
                        sessionId = session.id,
                        userId = userId,
                        guestTokenHash = null,
                        guestNickname = null,
                        role = ShareParticipantRole.FOLLOWER,
                        verified = true,
                        acceptedLegKeys = selectedKeys,
                        linkedFlightIds = emptyList(),
                        status = "ACTIVE",
                        alerts = AlertPreferencesDto(),
                        joinedAt = now,
                    )
                )
                RespondFlightInvitationResponseDto("ACCEPTED_FOLLOWING", participantId = participant.id.toString())
            }
            "CO_TRAVELLER" -> acceptAsCoTraveller(userId, session, invitationId, request.acceptedLegIds, now)
            else -> throw IllegalArgumentException("Unknown invitation response action.")
        }
    }

    internal fun acceptAsCoTraveller(
        userId: UUID,
        session: ShareSessionRow,
        invitationId: UUID?,
        requestedLegIds: List<String>,
        now: Instant,
    ): RespondFlightInvitationResponseDto {
        val allLegs = sessions.loadSessionLegs(session.id)
        val chosenLegs = selectValidatedLegs(allLegs, requestedLegIds)
        val matches = findExistingMatchesForRecipient(userId, chosenLegs)
        val linkedIds = mutableListOf<String>()
        val createdIds = mutableListOf<String>()

        for (leg in chosenLegs) {
            val existingId = matches[leg.canonicalKey]
            if (existingId != null) {
                // Link existing record without modifying private booking, notes, seat or provenance.
                linkedIds += existingId.toString()
            } else {
                val created = createPlannedCopy(userId, session.id, leg)
                if (created != null) createdIds += created.toString()
            }
        }

        val outcomeStatus = if (createdIds.isEmpty() && linkedIds.isNotEmpty()) "ACCEPTED_LINKED" else "ACCEPTED_JOINED"
        if (invitationId != null) {
            audience.updateInvitationStatus(invitationId, outcomeStatus, setOf("PENDING"), now)
        }
        val participant = sessions.upsertParticipant(
            ParticipantRow(
                id = UUID.randomUUID(),
                sessionId = session.id,
                userId = userId,
                guestTokenHash = null,
                guestNickname = null,
                role = ShareParticipantRole.CO_TRAVELLER,
                verified = true,
                acceptedLegKeys = chosenLegs.map { it.canonicalKey },
                linkedFlightIds = (linkedIds + createdIds).mapNotNull(::parseUuid),
                status = "ACTIVE",
                alerts = AlertPreferencesDto(),
                joinedAt = now,
            )
        )
        audience.recordConfirmedCoTravel(session.hostUserId, userId, "CO_TRAVEL", now)
        return RespondFlightInvitationResponseDto(
            status = outcomeStatus,
            linkedFlightIds = linkedIds,
            createdFlightIds = createdIds,
            participantId = participant.id.toString(),
        )
    }

    @Transactional
    fun leaveSharedFlight(userId: UUID, participantId: UUID) {
        val p = sessions.findParticipantById(participantId) ?: throw NotFoundException("Shared flight entry not found.")
        if (p.userId != userId) throw ForbiddenException("Cannot modify another user's participation.")
        sessions.updateParticipantStatus(participantId, "LEFT", clock.instant())
    }

    @Transactional
    fun removeParticipant(hostUserId: UUID, participantId: UUID) {
        val p = sessions.findParticipantById(participantId) ?: throw NotFoundException("Participant not found.")
        requireHostSession(hostUserId, p.sessionId)
        sessions.updateParticipantStatus(participantId, "REMOVED", clock.instant())
    }

    @Transactional
    fun updateAlertPreferences(userId: UUID, participantId: UUID, alerts: AlertPreferencesDto) {
        if (!sessions.updateParticipantAlerts(participantId, userId, alerts)) {
            throw NotFoundException("Subscription not found.")
        }
    }

    @Transactional
    fun blockPeer(userId: UUID, peerUserId: UUID) {
        if (userId == peerUserId) throw IllegalArgumentException("Cannot block yourself.")
        audience.setConnectionStatus(userId, peerUserId, "BLOCKED", clock.instant())
    }

    @Transactional
    fun removeConnection(userId: UUID, peerUserId: UUID) {
        audience.setConnectionStatus(userId, peerUserId, "REMOVED", clock.instant())
    }

    @Transactional
    fun mutePeer(userId: UUID, peerUserId: UUID, muted: Boolean) {
        audience.setConnectionMuted(userId, peerUserId, muted, clock.instant())
    }

    /** Distinct manual personal arrival confirmation. Never triggers public Live Moments. */
    @Transactional
    fun confirmPersonalArrival(
        userId: UUID,
        flightId: UUID,
        request: PersonalArrivalRequestDto,
    ): PersonalArrivalConfirmationDto {
        sessions.loadOwnedFlight(userId, flightId) ?: throw NotFoundException("Flight was not found.")
        val now = clock.instant()
        sessions.recordPersonalArrival(flightId, userId, request.note, request.idempotencyKey, now)
        val effectiveAt = sessions.findPersonalArrival(flightId, userId) ?: now
        val hostSessions = sessions.findSessionsForHostFlight(userId, flightId)
        var notified = 0
        hostSessions.forEach { s ->
            if (s.status != "REVOKED") {
                val inserted = sessions.insertAlertEvent(
                    s.id, "PERSONAL_ARRIVAL", "personal_arrival:$flightId:$userId", "Traveller confirmed arrival", now
                )
                if (inserted) {
                    notified += sessions.listParticipantsForSession(s.id)
                        .count { it.role == ShareParticipantRole.FOLLOWER && it.alerts.personalConfirmation }
                }
            }
        }
        return PersonalArrivalConfirmationDto(
            flightId = flightId.toString(),
            confirmedAtUtc = effectiveAt.toString(),
            notifiedFollowers = notified,
        )
    }

    @Transactional
    fun createRecurringShare(userId: UUID, peerUserId: UUID) {
        if (userId == peerUserId) throw IllegalArgumentException("Cannot share recurring flights with yourself.")
        if (audience.isBlockedEitherWay(userId, peerUserId)) throw ForbiddenException("Cannot share with a blocked account.")
        audience.insertRecurringShare(UUID.randomUUID(), userId, peerUserId, clock.instant())
    }

    @Transactional
    fun updateRecurringShareStatus(userId: UUID, shareId: UUID, status: String) {
        val row = audience.findRecurringShare(shareId) ?: throw NotFoundException("Recurring share not found.")
        if (row.senderUserId != userId && row.recipientUserId != userId) {
            throw ForbiddenException("Not allowed to modify this recurring share.")
        }
        val normalized = status.uppercase()
        if (normalized !in setOf("ACTIVE", "PAUSED", "REVOKED")) {
            throw IllegalArgumentException("Invalid recurring share status.")
        }
        if (normalized == "ACTIVE" && row.status == "PENDING" && row.recipientUserId != userId) {
            throw ForbiddenException("Both people must agree before activating recurring sharing.")
        }
        audience.updateRecurringStatus(shareId, normalized, clock.instant())
    }

    @Transactional
    fun setRecurringExclusion(userId: UUID, shareId: UUID, flightId: UUID, excluded: Boolean) {
        val row = audience.findRecurringShare(shareId) ?: throw NotFoundException("Recurring share not found.")
        if (row.senderUserId != userId) throw ForbiddenException("Only the sender can exclude flights.")
        audience.setRecurringExclusion(shareId, flightId, excluded)
    }

    internal fun findExistingMatchesForRecipient(userId: UUID, legs: List<SessionLegRow>): Map<String, UUID> {
        val matches = linkedMapOf<String, UUID>()
        for (leg in legs) {
            val nearby = sessions.loadUserFlightsNearDate(userId, leg)
            val hit = nearby.firstOrNull { FlightCanonicalMatcher.isSamePhysicalFlight(it.signature(), leg.signature()) }
            if (hit != null) matches[leg.canonicalKey] = hit.flightId
        }
        return matches
    }

    private fun createPlannedCopy(userId: UUID, sessionId: UUID, leg: SessionLegRow): UUID? {
        val mutationId = UUID.nameUUIDFromBytes("fly-together:$sessionId:${leg.canonicalKey}:$userId".toByteArray(StandardCharsets.UTF_8))
        return try {
            val dep = if (leg.dateOnly) {
                ManualFlightMoment(leg.scheduledDepLocal?.take(10) ?: return null)
            } else {
                ManualFlightMoment(leg.scheduledDepLocal?.take(16) ?: return null)
            }
            val arr = if (leg.dateOnly) {
                ManualFlightMoment(leg.scheduledArrLocal?.take(10) ?: leg.scheduledDepLocal.take(10))
            } else {
                ManualFlightMoment(leg.scheduledArrLocal?.take(16) ?: return null)
            }
            val res = manualFlights.create(
                userId,
                ManualFlightCommand(
                    clientMutationId = mutationId,
                    flightNumber = leg.flightNumber.takeIf { it.isNotBlank() },
                    originIata = leg.originIata,
                    destinationIata = leg.destinationIata,
                    departure = dep,
                    arrival = arr,
                    status = if (leg.dateOnly) FlightStatus.COMPLETED else FlightStatus.PLANNED,
                    timePrecision = if (leg.dateOnly) FlightTimePrecision.DATE_ONLY else FlightTimePrecision.EXACT_INSTANT,
                ),
            )
            res.id
        } catch (_: ConflictException) {
            // Overlap or duplicate already exists; preserve recipient timeline untouched.
            null
        }
    }

    private fun discoverJourneyLegs(primary: OwnedFlightForShare, nearby: List<OwnedFlightForShare>) =
        nearby.sortedBy { it.scheduledDepAt ?: Instant.EPOCH }.mapNotNull { candidate ->
            if (candidate.flightId == primary.flightId) {
                return@mapNotNull primary.toDto(selectedByDefault = true)
            }
            val gapMinutes = if (candidate.scheduledDepAt != null && primary.scheduledArrAt != null) {
                Duration.between(primary.scheduledArrAt, candidate.scheduledDepAt).toMinutes().toInt()
            } else null
            val isOnwardConnection = gapMinutes != null && gapMinutes in 15..1440 && candidate.originIata == primary.destinationIata
            val isReturn = candidate.originIata == primary.destinationIata && candidate.destinationIata == primary.originIata
            if (isOnwardConnection || isReturn) {
                // Return legs stay unselected by default; onward connections are offered explicitly.
                candidate.toDto(isReturn = isReturn, connectionWaitMinutes = gapMinutes?.takeIf { isOnwardConnection }, selectedByDefault = false)
            } else null
        }

    private fun persistLegs(sessionId: UUID, flights: List<OwnedFlightForShare>): List<SessionLegRow> {
        val rows = flights.sortedBy { it.scheduledDepAt ?: Instant.EPOCH }.mapIndexed { idx, f ->
            SessionLegRow(
                id = UUID.randomUUID(),
                sessionId = sessionId,
                hostFlightId = f.flightId,
                legOrder = idx,
                canonicalKey = FlightCanonicalMatcher.canonicalKey(f.signature()),
                flightNumber = f.flightNumber,
                airlineCode = f.marketingCarrierCode ?: f.operatingCarrierCode,
                operatingCarrierCode = f.operatingCarrierCode,
                originAirportId = f.originAirportId,
                destinationAirportId = f.destinationAirportId,
                originIata = f.originIata,
                destinationIata = f.destinationIata,
                originCity = f.originCity,
                destinationCity = f.destinationCity,
                scheduledDepLocal = f.scheduledDepLocal,
                scheduledArrLocal = f.scheduledArrLocal,
                departureZone = f.departureZone,
                arrivalZone = f.arrivalZone,
                scheduledDepAt = f.scheduledDepAt,
                scheduledArrAt = f.scheduledArrAt,
                dateOnly = f.dateOnly,
                flightStatus = f.status,
                originLat = f.originLat,
                originLon = f.originLon,
                destLat = f.destLat,
                destLon = f.destLon,
            )
        }
        rows.forEach(sessions::insertSessionLeg)
        return rows
    }

    private fun requireHostSession(userId: UUID, sessionId: UUID): ShareSessionRow {
        val session = sessions.findSessionById(sessionId) ?: throw NotFoundException("Share session not found.")
        if (session.hostUserId != userId) throw ForbiddenException("Only the host can manage this share session.")
        return session
    }

    private fun toSessionDto(s: ShareSessionRow, userId: UUID): FlightShareSessionDto {
        val parts = sessions.listParticipantsForSession(s.id)
        val pending = audience.listPendingApprovalsForSession(s.id).size
        val now = clock.instant()
        return FlightShareSessionDto(
            sessionId = s.id.toString(),
            mode = s.mode,
            status = effectiveSessionStatus(s, now),
            shareUrl = null,
            qrPayload = null,
            shortCode = s.shortCodeDisplay,
            admissionExpiresAt = s.admissionExpiresAt?.toString(),
            accessExpiresAt = s.accessExpiresAt?.toString(),
            acceptedCount = parts.count { it.role == ShareParticipantRole.CO_TRAVELLER || it.role == ShareParticipantRole.GUEST_PARTICIPANT },
            followerCount = parts.count { it.role == ShareParticipantRole.FOLLOWER },
            pendingRequestCount = pending,
            senderDisplayName = audience.userDisplayName(userId),
            legs = sessions.loadSessionLegs(s.id).map { it.toShareableDto() },
        )
    }

    private fun effectiveSessionStatus(s: ShareSessionRow, now: Instant): String = when {
        s.status == "REVOKED" -> "REVOKED"
        s.accessExpiresAt != null && !s.accessExpiresAt.isAfter(now) -> "EXPIRED"
        s.status == "ADMISSIONS_CLOSED" -> "ADMISSIONS_CLOSED"
        s.admissionExpiresAt != null && !s.admissionExpiresAt.isAfter(now) -> "ADMISSIONS_CLOSED"
        else -> s.status
    }

    private fun generateUniqueShortCode(): String {
        repeat(10) {
            val code = FlightShareCodes.generateShortCode()
            if (sessions.findSessionByShortCodeHash(FlightShareCodes.sha256Hex("short_code:$code")) == null) {
                return code
            }
        }
        throw ConflictException("Could not allocate a short code; try again.")
    }

    internal fun selectValidatedLegs(legs: List<SessionLegRow>, requestedIds: List<String>): List<SessionLegRow> {
        if (requestedIds.isEmpty()) return legs
        val distinct = requestedIds.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (distinct.isEmpty()) return legs
        val selected = distinct.map { id ->
            legs.firstOrNull { it.id.toString() == id || it.hostFlightId?.toString() == id || it.canonicalKey == id }
                ?: throw IllegalArgumentException("One or more selected flight legs do not belong to this share session.")
        }.distinctBy { it.canonicalKey }
        return selected
    }

    private fun filterLegKeys(legs: List<SessionLegRow>, requestedIds: List<String>): List<String> =
        selectValidatedLegs(legs, requestedIds).map { it.canonicalKey }

    private fun normalizedWebBase(): String = configuredWebBaseUrl.trim().trimEnd('/')

    private fun buildShareUrl(rawToken: String): String {
        val base = normalizedWebBase()
        return if (base.isNotEmpty()) "$base/f/$rawToken" else "/f/$rawToken"
    }

    private fun parseUuid(raw: String): UUID? = runCatching { UUID.fromString(raw.trim()) }.getOrNull()
}
