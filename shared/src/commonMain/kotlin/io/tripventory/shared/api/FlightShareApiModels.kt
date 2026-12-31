package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * Allowlisted Fly Together DTOs.
 * STRICT PRIVACY INVARIANT: never carry bookingCode, PNR, ticketNumber, seat, fare,
 * private notes, email, phone, passport data, or raw device coordinates.
 */
@Serializable
enum class SharedFlightStatusKind {
    SCHEDULED,
    DELAYED,
    IN_FLIGHT,
    CONNECTION,
    LANDED,
    PERSONALLY_CONFIRMED,
    CANCELLED,
    DIVERTED,
    STALE_OR_UNKNOWN,
    REVOKED_OR_EXPIRED,
}

@Serializable
enum class StatusEvidenceSource {
    SCHEDULED,
    ESTIMATED,
    PROVIDER_CONFIRMED,
    USER_CONFIRMED,
}

@Serializable
enum class ShareParticipantRole {
    CO_TRAVELLER,
    FOLLOWER,
    GUEST_PARTICIPANT,
}

@Serializable
enum class FlightShareSessionMode {
    DIRECT_ONLY,
    QR_SESSION,
    PUBLIC_LINK,
}

@Serializable
data class ShareableFlightLegDto(
    val flightId: String,
    val flightNumber: String,
    val airlineCode: String? = null,
    val originIata: String,
    val destinationIata: String,
    val originCity: String? = null,
    val destinationCity: String? = null,
    val scheduledDepartureLocal: String? = null,
    val scheduledArrivalLocal: String? = null,
    val departureZone: String? = null,
    val arrivalZone: String? = null,
    val scheduledDepartureUtc: String? = null,
    val scheduledArrivalUtc: String? = null,
    val dateOnly: Boolean = false,
    val status: String = "PLANNED",
    val originLat: Double? = null,
    val originLon: Double? = null,
    val destLat: Double? = null,
    val destLon: Double? = null,
    val isReturn: Boolean = false,
    val connectionWaitMinutes: Int? = null,
    val selectedByDefault: Boolean = false,
)

@Serializable
data class ShareRecipientOptionDto(
    val userId: String,
    val displayName: String,
    val initials: String,
    val avatarColorKey: String,
    val reasonKind: String, // SAME_TRIP, RECENT_COMPANION, CONTACT, PAIRING_CODE
    val alreadyInvited: Boolean = false,
    val lastSharedLabel: String? = null,
)

@Serializable
data class RepeatAudienceSuggestionDto(
    val sourceFlightId: String? = null,
    val contextLabel: String, // e.g. "BGY" or route code for localized "Like your trip to {0}"
    val destinationCity: String,
    val recipients: List<ShareRecipientOptionDto>,
    val ambiguous: Boolean = false,
    val recommendedLegIds: List<String> = emptyList(),
)

@Serializable
data class MyPairingCodeDto(
    val code: String,
    val active: Boolean,
    val updatedAt: String,
)

@Serializable
data class ResolvedPairingPeerDto(
    val userId: String,
    val displayName: String,
    val initials: String,
    val avatarColorKey: String,
)

@Serializable
data class ConfirmedCompanionAvatarDto(
    val displayName: String,
    val initials: String,
    val avatarColorKey: String,
    val isGuest: Boolean = false,
)

@Serializable
data class ActiveFlightShareSummaryDto(
    val sessionId: String,
    val mode: FlightShareSessionMode,
    val status: String, // ACTIVE, ADMISSIONS_CLOSED, REVOKED, EXPIRED
    val legCount: Int,
    val shortCode: String? = null,
    val shareUrl: String? = null,
    val admissionExpiresAt: String? = null,
    val accessExpiresAt: String? = null,
    val acceptedTravellerCount: Int = 0,
    val followerCount: Int = 0,
    val pendingRequestCount: Int = 0,
    val pendingInvitationCount: Int = 0,
    val nearbyActive: Boolean = false,
)

