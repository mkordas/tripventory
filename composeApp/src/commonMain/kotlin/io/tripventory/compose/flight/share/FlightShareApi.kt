package io.tripventory.compose.flight.share

import io.tripventory.compose.observeConnectivity
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.AccessTokenProvider
import io.tripventory.compose.GoogleAuthProvider
import kotlinx.coroutines.CancellationException
import io.tripventory.compose.platformApiBaseUrl
import io.tripventory.shared.api.AlertPreferencesDto
import io.tripventory.shared.api.ClaimPublicFlightShareRequestDto
import io.tripventory.shared.api.CreateFlightShareSessionRequestDto
import io.tripventory.shared.api.CreateRecurringShareRequestDto
import io.tripventory.shared.api.FlightShareContextDto
import io.tripventory.shared.api.FlightShareInboxResponseDto
import io.tripventory.shared.api.FlightShareSessionDto
import io.tripventory.shared.api.FlightShareSessionLiveDto
import io.tripventory.shared.api.GuestJoinRequestDto
import io.tripventory.shared.api.GuestJoinResponseDto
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class ResolveCodeBody(val code: String)

interface FlightShareApi {
    suspend fun context(flightId: String): FlightShareContextDto
    suspend fun sendInvitations(flightId: String, request: SendFlightInvitationsRequestDto): SendFlightInvitationsResponseDto
    suspend fun withdrawInvitation(invitationId: String): WithdrawInvitationResponseDto
    suspend fun createSession(flightId: String, request: CreateFlightShareSessionRequestDto): FlightShareSessionDto
    suspend fun sessionLive(sessionId: String): FlightShareSessionLiveDto
    suspend fun renewSession(sessionId: String, minutes: Int = 10): FlightShareSessionDto
    suspend fun closeAdmissions(sessionId: String)
    suspend fun revokeSession(sessionId: String)
    suspend fun startNearby(sessionId: String): NearbySessionStateDto
    suspend fun stopNearby(sessionId: String)
    suspend fun joinRequest(request: JoinByCodeRequestDto): JoinByCodeResponseDto
    suspend fun decideJoinRequest(requestId: String, approve: Boolean)
    suspend fun inbox(): FlightShareInboxResponseDto
    suspend fun respondInvitation(invitationId: String, request: RespondFlightInvitationRequestDto): RespondFlightInvitationResponseDto
    suspend fun leaveParticipant(participantId: String)
    suspend fun removeParticipant(participantId: String)
    suspend fun updateAlerts(participantId: String, alerts: AlertPreferencesDto)
    suspend fun blockPeer(peerUserId: String)
    suspend fun mutePeer(peerUserId: String, muted: Boolean)
    suspend fun myPairingCode(): MyPairingCodeDto
    suspend fun rotatePairingCode(): MyPairingCodeDto
    suspend fun revokePairingCode()
    suspend fun resolvePairingCode(code: String): ResolvedPairingPeerDto
    suspend fun confirmArrival(flightId: String, request: PersonalArrivalRequestDto): PersonalArrivalConfirmationDto
    suspend fun publicShare(token: String, guestToken: String? = null, signedIn: Boolean = false): PublicFlightShareDto
    suspend fun guestJoin(token: String, request: GuestJoinRequestDto, existingGuestToken: String? = null): GuestJoinResponseDto
    suspend fun guestLeave(token: String, guestToken: String)
    suspend fun claimPublic(request: ClaimPublicFlightShareRequestDto): RespondFlightInvitationResponseDto
    suspend fun createRecurring(peerUserId: String)
    suspend fun updateRecurringStatus(shareId: String, status: String)
    suspend fun setRecurringExclusion(shareId: String, flightId: String, excluded: Boolean)
}

