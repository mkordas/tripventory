package io.tripventory.flightshare.api

import io.tripventory.flightshare.application.FlightRecurringShareService
import io.tripventory.flightshare.application.FlightShareService
import io.tripventory.flightshare.application.GuestFlightShareService
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.AlertPreferencesDto
import io.tripventory.shared.api.ClaimPublicFlightShareRequestDto
import io.tripventory.shared.api.CreateFlightShareSessionRequestDto
import io.tripventory.shared.api.CreateRecurringShareRequestDto
import io.tripventory.shared.api.FlightShareContextDto
import io.tripventory.shared.api.FlightShareInboxResponseDto
import io.tripventory.shared.api.FlightShareSessionDto
import io.tripventory.shared.api.FlightShareSessionLiveDto
import io.tripventory.shared.api.JoinByCodeRequestDto
import io.tripventory.shared.api.JoinByCodeResponseDto
import io.tripventory.shared.api.MyPairingCodeDto
import io.tripventory.shared.api.NearbySessionStateDto
import io.tripventory.shared.api.PersonalArrivalConfirmationDto
import io.tripventory.shared.api.PersonalArrivalRequestDto
import io.tripventory.shared.api.PublicFlightShareDto
import io.tripventory.shared.api.RecurringExclusionRequestDto
import io.tripventory.shared.api.ResolvedPairingPeerDto
import io.tripventory.shared.api.RespondFlightInvitationRequestDto
import io.tripventory.shared.api.RespondFlightInvitationResponseDto
import io.tripventory.shared.api.SendFlightInvitationsRequestDto
import io.tripventory.shared.api.SendFlightInvitationsResponseDto
import io.tripventory.shared.api.WithdrawInvitationResponseDto
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/** Authenticated Fly Together API. Always `Cache-Control: no-store`. Never logs tokens or codes. */
@RestController
class FlightShareController(
    private val currentUser: CurrentUserProvider,
    private val service: FlightShareService,
    private val recurringService: FlightRecurringShareService,
    private val guestService: GuestFlightShareService,
) {
    @GetMapping("/api/v1/flights/{flightId}/share/context")
    fun context(@PathVariable flightId: UUID): ResponseEntity<FlightShareContextDto> =
        ok(service.getShareContext(currentUser.requireUserId(), flightId))

    @PostMapping("/api/v1/flights/{flightId}/share/invitations")
    fun sendInvitations(
        @PathVariable flightId: UUID,
        @RequestBody request: SendFlightInvitationsRequestDto,
    ): ResponseEntity<SendFlightInvitationsResponseDto> =
        ok(service.sendDirectInvitations(currentUser.requireUserId(), flightId, request))

    @PostMapping("/api/v1/flights/{flightId}/share/sessions")
    fun createSession(
        @PathVariable flightId: UUID,
        @RequestBody request: CreateFlightShareSessionRequestDto,
    ): ResponseEntity<FlightShareSessionDto> =
        ResponseEntity.status(HttpStatus.CREATED)
            .cacheControl(CacheControl.noStore())
            .body(service.createShareSession(currentUser.requireUserId(), flightId, request))

    @PostMapping("/api/v1/flights/{flightId}/personal-arrival")
    fun confirmArrival(
        @PathVariable flightId: UUID,
        @RequestBody request: PersonalArrivalRequestDto,
    ): ResponseEntity<PersonalArrivalConfirmationDto> =
        ok(service.confirmPersonalArrival(currentUser.requireUserId(), flightId, request))

    @GetMapping("/api/v1/flight-shares/inbox")
    fun inbox(): ResponseEntity<FlightShareInboxResponseDto> =
        ok(service.getInbox(currentUser.requireUserId()))

    @GetMapping("/api/v1/flight-shares/pairing-code")
    fun myPairingCode(): ResponseEntity<MyPairingCodeDto> =
        ok(service.getOrCreateMyPairingCode(currentUser.requireUserId()))

    @PostMapping("/api/v1/flight-shares/pairing-code/rotate")
    fun rotatePairingCode(): ResponseEntity<MyPairingCodeDto> =
        ok(service.rotateMyPairingCode(currentUser.requireUserId()))

    @DeleteMapping("/api/v1/flight-shares/pairing-code")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revokePairingCode() = service.revokeMyPairingCode(currentUser.requireUserId())

    @PostMapping("/api/v1/flight-shares/resolve-code")
    fun resolvePairingCode(@RequestBody request: ResolvePairingCodeBody): ResponseEntity<ResolvedPairingPeerDto> =
        ok(service.resolvePairingCode(currentUser.requireUserId(), request.code))

    @PostMapping("/api/v1/flight-shares/invitations/{invitationId}/respond")
    fun respond(
        @PathVariable invitationId: UUID,
        @RequestBody request: RespondFlightInvitationRequestDto,
    ): ResponseEntity<RespondFlightInvitationResponseDto> =
        ok(service.respondToInvitation(currentUser.requireUserId(), invitationId, request))

    @DeleteMapping("/api/v1/flight-shares/invitations/{invitationId}")
    fun withdrawInvitation(@PathVariable invitationId: UUID): ResponseEntity<WithdrawInvitationResponseDto> =
        ok(service.withdrawInvitation(currentUser.requireUserId(), invitationId))

    @GetMapping("/api/v1/flight-shares/sessions/{sessionId}/live")
    fun sessionLive(@PathVariable sessionId: UUID): ResponseEntity<FlightShareSessionLiveDto> =
        ok(service.getSessionLive(currentUser.requireUserId(), sessionId))

    @PostMapping("/api/v1/flight-shares/sessions/{sessionId}/renew")
    fun renew(
        @PathVariable sessionId: UUID,
        @RequestParam(defaultValue = "10") minutes: Int,
    ): ResponseEntity<FlightShareSessionDto> =
        ok(service.renewSessionAdmissions(currentUser.requireUserId(), sessionId, minutes))

    @PostMapping("/api/v1/flight-shares/sessions/{sessionId}/close-admissions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun closeAdmissions(@PathVariable sessionId: UUID) =
        service.closeSessionAdmissions(currentUser.requireUserId(), sessionId)

    @DeleteMapping("/api/v1/flight-shares/sessions/{sessionId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revokeSession(@PathVariable sessionId: UUID) =
        service.revokeSession(currentUser.requireUserId(), sessionId)

    @PostMapping("/api/v1/flight-shares/sessions/{sessionId}/nearby/start")
    fun startNearby(@PathVariable sessionId: UUID): ResponseEntity<NearbySessionStateDto> =
        ok(service.startNearby(currentUser.requireUserId(), sessionId))

    @PostMapping("/api/v1/flight-shares/sessions/{sessionId}/nearby/stop")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun stopNearby(@PathVariable sessionId: UUID) =
        service.stopNearby(currentUser.requireUserId(), sessionId)

    @PostMapping("/api/v1/flight-shares/join-request")
    fun joinRequest(@RequestBody request: JoinByCodeRequestDto): ResponseEntity<JoinByCodeResponseDto> =
        ok(service.requestJoinByCodeOrNearby(currentUser.requireUserId(), request))

    @PostMapping("/api/v1/flight-shares/join-requests/{requestId}/approve")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun approveJoinRequest(@PathVariable requestId: UUID) =
        service.decideJoinRequest(currentUser.requireUserId(), requestId, approve = true)

    @PostMapping("/api/v1/flight-shares/join-requests/{requestId}/reject")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun rejectJoinRequest(@PathVariable requestId: UUID) =
        service.decideJoinRequest(currentUser.requireUserId(), requestId, approve = false)

    /** Authenticated preview: never downgrade a blocked account to anonymous access. */
    @GetMapping("/api/v1/flight-shares/preview/{token}")
    fun preview(
        @PathVariable token: String,
        @RequestHeader(name = "Tripventory-Guest-Token", required = false) guestToken: String?,
    ): ResponseEntity<PublicFlightShareDto> =
        ok(guestService.getPublicShare(token, guestToken, viewerUserId = currentUser.requireUserId()))

    @PostMapping("/api/v1/flight-shares/claim")
    fun claimPublic(@RequestBody request: ClaimPublicFlightShareRequestDto): ResponseEntity<RespondFlightInvitationResponseDto> =
        ok(guestService.claimPublicShare(currentUser.requireUserId(), request))

    @DeleteMapping("/api/v1/flight-shares/participants/{participantId}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun leave(@PathVariable participantId: UUID) =
        service.leaveSharedFlight(currentUser.requireUserId(), participantId)

    @DeleteMapping("/api/v1/flight-shares/participants/{participantId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun removeParticipant(@PathVariable participantId: UUID) =
        service.removeParticipant(currentUser.requireUserId(), participantId)

    @PutMapping("/api/v1/flight-shares/participants/{participantId}/alerts")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun updateAlerts(@PathVariable participantId: UUID, @RequestBody alerts: AlertPreferencesDto) =
        service.updateAlertPreferences(currentUser.requireUserId(), participantId, alerts)

    @PostMapping("/api/v1/flight-shares/peers/{peerUserId}/block")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun blockPeer(@PathVariable peerUserId: UUID) =
        service.blockPeer(currentUser.requireUserId(), peerUserId)

    @DeleteMapping("/api/v1/flight-shares/peers/{peerUserId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun removeConnection(@PathVariable peerUserId: UUID) =
        service.removeConnection(currentUser.requireUserId(), peerUserId)

    @PutMapping("/api/v1/flight-shares/peers/{peerUserId}/mute")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun mutePeer(@PathVariable peerUserId: UUID, @RequestParam(defaultValue = "true") muted: Boolean) =
        service.mutePeer(currentUser.requireUserId(), peerUserId, muted)

    @PostMapping("/api/v1/flight-shares/recurring")
    @ResponseStatus(HttpStatus.CREATED)
    fun createRecurring(@RequestBody request: CreateRecurringShareRequestDto) {
        val peer = UUID.fromString(request.peerUserId)
        recurringService.createRecurringShare(currentUser.requireUserId(), peer)
    }

    @PutMapping("/api/v1/flight-shares/recurring/{shareId}/status")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun updateRecurringStatus(@PathVariable shareId: UUID, @RequestParam status: String) =
        recurringService.updateRecurringShareStatus(currentUser.requireUserId(), shareId, status)

    @PutMapping("/api/v1/flight-shares/recurring/{shareId}/exclusions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun setRecurringExclusion(@PathVariable shareId: UUID, @RequestBody request: RecurringExclusionRequestDto) =
        recurringService.setRecurringExclusion(currentUser.requireUserId(), shareId, UUID.fromString(request.flightId), request.excluded)

    private fun <T : Any> ok(body: T): ResponseEntity<T> =
        ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body)
}

data class ResolvePairingCodeBody(val code: String)
