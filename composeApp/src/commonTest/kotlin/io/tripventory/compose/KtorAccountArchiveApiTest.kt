package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KtorAccountArchiveApiTest {
    @Test
    fun `export, validate, and delete account hit expected endpoints and decode responses`() = runTest {
        val seen = mutableListOf<String>()
        val engine = MockEngine { req ->
            seen += "${req.method.value} ${req.url.encodedPath}?${req.url.encodedQuery}"
            when {
                req.method == HttpMethod.Get && req.url.encodedPath == "/api/v1/account/export" -> respond(
                    content = """{"schemaVersion":1,"exportedAt":"2026-05-01T10:00:00Z","account":{"userId":"u1"}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                req.method == HttpMethod.Post && req.url.encodedPath == "/api/v1/account/archive/validate" -> respond(
                    content = """{"valid":true,"schemaVersion":1,"summary":{"flights":2,"trips":1,"trackPoints":4,"visits":3,"collections":1}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                req.method == HttpMethod.Delete && req.url.encodedPath == "/api/v1/account" -> respond(
                    content = """{"erasedAt":"2026-05-01T10:05:00Z","erasedUserId":"u1","deletedCounts":{"app_user":1,"auth_session":1}}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
                )
                else -> respond("not found", HttpStatusCode.NotFound)
            }
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
        }
        val api = KtorTravelDataApi(client, "https://api.example.test")

        val exported = api.exportPersonalArchiveJson()
        assertTrue(exported.contains("\"schemaVersion\":1"))

        val validated = api.validatePersonalArchiveJson(exported)
        assertTrue(validated.valid)
        assertEquals(2, validated.summary?.flights)

        val erased = api.deleteAccount()
        assertEquals("u1", erased.erasedUserId)
        assertEquals(1, erased.deletedCounts["app_user"])

        assertEquals(
            listOf(
                "GET /api/v1/account/export?format=json",
                "POST /api/v1/account/archive/validate?",
                "DELETE /api/v1/account?"
            ),
            seen
        )
    }
}
