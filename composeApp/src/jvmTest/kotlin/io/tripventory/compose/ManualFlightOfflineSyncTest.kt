package io.tripventory.compose

import com.russhwolf.settings.Settings
import java.lang.reflect.Proxy
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.api.ManualFlightMomentDto
import io.tripventory.shared.offline.MutationSendResult
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.OfflineOutbox
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertNotEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class ManualFlightOfflineSyncTest {
    private val flight = ManualFlightDto(
        "LO3912", "KRK", "FRA",
        ManualFlightMomentDto("2026-06-10T06:30"), ManualFlightMomentDto("2026-06-10T08:05", "+02:00"), "COMPLETED"
    )
    private val mutationId = "7b0c4a5e-1111-4222-8333-444455556666"

    @Test
    fun `failed local persistence retains the same flight and immutable retry ID`() {
        var next = 0
        val submission = ManualFlightSubmission { "attempt-" + ++next }
        val attempt = submission.attempt(flight)
        assertFalse(submission.complete(attempt, durable = false, unchanged = true))
        assertEquals(attempt, submission.attempt(flight))
        assertTrue(submission.complete(attempt, durable = true, unchanged = true))
        assertNotEquals(attempt.id, submission.attempt(flight).id)
    }

    @Test
    fun `an edit made while saving is never cleared by the prior acknowledgement`() {
        var next = 0
        val submission = ManualFlightSubmission { "attempt-" + ++next }
        val attempt = submission.attempt(flight)
        assertFalse(submission.complete(attempt, durable = true, unchanged = false))
        val edited = flight.copy(flightNumber = "LO3913")
        val editedAttempt = submission.attempt(edited)
        assertNotEquals(attempt.id, editedAttempt.id)
        assertEquals(edited, editedAttempt.flight)
        assertTrue(submission.complete(editedAttempt, durable = true, unchanged = true))
    }

    @Test
    fun `derived status transition retains the original payload and retry id`() {
        val submission = ManualFlightSubmission { "attempt" }
        val original = submission.attempt(flight.copy(status = "PLANNED"))
        assertFalse(submission.complete(original, durable = false, unchanged = true))
        assertEquals(original, submission.attempt(flight.copy(status = "COMPLETED")))
    }

    @Test
    fun `retry reconciles exact durable write and does not duplicate after storage fails`() = runBlocking {
        var raw: String? = null
        var failBeforeWrite = true
        var failAfterWrite = true
        val settings = Proxy.newProxyInstance(Settings::class.java.classLoader, arrayOf(Settings::class.java)) { _, method, args ->
            when (method.name) {
                "getStringOrNull" -> raw
                "putString" -> {
                    if (failBeforeWrite) error("simulated failure before the durable write")
                    raw = requireNotNull(args)[1] as String
                    if (failAfterWrite) error("simulated failure after the durable write")
                    null
                }
                else -> error("unexpected Settings method: ${method.name}")
            }
        } as Settings
        val outbox = OfflineOutbox(settings, "manual-flight-retry")
        val submission = ManualFlightSubmission(outbox::newClientMutationId)
        val attempt = submission.attempt(flight)
        assertFailsWith<IllegalStateException> { outbox.enqueueManualFlight(attempt.flight, attempt.id) }
        assertFalse(submission.complete(attempt, durable = false, unchanged = true))
        assertTrue(outbox.pending().isEmpty())
        failBeforeWrite = false
        val retry = submission.attempt(flight)
        assertEquals(attempt, retry)
        val mutation = outbox.enqueueManualFlight(retry.flight, retry.id)
        assertEquals(attempt.id, mutation.clientMutationId)
        assertEquals(listOf(mutation), outbox.pending())
        failAfterWrite = false
        assertEquals(mutation, outbox.enqueueManualFlight(retry.flight, retry.id))
        assertTrue(submission.complete(retry, durable = true, unchanged = true))
    }

    private fun transport(engine: MockEngine): Pair<KtorOfflineMutationTransport, HttpClient> {
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        return KtorOfflineMutationTransport(client, "https://api.tripventory.test") to client
    }

    @Test
    fun `a queued manual flight is sent as a FLIGHT_MANUAL_CREATE sync mutation with the stable request id`() = runBlocking {
        var body = ""
        var path = ""
        val (transport, client) = transport(MockEngine { request ->
            path = request.url.encodedPath
            body = String(request.body.toByteArray())
            respond("""{"id":"x"}""", HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val mutation = PendingMutation(mutationId, "FLIGHT_MANUAL_CREATE", Json.encodeToString(ManualFlightOfflinePayload(flight)), null, 1L)

            assertEquals(MutationSendResult.Applied, transport.send(mutation))

            assertEquals("/api/v1/sync/mutations", path)
            val sent = Json.parseToJsonElement(body).jsonObject
            assertEquals(mutationId, sent["clientMutationId"]?.jsonPrimitive?.content)
            assertEquals("FLIGHT_MANUAL_CREATE", sent["mutationType"]?.jsonPrimitive?.content)
            val manual = sent["manualFlight"]!!.jsonObject
            assertEquals("LO3912", manual["flightNumber"]?.jsonPrimitive?.content)
            assertEquals("KRK", manual["originIata"]?.jsonPrimitive?.content)
            assertEquals("COMPLETED", manual["status"]?.jsonPrimitive?.content)
            assertEquals("2026-06-10T06:30", manual["departure"]!!.jsonObject["localDateTime"]?.jsonPrimitive?.content)
            assertNull(manual["departure"]!!.jsonObject["utcOffset"], "no offset key when none was needed")
            assertEquals("+02:00", manual["arrival"]!!.jsonObject["utcOffset"]?.jsonPrimitive?.content)
        } finally {
            client.close()
        }
    }

    @Test
    fun `an overlap rejected by the server is kept as a conflict with its message, never dropped or retried blindly`() = runBlocking {
        val (transport, client) = transport(MockEngine {
            respond(
                """{"detail":"This flight overlaps another activity in your timeline. Review the dates and times before adding it."}""",
                HttpStatusCode.Conflict, headersOf(HttpHeaders.ContentType, "application/json")
            )
        })
        try {
            val result = transport.send(PendingMutation(mutationId, "FLIGHT_MANUAL_CREATE", Json.encodeToString(ManualFlightOfflinePayload(flight)), null, 1L))

            assertEquals(true, assertIs<MutationSendResult.Conflict>(result).message.contains("overlaps another activity"))
        } finally {
            client.close()
        }
    }

    @Test
    fun `a network or server failure is retryable and keeps the mutation queued`() = runBlocking {
        val (transport, client) = transport(MockEngine { respond("", HttpStatusCode.ServiceUnavailable) })
        try {
            val result = transport.send(PendingMutation(mutationId, "FLIGHT_MANUAL_CREATE", Json.encodeToString(ManualFlightOfflinePayload(flight)), null, 1L))
            assertIs<MutationSendResult.RetryableFailure>(result)
            Unit
        } finally {
            client.close()
        }
    }

    @Test
    fun `an airport visit is queued for the airport alone, without a stay group that could propagate`() {
        val payload = Json.encodeToString(VisitCreateOfflinePayload(CreateVisitRequestDto("airport-entity-id", "EXACT_DAY", "2026-06-10", "2026-06-10")))
        val visit = Json.parseToJsonElement(payload).jsonObject["visit"]!!.jsonObject

        assertEquals("airport-entity-id", visit["geoEntityId"]?.jsonPrimitive?.content)
        assertNull(visit["stayGroupId"])
        assertNull(visit["parentEpisodeId"])
        PendingMutation(mutationId, "VISIT_CREATE", payload, null, 1L)
    }
}
