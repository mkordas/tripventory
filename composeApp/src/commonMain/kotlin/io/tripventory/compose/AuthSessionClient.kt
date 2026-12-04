package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.ApiProblemDto
import io.tripventory.shared.api.AuthSessionResponseDto
import io.tripventory.shared.api.GoogleSessionExchangeRequestDto
import io.tripventory.shared.api.LogoutSessionRequestDto
import io.tripventory.shared.api.RefreshSessionRequestDto
import io.tripventory.shared.api.SessionClientPlatform
import io.tripventory.shared.api.SessionDeliveryMode
import io.tripventory.shared.auth.SessionTokenRules
import kotlinx.serialization.json.Json

interface AuthSessionClient {
    suspend fun exchangeGoogleIdToken(
        idToken: String,
        clientPlatform: SessionClientPlatform,
        deliveryMode: SessionDeliveryMode
    ): AuthSessionResponseDto

    suspend fun refresh(
        refreshToken: String?,
        deliveryMode: SessionDeliveryMode
    ): AuthSessionResponseDto

    suspend fun logout(
        refreshToken: String?,
        accessToken: String?,
        allSessions: Boolean = false
    )
}

class KtorAuthSessionClient(
    private val http: HttpClient,
    private val baseUrl: String
) : AuthSessionClient {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun exchangeGoogleIdToken(
        idToken: String,
        clientPlatform: SessionClientPlatform,
        deliveryMode: SessionDeliveryMode
    ): AuthSessionResponseDto = call {
        http.post("$baseUrl/api/v1/auth/sessions/google") {
            header(SessionTokenRules.SESSION_CSRF_HEADER, SessionTokenRules.SESSION_CSRF_HEADER_VALUE)
            contentType(ContentType.Application.Json)
            setBody(GoogleSessionExchangeRequestDto(idToken, clientPlatform, deliveryMode))
        }.body()
    }

    override suspend fun refresh(
        refreshToken: String?,
        deliveryMode: SessionDeliveryMode
    ): AuthSessionResponseDto = call {
        http.post("$baseUrl/api/v1/auth/sessions/refresh") {
            header(SessionTokenRules.SESSION_CSRF_HEADER, SessionTokenRules.SESSION_CSRF_HEADER_VALUE)
            contentType(ContentType.Application.Json)
            setBody(RefreshSessionRequestDto(refreshToken, deliveryMode))
        }.body()
    }

    override suspend fun logout(
        refreshToken: String?,
        accessToken: String?,
        allSessions: Boolean
    ) = call {
        http.post("$baseUrl/api/v1/auth/sessions/logout") {
            header(SessionTokenRules.SESSION_CSRF_HEADER, SessionTokenRules.SESSION_CSRF_HEADER_VALUE)
            accessToken?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(LogoutSessionRequestDto(refreshToken, allSessions))
        }
        Unit
    }

    private suspend fun <T> call(block: suspend () -> T): T = try {
        block()
    } catch (error: ClientRequestException) {
        throw ApiCallException(error.response.status.value, parseProblem(error.response.bodyAsText(), error.message))
    } catch (error: ServerResponseException) {
        throw ApiCallException(error.response.status.value, parseProblem(error.response.bodyAsText(), error.message))
    }

    private fun parseProblem(body: String, fallback: String): String = runCatching {
        json.decodeFromString<ApiProblemDto>(body).detail?.takeIf(String::isNotBlank)
    }.getOrNull() ?: fallback

    companion object {
        fun create(): KtorAuthSessionClient {
            val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
            val client = HttpClient {
                expectSuccess = true
                install(ContentNegotiation) { json(json) }
            }
            return KtorAuthSessionClient(client, platformApiBaseUrl())
        }
    }
}
