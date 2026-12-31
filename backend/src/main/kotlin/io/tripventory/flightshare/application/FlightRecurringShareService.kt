package io.tripventory.flightshare.application

import io.tripventory.aviation.application.PlannedFlightCreatedEvent
import io.tripventory.common.ConflictException
import io.tripventory.common.ForbiddenException
import io.tripventory.common.NotFoundException
import io.tripventory.flightshare.domain.FlightCanonicalMatcher
import io.tripventory.flightshare.domain.FlightShareCodes
import io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareAudienceRepository
import io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareSessionRepository
import io.tripventory.flightshare.infrastructure.jdbc.ParticipantRow
import io.tripventory.flightshare.infrastructure.jdbc.SessionLegRow
import io.tripventory.flightshare.infrastructure.jdbc.ShareSessionRow
import io.tripventory.shared.api.AlertPreferencesDto
import io.tripventory.shared.api.FlightShareSessionMode
import io.tripventory.shared.api.ShareParticipantRole
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Enforces opt-in recurring sharing consent rules and delivers newly created PLANNED flights
 * as single-flight DIRECT_ONLY read-only observer entries (never retroactive, zero bearer links).
 */
@Service
class FlightRecurringShareService(
    private val sessions: JdbcFlightShareSessionRepository,
    private val audience: JdbcFlightShareAudienceRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    @Transactional
    fun createRecurringShare(userId: UUID, peerUserId: UUID) {
        if (userId == peerUserId) throw IllegalArgumentException("Cannot share recurring flights with yourself.")
        if (!audience.userExists(peerUserId)) throw NotFoundException("Recipient account not found.")
        if (audience.isBlockedEitherWay(userId, peerUserId)) {
            throw ForbiddenException("Cannot share with a blocked account.")
        }
        val now = clock.instant()
        val existing = audience.insertRecurringShare(UUID.randomUUID(), userId, peerUserId, now)
        if (existing.status == "REVOKED") {
            // Re-establishing after REVOKED always requires fresh recipient consent and resets prior exclusions.
            audience.clearRecurringExclusions(existing.id)
            audience.updateRecurringState(existing.id, "PENDING", pausedByUserId = null, activatedAt = null, now = now)
        }
    }

    @Transactional
    fun updateRecurringShareStatus(userId: UUID, shareId: UUID, rawStatus: String) {
        val row = audience.lockRecurringShareForUpdate(shareId)
            ?: throw NotFoundException("Recurring share not found.")
        if (row.senderUserId != userId && row.recipientUserId != userId) {
            throw ForbiddenException("Not allowed to modify this recurring share.")
        }
        val target = rawStatus.trim().uppercase()
        if (target !in setOf("ACTIVE", "PAUSED", "REVOKED")) {
            throw IllegalArgumentException("Invalid recurring share status.")
        }
        if (target != "REVOKED" && audience.isBlockedEitherWay(row.senderUserId, row.recipientUserId)) {
            throw ForbiddenException("Cannot update recurring sharing for a blocked account.")
        }
        val now = clock.instant()
        if (row.status == "REVOKED") {
            if (target == "REVOKED") return
            throw ConflictException("A revoked recurring share cannot be reactivated; create a new invitation.")
        }
        if (target == row.status) return

        when (row.status to target) {
            "PENDING" to "ACTIVE" -> {
                if (row.recipientUserId != userId) {
                    throw ForbiddenException("Both people must agree before activating recurring sharing.")
                }
                audience.updateRecurringState(shareId, "ACTIVE", pausedByUserId = null, activatedAt = now, now = now)
            }
            "PENDING" to "PAUSED" -> {
                throw ConflictException("Recurring sharing must be accepted before it can be paused.")
            }
            "ACTIVE" to "PAUSED" -> {
                audience.updateRecurringState(shareId, "PAUSED", pausedByUserId = userId, activatedAt = row.activatedAt, now = now)
            }
            "PAUSED" to "ACTIVE" -> {
                if (row.activatedAt == null) {
                    throw ForbiddenException("Both people must agree before activating recurring sharing.")
                }
                if (row.pausedByUserId != null && row.pausedByUserId != userId) {
                    throw ForbiddenException("Only the person who paused recurring sharing can resume it.")
                }
                audience.updateRecurringState(shareId, "ACTIVE", pausedByUserId = null, activatedAt = row.activatedAt, now = now)
            }
            else -> {
                // Any non-revoked state may transition to REVOKED by either side.
                audience.updateRecurringState(shareId, "REVOKED", pausedByUserId = null, activatedAt = row.activatedAt, now = now)
            }
        }
    }

    @Transactional
    fun setRecurringExclusion(userId: UUID, shareId: UUID, flightId: UUID, excluded: Boolean) {
        val row = audience.lockRecurringShareForUpdate(shareId)
            ?: throw NotFoundException("Recurring share not found.")
        if (row.senderUserId != userId) throw ForbiddenException("Only the sender can exclude flights.")
        if (row.status == "REVOKED") throw ConflictException("This recurring share was revoked.")
        if (audience.isBlockedEitherWay(row.senderUserId, row.recipientUserId)) {
            throw ForbiddenException("Cannot update exclusions for a blocked account.")
        }
        // Sender must own the excluded flight.
        sessions.loadOwnedFlight(userId, flightId) ?: throw NotFoundException("Flight was not found.")
        audience.setRecurringExclusion(shareId, flightId, excluded)
        if (excluded) {
            sessions.revokeRecurringParticipantsForFlight(userId, row.recipientUserId, flightId, clock.instant())
        }
    }

    // Commit exclusions together with the flight, before any after-commit delivery or retry.
    @TransactionalEventListener(phase = TransactionPhase.BEFORE_COMMIT)
    fun protectPrivateFlight(event: PlannedFlightCreatedEvent) {
        if (!event.privateFlight) return
        val outgoing = audience.listRecurringSharesForUser(event.userId).filter { it.senderUserId == event.userId }
        for (candidate in outgoing.sortedBy { it.id }) {
            val share = audience.lockRecurringShareForUpdate(candidate.id) ?: continue
            if (share.status != "REVOKED") audience.setRecurringExclusion(share.id, event.flightId, true)
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    fun onPlannedFlightCreated(event: PlannedFlightCreatedEvent) {
        if (!event.privateFlight) deliverNewPlannedFlight(event.userId, event.flightId)
    }

    /** Delivers a newly created PLANNED flight to eligible ACTIVE recurring-share recipients as read-only followers. */
    @Transactional
    fun deliverNewPlannedFlight(senderUserId: UUID, flightId: UUID): Int {
        val flight = sessions.loadOwnedFlight(senderUserId, flightId) ?: return 0
        if (flight.status != "PLANNED" || flight.dateOnly) return 0
        val activeShares = audience.listActiveRecurringSharesForSender(senderUserId)
        if (activeShares.isEmpty()) return 0

        val now = clock.instant()
        val lockedShares = activeShares.sortedBy { it.id }.mapNotNull { candidate ->
            audience.lockRecurringShareForUpdate(candidate.id)?.takeIf {
                it.status == "ACTIVE" && it.activatedAt != null && it.activatedAt == candidate.activatedAt
            }
        }
        val alreadyInvited = audience.alreadyInvitedOrJoinedPeerIdsForFlight(senderUserId, flightId)
        var delivered = 0
        for (share in lockedShares) {
            val recipientId = share.recipientUserId
            if (recipientId == senderUserId || recipientId in alreadyInvited) continue
            if (audience.isBlockedEitherWay(senderUserId, recipientId)) continue
            if (flightId in audience.listRecurringExclusions(share.id)) continue

            val sessionId = UUID.randomUUID()
            val session = ShareSessionRow(
                id = sessionId,
                hostUserId = senderUserId,
                mode = FlightShareSessionMode.DIRECT_ONLY,
                status = "ACTIVE",
                tokenHash = null,
                tokenPrefix = null,
                shortCodeHash = null,
                shortCodeDisplay = null,
                shortCodeAttempts = 0,
                admissionExpiresAt = null,
                accessExpiresAt = FlightShareCodes.defaultAccessExpiry(now, flight.scheduledArrAt),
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
            val canonicalKey = FlightCanonicalMatcher.canonicalKey(flight.signature())
            sessions.insertSessionLeg(
                SessionLegRow(
                    id = UUID.randomUUID(),
                    sessionId = sessionId,
                    hostFlightId = flight.flightId,
                    legOrder = 0,
                    canonicalKey = canonicalKey,
                    flightNumber = flight.flightNumber,
                    airlineCode = flight.marketingCarrierCode ?: flight.operatingCarrierCode,
                    operatingCarrierCode = flight.operatingCarrierCode,
                    originAirportId = flight.originAirportId,
                    destinationAirportId = flight.destinationAirportId,
                    originIata = flight.originIata,
                    destinationIata = flight.destinationIata,
                    originCity = flight.originCity,
                    destinationCity = flight.destinationCity,
                    scheduledDepLocal = flight.scheduledDepLocal,
                    scheduledArrLocal = flight.scheduledArrLocal,
                    departureZone = flight.departureZone,
                    arrivalZone = flight.arrivalZone,
                    scheduledDepAt = flight.scheduledDepAt,
                    scheduledArrAt = flight.scheduledArrAt,
                    dateOnly = false,
                    flightStatus = flight.status,
                    originLat = flight.originLat,
                    originLon = flight.originLon,
                    destLat = flight.destLat,
                    destLon = flight.destLon,
                )
            )
            sessions.upsertParticipant(
                ParticipantRow(
                    id = UUID.randomUUID(),
                    sessionId = sessionId,
                    userId = recipientId,
                    guestTokenHash = null,
                    guestNickname = null,
                    role = ShareParticipantRole.FOLLOWER,
                    verified = true,
                    acceptedLegKeys = listOf(canonicalKey),
                    linkedFlightIds = emptyList(),
                    status = "ACTIVE",
                    alerts = AlertPreferencesDto(),
                    joinedAt = now,
                )
            )
            delivered++
        }
        return delivered
    }
}
