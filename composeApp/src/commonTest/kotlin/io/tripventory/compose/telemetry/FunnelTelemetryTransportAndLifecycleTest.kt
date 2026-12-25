package io.tripventory.compose.telemetry

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.content.TextContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.tripventory.shared.telemetry.FunnelCapability
import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.shared.telemetry.FunnelSendOutcome
import io.tripventory.shared.telemetry.FunnelTelemetryController
import io.tripventory.shared.telemetry.InMemoryFunnelConsentStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FunnelTelemetryTransportAndLifecycleTest {

    @Test
    fun `KtorFunnelTransport sends strict single-field JSON with zero auth, cookie, referrer, or trace headers`() = runTest {
        var capturedMethod: HttpMethod? = null
        var capturedPath: String? = null
        var capturedBody: String? = null
        var capturedAuth: String? = null
        var capturedCookie: String? = null
        var capturedRequestId: String? = null
        var capturedReferer: String? = null

        val engine = MockEngine { request ->
            capturedMethod = request.method
            capturedPath = request.url.encodedPath
            capturedBody = (request.body as? TextContent)?.text
            capturedAuth = request.headers[HttpHeaders.Authorization]
            capturedCookie = request.headers[HttpHeaders.Cookie]
            capturedRequestId = request.headers["X-Request-Id"]
            capturedReferer = request.headers[HttpHeaders.Referrer]
            respond(content = "", status = HttpStatusCode.NoContent)
        }
        val transport = KtorFunnelTransport(
            baseUrl = "https://api.example.test",
            http = HttpClient(engine) {
                followRedirects = false
                expectSuccess = false
            },
        )

        val outcome = transport.send(FunnelEvent.FEATURE_OPENED_EXPLORE)
        assertEquals(FunnelSendOutcome.ACCEPTED, outcome)
        assertEquals(HttpMethod.Post, capturedMethod)
        assertEquals("/api/v1/telemetry/funnels", capturedPath)
        assertEquals("""{"event":"feature_opened_explore"}""", capturedBody)
        assertNull(capturedAuth)
        assertNull(capturedCookie)
        assertNull(capturedRequestId)
        assertNull(capturedReferer)
    }

    @Test
    fun `transport maps 404 and 429 to run-disable and drops server errors or network failures without retrying`() = runTest {
        var attempts = 0
        val engine = MockEngine {
            attempts++
            when (attempts) {
                1 -> respond("", status = HttpStatusCode.NotFound)
                2 -> respond("", status = HttpStatusCode.TooManyRequests)
                3 -> respond("", status = HttpStatusCode.ServiceUnavailable)
                else -> throw RuntimeException("simulated offline network failure")
            }
        }
        val transport = KtorFunnelTransport(
            baseUrl = "https://api.example.test",
            http = HttpClient(engine) {
                followRedirects = false
                expectSuccess = false
            },
        )

        assertEquals(FunnelSendOutcome.DISABLED_OR_RATE_LIMITED, transport.send(FunnelEvent.ONBOARDING_SHOWN))
        assertEquals(FunnelSendOutcome.DISABLED_OR_RATE_LIMITED, transport.send(FunnelEvent.IMPORT_STARTED))
        assertEquals(FunnelSendOutcome.DROPPED, transport.send(FunnelEvent.FEATURE_OPENED_FLIGHTS))
        assertEquals(FunnelSendOutcome.DROPPED, transport.send(FunnelEvent.FEATURE_OPENED_WRAPPED))
        assertEquals(4, attempts)
    }

    @Test
    fun `controller disables dispatch on 404 or 429 and never retries`() = runTest {
        for (status in listOf(HttpStatusCode.NotFound, HttpStatusCode.TooManyRequests)) {
            val requests = mutableListOf<String>()
            val engine = MockEngine { req ->
                requests += (req.body as? TextContent)?.text.orEmpty()
                respond("", status = status)
            }
            val http = HttpClient(engine) {
                followRedirects = false
                expectSuccess = false
            }
            val transport = KtorFunnelTransport(baseUrl = "https://api.example.test", http = http)
            // MockEngine has its own dispatcher; await actual delivery, not just virtual time.
            val sends = SupervisorJob(coroutineContext[Job])
            val controller = FunnelTelemetryController(
                capability = FunnelCapability(enabled = true),
                consentStore = InMemoryFunnelConsentStore(),
                transport = transport,
                scope = CoroutineScope(coroutineContext + sends),
            )
            try {
                controller.optIn()
                controller.onFeatureEntered(FunnelEvent.FEATURE_OPENED_EXPLORE)
                sends.children.toList().joinAll()
                assertEquals(listOf("""{"event":"feature_opened_explore"}"""), requests)
                assertTrue(!controller.isSendingActive, "$status must disable dispatch before another entry")
                controller.onFeatureEntered(FunnelEvent.FEATURE_OPENED_FLIGHTS)
                sends.children.toList().joinAll()
                assertEquals(listOf("""{"event":"feature_opened_explore"}"""), requests)
                assertTrue(!controller.isSendingActive)
            } finally {
                sends.cancel()
                http.close()
                engine.close()
            }
        }
    }
}
