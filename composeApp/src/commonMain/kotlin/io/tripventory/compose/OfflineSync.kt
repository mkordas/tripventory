package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.tripventory.compose.autovisit.isAheadOfServer
import io.tripventory.shared.offline.MutationSendResult
import io.tripventory.shared.offline.MutationTransport
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.isAutomaticVisitMutation
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject

private val RETRYABLE_AUTOMATIC_STATUSES = setOf(401, 403, 408, 429)

class KtorOfflineMutationTransport(
    private val http: HttpClient,
    private val baseUrl: String,
    private val accessTokens: AccessTokenProvider? = null,
    private val onAutomaticDiscarded: (suspend (PendingMutation) -> Unit)? = null,
    private val maySendAutomatic: (suspend (PendingMutation) -> Boolean)? = null,
    private val onMutationApplied: (suspend (PendingMutation, String) -> Unit)? = null,
    private val expectedAccount: String? = null,
) : MutationTransport {
    companion object {
        fun create(
            accessTokens: AccessTokenProvider? = null,
            onAutomaticDiscarded: (suspend (PendingMutation) -> Unit)? = null,
            maySendAutomatic: (suspend (PendingMutation) -> Boolean)? = null,
            expectedAccount: String? = null,
            onMutationApplied: (suspend (PendingMutation, String) -> Unit)? = null,
        ): KtorOfflineMutationTransport {
            val client = HttpClient {
                expectSuccess = true
                observeConnectivity()
                install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
            }
            return KtorOfflineMutationTransport(client, platformApiBaseUrl(), accessTokens, onAutomaticDiscarded, maySendAutomatic = maySendAutomatic, onMutationApplied = onMutationApplied, expectedAccount = expectedAccount)
        }
    }
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    private class AutomaticSendDeferred : Exception()

    override suspend fun send(mutation: PendingMutation): MutationSendResult {
        suspend fun ensureAccount() {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            val authProvider = accessTokens as? GoogleAuthProvider
            if (expectedAccount != null && authProvider != null && authProvider.currentAccountOrNull()?.subject != expectedAccount) {
                throw kotlinx.coroutines.CancellationException("Offline mutation account changed")
            }
        }
        return try {
            val payload = json.parseToJsonElement(mutation.payloadJson).jsonObject
            val request = buildJsonObject {
                put("clientMutationId", mutation.clientMutationId)
                put("mutationType", mutation.mutationType)
                payload.forEach { (key, value) ->
                    if (mutation.mutationType == "COUNTRY_MEMORY" && key == "deviceRows") return@forEach
                    // Undo's local projection snapshot is not part of the server command.
                    put(key, if (key == "wantMutation") {
                        kotlinx.serialization.json.JsonObject(value.jsonObject - setOf("undoPrevious", "undoContext"))
                    } else value)
                }
            }
            val response = withAccessTokenRetry(accessTokens) { token ->
                if (isAutomaticVisitMutation(mutation) && maySendAutomatic?.invoke(mutation) != true) throw AutomaticSendDeferred()
                ensureAccount()
                http.post("$baseUrl/api/v1/sync/mutations") {
                    token?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                    contentType(ContentType.Application.Json)
                    setBody(request)
                }
            }
            val responseBody = response.bodyAsText()
            ensureAccount()
            onMutationApplied?.invoke(mutation, responseBody)
            if (mutation.mutationType == "FLIGHT_MANUAL_CREATE" &&
                response.headers["X-Tripventory-New-Actual-Flight"] == "true"
            ) MutationSendResult.AppliedNewActualManualFlight else MutationSendResult.Applied
        } catch (_: AutomaticSendDeferred) {
            MutationSendResult.Deferred("Automatic visit consent update pending")
        } catch (error: ClientRequestException) {
            val body = runCatching { error.response.bodyAsText() }.getOrNull().orEmpty()
            ensureAccount()
            // Localized detail plus the domain reason (TV-281), e.g. which activity overlaps.
            val message = apiCallException(error.response.status.value, body).message.ifBlank { null }
                ?: "Server rejected an offline edit (${error.response.status.value})"
            val status = error.response.status.value
            if (mutation.mutationType == io.tripventory.shared.offline.QueuedPastTrips.MUTATION_TYPE &&
                (status == 408 || status == 429)
            ) MutationSendResult.RetryableFailure(message)
            else if (isAutomaticVisitMutation(mutation) && status in 400..499) {
                // Nobody typed this, so there is nothing to correct: retry what can succeed later, drop what was refused.
                if (status in RETRYABLE_AUTOMATIC_STATUSES) MutationSendResult.RetryableFailure(message)
                else if (isAheadOfServer(mutation, error.response.headers[HttpHeaders.Date])) MutationSendResult.Deferred(message)
                else {
                    onAutomaticDiscarded?.invoke(mutation)
                    MutationSendResult.Discarded(message)
                }
            } else if (mutation.isPendingManualVisit() && status == 401) {
                MutationSendResult.Deferred("Sign-in required for this visit")
            } else if (mutation.isPendingManualVisit() && status == 403) {
                MutationSendResult.Conflict("Visit access denied; review this edit")
            } else if (mutation.isPendingManualVisit() && status in setOf(408, 429)) {
                MutationSendResult.RetryableFailure(message)
            } else if (status == 409 || status in 400..499 && status != 401 && status != 403) {
                // 400 means the server refused the content itself (not a merge conflict); say so, the detail names what to fix.
                MutationSendResult.Conflict(if (status == 400 || status == 422) "Rejected, needs a corrected entry: $message" else message)
            } else MutationSendResult.RetryableFailure(message)
        } catch (error: ServerResponseException) {
            ensureAccount()
            MutationSendResult.RetryableFailure("Server is temporarily unavailable (${error.response.status.value})")
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ensureAccount()
            MutationSendResult.RetryableFailure(error.message ?: "Network is unavailable")
        }
    }
}

@kotlinx.serialization.Serializable
data class FlightCorrectionSyncPayload(
    val flightId: String,
    val flightCorrection: io.tripventory.shared.api.FlightCorrectionRequestDto
)


@kotlinx.serialization.Serializable
data class FlightSelectionOfflinePayload(
    val providerCode: String,
    val candidateId: String
)

@kotlinx.serialization.Serializable
data class ManualFlightOfflinePayload(
    val manualFlight: io.tripventory.shared.api.ManualFlightDto
)

@kotlinx.serialization.Serializable
data class VisitCreateOfflinePayload(
    val visit: io.tripventory.shared.api.CreateVisitRequestDto
)

@kotlinx.serialization.Serializable
data class RoadTripTrackAppendOfflinePayload(
    val roadTripTrackAppend: RoadTripTrackAppendPayload
)

@kotlinx.serialization.Serializable
data class RoadTripTrackAppendPayload(
    val tripId: String,
    val points: List<io.tripventory.shared.api.RoadTripTrackPointRequestDto>
)

@kotlinx.serialization.Serializable
data class CountryPreferencesOfflinePayload(
    val countryPreferences: io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto
) {
    init {
        require(countryPreferences.includedCategoryCodes != null) {
            "Offline category preferences require a full selection; use COUNTRY_MANUAL_MARKING for consent alone"
        }
    }
}

/**
 * Prefer the server/outbox conflict detail so the user can decide how to resolve it.
 * Fall back to a generic review prompt when no usable detail was stored.
 */
fun offlineConflictDetailMessage(conflictMessage: String?, fallback: String): String {
    val trimmed = conflictMessage?.trim().orEmpty()
    return if (trimmed.isNotEmpty()) trimmed else fallback
}
