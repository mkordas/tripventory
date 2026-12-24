package io.tripventory.compose.telemetry

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.shared.telemetry.FunnelSendOutcome
import io.tripventory.shared.telemetry.FunnelTransport
import kotlinx.coroutines.CancellationException

/**
 * Dedicated first-party no-credentials transport for `POST /api/v1/telemetry/funnels` (TV-716 section 4).
 *
 * Never reuses authenticated API clients. Disables redirects, cookies, auth interceptors, and retries.
 * Best-effort single attempt: drops on any timeout, offline state, or error without affecting product flows.
 */
class KtorFunnelTransport(
    private val baseUrl: String,
    private val http: HttpClient = defaultClient(),
) : FunnelTransport {
    override suspend fun send(event: FunnelEvent): FunnelSendOutcome {
        val trimmedBase = baseUrl.trimEnd('/')
        if (trimmedBase.isEmpty()) return FunnelSendOutcome.DROPPED
        return try {
            val response = http.post("$trimmedBase$INGEST_PATH") {
                applyFunnelPrivacy()
                contentType(ContentType.Application.Json)
                setBody(event.toStrictPayloadJson())
            }
            when (response.status) {
                HttpStatusCode.NoContent -> FunnelSendOutcome.ACCEPTED
                HttpStatusCode.NotFound,
                HttpStatusCode.TooManyRequests -> FunnelSendOutcome.DISABLED_OR_RATE_LIMITED
                else -> FunnelSendOutcome.DROPPED
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            FunnelSendOutcome.DROPPED
        }
    }

    companion object {
        const val INGEST_PATH: String = "/api/v1/telemetry/funnels"

        fun defaultClient(): HttpClient = createFunnelHttpClient {
            followRedirects = false
            expectSuccess = false
            install(HttpTimeout) {
                connectTimeoutMillis = 3_000L
                requestTimeoutMillis = 5_000L
                socketTimeoutMillis = 5_000L
            }
        }
    }
}

/** Platform-specific HTTP client factory enforcing cookie and cache isolation where engine defaults share state. */
internal expect fun createFunnelHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient

/** Browser-specific privacy policies must be applied to every actual Fetch request. */
internal expect fun HttpRequestBuilder.applyFunnelPrivacy()