@Serializable
data class SharedParticipantRowDto(
    val participantId: String,
    val displayName: String,
    val initials: String,
    val avatarColorKey: String,
    val role: ShareParticipantRole,
    val isGuest: Boolean = false,
    val verified: Boolean = true,
    val joinedAt: String,
)

@Serializable
data class PendingSentInvitationDto(
    val invitationId: String,
    val sessionId: String,
    val recipientDisplayName: String,
    val recipientInitials: String,
    val recipientAvatarColorKey: String,
    val role: ShareParticipantRole,
    val createdAt: String,
    val undoUntilUtc: String? = null,
)

@Serializable
data class FlightShareContextDto(
    val primaryLeg: ShareableFlightLegDto,
    val journeyLegs: List<ShareableFlightLegDto> = emptyList(),
    val repeatSuggestion: RepeatAudienceSuggestionDto? = null,
    val recentPeople: List<ShareRecipientOptionDto> = emptyList(),
    val confirmedCompanions: List<ConfirmedCompanionAvatarDto> = emptyList(),
    val activeShares: List<ActiveFlightShareSummaryDto> = emptyList(),
    val pendingJoinRequests: List<HostJoinRequestDto> = emptyList(),
    val pendingSentInvitations: List<PendingSentInvitationDto> = emptyList(),
    val participants: List<SharedParticipantRowDto> = emptyList(),
    val personalArrivalConfirmedAt: String? = null,
    val senderDisplayName: String? = null,
    val myPairingCode: MyPairingCodeDto? = null,
    val webBaseConfigured: Boolean = false,
)

@Serializable
data class SendFlightInvitationsRequestDto(
    val recipientUserIds: List<String>,
    val flightIds: List<String>,
    val role: ShareParticipantRole = ShareParticipantRole.CO_TRAVELLER,
    val idempotencyKey: String,
    val delayedUndoSeconds: Int = 0,
)

@Serializable
data class RecipientSendOutcomeDto(
    val recipientUserId: String,
    val status: String, // SENT, ALREADY_INVITED, ALREADY_JOINED, FAILED, BLOCKED
    val invitationId: String? = null,
    val errorCode: String? = null,
)

@Serializable
data class SendFlightInvitationsResponseDto(
    val sessionId: String,
    val outcomes: List<RecipientSendOutcomeDto>,
    val createdPublicLink: Boolean = false,
    val undoUntilUtc: String? = null,
)

@Serializable
data class CreateFlightShareSessionRequestDto(
    val mode: FlightShareSessionMode,
    val flightIds: List<String>,
    val admissionMinutes: Int = 10,
)

@Serializable
data class NearbySessionStateDto(
    val active: Boolean,
    val discoveryTokenHex: String? = null,
    val symbolKey: String? = null,
    val phrase: String? = null,
    val matchNumber: String? = null,
    val expiresAt: String? = null,
)

@Serializable
data class FlightShareSessionDto(
    val sessionId: String,
    val mode: FlightShareSessionMode,
    val status: String,
    val shareUrl: String? = null,
    val qrPayload: String? = null,
    val shortCode: String? = null,
    val admissionExpiresAt: String? = null,
    val accessExpiresAt: String? = null,
    val acceptedCount: Int = 0,
    val followerCount: Int = 0,
    val pendingRequestCount: Int = 0,
    val senderDisplayName: String? = null,
    val legs: List<ShareableFlightLegDto> = emptyList(),
    val nearby: NearbySessionStateDto? = null,
)

@Serializable
data class JoinByCodeRequestDto(
    val shortCode: String? = null,
    val nearbyTokenHex: String? = null,
)

@Serializable
data class JoinByCodeResponseDto(
    val status: String, // PENDING_APPROVAL, INVITATION_READY, INVALID_OR_EXPIRED, RATE_LIMITED
    val invitationId: String? = null,
    val hostLabel: String? = null,
    val symbolKey: String? = null,
    val phrase: String? = null,
    val matchNumber: String? = null,
    val legs: List<ShareableFlightLegDto> = emptyList(),
)