class KtorFlightShareApi(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val languageTag: String = "en",
) : FlightShareApi {
    private val accountProvider = accessTokens as? GoogleAuthProvider
    private val ownerSubject = accountProvider?.currentAccountOrNull()?.subject
    private val ownerGeneration = accountProvider?.loginGeneration?.value

    private fun ensureOwner() {
        val provider = accountProvider ?: return
        if (provider.currentAccountOrNull()?.subject != ownerSubject ||
            provider.loginGeneration?.value !== ownerGeneration) {
            throw CancellationException("Flight sharing account changed")
        }
    }

    private suspend fun authToken(): String? {
        ensureOwner()
        return accessTokens?.accessTokenOrNull().also { ensureOwner() }
    }

    override suspend fun context(flightId: String): FlightShareContextDto {
        val tok = authToken()
        return http.get("$baseUrl/api/v1/flights/$flightId/share/context") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
        }.body()
    }

    override suspend fun sendInvitations(flightId: String, request: SendFlightInvitationsRequestDto): SendFlightInvitationsResponseDto {
        val tok = authToken()
        return http.post("$baseUrl/api/v1/flights/$flightId/share/invitations") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun withdrawInvitation(invitationId: String): WithdrawInvitationResponseDto {
        val tok = authToken()
        return http.delete("$baseUrl/api/v1/flight-shares/invitations/$invitationId") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }.body()
    }

    override suspend fun createSession(flightId: String, request: CreateFlightShareSessionRequestDto): FlightShareSessionDto {
        val tok = authToken()
        return http.post("$baseUrl/api/v1/flights/$flightId/share/sessions") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun sessionLive(sessionId: String): FlightShareSessionLiveDto {
        val tok = authToken()
        return http.get("$baseUrl/api/v1/flight-shares/sessions/$sessionId/live") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }.body()
    }

    override suspend fun renewSession(sessionId: String, minutes: Int): FlightShareSessionDto {
        val tok = authToken()
        return http.post("$baseUrl/api/v1/flight-shares/sessions/$sessionId/renew") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            parameter("minutes", minutes)
        }.body()
    }

    override suspend fun closeAdmissions(sessionId: String) {
        val tok = authToken()
        http.post("$baseUrl/api/v1/flight-shares/sessions/$sessionId/close-admissions") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }
    }

    override suspend fun revokeSession(sessionId: String) {
        val tok = authToken()
        http.delete("$baseUrl/api/v1/flight-shares/sessions/$sessionId") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }
    }

    override suspend fun startNearby(sessionId: String): NearbySessionStateDto {
        val tok = authToken()
        return http.post("$baseUrl/api/v1/flight-shares/sessions/$sessionId/nearby/start") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }.body()
    }

    override suspend fun stopNearby(sessionId: String) {
        val tok = authToken()
        http.post("$baseUrl/api/v1/flight-shares/sessions/$sessionId/nearby/stop") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }
    }

    override suspend fun joinRequest(request: JoinByCodeRequestDto): JoinByCodeResponseDto {
        val tok = authToken()
        return http.post("$baseUrl/api/v1/flight-shares/join-request") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun decideJoinRequest(requestId: String, approve: Boolean) {
        val tok = authToken()
        val verb = if (approve) "approve" else "reject"
        http.post("$baseUrl/api/v1/flight-shares/join-requests/$requestId/$verb") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }
    }

    override suspend fun inbox(): FlightShareInboxResponseDto {
        val tok = authToken()
        return http.get("$baseUrl/api/v1/flight-shares/inbox") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(HttpHeaders.AcceptLanguage, languageTag)
        }.body<FlightShareInboxResponseDto>().also { ensureOwner() }
    }

    override suspend fun respondInvitation(invitationId: String, request: RespondFlightInvitationRequestDto): RespondFlightInvitationResponseDto {
        val tok = authToken()
        return http.post("$baseUrl/api/v1/flight-shares/invitations/$invitationId/respond") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun leaveParticipant(participantId: String) {
        val tok = authToken()
        http.delete("$baseUrl/api/v1/flight-shares/participants/$participantId/leave") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }
    }

    override suspend fun removeParticipant(participantId: String) {
        val tok = authToken()
        http.delete("$baseUrl/api/v1/flight-shares/participants/$participantId") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }
    }

    override suspend fun updateAlerts(participantId: String, alerts: AlertPreferencesDto) {
        val tok = authToken()
        http.put("$baseUrl/api/v1/flight-shares/participants/$participantId/alerts") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(alerts)
        }
    }

    override suspend fun blockPeer(peerUserId: String) {
        val tok = authToken()
        http.post("$baseUrl/api/v1/flight-shares/peers/$peerUserId/block") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }
    }

    override suspend fun mutePeer(peerUserId: String, muted: Boolean) {
        val tok = authToken()
        http.put("$baseUrl/api/v1/flight-shares/peers/$peerUserId/mute") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            parameter("muted", muted)
        }
    }

    override suspend fun myPairingCode(): MyPairingCodeDto {
        val tok = authToken()
        return http.get("$baseUrl/api/v1/flight-shares/pairing-code") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }.body()
    }

    override suspend fun rotatePairingCode(): MyPairingCodeDto {
        val tok = authToken()
        return http.post("$baseUrl/api/v1/flight-shares/pairing-code/rotate") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }.body()
    }

    override suspend fun revokePairingCode() {
        val tok = authToken()
        http.delete("$baseUrl/api/v1/flight-shares/pairing-code") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
        }
    }

    override suspend fun resolvePairingCode(code: String): ResolvedPairingPeerDto {
        val tok = authToken()
        return http.post("$baseUrl/api/v1/flight-shares/resolve-code") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(ResolveCodeBody(code))
        }.body()
    }

    override suspend fun confirmArrival(flightId: String, request: PersonalArrivalRequestDto): PersonalArrivalConfirmationDto {
        val tok = authToken()
        return http.post("$baseUrl/api/v1/flights/$flightId/personal-arrival") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun publicShare(token: String, guestToken: String?, signedIn: Boolean): PublicFlightShareDto {
        val auth = if (signedIn) authToken() else null
        val path = if (signedIn) "/api/v1/flight-shares/preview/$token" else "/api/v1/public/flights/$token"
        return http.get("$baseUrl$path") {
            auth?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            guestToken?.let { header("Tripventory-Guest-Token", it) }
            header(HttpHeaders.AcceptLanguage, languageTag)
        }.body()
    }

    override suspend fun guestJoin(token: String, request: GuestJoinRequestDto, existingGuestToken: String?): GuestJoinResponseDto =
        http.post("$baseUrl/api/v1/public/flights/$token/guest-join") {
            existingGuestToken?.let { header("Tripventory-Guest-Token", it) }
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()

    override suspend fun guestLeave(token: String, guestToken: String) {
        http.delete("$baseUrl/api/v1/public/flights/$token/guest-join") {
            header("Tripventory-Guest-Token", guestToken)
        }
    }

    override suspend fun claimPublic(request: ClaimPublicFlightShareRequestDto): RespondFlightInvitationResponseDto {
        val tok = authToken()
        return http.post("$baseUrl/api/v1/flight-shares/claim") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun createRecurring(peerUserId: String) {
        val tok = authToken()
        http.post("$baseUrl/api/v1/flight-shares/recurring") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(CreateRecurringShareRequestDto(peerUserId))
        }
    }

    override suspend fun updateRecurringStatus(shareId: String, status: String) {
        val tok = authToken()
        http.put("$baseUrl/api/v1/flight-shares/recurring/$shareId/status") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            parameter("status", status)
        }
    }

    override suspend fun setRecurringExclusion(shareId: String, flightId: String, excluded: Boolean) {
        val tok = authToken()
        http.put("$baseUrl/api/v1/flight-shares/recurring/$shareId/exclusions") {
            tok?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(RecurringExclusionRequestDto(flightId, excluded))
        }
    }

    companion object {
        fun create(accessTokens: AccessTokenProvider?, languageTag: String = "en"): KtorFlightShareApi {
            val client = HttpClient {
                expectSuccess = true
                observeConnectivity()
                install(ContentNegotiation) {
                    json(Json { ignoreUnknownKeys = true; encodeDefaults = true })
                }
            }
            return KtorFlightShareApi(client, platformApiBaseUrl(), accessTokens, languageTag)
        }
    }
}