@Serializable
data class HostJoinRequestDto(
    val requestId: String,
    val sessionId: String,
    val requesterName: String,
    val requesterInitials: String,
    val source: String, // SHORT_CODE, NEARBY
    val requestedAt: String,
    val matchLabel: String? = null,
)

@Serializable
data class FlightShareSessionLiveDto(
    val sessionId: String,
    val status: String, // ACTIVE, ADMISSIONS_CLOSED, REVOKED, EXPIRED
    val admissionExpiresAt: String? = null,
    val acceptedCount: Int = 0,
    val followerCount: Int = 0,
    val pendingRequestCount: Int = 0,
    val pendingJoinRequests: List<HostJoinRequestDto> = emptyList(),
    val nearbyActive: Boolean = false,
)

@Serializable
data class WithdrawInvitationResponseDto(
    val status: String, // WITHDRAWN, ALREADY_ACCEPTED, ALREADY_CLOSED
)

@Serializable
data class FlightInvitationCardDto(
    val invitationId: String,
    val sessionId: String,
    val senderUserId: String,
    val senderDisplayName: String,
    val senderInitials: String,
    val senderAvatarColorKey: String,
    val suggestedRole: ShareParticipantRole,
    val legs: List<ShareableFlightLegDto>,
    val statusKind: SharedFlightStatusKind = SharedFlightStatusKind.SCHEDULED,
    val evidenceSource: StatusEvidenceSource = StatusEvidenceSource.SCHEDULED,
    val existingMatchingFlightId: String? = null, // Recipient-only! Never sent to sender.
    val existingMatchingFlightIds: Map<String, String> = emptyMap(),
    val duplicateInvitationIds: List<String> = emptyList(),
    val createdAt: String,
    val expiresAt: String? = null,
)

@Serializable
data class SharedFlightStatusSnapshotDto(
    val kind: SharedFlightStatusKind,
    val evidenceSource: StatusEvidenceSource,
    val primaryTimeLocal: String? = null,
    val originalTimeLocal: String? = null,
    val destinationLocalTime: String? = null,
    val remainingMinutes: Int? = null,
    val actualDestinationIata: String? = null,
    val connectionAirportIata: String? = null,
    val connectionNextDepartureLocal: String? = null,
    val connectionWaitMinutes: Int? = null,
    val aircraftLandedAtUtc: String? = null,
    val personalConfirmedAtUtc: String? = null,
    val personalConfirmedByName: String? = null,
    val lastUpdatedAtUtc: String? = null,
    val freshnessMinutes: Int? = null,
    val illustrativeProgress: Boolean = false,
    val gate: String? = null,
    val terminal: String? = null,
    val activeLegId: String? = null,
    val connectionInProgress: Boolean = false,
    val arrivalDisplayLocal: String? = null,
    val connectionRemainingMinutes: Int? = null,
)

@Serializable
data class AlertPreferencesDto(
    val delaysAndCancellations: Boolean = true,
    val departureAndLanding: Boolean = true,
    val personalConfirmation: Boolean = true,
    val approachingArrival: Boolean = false,
    val gateAndTerminalChanges: Boolean = false,
)

@Serializable
data class FollowedFlightCardDto(
    val participantId: String,
    val sessionId: String,
    val travellerDisplayName: String,
    val travellerInitials: String,
    val travellerAvatarColorKey: String,
    val role: ShareParticipantRole,
    val legs: List<ShareableFlightLegDto>,
    val status: SharedFlightStatusSnapshotDto,
    val alerts: AlertPreferencesDto = AlertPreferencesDto(),
    val alertsDeliveryActive: Boolean = false,
    val accessExpiresAt: String? = null,
    val revoked: Boolean = false,
)

@Serializable
data class RecurringFlightShareDto(
    val shareId: String,
    val peerUserId: String,
    val peerDisplayName: String,
    val peerInitials: String,
    val direction: String, // OUTGOING, INCOMING
    val status: String, // PENDING, ACTIVE, PAUSED, REVOKED
    val excludedFlightIds: List<String> = emptyList(),
    val canResume: Boolean = false,
    val createdAt: String,
)

@Serializable
data class FlightShareInboxResponseDto(
    val pendingInvitations: List<FlightInvitationCardDto> = emptyList(),
    val followingFlights: List<FollowedFlightCardDto> = emptyList(),
    val hostJoinRequests: List<HostJoinRequestDto> = emptyList(),
    val recurringShares: List<RecurringFlightShareDto> = emptyList(),
)

@Serializable
data class RespondFlightInvitationRequestDto(
    val action: String, // CO_TRAVELLER, FOLLOWER, DECLINE
    val acceptedLegIds: List<String> = emptyList(),
    val idempotencyKey: String,
)

@Serializable
data class RespondFlightInvitationResponseDto(
    val status: String, // ACCEPTED_JOINED, ACCEPTED_LINKED, ACCEPTED_FOLLOWING, DECLINED, EXPIRED_OR_REVOKED
    val linkedFlightIds: List<String> = emptyList(),
    val createdFlightIds: List<String> = emptyList(),
    val participantId: String? = null,
)

@Serializable
data class PersonalArrivalRequestDto(
    val note: String? = null,
    val idempotencyKey: String,
)

@Serializable
data class PersonalArrivalConfirmationDto(
    val flightId: String,
    val confirmedAtUtc: String,
    val notifiedFollowers: Int,
)

@Serializable
data class PublicFlightLegDto(
    val legId: String,
    val flightNumber: String,
    val airlineCode: String? = null,
    val originIata: String,
    val destinationIata: String,
    val originCity: String? = null,
    val destinationCity: String? = null,
    val scheduledDepartureLocal: String? = null,
    val scheduledArrivalLocal: String? = null,
    val scheduledDepartureUtc: String? = null,
    val scheduledArrivalUtc: String? = null,
    val originLat: Double? = null,
    val originLon: Double? = null,
    val destLat: Double? = null,
    val destLon: Double? = null,
    val dateOnly: Boolean = false,
)

@Serializable
data class PublicFlightShareDto(
    val available: Boolean,
    val state: String, // ACTIVE, ADMISSIONS_CLOSED, EXPIRED, REVOKED, UNAVAILABLE
    val senderDisplayName: String? = null,
    val legs: List<PublicFlightLegDto> = emptyList(),
    val status: SharedFlightStatusSnapshotDto? = null,
    val accessExpiresAt: String? = null,
    val admissionExpiresAt: String? = null,
    val guestRole: ShareParticipantRole? = null,
    val guestNickname: String? = null,
    val guestVerified: Boolean = false,
    val acceptedLegIds: List<String> = emptyList(),
    val calendarPath: String? = null,
)

@Serializable
data class GuestJoinRequestDto(
    val role: ShareParticipantRole = ShareParticipantRole.FOLLOWER,
    val nickname: String? = null,
    val acceptedLegIds: List<String> = emptyList(),
)

@Serializable
data class GuestJoinResponseDto(
    val guestToken: String,
    val role: ShareParticipantRole,
    val nickname: String? = null,
    val verified: Boolean = false,
    val status: String, // JOINED, FOLLOWING
)

@Serializable
data class ClaimPublicFlightShareRequestDto(
    val token: String,
    val action: String, // CO_TRAVELLER, FOLLOWER
    val acceptedLegIds: List<String> = emptyList(),
    val guestToken: String? = null,
    val idempotencyKey: String,
)

@Serializable
data class CreateRecurringShareRequestDto(
    val peerUserId: String,
)

@Serializable
data class RecurringExclusionRequestDto(
    val flightId: String,
    val excluded: Boolean,
)
